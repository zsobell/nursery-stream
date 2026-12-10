# Nursery Stream

Nursery Stream is the current Android app for local camera viewing. Open **Nursery Stream** in the app drawer. In portrait, **Settings** at the bottom left accepts a local RTSP URL or a UniFi Protect RTSPS export. Protect export URLs on port 7441 are converted to local, unencrypted RTSP on port 7447.

## Live status

The badge shows **Live**, **Reconnecting**, or **Offline** during monitoring. The app checks for audio that stops decoding and for a picture that stops updating while visible. It automatically retries and posts a connection-loss notification after about 15 seconds of sustained interruption once it detects the problem. Use **Settings → Connection alert settings** to allow notifications and choose the alert sound. The alert clears after playback recovers. UniFi Protect continues to handle motion alerts and recording history.

## Playback architecture

- **Stream:** The foreground service owns one Media3 ExoPlayer instance. It uses RTSP over TCP and Android's H.264 and Opus decoders. Playback errors schedule a reconnect.
- **Live delay:** Playback starts after 300 ms of available media and resumes after 500 ms following a stall. If queued media grows, the player briefly runs at 1.08× with pitch preserved. It opens a fresh RTSP session if the queue stays above 3.2 seconds for three seconds. Delay-driven reconnects are spaced at least 30 seconds apart.
- **Opus:** The earlier Media3 attempt threw `ID Header missing` on this feed. Standard Opus RTP carries coded audio packets and describes the track in SDP. The replacement reader supplies Android's decoder setup from that format, forwards the first ordinary packet as audio, and accepts explicit Opus headers if a sender includes them. Gradle replaces only that class in the pinned Media3 RTSP archive. See [RFC 7587](https://www.rfc-editor.org/rfc/rfc7587.html#section-7).
- **Screen:** Android fits the surface using Media3's reported dimensions and pixel aspect ratio. Portrait and landscape use the same fit calculation on each layout pass. The activity keeps its binding and surface through screen lock while it exists. Removing the app from Recents stops the service.

## Audio controls

- **Play audio while locked** defaults to on and lives in **Settings**. Turn it off to mute room sound while the screen is off or the lock screen is showing. The player keeps the stream connected and restores audio after unlock. The setting is saved on this phone.
- **Hold to talk** is the red microphone button at the bottom right. Hold to speak and release to resume listening. The microphone icon has a slash when idle and loses it while held. Sliding off the button, rotating, locking the screen, or leaving the app also ends the talk session. The phone mutes the room feed during talk to reduce feedback.

For first-time Talk setup, sign in to the Cloud Key's web interface as an administrator and open **Protect**. Look for the **Integrations** plug icon in the Protect sidebar. Some versions put it under **Protect → Settings → Control Plane → Integrations**. In Integrations, create a key for the Protect API and enter it privately in **Talk setup** on the Pixel. The app keeps it in private app storage with backups disabled. **Clear** removes the saved setup. If the Cloud Key uses a self-signed certificate, verify its leaf certificate's SHA-256 fingerprint through a trusted connection to the console and enter it in the same dialog. With a trusted HTTPS certificate, leave the fingerprint blank. Tap **Find camera**, choose the G4 Instant, and save. The first Talk attempt asks for Android microphone permission. Once granted, hold the button again to speak.

Talk uses the [Protect integration API](https://developer.ui.com/protect) to request a session over HTTPS. The phone encodes microphone audio as mono Opus and sends it over RTP to the local address returned by Protect. The API key is used only with the configured HTTPS console. The saved camera selection is cleared when the viewing URL changes.

### Troubleshoot Talk setup

**Find camera** displays its result below the button. A certificate error with a blank fingerprint means Android could not verify the Cloud Key's HTTPS identity. Verify its current SHA-256 fingerprint from the console and enter it in **Talk setup**, then retry. A certificate error with a saved fingerprint means the connection failed certificate validation, for example after the console replaced or renewed its certificate. A **401** means Protect rejected the API key, and a **403** means the operation was forbidden. A timeout or unreachable address means the phone did not complete the connection. A successful key lookup without cameras indicates the selected Cloud Key does not list any available cameras. A failed lookup does not require typing an ID manually.

The playback viewer shows offline details over the video area in both orientations. Talk and microphone status appear just above **Hold to talk**. The log records error categories and HTTP status codes without API keys or response bodies.

## Home Assistant room readings

Open **Settings → Room sensors** and enter the Home Assistant base URL, a long-lived access token from your Home Assistant profile, and the temperature and humidity entity IDs for your SwitchBot device. You can find the entity IDs in **Developer tools → States**. Enter the token directly on the Pixel. The app reads the two entities via the [Home Assistant REST API](https://developers.home-assistant.io/docs/api/rest/) about every 30 seconds while the viewer is open.

The readings appear next to the connection badge using Home Assistant's configured units. The phone connects to Home Assistant over your network, so Bluetooth reception stays with Home Assistant. Away from home the readings work if the phone can reach the configured address over your VPN or an existing HTTPS endpoint. HTTPS protects the token in transit. Plain HTTP sends it unencrypted, so use it only on a trusted local network or inside an encrypted VPN.

## Viewing away from home

On a compatible UniFi gateway, configure **UniFi Network → Settings → VPN → Teleport** and accept its invite in WiFiman on the viewing phone. While connected, Nursery Stream can use the same saved Protect stream if the VPN can reach the Protect console on TCP port 7447. Test the route from a different network. UniFi Protect is also available for on-demand remote viewing on Android and iPhone.

## Set up another Android phone

On the original phone, open **Settings → Export settings**, choose a passphrase, and save the encrypted backup. Copy the backup file to the other Android phone. Install Nursery Stream there and use **Settings → Import settings** with the same passphrase.

The backup carries the camera stream URL and its viewing token, Protect talkback API key, camera selection and certificate fingerprint, Home Assistant URL and access token, sensor entities, and playback preferences. Both phones can use the same credentials while they can reach the same Protect and Home Assistant servers. Revoking a shared key affects both phones. Set up VPN access and grant microphone and notification permissions individually on each phone.

## Build and automated tests

Run from the repository root with SDK 36 and JDK 17:

```powershell
.\gradlew.bat :prototype:testDebugUnitTest :prototype:assembleDebug
```

The reports are under `prototype/build/reports/tests/testDebugUnitTest`. The unit tests check headerless Opus playback, optional headers, the 48 kHz audio clock, timestamp discontinuities and wraparound, and video sizing across rotations. These tests exercise packet handling and layout math. Camera timing, screen transitions, and audible sound need a device test.

Use `-PprototypeBuildDir=<local-folder>` to direct build output to another folder. If Gradle cannot resolve the RTSP archive but it is already cached, pass `-PprototypeRtspAar=<path-to-media3-exoplayer-rtsp-1.11.1.aar>`. With a build directory override, look under that directory for both the reports and `outputs/apk/debug/prototype-debug.apk`.

## Pixel verification

Connect the Pixel to Wi-Fi that can reach the Cloud Key, then open Nursery Stream with your saved camera stream.

| Check | What to record |
| --- | --- |
| Cold start | Swipe Nursery Stream out of Recents and reopen five times. Time until the first image and until you see continuous motion. Record the slowest run and any frozen image. |
| Lock and unlock | Lock while audio is audible. Wait 10 seconds and verify sound continues. Unlock and time until moving video. Repeat five times in each orientation. |
| Rotation | Alternate portrait and landscape five times with the camera image moving. Verify proportions, continuous motion, and that the talk button stays clear of the system bars. Settings should appear only in portrait. Repeat once while zoomed. |
| Exit | Swipe Nursery Stream out of Recents and verify that room audio stops. Reopen and verify that it reconnects using its saved URL. |
| Locked audio setting | Try both settings. With it off, confirm silence while locked and audible room audio immediately after unlock. With it on, confirm that room sound continues through lock. |
| Talkback | Hold the microphone button and check that the slash disappears. Have someone at the camera confirm they hear speech while the button is held. Release, slide off the button, and lock the phone while holding it. Check that the slash and room audio return each time. |
| Connection loss | Allow notifications, then interrupt the camera connection with the phone locked. Verify a single offline alert. Restore the connection and check that the alert clears and the badge returns to Live. |
| Room readings | Compare both values with Home Assistant. Make one sensor unavailable and verify the app clears its reading on the next poll while retaining the other value. |

For each timing, move a clock or an object in view. A first frame log establishes that the renderer produced an image. It cannot establish that the picture is current or still moving. ADB can show the prototype's own diagnostic messages without exposing its saved URL:

```powershell
adb logcat -v time -s NurseryStream:I
adb shell dumpsys activity services com.example.nurseryprototype
```

The first command shows video size, first rendered frame, playback error codes, and one sample per second for the first 15 seconds of playback. It also logs `queuedMs` and playback speed periodically. `queuedMs` measures media already received by the Pixel and waiting to play. Camera-to-screen delay also includes time spent before the media reaches the Pixel. State `2` is buffering, and state `3` is ready. Compare successive `rendered` counts to distinguish a frozen first frame from ongoing output. The second command shows whether the service remains active.

## First-frame freeze

The Opus reader derives audio timestamps from consecutive RTP packets and handles the 32-bit counter wrapping. It uses the previous packet spacing when the timestamp goes backward or jumps by more than two seconds, avoiding stalls caused by discontinuities in the audio clock.
