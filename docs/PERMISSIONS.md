# Permissions — what the app asks for and why

Every entry below is a permission the app either requests or deliberately does
not. The left column is what a permission viewer (such as the Play Store listing
or a settings app) shows; the middle column is the Android permission string.

## Requested

| Shown as | Permission | Why the app needs it |
|---|---|---|
| Camera — take pictures and videos | `CAMERA` | The whole app is a camera. Frames are captured here and encoded to JPEG. |
| Microphone — record audio | `RECORD_AUDIO` | Live audio at `/audio` for Zoom, Teams or OBS. Off with one switch. |
| Change your audio settings | `MODIFY_AUDIO_SETTINGS` | Keeps the capture route sane while streaming, so the mic is not stolen by a call ringing in. |
| Run foreground service | `FOREGROUND_SERVICE` | The camera must keep running while the screen is off and the app is in the background. |
| Run foreground service with the type "camera" | `FOREGROUND_SERVICE_CAMERA` | Declares honestly what the service is doing; Android 14 requires the type to match. |
| Run foreground service with the type "microphone" | `FOREGROUND_SERVICE_MICROPHONE` | Same, for audio capture. Only requested when the mic switch is on and permission is granted. |
| Prevent phone from sleeping | `WAKE_LOCK` | A partial wake lock keeps the CPU awake so frames keep flowing with the screen off. |
| Show notifications | `POST_NOTIFICATIONS` | The service notification carries the live URL and a Stop action. |
| Have full network access | `INTERNET` | The phone serves the stream to your PC. |
| View network connections | `ACCESS_NETWORK_STATE` | Detects whether Wi-Fi is up before showing a URL that cannot work. |
| Wi-Fi state | `ACCESS_WIFI_STATE` | Reads the phone's local IP so the app can display the address to type on the PC. |
| Install packages | `REQUEST_INSTALL_PACKAGES` | In-app updates: Settings → About → *Check for updates* downloads the signed APK and hands it to the system installer. Nothing is installed silently. |

## Not requested, on purpose

| Shown as | Permission | Why not |
|---|---|---|
| Advertising ID permission | `com.google.android.gms.permission.AD_ID` | The app has no ads and no analytics. Requesting an advertising ID without a use would be misleading. |
| `ACCESS_ADSERVICES_AD_ID` | `android.permission.ACCESS_ADSERVICES_AD_ID` | Same — no ad services in the app. |
| `ACCESS_ADSERVICES_ATTRIBUTION` | `android.permission.ACCESS_ADSERVICES_ATTRIBUTION` | Same — no attribution SDK. |
| Google Play billing service | `com.android.vending.BILLING` | The app is free and has nothing to sell. |
| Google Play license check | `com.android.vending.CHECK_LICENSE` | No paid content to license. |
| Play Install Referrer API | `com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE` | Only used to attribute ad installs. No ads, no attribution. |
| Read basic telephony status and identity | `READ_PHONE_STATE` | Not needed: the app does not inspect calls, SIM or IMEI. Audio focus is handled with `MODIFY_AUDIO_SETTINGS` instead. |

## What the app never does

- No internet upload of your video or audio. The stream only goes to clients
  that connect to the phone on your own network.
- No analytics, crash reporting SDK, advertising SDK or account.
- Logs stay on the device. Settings → Diagnostics can export or clear them, and
  nothing is sent anywhere unless you share the file yourself.
