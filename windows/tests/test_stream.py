"""Tests for the phone transport, run against a local mock server.

    python -m unittest discover -s windows/tests -v

No phone, no network and no third-party packages needed.
"""

from __future__ import annotations

import json
import os
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import stream  # noqa: E402

FRAME_A = b"\xff\xd8" + b"A" * 300 + b"\xff\xd9"
FRAME_B = b"\xff\xd8" + b"B" * 700 + b"\xff\xd9"
TOKEN = "test-token-1234567890"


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

    def _authorised(self) -> bool:
        return self.headers.get("Authorization") == f"Bearer {TOKEN}"

    def _json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _error(self, status: int, code: str) -> None:
        self._json(status, {"error": {"code": code, "message": code}})

    def do_GET(self):
        if self.path.startswith("/api/v2/stream/video") or self.path.startswith("/video"):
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
        elif "/audio" in self.path:
            if not self._authorised():
                self._error(401, "UNAUTHORIZED")
                return
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(wav_header())
            self.wfile.write(b"\x01\x02" * 480)
            self.wfile.flush()
            self.close_connection = True
        elif self.path.startswith("/api/v2/state"):
            if not self._authorised():
                self._error(401, "UNAUTHORIZED")
                return
            self._json(200, {
                "apiVersion": 2,
                "session": {"authenticated": True, "pairedDeviceName": "Test PC"},
                "stream": {"running": True, "width": 1920, "height": 1080},
                "camera": {"lens": "back", "resolution": "1080p", "mirror": False},
            })
        elif self.path.startswith("/api/state"):
            if not self._authorised():
                self._error(401, "UNAUTHORIZED")
                return
            self._json(200, {"running": True, "width": 1920, "height": 1080})
        else:
            self._error(404, "NOT_FOUND")

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b"{}"
        if self.path.startswith("/api/v2/pair"):
            try:
                payload = json.loads(body or b"{}")
            except json.JSONDecodeError:
                self._error(400, "BAD_REQUEST")
                return
            if payload.get("code") != "123456":
                self._error(401, "PAIRING_CODE_WRONG")
                return
            self._json(200, {
                "apiVersion": 2,
                "token": TOKEN,
                "deviceName": payload.get("device", "Test PC"),
                "expiresAt": 9999999999999,
            })
        elif self.path.startswith("/api/v2/stream"):
            if not self._authorised():
                self._error(401, "UNAUTHORIZED")
                return
            self._json(200, {"ok": True})
        else:
            self._error(404, "NOT_FOUND")

    def do_PATCH(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b"{}"
        if not self.path.startswith("/api/v2/camera/settings"):
            self._error(404, "NOT_FOUND")
            return
        if not self._authorised():
            self._error(401, "UNAUTHORIZED")
            return
        payload = json.loads(body or b"{}")
        self._json(200, {
            "apiVersion": 2,
            "applied": sorted(payload.keys()),
            "rejected": [],
            "camera": payload,
        })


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
        frames = list(stream.MjpegClient(self.base, timeout=5, token=TOKEN).frames())
        self.assertEqual(len(frames), 3, "every part must be yielded")
        self.assertEqual(frames[0], FRAME_A)
        self.assertEqual(frames[1], FRAME_B, "a 700-byte frame must survive")
        self.assertEqual(frames[2], FRAME_A)

    def test_wav_header_is_parsed(self):
        client = stream.WavClient(self.base, timeout=5, token=TOKEN)
        chunks = list(client.chunks())
        self.assertEqual(client.sample_rate, 48000)
        self.assertEqual(client.channels, 1)
        self.assertEqual(client.bits, 16)
        self.assertEqual(sum(len(c) for c in chunks), 960)

    def test_state_needs_a_token(self):
        with self.assertRaises(PermissionError):
            stream.ControlClient(self.base).state()

        state = stream.ControlClient(self.base, token=TOKEN).state()
        self.assertEqual(state["apiVersion"], 2)
        self.assertEqual(state["stream"]["width"], 1920)
        self.assertEqual(state["session"]["pairedDeviceName"], "Test PC")

    def test_pairing_exchanges_a_code_for_a_token(self):
        client = stream.ControlClient(self.base)
        payload = client.pair("123456", device="Test PC")
        self.assertEqual(payload["token"], TOKEN)
        # The client keeps the token and can use it immediately.
        self.assertEqual(client.state()["apiVersion"], 2)

    def test_a_wrong_code_is_refused(self):
        with self.assertRaises(PermissionError):
            stream.ControlClient(self.base).pair("000000")

    def test_settings_are_sent_as_a_validated_patch(self):
        client = stream.ControlClient(self.base, token=TOKEN)
        result = client.set(zoom=2.0, mirror=True)
        self.assertEqual(result["applied"], ["mirror", "zoom"])

    def test_legacy_state_is_still_readable(self):
        state = stream.ControlClient(self.base, token=TOKEN).legacy_state()
        self.assertTrue(state["running"])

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
