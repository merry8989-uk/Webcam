# Setup

## 1. Wi-Fi (default)

1. Phone and PC on the same Wi-Fi network.
2. Open the app, grant camera + microphone, press **Start webcam**.
3. The app shows `http://<phone-ip>:8080`. Open it on the PC.

If the PC cannot reach that address:

- **Windows firewall**: allow Python or your browser on private networks.
- **Guest / public Wi-Fi**: many routers block device-to-device traffic. Use USB
  or a phone hotspot instead.
- **VPN on the phone**: turn it off; it can capture the local traffic.
- **Port already used**: change the port in Settings → Streaming → Server port.

## 2. USB (no Wi-Fi needed)

USB uses `adb reverse`, which forwards a port from the PC to the phone over the
cable. The phone still serves the stream; the cable just carries it.

1. Enable **Developer options → USB debugging** on the phone.
2. Install [platform-tools](https://developer.android.com/studio/releases/platform-tools)
   on the PC.
3. Connect the cable and accept the debugging prompt.
4. Run:

```bash
adb reverse tcp:8080 tcp:8080
```

5. In the app press **Start webcam**, then open `http://127.0.0.1:8080` on the PC.

`adb reverse` survives until you unplug the cable or reboot. Re-run it after
either. Everything else (controls, virtual camera, audio) works the same.

## 3. Make it a real webcam

### Windows

Install OBS Studio once (it registers *OBS Virtual Camera*), then run
`windows\run.bat` and press **Start**. Choose **OBS Virtual Camera** in Zoom,
Teams, Meet, Discord or any other app.

### macOS

OBS → add a *Browser* source with `http://<phone>:8080/video`, then
*Start Virtual Camera*. Zoom and Teams list *OBS Virtual Camera*.

### Linux

OBS with the browser source, or:

```bash
vlc http://<phone>:8080/video
```

For a system camera on Linux, feed OBS into `v4l2loopback`.

## 4. Controls

Everything is available in three places, all talking to the same API:

- **Phone app** — start/stop, zoom, mirror, torch, rotation, mic, quality,
  resolution, frame rate, lens, white balance, focus.
- **Browser panel** — `http://<phone>:8080`, the full set including shutter
  speed, ISO, EV and white-balance gains.
- **Windows receiver** — the same settings, plus the virtual camera.

## 5. Resolution notes

- 4K is offered only if the sensor supports it; otherwise the closest size is
  used and the actual size is shown in the app.
- 4K at 30 fps over Wi-Fi is heavy (roughly 40–120 Mbit/s at high quality). If
  the picture stutters, drop to 1080p or lower the JPEG quality.
- USB handles 4K comfortably.

## 6. Screen off

The service keeps the camera alive with the screen off. Some manufacturers
(Xiaomi, Oppo, vivo, Samsung) kill background work aggressively — if streaming
stops when the screen goes off, exempt the app from battery optimisation:

*Settings → Apps → Wireless Webcam → Battery → Unrestricted.*

## 7. Troubleshooting

| Symptom | Fix |
|---|---|
| Page does not load | Same network? Firewall? VPN? Try the USB route. |
| "Camera error" in the app | Another app holds the camera. Close it and press Start again. |
| Preview works, no virtual camera in Zoom | OBS Studio must be installed and run at least once. Restart Zoom after it appears. |
| Audio missing | Microphone permission denied, or the mic switch is off. |
| Stream stops when the screen turns off | Battery optimisation — see section 6. |
| Port 8080 busy | Settings → Streaming → Server port, pick another (1024–65535). |
