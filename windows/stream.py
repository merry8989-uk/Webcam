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

USER_AGENT = "wireless-webcam-receiver/2.0"


def _headers(token: str | None = None) -> dict:
    """Every protected route needs a session token; pairing is the only public one."""
    headers = {"User-Agent": USER_AGENT}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return headers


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

    def __init__(self, base_url: str, timeout: float = 10.0, token: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.token = token

    def frames(self, path: str = "/api/v2/stream/video"):
        request = urllib.request.Request(self.base_url + path, headers=_headers(self.token))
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

    def __init__(self, base_url: str, timeout: float = 10.0, token: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.token = token
        self.sample_rate = 48000
        self.channels = 1
        self.bits = 16

    def chunks(self, path: str = "/api/v2/stream/audio"):
        request = urllib.request.Request(self.base_url + path, headers=_headers(self.token))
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
    """/api/v2/* — pairing, state and validated settings."""

    def __init__(self, base_url: str, timeout: float = 5.0, token: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.token = token

    def pair(self, code: str, device: str = "Windows receiver") -> dict:
        """Exchanges the code shown on the phone for a session token."""
        body = json.dumps({"code": code, "device": device}).encode()
        request = urllib.request.Request(
            self.base_url + "/api/v2/pair",
            data=body,
            headers={**_headers(), "Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                payload = json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            detail = error.read().decode("utf-8", "replace")
            raise PermissionError(f"pairing refused ({error.code}): {detail}") from error
        self.token = payload.get("token")
        return payload

    def state(self) -> dict:
        return self._get("/api/v2/state")

    def legacy_state(self) -> dict:
        return self._get("/api/state")

    def set(self, **values) -> dict:
        body = json.dumps({k: v for k, v in values.items() if v is not None}).encode()
        request = urllib.request.Request(
            self.base_url + "/api/v2/camera/settings",
            data=body,
            headers={**_headers(self.token), "Content-Type": "application/json"},
            method="PATCH",
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except urllib.error.URLError as error:
            raise ConnectionError(f"{self.base_url}: {error}") from error

    def start(self) -> dict:
        return self._post("/api/v2/stream/start")

    def stop(self) -> dict:
        return self._post("/api/v2/stream/stop")

    def revoke(self) -> dict:
        return self._post("/api/v2/session/revoke")

    def _post(self, path: str) -> dict:
        request = urllib.request.Request(
            self.base_url + path, data=b"{}",
            headers={**_headers(self.token), "Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except urllib.error.URLError as error:
            raise ConnectionError(f"{self.base_url}{path}: {error}") from error

    def _get(self, path: str) -> dict:
        request = urllib.request.Request(
            self.base_url + path, headers=_headers(self.token)
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            if error.code == 401:
                raise PermissionError("not paired: enter the code shown on the phone") from error
            raise ConnectionError(f"{self.base_url}{path}: {error}") from error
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
