# LocalVideoCall

A peer-to-peer video calling app for **two Android phones on the same Wi-Fi or hotspot**. It uses no cloud
backend, signaling service or STUN/TURN server. One phone is the **Host**: it runs a local signaling server, shows
a room ID and accepts or rejects calls. The other is the **Client**: it finds the Host (automatically or by IP),
joins and calls. Audio and video go directly between the phones over WebRTC.

* UI: React Native 0.88 (new architecture) + TypeScript
* Native: Kotlin, as the assignment requires. I implemented the signaling server and client, NSD discovery, the
  WebRTC integration, camera, audio and the foreground service in Kotlin, and exposed them to React Native through
  one TurboModule (native methods and events) and one native view.
* Architecture, signaling and reconnection diagrams: [docs/architecture.md](docs/architecture.md)

## Requirements

| Tool | Version |
|---|---|
| Node | ≥ 22.11 |
| JDK | 17 |
| Android SDK | platform 37, build-tools 37.0.0, NDK 27.1.12297006 |
| Devices | two Android phones, Android 7.0 (API 24) or newer, on the same Wi-Fi or one sharing a hotspot |

## Run (development)

```bash
npm install
npx react-native start          # Metro
npx react-native run-android    # build + install on the connected phone
```

On an **Android 17 (API 37) emulator**, a debug build loads its JavaScript from `10.0.2.2:8081`. That is a LAN
address, which Android 17 blocks until the app holds the *local network* permission, so the screen stays blank.
Grant the permission once after installing:

```bash
adb shell pm grant com.localvideocall android.permission.ACCESS_LOCAL_NETWORK
```

Release builds bundle the JavaScript and ask for this permission in-app on the first Host/Join.

## Build the APK

```bash
cd android
./gradlew assembleRelease -PreactNativeArchitectures=armeabi-v7a,arm64-v8a
# → android/app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

The ABI flag keeps the APK to real-phone CPUs. Leave it out to also include x86/x86_64 for emulators. The release
build is signed with the debug keystore, so it is for testing only.

## Testing on two phones

Steps for each scenario in the assignment, in order. `adb logcat -s LocalCall` shows every connection and call
state change.

1. **Host starts the local server.** Phone A → *Host a call*. It shows the room ID (e.g. `K7P-29Q`), its LAN
   `IP:port` and "Waiting for a device to join…". *Stop server* / *Start server* toggles it.
2. **Client discovers and connects.** Phone B → *Join a call*. The Host appears under *Hosts on this network*; tap
   it, or type the IP (`192.168.1.23` or `192.168.1.23:8888`) → *Connect*. Both phones show "Connected".
   * A wrong IP shows "Couldn't reach the host…" within a few seconds.
   * A third phone trying to join gets "Host is already connected to another device".
3. **Client initiates a call.** Phone B → *Call*. Phone A shows the incoming-call screen.
4. **Host rejects / accepts.** *Reject* → phone B shows "Call rejected". Call again → *Accept*.
5. **Live video and audio both ways.** Each phone shows the other full screen and itself in the corner.
6. **Camera switching:** *Flip*. **Mute:** *Mute* / *Unmute*. **Camera:** *Camera off* / *Camera on* (the other
   side shows "Camera is turned off" and the camera privacy indicator turns off).
7. **Either side ends the call:** *End* on either phone returns both to the connected screen.
8. **Network drop during a call:** turn Wi-Fi off on one phone. Both show "Connection lost, reconnecting…".
   * Wi-Fi back after about 10 s → the call resumes. The 30 s window counts from the moment the link was lost, and
     rejoining Wi-Fi takes a few seconds.
   * Away for more than 30 s → both show "Connection lost".
9. **Background / foreground:** press Home during a call. The notification "Video call in progress" appears, audio
   continues, and the other side shows "Camera is turned off". Reopen the app → video resumes.
10. **Permissions denied and granted again:** deny camera/mic → a notice with *Try again*, or *Open settings* after
    "Don't ask again". Grant it in Settings, return, and call again.
11. **Resources released:** after *End* the camera/mic indicator disappears, and
    `adb shell dumpsys activity services com.localvideocall | grep CallService` prints nothing.

You can test the Host's signaling without a second phone, from a computer:

```bash
adb forward tcp:8888 tcp:8888
printf '{"type":"join","clientId":"pc"}\n' | nc localhost 8888   # → {"type":"joined","roomId":"…"}
```

## Dependencies

| Package | Version | Why |
|---|---|---|
| `react-native` | 0.88.2 | UI framework (new architecture, codegen) |
| `react` | 19.3.0 | |
| `react-native-safe-area-context` | ^5.5.2 | safe-area insets (from the React Native template) |
| `zustand` | ^5.1.0 | app state: one store updated by the native events, read by the screens |
| `io.github.webrtc-sdk:android` | 150.7871.10 | prebuilt Google libwebrtc (PeerConnection, camera capturer, audio device module) |
| `androidx.core` | comes with React Native | `NotificationCompat` for the ongoing-call notification |
| Android SDK | — | `NsdManager` (discovery), `java.net` sockets (signaling), `AudioManager`, foreground service |

There are no other runtime dependencies; `androidx.core` is not added separately because React Native already
includes it. Dev dependencies are the React Native template's (Babel, ESLint,
Prettier, TypeScript, CLI).

## Native API (`specs/NativeLocalCall.ts`)

| Method | Effect |
|---|---|
| `startLocalServer(): Promise<{roomId, ip, port}>` | Host: TCP server (8888, or a free port if taken) + NSD registration |
| `stopLocalServer()` | Host: ends any call and stops server and NSD |
| `startDiscovery()` / `stopDiscovery()` | Client: NSD browse for `_localcall._tcp.` |
| `connectToHost(ip, port)` | Client: join the Host's room |
| `disconnect()` | Client: leave (ends any call) |
| `startVideoCall()` | Client → Host: `call` |
| `acceptCall()` / `rejectCall()` | Host: answer an incoming call |
| `endCall()` | Either side: hang up (also cancels a call that is still ringing) |
| `switchCamera()` / `toggleMicrophone()` / `toggleCamera()` | In-call controls |

| Event | Payload |
|---|---|
| `onConnectionState` | `state`: `stopped · waiting · connecting · connected · reconnecting · failed`; optional `roomId`, `address`, `reason` (`no_network · unreachable · busy · connection_lost · client_left · invalid_address`) |
| `onHostsChanged` | `hosts: {name, host, port}[]` |
| `onCallState` | `state`: `idle · calling · ringing · connecting · active`; `reason` when idle: `rejected · ended_local · ended_remote · connection_lost · permission · error` |
| `onMediaState` | `micEnabled, cameraEnabled, frontCamera, audioInterrupted, remoteCameraEnabled` |
| `onError` | `code` (`E_PERMISSION · E_CAMERA · E_WEBRTC · E_NSD · E_SERVER · E_INTERNAL`), `message` |

Video is rendered by `<RTCVideoView streamKind="local" | "remote" mirror />` (`specs/RTCVideoViewNativeComponent.ts`).

## Connection handling and lifecycle

**Signaling link**
* Every connection sends a ping every **5 s**. **Three missed** pings close it, which catches Wi-Fi that dies
  silently.
* **Client first connect** fails fast: "unreachable" (5 s connect/join timeout), or "busy" if another phone is
  joined.
* **Client after a drop** shows "reconnecting" and retries after 0.5, 1, 2 and then every 4 s for up to **30 s**,
  then reports "connection lost".
* **Host after a drop** keeps the server running and waits. A client that comes back with the same `clientId`
  replaces its old, possibly half-open socket instead of being refused as "busy".
* **Junk connections**: a socket that hasn't joined within 5 s is dropped, so stray or silent connections never
  block the real client. Lines are capped at 64 KB.

**During a call**
* The status shows "Connected" only when both the signaling link and the media path are up. Otherwise it shows
  "reconnecting" and a **30 s** loss timer starts. The same timer bounds "Connecting…".
* The Client (the caller) sends an **ICE restart** offer when its link comes back while media is down, or when
  media fails while signaling still works. That also covers a phone that rejoins Wi-Fi with a new IP, and an offer
  or answer lost with the link: re-offering is allowed while an earlier offer is still pending, and stale answers
  are ignored.
* If nothing recovers within 30 s, both sides end the call with "Connection lost".
* Losing the link while still "Calling…" or ringing cancels the attempt on both sides. That includes a Client
  that rejoins before the Host noticed the drop.

**App lifecycle and audio**
* **Camera state is signalled:** a stopped camera sends no frames, so each phone tells the other (`video` message)
  whenever it stops or starts sending video, and again after every reconnect. The other side then shows "Camera is
  turned off" instead of a frozen last frame.
* **Background:** the camera stops and audio continues. A foreground service
  (`microphone` type, with an ongoing notification) keeps the mic alive. It is started only while the app is in
  the foreground, because Android 12+ refuses background starts.
* **Foreground again:** the camera restarts and audio focus is requested again.
* **Audio interruptions** (a phone call, or another app taking audio focus) mute our mic and show "Audio paused by
  another app". Focus coming back un-mutes it.
* **Permissions:** camera and mic are requested before *Call* and *Accept*, and checked again in Kotlin. On Android
  17+ the *local network* permission is requested before Host/Join.

**Resource release and listeners**
* Ending a call disposes, in order: video sinks, camera capturer, PeerConnection, tracks, sources, texture helper,
  factory, then the audio device module. It also stops the foreground service and the loss timer, and restores the
  audio mode and speaker.
* **Closing the app** (back from the start screen, or swiping it away from recents) ends any call and stops
  hosting, joining and discovery. A JS reload (`invalidate`) does the same synchronously, before the module's
  worker thread stops.
* The screen stays on while the call screen is shown, so the screen timeout can't pause the camera mid-call.
* JS subscribes to each native event exactly once (`useNativeCallEvents`, used only in `App`), forwards it to the
  Zustand store, and removes every subscription on unmount.

## Known limitations and unresolved issues

* **Same subnet only.** As the assignment specifies for the local network demonstration, the app uses no STUN or
  TURN server, only host ICE candidates. Both phones must therefore reach each other directly. Networks with client isolation (many public, hotel and corporate Wi-Fi) block this.
* **Discovery depends on mDNS.** Some routers drop it; typing the IP always works.
* **Emulators.** Two emulators can't discover or reach each other (each sits behind its own NAT). An emulator
  can join a phone's Host by IP for signaling, but media between them is not guaranteed.
* **One client per Host;** a second device gets "busy".
* **Signaling is unauthenticated and unencrypted** (plain TCP). Anyone on the LAN who knows the IP can join an empty
  room. Media itself is encrypted by WebRTC (DTLS-SRTP).
* **Background video:** the camera pauses in the background (the other side shows "Camera is turned off"). If a
  call connects while the app is already in the background, the mic-keeping service starts only once the app is
  reopened.
* **Audio routing:** loudspeaker only. No Bluetooth or wired-headset switching.
* **Background outside a call:** without a call there is no foreground service, so Android (especially 14+) may
  freeze a hidden app. A backgrounded Host or Client can then lose the link within about a minute, and an incoming
  call while the Host is hidden does not ring or notify. Keep both apps open until the call starts.
* **Hotspot without internet:** the Client binds its signaling socket to the network whose subnet contains the
  Host, so a hotspot with mobile data off still works when the Client has mobile data on. WebRTC chooses its own
  network for media. Host-as-hotspot media is the scenario most worth checking on real phones.
* **NSD:** uses `resolveService`, which is deprecated on API 34+ but still works. I left a note in `NsdHelper.kt`
  to move to `registerServiceInfoCallback` once minSdk reaches 34.
* **Release signing:** the APK is signed with the debug keystore.
* **No automated tests yet.** I verified this version manually. I tested the signaling protocol, reconnection, discovery fallbacks and the Host side of call
  setup on an emulator, using small Python scripts as the other phone. Two-device media, background and
  network-loss behaviour need a run on two phones (see *Testing on two phones*).

## Project layout

```
App.tsx                      screen switching
specs/                       TurboModule + native view specs (codegen)
src/state/                   callStore (Zustand), useNativeCallEvents
src/screens/, src/components/ UI
android/app/src/main/java/com/localvideocall/
  call/        LocalCallModule (TurboModule), LocalCallPackage
  signaling/   Signal, RoomId, SignalChannel, SignalingServer, SignalingClient
  discovery/   NsdHelper           net/  LocalIp
  media/       CallSession, VideoRouter, RTCVideoViewManager, AudioController, CallService
docs/architecture.md         diagrams and design decisions
```
