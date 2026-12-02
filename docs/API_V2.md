# API v2

Base URL: `http://<phone-ip>:8080`

## Authentication

Pairing is the only public write route. Everything that carries media, state or
control requires a session:

- **Browser**: the control page pairs with the code shown on the phone and the
  phone sets `ww_session=<token>; Path=/; HttpOnly; SameSite=Strict`. The
  cookie also covers `<img src="/api/v2/stream/video">`.
- **Scripts and receivers**: `Authorization: Bearer <token>`.

Tokens are 32 random bytes, compared in constant time, expire after 12 hours,
and every session is revoked when streaming stops.

## Routes

| Method | Route | Auth | Purpose |
|---|---|---|---|
| GET | `/` | no | Control page (pairs itself) |
| GET | `/health` | no | `ok` |
| GET | `/api/v2/health` | no | `{status, apiVersion, paired}` |
| POST | `/api/v2/pair` | no | `{code, device}` → `{token, deviceName, expiresAt}` + cookie |
| POST | `/api/v2/session/revoke` | yes | Drop the calling session |
| GET | `/api/v2/state` | yes | Full state |
| PATCH | `/api/v2/camera/settings` | yes | Validated settings change |
| POST | `/api/v2/stream/start` | yes | Start the camera |
| POST | `/api/v2/stream/stop` | yes | Stop the camera |
| GET | `/api/v2/stream/video` | yes | MJPEG |
| GET | `/api/v2/stream/audio` | yes | Live WAV, 48 kHz mono PCM16 |
| GET | `/api/v2/snapshot.jpg` | yes | One JPEG |

## Pairing

```bash
curl -s -X POST http://192.168.1.5:8080/api/v2/pair \
  -H 'Content-Type: application/json' \
  -d '{"code":"123456","device":"Studio PC"}'
```

```json
{"apiVersion":2,"token":"<43 chars>","deviceName":"Studio PC","expiresAt":1767225600000}
```

Failures: `401 PAIRING_CODE_WRONG`, `401 PAIRING_CODE_EXPIRED`,
`429 PAIRING_LOCKED` (five wrong attempts burn the code).

## Settings

`PATCH /api/v2/camera/settings` takes a JSON object. Every value is validated
against the camera's real ranges; the answer reports what happened:

```bash
curl -s -X PATCH http://192.168.1.5:8080/api/v2/camera/settings \
  -H 'Authorization: Bearer <token>' -H 'Content-Type: application/json' \
  -d '{"quality":70,"zoom":2.5,"iso":800}'
```

```json
{"apiVersion":2,"applied":["quality","zoom"],"rejected":["iso"], ...}
```

Keys: `resolution` (`auto|720p|1080p|1440p|2160p`), `fps` (5–60), `quality`
(30–100), `lens` (`back|front`), `zoom` (1…`maxZoom`), `mirror`, `torch`,
`rotation` (0/90/180/270), `manual`, `iso`, `exposureUs`, `ev`, `awb`, `gainR`,
`gainB`, `focus`, `focusDistance`, `audio`, `audioGain`.

Out-of-range values are **rejected, not silently clamped**, except where a
range is physical (ISO, zoom, exposure), where clamping to the sensor's limits is
the documented behaviour.

## State

```json
{
  "apiVersion": 2,
  "session": {"authenticated": true, "pairedDeviceName": "Studio PC", "pairedDevices": 1},
  "stream": {"running": true, "transport": "mjpeg", "width": 1920, "height": 1080,
             "measuredFps": 29.8, "droppedFrames": 3, "framesSent": 900,
             "encodeMsMedian": 18.2, "encodeMsP95": 26.9, "kbps": 14200,
             "videoClients": 1, "audioClients": 0, "audioActive": true},
  "camera": {"lens": "back", "resolution": "1080p", "requestedFps": 30,
             "actualWidth": 1920, "actualHeight": 1080, "quality": 80,
             "mirror": false, "rotation": 0, "zoom": 1.0, "maxZoom": 8.0,
             "manualExposure": false, "iso": 400, "minIso": 50, "maxIso": 3200,
             "exposureNs": 16666666, "awb": "auto", "focus": "continuous",
             "audio": true, "audioGain": 1.0,
             "capabilities": {"manualExposure": true, "manualFocus": true, "torch": true}},
  "url": "http://192.168.1.5:8080",
  "device": "Pixel 7", "android": "Android 15",
  "error": null
}
```

## Errors

```json
{"error": {"code": "CAMERA_UNAVAILABLE", "message": "The camera is not available."}}
```

Codes: `UNAUTHORIZED`, `PAIRING_CODE_WRONG`, `PAIRING_CODE_EXPIRED`,
`PAIRING_LOCKED`, `METHOD_NOT_ALLOWED`, `NOT_FOUND`, `BAD_REQUEST`, `NO_FRAME`,
`SERVER_BUSY`, `INTERNAL_ERROR`. No stack traces, tokens or file paths are ever
returned.

## Legacy compatibility

These still work for the 1.0 clients and are **also authenticated** now:

`/video`, `/stream.mjpg`, `/mjpeg`, `/audio`, `/audio.wav`, `/snapshot.jpg`,
`/snapshot`, `/api/state`, `/api/set?key=value`, `/api/start`, `/api/stop`.

`/api/state` keeps its 1.0 shape exactly. New clients should use v2; the legacy
paths are kept until both shipped receivers have moved, and are documented here
so that migration is a decision rather than an accident.
