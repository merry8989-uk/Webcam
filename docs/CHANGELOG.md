# Changelog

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
