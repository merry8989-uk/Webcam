"""Tests for the phone transport, run against a local mock server.

    python -m unittest discover -s windows/tests -v

No phone, no network and no third-party packages needed.
"""

from __future__ import annotations

import os
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import stream  # noqa: E402

FRAME_A = b"\xff\xd8" + b"A" * 300 + b"\xff\xd9"
FRAME_B = b"\xff\xd8" + b"B" * 700 + b"\xff\xd9"


def wav_header(rate: int = 48000, channels: int = 1, bits: int = 16) -> bytes:
    byte_rate = rate * channels * bits // 8
    return (
        b"RIFF" + (0xFFFFFFFF).to_bytes(4, "little") + b"WAVE"
        + b"fmt " + (16).to_bytes(4, "little")
        + (1).to_bytes(2, "little")
        + channels.to_bytes(2, "little")
        + rate.to_bytes(4, "little")
        + byte_rate.to_bytes(4, "little")
        + (channels * bits // 8).to_bytes(2, "little")
        + bits.to_bytes(2, "little")
        + b"data" + (0xFFFFFFFF).to_bytes(4, "little")
    )


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):  # keep the test output clean
        pass

    def do_GET(self):
        if self.path.startswith("/video"):
            self.send_response(200)
            self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
            self.send_header("Connection", "close")
            self.end_headers()
            for frame in (FRAME_A, FRAME_B, FRAME_A):
                head = (
                    b"--frame\r\nContent-Type: image/jpeg\r\n"
                    + f"Content-Length: {len(frame)}\r\n\r\n".encode()
                )
                self.wfile.write(head + frame + b"\r\n")
            self.wfile.flush()
            self.close_connection = True
        elif self.path.startswith("/audio"):
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(wav_header())
            self.wfile.write(b"\x01\x02" * 480)
            self.wfile.flush()
            self.close_connection = True
        elif self.path.startswith("/api/set"):
            body = (
                '{"running": true, "camera": {"zoom": 2.0},'
                ' "query": "' + self.path.split("?", 1)[-1] + '"}'
            ).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path.startswith("/api/state"):
            body = b'{"running": true, "width": 1920, "height": 1080}'
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        else:
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()


class TransportTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), Handler)
        cls.port = cls.server.server_address[1]
        cls.base = f"http://127.0.0.1:{cls.port}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def test_mjpeg_frames_arrive_intact(self):
        frames = list(stream.MjpegClient(self.base, timeout=5).frames())
        self.assertEqual(len(frames), 3, "every part must be yielded")
        self.assertEqual(frames[0], FRAME_A)
        self.assertEqual(frames[1], FRAME_B, "a 700-byte frame must survive")
        self.assertEqual(frames[2], FRAME_A)

    def test_wav_header_is_parsed(self):
        client = stream.WavClient(self.base, timeout=5)
        chunks = list(client.chunks())
        self.assertEqual(client.sample_rate, 48000)
        self.assertEqual(client.channels, 1)
        self.assertEqual(client.bits, 16)
        self.assertEqual(sum(len(c) for c in chunks), 960)

    def test_state_and_set(self):
        control = stream.ControlClient(self.base)
        state = control.state()
        self.assertTrue(state["running"])
        self.assertEqual(state["width"], 1920)
        result = control.set(zoom=2.0, mirror=1)
        self.assertIn("zoom=2.0", result["query"])
        self.assertIn("mirror=1", result["query"])

    def test_url_normalisation(self):
        self.assertEqual(stream.normalise_url("192.168.1.5"), "http://192.168.1.5:8080")
        self.assertEqual(stream.normalise_url("192.168.1.5:9000"), "http://192.168.1.5:9000")
        self.assertEqual(
            stream.normalise_url("http://192.168.1.5:8080/"), "http://192.168.1.5:8080"
        )
        with self.assertRaises(ValueError):
            stream.normalise_url("")


if __name__ == "__main__":
    unittest.main()
