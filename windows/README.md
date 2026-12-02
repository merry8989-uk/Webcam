# Windows receiver

Turns the phone's stream into a camera that Zoom, Teams, Meet and OBS can use.

## Requirements

- Windows 10 or 11
- Python 3.10+ (from [python.org](https://python.org), "Add to PATH")
- [OBS Studio](https://obsproject.com) installed and run once — this is what
  registers **OBS Virtual Camera**, the device the other apps will list

## Run

```bat
run.bat
```

The first run creates `.venv` and installs `numpy`, `pillow` and
`pyvirtualcam`. Then:

1. Type the address the phone shows (`192.168.1.5:8080`) and press **Connect**.
2. Press **Start**. The preview appears and frames go to the virtual camera.
3. In Zoom / Teams / Meet choose **OBS Virtual Camera**.

Tick *Send frames to the virtual camera* off if you only want the preview.

## Controls

The right-hand panel mirrors the phone: zoom, JPEG quality, ISO, mirror, torch,
resolution and microphone. Each one calls the phone's `/api/set` endpoint, so
the phone screen and the PC stay in sync. **Open control panel** opens the full
browser panel for everything else (shutter speed, white balance gains, focus,
rotation).

## Microphone

`/audio` is a live 48 kHz mono WAV stream. To use it as a microphone in Zoom:

1. Install [VB-Audio Virtual Cable](https://vb-audio.com/Cable/).
2. `pip install sounddevice` inside `windows/.venv`.
3. Set the PC's default playback device to *CABLE Input*, then choose
   *CABLE Output* as the microphone in Zoom.

Or simply open `http://<phone>:8080/audio` in VLC and pick *CABLE Input* as the
audio output device.

## Tests

```bash
python -m unittest discover -s windows/tests -v
```

The tests start a local mock server and check the MJPEG part parser, the WAV
header, the control API and URL handling — no phone required.

## Files

| File | Purpose |
|---|---|
| `receiver.py` | Tkinter app: preview, virtual camera, controls |
| `stream.py` | MJPEG / WAV / control-API clients (standard library only) |
| `virtualcam.py` | pyvirtualcam wrapper with a clear error when no backend exists |
| `tests/test_stream.py` | Transport tests against a mock server |
