# Security

## Threat model

A phone that streams its camera on a network is a camera anyone on that network
can watch if nothing stops them. The relevant attackers are:

| Attacker | Capability | Mitigation |
|---|---|---|
| Someone on the same Wi-Fi (café, office, hostel) | Can reach the port | Every media and control route needs a session |
| A browser page the user visits | Can make cross-origin requests | No wildcard CORS, `SameSite=Strict` cookie, `nosniff`, CSP on the panel |
| A device that pairs once and comes back later | Holds a token | Tokens expire in 12 h and all are revoked when streaming stops |
| Someone guessing the pairing code | Can retry | 6 digits, 2-minute life, 5 attempts, then the code is dead |
| A client that opens many streams | Can exhaust the phone | Connection cap, bounded worker pool, bounded per-client queues |

Not in scope: a hostile network operator, a compromised phone, or traffic
analysis. Plain HTTP on a LAN is **not** encrypted — this is stated here rather
than implied away.

## Pairing

1. The phone owner presses Start; the app shows a 6-digit code with a countdown.
2. The client posts the code with a device name.
3. On success the phone issues a 32-byte random token and sets it as an
   `HttpOnly`, `SameSite=Strict` cookie for browsers; scripts get it in the body
   and send `Authorization: Bearer`.
4. Codes are single-use; a successful pairing consumes the code.

Codes are generated with `SecureRandom`, compared with `MessageDigest.isEqual`,
and never logged.

## Sessions

- Held in memory only. A restart or a stop revokes everything.
- Maximum 8 concurrent sessions; the least recently used is evicted.
- Constant-time comparison over all live tokens, so a lookup does not leak a
  matching prefix.
- The Devices tab lists every session with its last-seen time and a Revoke
  action, plus "Disconnect all devices".

## Request handling

- Request line ≤ 2048 bytes, headers ≤ 8192 bytes and ≤ 64 headers, body ≤ 64 KiB.
- Only `GET`, `POST`, `PATCH`, `DELETE`, `OPTIONS`; a wrong verb on a known route
  is `405`, an unknown route is `404`.
- Bounded worker pool (12) and connection cap (24); excess connections get `503`
  rather than being queued forever.
- Every socket is tracked and closed on stop, which also ends live streams.
- Responses never contain stack traces, tokens or filesystem paths.
- The control page is served with a Content-Security-Policy and
  `X-Content-Type-Options: nosniff`.

## What is deliberately not done

- **No TLS.** Self-signed certificates on a LAN produce warnings that train
  users to click through them. Use USB (`adb reverse`) or a trusted network if
  the link matters.
- **No accounts or cloud.** Nothing leaves the phone; there is no server to
  breach.
- **No QR pairing yet.** The code is typed, or copied. A QR needs a QR encoder
  that can be tested; shipping an untested one would be worse than a typed code.

## Reporting

Security issues: open a private advisory on the repository, or email
br19shc39@gmail.com. Please do not open a public issue with a working exploit.
