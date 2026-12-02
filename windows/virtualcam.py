"""Virtual-camera output for the Windows receiver.

A system-wide camera (the one Zoom, Teams, Meet and OBS list) is a kernel
driver, so the receiver drives an existing virtual camera instead:

    OBS Virtual Camera  — installed with OBS Studio, DirectShow based
    UnityCapture        — a small DirectShow filter, if the user has it

pyvirtualcam talks to either one. If neither is installed, `start()` raises a
VirtualCameraError with the exact fix, and the receiver still works through the
raw MJPEG URL.
"""

from __future__ import annotations


class VirtualCameraError(RuntimeError):
    """Raised when no virtual camera backend can be opened."""


class VirtualCamera:
    def __init__(self, width: int = 1280, height: int = 720, fps: int = 30,
                 backend: str = "auto"):
        self.width = width
        self.height = height
        self.fps = fps
        self.backend = backend
        self._cam = None
        self._np = None
        self._image = None
        self.device = ""

    def start(self) -> str:
        try:
            import numpy as np
            import pyvirtualcam
            from PIL import Image
        except ImportError as error:
            raise VirtualCameraError(
                "Missing packages. Run: pip install -r requirements.txt"
            ) from error

        self._np = np
        self._image = Image

        backend = None
        if self.backend and self.backend.lower() != "auto":
            backend = getattr(pyvirtualcam.Backend, self.backend.upper(), None)
            if backend is None:
                raise VirtualCameraError(f"Unknown backend: {self.backend}")

        try:
            self._cam = pyvirtualcam.Camera(
                width=self.width,
                height=self.height,
                fps=self.fps,
                fmt=pyvirtualcam.PixelFormat.RGB,
                backend=backend,
                print_fps=False,
            )
        except Exception as error:  # pyvirtualcam raises RuntimeError subclasses
            raise VirtualCameraError(
                "No virtual camera available.\n\n"
                "Install OBS Studio (free) and run it once — that registers "
                "'OBS Virtual Camera', which Zoom, Teams and OBS then list as a "
                "camera. Then press Start again.\n\n"
                f"Details: {error}"
            ) from error

        self.device = getattr(self._cam, "device", "virtual camera")
        return self.device

    def send(self, image) -> None:
        """Send one PIL RGB image to the virtual camera."""
        if self._cam is None:
            return
        if image.size != (self.width, self.height):
            image = image.resize((self.width, self.height), self._image.LANCZOS)
        frame = self._np.asarray(image, dtype=self._np.uint8)
        self._cam.send(frame)
        self._cam.sleep_until_next_frame()

    def stop(self) -> None:
        if self._cam is not None:
            try:
                self._cam.close()
            finally:
                self._cam = None
