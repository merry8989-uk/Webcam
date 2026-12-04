# Changelog

## 2.2.0 — 2026-12-05

### Pair once, not every time

Paired devices are now remembered on disk, so a PC that paired yesterday
reconnects by itself. Sessions last seven days and survive stopping the webcam,
restarting the app and rebooting the phone. The Devices tab still lists every
paired client with a Revoke button and a "Disconnect all".

### Same Wi-Fi, no code (a switch)

Settings → Network → **Require a pairing code**. Turn it off and any device on
the same Wi-Fi can open the address and watch, like 1.0 did — no code, ever.
Turn it back on and the code is required again. The switch says plainly what it
trades away, and the warning is red while it is off.

Default stays on: a phone camera on a shared network is exactly the thing a code
exists to protect.

### Notes

- Session tokens are private to the app but not hardware-backed; a rooted phone
  can read them. Revoking a device invalidates its token immediately.
- Tests: 57 JVM tests, all green (persistence across restarts, revocation
  clearing storage, expiry of stored sessions, anonymous mode on and off).

## 2.1.0 — 2026-12-04

### Camera screen

- **No more black screen.** Before streaming, the screen binds its own camera,
  so the preview is live the moment you open the app. Previously the picture
  stayed black until the webcam service was running and paired.
- **Camera-style controls over the picture.** Tap a label under the preview and
  its slider opens right there: Zoom, Exposure (EV, plus manual ISO and
  shutter), White balance (modes and R/B gains), Focus (mode and distance).
  Tap Done to close.
- **Grid overlay**: rule of thirds plus a centre cross, one tap on and off.
- **Photos**: the round shutter saves the exact frame the stream is sending
  (so mirror, rotation and the green screen are already applied), shows the
  last two as thumbnails, opens any photo full screen, and shares it.
- While the green screen is on, the preview shows the processed frames — what
  you see is what the PC receives.

### Green screen

- Chroma key on the frame pipeline: a green backdrop is replaced with a flat
  colour of your choice (five swatches) or with an image you pick from the
  gallery.
- Adjustable strength, so a dark or uneven green cloth can still be keyed.
- The rule is pure Kotlin (`cam/ChromaKey.kt`) and unit tested: skin tones,
  greys, reds and blues survive, dark green fabric in shadow is not keyed.

### Notes

- This is a real green screen: it needs a green cloth or wall behind you.
  Automatic removal without a backdrop needs a segmentation model, which is a
  separate decision (dependency, model download, device cost) and is not in
  this build.
- Video recording from the phone is not in this build; record on the PC with
  OBS, which already receives the same stream.
- Tests: 51 JVM tests, all green.

## 2.0.2 — 2026-12-04

### Fixed: exporting diagnostics crashed the app

Reported from the same TECNO LH8n through CrashGuard:

```
android.util.AndroidRuntimeException: Calling startActivity() from outside of
  an Activity context requires the FLAG_ACTIVITY_NEW_TASK flag.
  at com.osintgram.webcam.diagnostics.LogExporter.share(LogExporter.kt:53)
```

`LogExporter.share` ran with the application context and started the share
chooser without `FLAG_ACTIVITY_NEW_TASK`, which Android refuses outside an
activity. The same class of bug existed at four other call sites that happen to
use an activity context today.

Every activity launch now goes through `core/Intents.launch`, which always adds
the flag and swallows the "no app can handle this" case. A new call site cannot
reintroduce the crash.

## 2.0.1 — 2026-12-03

### Fixed: the app crashed the moment streaming started

`WebcamService` declared `audioStreamer` as `lateinit` and never assigned it, so
the first line that touched it threw:

```
kotlin.UninitializedPropertyAccessException:
  lateinit property audioStreamer has not been initialized
  at WebcamService.onCreate(WebcamService.kt:106)
```

Reported from a TECNO LH8n on Android 14 through the in-app CrashGuard screen,
which is exactly what that screen exists for.

The field is now built at construction (`private val audioStreamer =
AudioStreamer()`), so it cannot be forgotten again. The remaining `lateinit`
fields are assigned at the top of `onCreate` and documented as such.

This also explains the 1.0.0 report of the app stopping at launch: starting the
webcam created the same service with the same unassigned field.

## 2.0.0 — 2026-12-03

### Security (breaking for unauthenticated clients)

- **Pairing added.** The phone shows a 6-digit code; a client exchanges it for a
  session token. Video, audio, snapshots, state and every control route now
  require that session. Previously anything on the network could watch and
  control the camera.
- Sessions are memory-only, expire in 12 hours, are capped at 8, and are all
  revoked when streaming stops.
- Wildcard CORS removed. The control page carries a Content-Security-Policy.
- State changes moved to `PATCH /api/v2/camera/settings`; `POST` for
  start/stop. Legacy GET routes still answer, but now authenticated.

### New API

- `/api/v2/*`: health, pair, session revoke, state, camera settings, stream
  start/stop, video, audio, snapshot.
- Stable error codes (`UNAUTHORIZED`, `PAIRING_CODE_WRONG`, `PAIRING_LOCKED`,
  `METHOD_NOT_ALLOWED`, …) and no stack traces in responses.
- `GET /api/state` keeps its 1.0 shape for existing clients.

### Reliability

- HTTP server hardened: request/header/body limits, method checks, bounded
  worker pool, connection cap, tracked sockets, clean stop and restart.
- Settings are validated against the camera's real ranges; the response reports
  what was applied and what was rejected.
- Slow clients drop frames instead of stalling capture.

### Android UI

- Four tabs: **Camera** (preview, connection strip with the pairing code, one
  start/stop action, quick controls, health row), **Studio** (capture, lens,
  exposure, colour, profiles), **Devices** (paired sessions, revoke, disconnect
  all), **Settings** (appearance, network, permissions, diagnostics, about).
- Camera profiles: four presets plus save/load of your own.
- Microphone level meter; measured fps, dropped frames and bitrate.
- **CrashGuard**: if a launch dies, the next launch shows the stack trace on
  screen so it can be copied without a PC.

### Receivers

- Browser panel rebuilt around pairing: it asks for the code, keeps the session
  in an HttpOnly cookie, and shows server-confirmed values.
- Windows receiver pairs with the same code and uses the v2 routes.
- New Rust headless receiver (`receiver-rs`): `pair`, `state`, `stream`, `bench`
  with reconnect backoff and bounded frame handling.

### Tests

- 44 Android JVM tests, 8 Python transport tests, Rust unit tests, all in CI.

## 1.0.0 — 2026-12-02

First release: MJPEG video and WAV audio from the phone, foreground service for
screen-off streaming, 4K/1440p/1080p/720p, manual ISO/shutter/white balance,
pinch zoom, mirror, rotation, torch, browser control panel, Windows receiver
driving OBS Virtual Camera.

Known issue: the build installed on the reporting phone exits at launch; the
cause was not captured. 2.0.0 adds CrashGuard to capture it.
