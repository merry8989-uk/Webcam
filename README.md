# Wireless Webcam

Use your Android phone's camera as a webcam on a PC or Mac — over Wi-Fi or USB,
with no cable, no cloud and no account. The phone runs a small web server; the
PC opens the stream in any browser, in OBS, or in the bundled Windows receiver,
which feeds a virtual camera so Zoom, Teams and Meet list the phone as a camera.

Free, no ads, no watermark, no telemetry.

| | |
|---|---|
| **App** | `com.osintgram.webcam` — Kotlin, CameraX, minSdk 26, targetSdk 35 |
| **Server** | MJPEG video + WAV audio + JSON control API on port 8080 |
| **Receiver** | Python + Tkinter for Windows (macOS/Linux use a browser or OBS) |
| **Version** | 1.0.0 |

---

## Features

| Feature | Where it lives |
|---|---|
| Works with the screen off | `WebcamService` — foreground service (`camera`+`microphone`) plus a partial wake lock |
| Connects over Wi-Fi | Phone listens on `0.0.0.0:8080`; the app shows the URL and a copy button |
| Connects over USB | `adb reverse tcp:8080 tcp:8080`, then `http://127.0.0.1:8080` — see [docs/SETUP.md](docs/SETUP.md) |
| Resolutions up to 4K | `ResolutionPreset` 720p / 1080p / 1440p / 4K / Auto; the sensor decides what it can do |
| Pinch to zoom | Pinch on the phone preview, or the zoom slider on the phone and in the browser panel |
| Mirroring | Toggle in the app, the browser panel and the Windows receiver |
| No watermark, no ads | Nothing is drawn on the frame; no ad or billing code in the APK |
| Manual ISO / exposure / white balance | Camera2 interop: `SENSOR_SENSITIVITY`, `SENSOR_EXPOSURE_TIME`, `CONTROL_AWB_MODE` + R/B gains |
| Remote control from the desktop | Browser panel at `http://<phone>:8080` and the Windows receiver drive the same API |
| Audio | Live 48 kHz mono PCM16 WAV stream at `/audio` |
| Snapshot | `/snapshot.jpg`, or the Snapshot button |
| Torch, rotation, focus, JPEG quality, frame rate | All exposed in the app, the browser panel and the API |

## How it works

```
   Android phone                          PC / Mac
   ┌──────────────────────┐               ┌───────────────────────────────┐
   │ CameraX → JPEG       │  MJPEG :8080  │ Browser / OBS browser source  │
   │ AudioRecord → PCM    │ ────────────► │ VLC                           │
   │ HTTP server          │  WAV  :8080   │ Windows receiver → virtual cam│
   │ Control API          │ ◄──────────── │ Zoom / Teams / Meet           │
   └──────────────────────┘   JSON        └───────────────────────────────┘
```

The phone is the server, so nothing has to be installed on it beyond the app,
and the PC needs no driver.

## Quick start (Wi-Fi)

1. Install the APK from [Releases](../../releases), open **Wireless Webcam**.
2. Grant camera and microphone access, then press **Start webcam**.
3. The phone shows a URL such as `http://192.168.1.5:8080`. Open it on the PC.
4. That page is the live preview and the full control panel.

## Windows: use it as a real webcam

A system-wide camera is a kernel driver, so the receiver drives an existing
virtual camera rather than installing one:

1. Install [OBS Studio](https://obsproject.com) and run it once — that registers
   **OBS Virtual Camera**.
2. Run `windows\run.bat` (it creates a virtual environment on first run).
3. Type the phone's address, press **Connect**, then **Start**.
4. In Zoom / Teams / Meet choose **OBS Virtual Camera** as the camera.

The receiver also shows the live preview, streams the microphone, and mirrors
the phone's controls (zoom, quality, ISO, mirror, torch, resolution). Details:
[docs/SETUP.md](docs/SETUP.md).

## macOS and Linux

Both open the standard streams directly, so no receiver is needed:

- **OBS** → add a *Browser* source with `http://<phone>:8080/video`, or a
  *Media Source* with the same URL. macOS: enable OBS → *Start Virtual Camera*.
- **VLC** → *Open Network Stream* → `http://<phone>:8080/video` (or `/audio`).
- **Zoom / Teams / Meet on macOS** → pick *OBS Virtual Camera*.

## HTTP API

| Route | What it returns |
|---|---|
| `/` | Control panel (HTML) |
| `/video` | `multipart/x-mixed-replace` MJPEG stream |
| `/snapshot.jpg` | One JPEG |
| `/audio` | Live WAV, 48 kHz mono PCM16 |
| `/api/state` | JSON: settings, live state, sensor ranges |
| `/api/set?key=value&…` | Change a setting, returns the new state |
| `/api/start`, `/api/stop` | Start or stop the camera |
| `/health` | `ok` |

Settable keys: `zoom`, `mirror`, `torch`, `rotation`, `quality`, `fps`,
`resolution`, `lens`, `audio`, `audioGain`, `manual`, `iso`, `exposureUs`,
`ev`, `awb`, `gainR`, `gainB`, `focus`, `focusDistance`.

## Permissions

The APK asks for camera, microphone, foreground-service (camera and microphone),
network, Wi-Fi state, wake lock, notifications and install-packages. It does
**not** ask for an advertising ID, billing, licence checks or telephony — there
are no ads and nothing to buy. Every permission is justified line by line in
[docs/PERMISSIONS.md](docs/PERMISSIONS.md).

## Build from source

```bash
cd android
./gradlew assembleDebug          # or: gradle assembleDebug
```

Release builds are signed in CI from repository secrets (`KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`); no key material is in the
repo. Pushing a `v*` tag builds the signed APK/AAB and publishes a GitHub
Release. See `.github/workflows/release.yml`.

Windows receiver tests (no phone needed):

```bash
python -m unittest discover -s windows/tests -v
```

## Project layout

```
android/                     Android app (Kotlin, CameraX, Compose)
  app/src/main/java/com/osintgram/webcam/
    cam/                     Camera engine, JPEG encoder, audio capture, broadcaster
    net/                     HTTP server and routes
    core/                    Settings, live state, preferences, diagnostics
    svc/                     Foreground service
    ui/                      Home, Settings, About, diagnostics UI
    update/                  In-app update check and install
  app/src/main/res/raw/control.html   The browser control panel
windows/                     Windows receiver (Python) + virtual camera helper
docs/                        Public app page and setup/permission notes
```

## Contact

Amit Gupta · [br19shc39@gmail.com](mailto:br19shc39@gmail.com) ·
[@osintgram_io](https://instagram.com/osintgram_io)

MIT licensed.
