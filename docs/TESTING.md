# Testing

## What runs automatically

`.github/workflows/build.yml`, on every push and pull request:

| Job | Command | Covers |
|---|---|---|
| Android app | `gradle assembleDebug` | Compiles the app |
| Android unit tests | `gradle testDebugUnitTest` | 44 JVM tests (see below) |
| Windows receiver | `python -m unittest discover -s windows/tests -v` | 8 transport tests against a mock v2 server |
| Rust receiver | `cargo test` in `receiver-rs/` | Address handling, MJPEG part parsing, stats, backoff |

### Android unit tests (JVM, no device)

- `PairingManagerTest` — six-digit codes, single use, expiry, attempt lockout.
- `SessionStoreTest` — issue/validate/revoke, expiry pruning, LRU eviction.
- `RequestAuthorizerTest` — public vs protected routes, bearer and cookie parsing.
- `SettingsValidatorTest` — clamping, rejection, enum parsing, boolean shapes,
  exposure conversion, capability-aware refusal.
- `WebServerTest` — the real server over real sockets: 401 on every protected
  route, pairing success and failure, cookie flags, PATCH validation, session
  revocation, legacy compatibility, 404/405, stop and restart.
- `BroadcasterTest` / `StreamMetricsTest` — slow clients keep only the newest
  frame, counters and bitrate.
- `CameraProfileTest` — profile JSON round-trip.

## What needs a person and a device

Nothing in CI can see a camera. Before a release is called good:

1. Start/stop twice in a row (idempotent), then lock the screen for 10 minutes.
2. Front and back camera; 720p, 1080p, 4K; 30 and 60 fps.
3. Manual ISO and shutter on a device that supports them, and on one that does
   not (the UI must say it is unsupported, not pretend).
4. Pair two devices, revoke one, confirm the other still streams.
5. Stop the webcam and confirm the browser page drops to the pairing screen.
6. Pull the Wi-Fi; confirm the receiver reconnects and the panel recovers.
7. A 30-minute soak with the screen off: watch fps, dropped frames, battery and
   temperature in the health row.

## Release gates

A release candidate is blocked if:

- any protected route answers without a session;
- the camera or microphone keeps running after Stop or after the permission is
  revoked;
- the server cannot stop and restart;
- a slow client can stall capture or grow memory without bound;
- the UI shows a setting as active when the camera rejected it;
- a crash or ANR appears during the soak test.

## Manual API checks

```bash
# public
curl -s http://<phone>:8080/api/v2/health

# protected without a token: 401
curl -s -o /dev/null -w '%{http_code}\n' http://<phone>:8080/api/v2/state

# pair, then read state
TOKEN=$(curl -s -X POST http://<phone>:8080/api/v2/pair \
  -H 'Content-Type: application/json' \
  -d '{"code":"123456","device":"laptop"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')
curl -s -H "Authorization: Bearer $TOKEN" http://<phone>:8080/api/v2/state
```
