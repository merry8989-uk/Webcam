# Baseline

What was actually run and measured for Webcam 2.0, and what could not be.

## Environment used for this work

| Item | Value |
|---|---|
| Android build | AGP 8.5.2, Kotlin 2.0.20, Gradle 8.9, JDK 17, compileSdk 35, minSdk 26 |
| Build host | Linux container, no Android device, no emulator |
| App unit tests | JVM (`testDebugUnitTest`), 44 tests |
| Receiver tests | Python 3.12 (`unittest`), 8 tests |
| Rust crate | `receiver-rs`, built and tested by CI (`cargo test`) |
| Browser panel | Served from `res/raw/control.html`; exercised only through the HTTP tests |

## Verified here

- `assembleDebug` and `assembleRelease` complete; the release APK is signed with
  the project's permanent key (`CN=Wireless Webcam`).
- APK badging: `com.osintgram.webcam`, `versionCode 2`, `versionName 2.0.0`,
  exactly the documented permission set (no advertising ID, billing, licence
  check or telephony).
- 44 JVM unit tests: pairing codes, session tokens, route authorisation,
  settings validation and clamping, the HTTP server over real sockets, the v2
  contract, legacy compatibility, broadcaster backpressure, stream metrics,
  profile JSON.
- 8 Python transport tests against a mock v2 server: MJPEG parts, WAV header,
  401 without a token, pairing exchange, PATCH settings, legacy state, URL
  handling.

## Not verified here, and why

- **No physical Android device.** Camera behaviour, screen-off streaming, 4K,
  60 fps, torch, thermal behaviour and battery are unmeasured.
- **No Windows machine.** The virtual-camera path (pyvirtualcam → OBS Virtual
  Camera) and the Tkinter GUI are unexercised.
- **No OBS / Zoom / Teams.** "Works with Zoom" is a claim about a standard
  virtual camera device, not a tested integration.

## Known issue carried into 2.0.0

The 1.0.0 build installed on the reporting phone exited immediately at launch
("Wireless Webcam keeps stopping"). No logcat was available, so 2.0.0 shipped
`CrashGuard`: the first launch that dies writes the trace to
`files/last_crash.txt`, and the next launch shows it as plain text on screen.

That worked. The report came back from a TECNO LH8n (Android 14):

```
kotlin.UninitializedPropertyAccessException:
  lateinit property audioStreamer has not been initialized
  at WebcamService.onCreate(WebcamService.kt:106)
```

`audioStreamer` was declared `lateinit` and never assigned. **Fixed in 2.0.1** by
building it at construction. The same defect explains the 1.0.0 report, since
starting the webcam creates the same service.

## First-run checklist for a real device

1. Install the 2.0.0 APK, open the app. If a crash report screen appears,
   long-press the text, copy it, and send it.
2. Grant camera and microphone.
3. Press **Start webcam**. The Camera tab shows the address and a 6-digit
   pairing code.
4. On the PC open `http://<phone-ip>:8080`, type the code, and check the live
   picture and the health row (fps, dropped frames, bitrate).
5. Lock the phone screen and confirm the stream continues.
6. Stop the webcam; confirm the PC page drops to "not paired".
