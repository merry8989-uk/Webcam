"""Transport for the Wireless Webcam phone. Standard library only.

Three clients, one per endpoint the phone serves:

    MjpegClient    /video   -> JPEG frames, as fast as the phone sends them
    WavClient      /audio   -> 48 kHz mono PCM16 chunks, live
    ControlClient  /api/*   -> settings and live state as JSON

Kept free of GUI and imaging dependencies so it can be tested on its own
(see tests/test_stream.py) and reused by any front end.
"""

from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request

USER_AGENT = "wireless-webcam-receiver/1.0"


def _boundary(content_type: str) -> str:
    for part in content_type.split(";"):
        part = part.strip()
        if part.lower().startswith("boundary="):
            return part.split("=", 1)[1].strip().strip('"')
    return "frame"


class _Multipart:
    """Minimal multipart/x-mixed-replace reader that honours Content-Length."""

    def __init__(self, stream, boundary: str):
        self.stream = stream
        self.delim = b"--" + boundary.encode("ascii", "ignore")
        self.buf = b""

    def _more(self) -> bool:
        """Read one more chunk into the buffer. False at end of stream."""
        chunk = self.stream.read(8192)
        if not chunk:
            return False
        self.buf += chunk
        return True

    def _fill(self, need: int) -> bool:
        while len(self.buf) < need:
            if not self._more():
                return False
        return True

    def next_part(self):
        """Return (headers, payload) for the next part, or None at the end."""
        # Walk to the next delimiter.
        while self.delim not in self.buf:
            if not self._more():
                return None
        self.buf = self.buf[self.buf.index(self.delim) + len(self.delim):]

        # CRLF straight after a delimiter belongs to it.
        if not self._fill(2):
            return None
        if self.buf.startswith(b"\r\n"):
            self.buf = self.buf[2:]

        while b"\r\n\r\n" not in self.buf:
            if not self._more():
                return None
        raw_head, self.buf = self.buf.split(b"\r\n\r\n", 1)

        headers = {}
        for line in raw_head.split(b"\r\n"):
            if b":" in line:
                key, value = line.split(b":", 1)
                headers[key.strip().lower().decode("latin-1")] = (
                    value.strip().decode("latin-1")
                )

        length = int(headers.get("content-length", "0") or 0)
        if length > 0:
            if not self._fill(length):
                return None
            payload, self.buf = self.buf[:length], self.buf[length:]
        else:
            while self.delim not in self.buf:
                if not self._more():
                    return None
            index = self.buf.index(self.delim)
            payload, self.buf = self.buf[:index], self.buf[index:]
        return headers, payload


class MjpegClient:
    """/video as a stream of JPEG frames."""

    def __init__(self, base_url: str, timeout: float = 10.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def frames(self, path: str = "/video"):
        request = urllib.request.Request(
            self.base_url + path, headers={"User-Agent": USER_AGENT}
        )
        with urllib.request.urlopen(request, timeout=self.timeout) as response:
            boundary = _boundary(response.headers.get("Content-Type", ""))
            reader = _Multipart(response, boundary)
            while True:
                part = reader.next_part()
                if part is None:
                    return
                headers, payload = part
                if headers.get("content-type", "").startswith("image/") and payload:
                    yield payload


class WavClient:
    """/audio as a stream of raw PCM chunks, plus the format from the header."""

    def __init__(self, base_url: str, timeout: float = 10.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.sample_rate = 48000
        self.channels = 1
        self.bits = 16

    def chunks(self, path: str = "/audio"):
        request = urllib.request.Request(
            self.base_url + path, headers={"User-Agent": USER_AGENT}
        )
        with urllib.request.urlopen(request, timeout=self.timeout) as response:
            header = response.read(44)
            self._parse_header(header)
            while True:
                chunk = response.read(4096)
                if not chunk:
                    return
                yield chunk

    def _parse_header(self, header: bytes) -> None:
        if len(header) < 44 or header[:4] != b"RIFF" or header[8:12] != b"WAVE":
            return
        # fmt chunk sits at a fixed offset in the header the phone sends.
        self.channels = int.from_bytes(header[22:24], "little") or 1
        self.sample_rate = int.from_bytes(header[24:28], "little") or 48000
        self.bits = int.from_bytes(header[34:36], "little") or 16


class ControlClient:
    """/api/state and /api/set."""

    def __init__(self, base_url: str, timeout: float = 5.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def state(self) -> dict:
        return self._get("/api/state")

    def set(self, **values) -> dict:
        query = urllib.parse.urlencode(
            {k: v for k, v in values.items() if v is not None}
        )
        return self._get("/api/set?" + query)

    def start(self) -> dict:
        return self._get("/api/start")

    def stop(self) -> dict:
        return self._get("/api/stop")

    def _get(self, path: str) -> dict:
        request = urllib.request.Request(
            self.base_url + path, headers={"User-Agent": USER_AGENT}
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except urllib.error.URLError as error:
            raise ConnectionError(f"{self.base_url}{path}: {error}") from error


def normalise_url(text: str) -> str:
    """Accept '192.168.1.5', '192.168.1.5:8080' or a full URL."""
    text = (text or "").strip()
    if not text:
        raise ValueError("Enter the address shown in the app")
    if "://" not in text:
        text = "http://" + text
    parts = urllib.parse.urlsplit(text)
    if not parts.netloc:
        raise ValueError(f"Not a usable address: {text}")
    if not parts.port and ":" not in parts.netloc:
        text = f"{parts.scheme}://{parts.netloc}:8080"
    return text.rstrip("/")
