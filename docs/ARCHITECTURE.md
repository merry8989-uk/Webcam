# Architecture

## Boundaries

```
Android phone
┌──────────────────────────────────────────────────────────────┐
│ Compose UI  Camera · Studio · Devices · Settings              │
│   reads CamController.state, writes CamController.settings    │
└───────────────────────────┬──────────────────────────────────┘
                            │ StateFlow
┌───────────────────────────▼──────────────────────────────────┐
│ WebcamService (foreground, camera + microphone types)         │
│   owns: CameraEngine · AudioStreamer · HttpServer · WebServer │
│   owns: Broadcaster<video> · Broadcaster<audio> · StreamMetrics│
└───────┬───────────────────────────────────────┬──────────────┘
        │ JPEG frames / PCM chunks              │ HTTP
┌───────▼──────────────┐            ┌───────────▼──────────────┐
│ Camera pipeline      │            │ Security boundary         │
│ CameraX ImageAnalysis│            │ RequestAuthorizer         │
│ RGBA → Bitmap → JPEG │            │ SessionStore · Pairing    │
│ frame-rate cap       │            │ (cookie or bearer)        │
└──────────────────────┘            └───────────┬──────────────┘
                                                │
                                    ┌───────────▼──────────────┐
                                    │ Routes: v2 + legacy       │
                                    └───────────┬──────────────┘
                                                │
                     Browser panel · Python GUI receiver · Rust CLI
```

## Ownership

| Concern | Owner | Notes |
|---|---|---|
| Camera lifecycle | `WebcamService` + `CameraEngine` | The service is the `LifecycleOwner`, so the camera survives the activity |
| Settings truth | `CamController` (StateFlow) + `Prefs` | One store feeds Compose, the API and diagnostics |
| Live state | `CamController.state` | fps, clients, dimensions, audio level, paired devices |
| Sessions | `SessionManager` (`SessionStore` + `PairingManager`) | Memory only; revoked when streaming stops |
| Authorisation | `RequestAuthorizer` | Decides public vs protected for every request |
| Transport | `HttpServer` | Parsing limits, bounded pool, socket tracking, stop/start |
| Routing | `WebServer` | v2 routes, legacy adapter, JSON contracts |
| Frame fan-out | `Broadcaster` | One bounded queue per client; slow clients drop frames |
| Numbers | `StreamMetrics` | Encode time, dropped frames, measured bitrate |

## Lifecycle

1. `WebcamApp.onCreate` installs `CrashGuard`, the diagnostics logger, `Prefs`
   and `CamController`.
2. `WebcamService.onCreate` starts the foreground notification, binds the
   camera, opens the port and installs the router.
3. Settings changes flow `CamController.update` → `StateFlow` → service →
   `CameraEngine.apply`, which rebinds only for structural changes and applies
   zoom/torch live.
4. `WebcamService.onDestroy` closes every socket (ending streams), stops audio,
   revokes all sessions and clears metrics.

## Why these choices

- **CameraX, not raw Camera2.** It absorbs device quirks and gives a lifecycle
  that outlives the UI; `Camera2Interop` still exposes ISO, shutter, white
  balance and focus.
- **MJPEG for video.** Universally readable (browser, VLC, OBS, ffmpeg) with no
  decoder to ship. An encoded transport (MediaCodec/WebRTC) is a later,
  measured decision, not a prerequisite.
- **Cookie + bearer tokens.** A browser cannot attach headers to an `<img>`
  stream, so the panel authenticates with a `SameSite=Strict` cookie while
  scripts and receivers use `Authorization: Bearer`.
- **Rust for the headless receiver.** Small static binary, no runtime to
  install, and the same protocol pieces are unit tested. The Tkinter GUI stays
  for the virtual-camera path.
