"""Wireless Webcam — Windows receiver.

Watches the phone's MJPEG stream, feeds it to a virtual camera (so Zoom, Teams,
Meet and OBS can pick it up as a normal webcam), and gives the same controls as
the phone's browser panel.

Run it with run.bat, or:

    pip install -r requirements.txt
    python receiver.py
"""

from __future__ import annotations

import io
import queue
import threading
import time
import tkinter as tk
import webbrowser
from tkinter import messagebox, ttk

import stream
from virtualcam import VirtualCamera, VirtualCameraError

try:
    from PIL import Image, ImageTk
    HAVE_PIL = True
except ImportError:  # preview and virtual camera need Pillow; the rest does not
    HAVE_PIL = False


class ReceiverApp:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Wireless Webcam — receiver")
        self.root.geometry("980x680")
        self.root.minsize(820, 560)

        self.control: stream.ControlClient | None = None
        self.base_url = ""
        self.token: str | None = None
        self.worker: threading.Thread | None = None
        self.audio_worker: threading.Thread | None = None
        self.stop_event = threading.Event()
        self.vcam: VirtualCamera | None = None
        self.preview_queue: queue.Queue = queue.Queue(maxsize=2)
        self.frames = 0
        self.last_stat = time.time()
        self.photo = None
        self.state: dict = {}

        self._build_ui()
        self.root.protocol("WM_DELETE_WINDOW", self.on_close)
        self.root.after(40, self.pump_preview)
        self.root.after(1000, self.update_stats)

    # ---------------------------------------------------------------- UI ----
    def _build_ui(self) -> None:
        pad = {"padx": 8, "pady": 4}

        top = ttk.Frame(self.root)
        top.pack(fill="x", **pad)
        ttk.Label(top, text="Phone address").pack(side="left")
        self.url_var = tk.StringVar(value="192.168.1.5:8080")
        ttk.Entry(top, textvariable=self.url_var, width=22).pack(side="left", padx=6)
        ttk.Label(top, text="Code").pack(side="left")
        self.code_var = tk.StringVar(value="")
        ttk.Entry(top, textvariable=self.code_var, width=8).pack(side="left", padx=6)
        ttk.Button(top, text="Connect", command=self.connect).pack(side="left")
        ttk.Button(top, text="Open control panel",
                   command=self.open_panel).pack(side="left", padx=6)
        self.status = ttk.Label(top, text="Not connected")
        self.status.pack(side="left", padx=10)

        body = ttk.Frame(self.root)
        body.pack(fill="both", expand=True, **pad)

        left = ttk.Frame(body)
        left.pack(side="left", fill="both", expand=True)
        self.canvas = tk.Canvas(left, bg="#0b0d12", highlightthickness=0)
        self.canvas.pack(fill="both", expand=True)
        self.canvas.create_text(
            10, 10, anchor="nw", fill="#93a0b5",
            text="Preview appears here once you press Start.",
            tags="hint",
        )

        right = ttk.Frame(body, width=300)
        right.pack(side="right", fill="y", padx=(10, 0))
        right.pack_propagate(False)

        stream_box = ttk.LabelFrame(right, text="Stream")
        stream_box.pack(fill="x", pady=(0, 8))
        self.start_button = ttk.Button(stream_box, text="Start",
                                       command=self.start_stream)
        self.start_button.pack(fill="x", padx=8, pady=4)
        self.stop_button = ttk.Button(stream_box, text="Stop",
                                      command=self.stop_stream, state="disabled")
        self.stop_button.pack(fill="x", padx=8, pady=4)
        ttk.Button(stream_box, text="Snapshot",
                   command=self.snapshot).pack(fill="x", padx=8, pady=4)

        cam_box = ttk.LabelFrame(right, text="Virtual camera")
        cam_box.pack(fill="x", pady=8)
        row = ttk.Frame(cam_box)
        row.pack(fill="x", padx=8, pady=2)
        ttk.Label(row, text="Size").pack(side="left")
        self.size_var = tk.StringVar(value="1280x720")
        ttk.Combobox(row, textvariable=self.size_var, width=10, state="readonly",
                     values=["640x480", "1280x720", "1920x1080"]).pack(side="left", padx=6)
        row2 = ttk.Frame(cam_box)
        row2.pack(fill="x", padx=8, pady=2)
        ttk.Label(row2, text="FPS").pack(side="left")
        self.fps_var = tk.StringVar(value="30")
        ttk.Combobox(row2, textvariable=self.fps_var, width=5, state="readonly",
                     values=["15", "24", "30", "60"]).pack(side="left", padx=6)
        self.vcam_var = tk.BooleanVar(value=True)
        ttk.Checkbutton(cam_box, text="Send frames to the virtual camera",
                        variable=self.vcam_var).pack(anchor="w", padx=8, pady=2)
        ttk.Label(cam_box, text="Needs OBS Studio installed (it registers\n"
                               "'OBS Virtual Camera').",
                  foreground="#666").pack(anchor="w", padx=8, pady=(0, 6))

        ctrl_box = ttk.LabelFrame(right, text="Camera controls")
        ctrl_box.pack(fill="both", expand=True, pady=8)
        self.zoom = self._slider(ctrl_box, "Zoom", 1.0, 8.0, self.apply_zoom)
        self.quality = self._slider(ctrl_box, "JPEG quality", 40, 100, self.apply_quality)
        self.iso = self._slider(ctrl_box, "ISO", 50, 3200, self.apply_iso)

        self.mirror_var = tk.BooleanVar(value=False)
        self.torch_var = tk.BooleanVar(value=False)
        self.audio_var = tk.BooleanVar(value=True)
        for text, var, key in (
            ("Mirror", self.mirror_var, "mirror"),
            ("Torch", self.torch_var, "torch"),
            ("Microphone", self.audio_var, "audio"),
        ):
            ttk.Checkbutton(
                ctrl_box, text=text, variable=var,
                command=lambda k=key, v=var: self.send_setting(**{k: 1 if v.get() else 0}),
            ).pack(anchor="w", padx=8)

        res_row = ttk.Frame(ctrl_box)
        res_row.pack(fill="x", padx=8, pady=4)
        ttk.Label(res_row, text="Resolution").pack(side="left")
        self.res_var = tk.StringVar(value="1080p")
        ttk.Combobox(res_row, textvariable=self.res_var, width=9, state="readonly",
                     values=["auto", "720p", "1080p", "1440p", "2160p"]).pack(side="left", padx=6)
        ttk.Button(res_row, text="Apply",
                   command=lambda: self.send_setting(resolution=self.res_var.get())
                   ).pack(side="left")

        self.log_box = tk.Text(right, height=6, bg="#111418", fg="#9aa7bd",
                               insertbackground="#9aa7bd", relief="flat")
        self.log_box.pack(fill="x", pady=(8, 0))

    def _slider(self, parent, label, low, high, command):
        frame = ttk.Frame(parent)
        frame.pack(fill="x", padx=8, pady=2)
        ttk.Label(frame, text=label, width=12).pack(side="left")
        scale = ttk.Scale(frame, from_=low, to=high, command=command)
        scale.pack(side="left", fill="x", expand=True)
        return scale

    # ------------------------------------------------------------ actions ----
    def log(self, message: str) -> None:
        """Append to the log box. Safe to call from worker threads."""
        if threading.current_thread() is not threading.main_thread():
            self.root.after(0, lambda: self.log(message))
            return
        self.log_box.insert("end", message + "\n")
        self.log_box.see("end")

    def connect(self) -> None:
        try:
            self.base_url = stream.normalise_url(self.url_var.get())
        except ValueError as error:
            messagebox.showerror("Address", str(error))
            return

        self.control = stream.ControlClient(self.base_url, token=self.token)
        try:
            self.state = self.control.state()
        except PermissionError:
            # Not paired yet: exchange the code shown on the phone for a token.
            code = self.code_var.get().strip()
            if not code:
                self.status.config(text="Enter the pairing code from the phone")
                self.log(
                    "This phone needs pairing: read the 6-digit code on its "
                    "Devices tab, type it above and press Connect again."
                )
                return
            try:
                payload = self.control.pair(code, device="Windows receiver")
                self.token = payload.get("token")
                self.code_var.set("")
                self.state = self.control.state()
            except PermissionError as error:
                self.status.config(text="Pairing refused")
                messagebox.showerror("Pairing", str(error))
                return
            except ConnectionError as error:
                self.status.config(text="Cannot reach the phone")
                messagebox.showerror("Connection", str(error))
                return
        except ConnectionError as error:
            self.status.config(text="Cannot reach the phone")
            messagebox.showerror(
                "Connection",
                f"{error}\n\nCheck the phone is streaming and on the same Wi-Fi.",
            )
            return

        camera = self.state.get("camera", {})
        live = self.state.get("stream", {})
        self.status.config(
            text=f"{self.state.get('device', 'phone')} · "
                 f"{live.get('width', 0)}x{live.get('height', 0)}"
        )
        self.log(f"Connected to {self.base_url}")
        if camera:
            self.sync_controls()

    def sync_controls(self) -> None:
        camera = self.state.get("camera", {})
        self.mirror_var.set(bool(camera.get("mirror")))
        self.torch_var.set(bool(camera.get("torch")))
        self.audio_var.set(bool(camera.get("audio")))
        self.res_var.set(camera.get("resolution", "1080p"))

    def open_panel(self) -> None:
        if not self.base_url:
            self.connect()
        if self.base_url:
            webbrowser.open(self.base_url)

    def start_stream(self) -> None:
        if self.worker and self.worker.is_alive():
            return
        if not self.control:
            self.connect()
            if not self.control:
                return

        if self.vcam_var.get():
            if not HAVE_PIL:
                messagebox.showerror(
                    "Preview", "Install Pillow (pip install -r requirements.txt)"
                )
                return
            width, height = (int(v) for v in self.size_var.get().split("x"))
            self.vcam = VirtualCamera(width, height, int(self.fps_var.get()))
            try:
                device = self.vcam.start()
                self.log(f"Virtual camera: {device}")
            except VirtualCameraError as error:
                self.vcam = None
                messagebox.showerror("Virtual camera", str(error))
                if not messagebox.askyesno(
                    "Continue", "Start the preview without a virtual camera?"
                ):
                    return

        self.stop_event.clear()
        self.worker = threading.Thread(target=self.run_stream, daemon=True)
        self.worker.start()
        self.start_button.config(state="disabled")
        self.stop_button.config(state="normal")
        self.canvas.delete("hint")

        if self.audio_var.get():
            self.audio_worker = threading.Thread(target=self.run_audio, daemon=True)
            self.audio_worker.start()

    def stop_stream(self) -> None:
        self.stop_event.set()
        if self.vcam:
            self.vcam.stop()
            self.vcam = None
        self.start_button.config(state="normal")
        self.stop_button.config(state="disabled")
        self.status.config(text="Stopped")

    def run_stream(self) -> None:
        client = stream.MjpegClient(self.base_url, token=self.token)
        try:
            for jpeg in client.frames():
                if self.stop_event.is_set():
                    break
                self.frames += 1
                if not HAVE_PIL:
                    continue
                image = Image.open(io.BytesIO(jpeg))
                image.load()
                image = image.convert("RGB")
                if self.vcam:
                    self.vcam.send(image)
                if not self.preview_queue.full():
                    self.preview_queue.put(image)
        except Exception as error:  # the phone stopped or the Wi-Fi dropped
            self.log(f"Stream stopped: {error}")
        finally:
            self.root.after(0, self.stop_stream)

    def run_audio(self) -> None:
        """Play the phone's microphone to the default output device."""
        try:
            import sounddevice  # optional: routing to a virtual mic needs it
        except ImportError:
            self.root.after(
                0, lambda: self.log(
                    "Audio: install sounddevice to hear the phone's mic here, "
                    "or open /audio in VLC."
                )
            )
            return
        client = stream.WavClient(self.base_url, token=self.token)
        try:
            with sounddevice.RawOutputStream(
                samplerate=client.sample_rate, channels=client.channels,
                dtype="int16",
            ) as output:
                for chunk in client.chunks():
                    if self.stop_event.is_set():
                        break
                    output.write(chunk)
        except Exception as error:
            self.root.after(0, lambda: self.log(f"Audio stopped: {error}"))

    def snapshot(self) -> None:
        if not self.base_url:
            return
        try:
            import urllib.request
            data = urllib.request.urlopen(self.base_url + "/snapshot.jpg", timeout=5).read()
            name = time.strftime("webcam-%Y%m%d-%H%M%S.jpg")
            with open(name, "wb") as handle:
                handle.write(data)
            self.log(f"Saved {name}")
        except Exception as error:
            self.log(f"Snapshot failed: {error}")

    # ----------------------------------------------------------- settings ----
    def send_setting(self, **values) -> None:
        if not self.control:
            return
        threading.Thread(
            target=self._send_setting_bg, args=(values,), daemon=True
        ).start()

    def _send_setting_bg(self, values) -> None:
        try:
            self.state = self.control.set(**values)
        except Exception as error:
            self.root.after(0, lambda: self.log(f"Setting failed: {error}"))

    def apply_zoom(self, _value=None) -> None:
        self.send_setting(zoom=round(self.zoom.get(), 2))

    def apply_quality(self, _value=None) -> None:
        self.send_setting(quality=int(self.quality.get()))

    def apply_iso(self, _value=None) -> None:
        self.send_setting(iso=int(self.iso.get()), manual=1)

    # ------------------------------------------------------------- render ----
    def pump_preview(self) -> None:
        try:
            image = self.preview_queue.get_nowait()
        except queue.Empty:
            image = None
        if image is not None and HAVE_PIL:
            width = max(self.canvas.winfo_width(), 2)
            height = max(self.canvas.winfo_height(), 2)
            copy = image.copy()
            copy.thumbnail((width, height))
            self.photo = ImageTk.PhotoImage(copy)
            self.canvas.delete("all")
            self.canvas.create_image(width // 2, height // 2, image=self.photo)
        self.root.after(40, self.pump_preview)

    def update_stats(self) -> None:
        now = time.time()
        elapsed = now - self.last_stat
        if elapsed > 0 and self.frames:
            self.status.config(
                text=f"{self.state.get('device', 'phone')} · "
                     f"{self.frames / elapsed:.1f} fps"
            )
        self.frames = 0
        self.last_stat = now
        self.root.after(1000, self.update_stats)

    def on_close(self) -> None:
        self.stop_event.set()
        if self.vcam:
            self.vcam.stop()
        self.root.destroy()


def main() -> None:
    root = tk.Tk()
    try:
        root.call("tk", "scaling", 1.2)
    except tk.TclError:
        pass
    ReceiverApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
