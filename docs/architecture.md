# Architecture and signaling flow

I built LocalVideoCall as one React Native app with two roles. The **Host** phone runs a small signaling server; the
**Client** phone connects to it over the local Wi-Fi or hotspot. They use that link only to set the call up. Audio
and video then go directly between the phones over WebRTC. No internet, STUN, TURN or cloud service is involved.

## Components

```mermaid
flowchart TB
  subgraph JS["React Native (TypeScript)"]
    Screens["Screens<br/>Start · Host · Join · IncomingCall · Call"]
    Hook["useNativeCallEvents()<br/>one subscription per native event"]
    Store["useCallStore (Zustand)<br/>connection · call · media · notice"]
    Perm["permissions.ts<br/>camera · mic · local network (Android 17)"]
    View["&lt;RTCVideoView streamKind mirror /&gt;"]
  end

  subgraph Native["Native Android (Kotlin)"]
    Module["LocalCallModule (TurboModule)<br/>single worker thread · all state"]
    Server["SignalingServer<br/>(Host)"]
    Client["SignalingClient<br/>(Client)"]
    Channel["SignalChannel<br/>JSON lines + heartbeat"]
    Nsd["NsdHelper<br/>_localcall._tcp."]
    Ip["LocalIp"]
    Session["CallSession<br/>WebRTC PeerConnection"]
    Audio["AudioController<br/>mode · speaker · focus"]
    Service["CallService<br/>foreground (microphone)"]
    Router["VideoRouter<br/>tracks ↔ renderers"]
    Renderer["RTCVideoViewManager<br/>SurfaceViewRenderer"]
  end

  Screens -- "methods" --> Module
  Module -- "5 typed events" --> Hook --> Store --> Screens
  Screens --> Perm
  Screens --> View --> Renderer --> Router
  Module --> Server --> Channel
  Module --> Client --> Channel
  Module --> Nsd
  Module --> Ip
  Module --> Session --> Router
  Module --> Audio
  Module --> Service
```

* **JS** holds no networking or media logic. It calls the module's methods and renders the state that the module's
  events produce. `useNativeCallEvents` subscribes to the five events once, forwards each to its action in the
  Zustand store (`useCallStore`), and removes all five on unmount. Screens read the store directly.
* **LocalCallModule** is the only class JS talks to. Every state change runs on one single-thread executor, so the
  call/connection state machine needs no locks. Each method is a no-op when its precondition doesn't hold (double
  taps, out-of-order calls). Each server or client instance gets a session number, so callbacks from a replaced
  instance are ignored.
* **Signaling** is plain TCP with one JSON object per line. `SignalChannel` adds a heartbeat (ping every 5 s; three
  missed pings mean the link is dead) and caps lines at 64 KB, because the port is open to the whole LAN.
* **CallSession** owns one call's WebRTC objects. It is created on accept and disposed on end.

## Call setup (signaling sequence)

```mermaid
sequenceDiagram
  autonumber
  participant HJ as Host app (JS)
  participant H as Host (Kotlin)
  participant C as Client (Kotlin)
  participant CJ as Client app (JS)

  HJ->>H: startLocalServer()
  H->>H: TCP server on :8888 · NSD register "K7P-29Q"
  CJ->>C: startDiscovery() / connectToHost(ip, port)
  C-->>CJ: onHostsChanged [K7P-29Q @ 192.168.1.23:8888]
  C->>H: {"type":"join","clientId":"…"}
  H->>C: {"type":"joined","roomId":"K7P-29Q"}
  H-->>HJ: onConnectionState connected
  C-->>CJ: onConnectionState connected
  CJ->>C: startVideoCall()
  C->>H: {"type":"call"}
  H-->>HJ: onCallState ringing  (incoming call screen)
  alt Host rejects
    HJ->>H: rejectCall()
    H->>C: {"type":"reject"}
    C-->>CJ: onCallState idle (rejected)
  else Host accepts
    HJ->>H: acceptCall()
    H->>H: CallSession(callee): camera, mic, PeerConnection
    H->>C: {"type":"accept"}
    C->>C: CallSession(caller)
    C->>H: {"type":"offer","sdp":"…"}
    H->>C: {"type":"answer","sdp":"…"}
    C->>H: {"type":"ice",…} (host candidates)
    H->>C: {"type":"ice",…}
    Note over H,C: ICE pairs the LAN addresses · DTLS-SRTP<br/>audio + video flow phone to phone
    H-->>HJ: onCallState active
    C-->>CJ: onCallState active
  end
  CJ->>C: endCall()  (either side)
  C->>H: {"type":"end"}
  H->>H: dispose CallSession · stop service · restore audio
```

ICE candidates can arrive before the remote description they belong to. `CallSession` buffers them and adds them once
the description is set.

## Network loss and recovery

```mermaid
sequenceDiagram
  participant H as Host
  participant C as Client
  Note over H,C: call active
  C--xH: Wi-Fi drops (TCP and media both stop)
  H->>H: heartbeat timeout → client left → "reconnecting", 30 s loss timer
  C->>C: media DISCONNECTED → "reconnecting", 30 s loss timer
  loop every 0.5 s, 1 s, 2 s, 4 s … for up to 30 s
    C->>H: TCP connect + join (same clientId)
  end
  alt link back within 30 s
    H->>C: joined (replaces the old half-open socket)
    C->>H: offer with ICE restart (new address, new credentials)
    H->>C: answer
    Note over H,C: media CONNECTED → "Connected", timers cancelled
  else nothing within 30 s
    H->>H: end call (connection_lost) · back to "Waiting…"
    C->>C: end call (connection_lost) · "Connection lost"
  end
```

## Why I built it this way

| Decision | Why | What I considered instead |
|---|---|---|
| Camera, audio and WebRTC implemented in Kotlin on the WebRTC Android SDK, exposed through one TurboModule | The assignment requires the camera, audio and video communication to integrate with native Android capabilities, makes native integration in Kotlin mandatory, and asks for native methods and events exposed to React Native. I implemented that layer in Kotlin and exposed the methods the assignment lists (`startLocalServer()`, `stopLocalServer()`, `connectToHost(ip, port)`, `startVideoCall()`, `acceptCall()`, `rejectCall()`, `switchCamera()`, `toggleMicrophone()`, `toggleCamera()`, `endCall()`) plus typed events | `react-native-webrtc`: it ships this native layer ready-made, so the native integration the assignment asks for would not be implemented in this project |
| Plain TCP with one JSON message per line for signaling | The assignment lists TCP or WebSocket for local networking. Plain TCP needs no extra dependency, the messages are small, and the protocol can be inspected with `nc` | WebSocket: needs a server library on the phone, with no benefit on a LAN |
| Android NSD for discovery, with manual IP entry as a fallback | The assignment lists Android NSD for device discovery and says the Client should discover the Host or enter its IP address | Manual IP only: works everywhere, but meets only half of that requirement |
| Host candidates only (empty ICE server list) | The assignment states that no cloud signaling, STUN or TURN server should be required for the local network demonstration, and that local host ICE candidates should be used. Both phones share a subnet, so their own addresses are enough. The resulting limits are listed in the README | STUN/TURN: only needed across NATs, and excluded by the assignment |
| One TurboModule with a single worker thread | The assignment lists Native Modules / Native Events for integration. One module owns all call and connection state on one thread, so socket, WebRTC and JS callbacks never race | One module per concern: more surface, and state shared across threads |
| Typed TurboModule events (`CodegenTypes.EventEmitter`) | Type-checked payloads, and each subscription has `.remove()`. This covers the assignment's requirement to prevent duplicate event listeners | `DeviceEventEmitter`: untyped strings and global listeners |
| Zustand store for the JS state | One small store with a named action per native event (`onCallState`, `onConnectionState`, …). Screens read the store directly, with no Provider and no state passed down through props, and the actions are plain functions that are easy to follow | Redux Toolkit: the same idea with more setup (slice, store, Provider). `useReducer` in `App`: every screen would need the state passed in as props |
| `clientId` in `join` | Part of the required reconnection handling: after a Wi-Fi blip the Host may still hold the old, half-open socket. The same `clientId` replaces it instead of getting "busy" | Make the Client wait for the Host's heartbeat timeout (15 s or more) |
| Camera paused in the background, audio kept alive by a microphone foreground service | For the required background/foreground handling: Android cuts the camera and mic for background apps. The call stays audible and the camera is released while hidden | Camera foreground service: battery and privacy cost for a hidden preview |
