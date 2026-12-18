package com.localvideocall.call

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.common.LifecycleState
import com.localvideocall.NativeLocalCallSpec
import com.localvideocall.discovery.NsdHelper
import com.localvideocall.media.AudioController
import com.localvideocall.media.CallService
import com.localvideocall.media.CallSession
import com.localvideocall.net.LanNetwork
import com.localvideocall.net.LocalIp
import com.localvideocall.signaling.RoomId
import com.localvideocall.signaling.Signal
import com.localvideocall.signaling.SignalingClient
import com.localvideocall.signaling.SignalingServer
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.webrtc.PeerConnection

/**
 * The only class JS talks to. Every state change runs on [worker], so no locks are needed here; every method is a
 * silent no-op when its precondition isn't met (double taps, out-of-order calls).
 */
class LocalCallModule(reactContext: ReactApplicationContext) :
  NativeLocalCallSpec(reactContext), LifecycleEventListener {

  init {
    reactContext.addLifecycleEventListener(this)
  }

  private enum class Role { NONE, HOST, CLIENT }

  private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "local-call").apply { isDaemon = true } }
  private val clientId = UUID.randomUUID().toString()
  private val nsd by lazy {
    NsdHelper(
      reactApplicationContext,
      onHostsChanged = { hosts -> emitHosts(hosts) },
      onError = { message -> emitError("E_NSD", message) },
    )
  }

  // Worker-thread state.
  private var role = Role.NONE
  private var server: SignalingServer? = null
  private var client: SignalingClient? = null
  private var session = 0 // bumped whenever a server or client is replaced; stale callbacks compare against it
  private var roomId: String? = null
  private var address: String? = null
  private var callState = "idle" // idle | calling | ringing | connecting | active
  private var call: CallSession? = null
  private var linkUp = false // signaling: a client joined (Host) / we are joined (Client)
  private var mediaDown = false // peer connection DISCONNECTED/FAILED during the call
  private var lossTimer: ScheduledFuture<*>? = null
  private val audio by lazy {
    AudioController(reactApplicationContext) { interrupted -> onWorker { call?.setAudioInterrupted(interrupted) } }
  }

  // ---- Host ----

  override fun startLocalServer(promise: Promise) = onWorker {
    if (role == Role.HOST) {
      promise.resolve(serverInfo())
      return@onWorker
    }
    leaveCurrentRole()
    val ip = LocalIp.current()
    if (ip == null) {
      emitConnection("failed", reason = "no_network")
      promise.reject("E_NO_NETWORK", "No Wi-Fi or hotspot address")
      return@onWorker
    }
    val room = RoomId.generate()
    val s = SignalingServer(room, ServerEvents(++session))
    val port = try {
      s.start(PREFERRED_PORT)
    } catch (e: IOException) {
      emitError("E_SERVER", "Could not start the server: ${e.message}")
      promise.reject("E_SERVER", e)
      return@onWorker
    }
    server = s
    role = Role.HOST
    roomId = room
    address = "$ip:$port"
    nsd.register(room, port)
    Log.i(TAG, "hosting room $room at $address")
    emitConnection("waiting")
    promise.resolve(serverInfo())
  }

  override fun stopLocalServer() = onWorker {
    if (role != Role.HOST) return@onWorker
    leaveCurrentRole()
    emitConnection("stopped")
  }

  private inner class ServerEvents(private val mySession: Int) : SignalingServer.Listener {
    override fun onClientJoined(rejoin: Boolean) = onWorker(mySession) {
      linkUp = true
      // A rejoin means the Client lost its link; it has already given up "Calling…", so stop ringing here too.
      if (rejoin && callState == "ringing") setCall("idle", "connection_lost")
      if (inCall()) reportCallLink() else emitConnection("connected")
    }

    override fun onClientLeft(reason: String) = onWorker(mySession) {
      linkUp = false
      if (callState == "ringing") setCall("idle", "connection_lost")
      // During a call the client may come back (Wi-Fi blip): keep the call, give it the loss window.
      if (inCall()) reportCallLink() else emitConnection("waiting", reason = "client_left")
    }

    override fun onSignal(signal: Signal) = onWorker(mySession) { handleSignal(signal) }
  }

  // ---- Client ----

  override fun startDiscovery() = onWorker { nsd.startDiscovery() }

  override fun stopDiscovery() = onWorker { nsd.stopDiscovery() }

  override fun connectToHost(ip: String, port: Double) = onWorker {
    val host = ip.trim()
    val p = port.toInt()
    if (host.isEmpty() || port != p.toDouble() || p !in 1..65535) {
      emitConnection("failed", reason = "invalid_address")
      return@onWorker
    }
    leaveCurrentRole()
    val c = SignalingClient(clientId, ClientEvents(++session), prepareSocket = { socket, target ->
      LanNetwork.bind(reactApplicationContext, socket, target)
    })
    client = c
    role = Role.CLIENT
    address = "$host:$p"
    emitConnection("connecting")
    c.connect(host, p)
  }

  override fun disconnect() = onWorker {
    if (role != Role.CLIENT) return@onWorker
    leaveCurrentRole()
    emitConnection("stopped")
  }

  private inner class ClientEvents(private val mySession: Int) : SignalingClient.Listener {
    override fun onConnected(roomId: String, reconnected: Boolean) = onWorker(mySession) {
      this@LocalCallModule.roomId = roomId
      linkUp = true
      if (inCall()) {
        // Back on the network, possibly with a new address: renegotiate the media path.
        if (reconnected && mediaDown) call?.restartIce()
        reportCallLink()
      } else {
        emitConnection("connected")
      }
    }

    override fun onReconnecting() = onWorker(mySession) {
      linkUp = false
      // The Host drops a ringing call when we vanish, so "Calling…" can't survive a lost link.
      if (callState == "calling") setCall("idle", "connection_lost")
      if (inCall()) reportCallLink() else emitConnection("reconnecting")
    }

    override fun onDisconnected(reason: String) = onWorker(mySession) {
      endCallLocally("connection_lost")
      leaveCurrentRole()
      emitConnection("failed", reason = reason)
    }

    override fun onSignal(signal: Signal) = onWorker(mySession) { handleSignal(signal) }
  }

  // ---- Call ----

  override fun startVideoCall() = onWorker {
    if (role != Role.CLIENT || callState != "idle") return@onWorker
    if (sendSignal(Signal.Call)) setCall("calling")
  }

  override fun acceptCall() = onWorker {
    if (role != Role.HOST || callState != "ringing") return@onWorker
    if (!hasCallPermissions()) {
      sendSignal(Signal.Reject)
      refuseForPermissions()
      return@onWorker
    }
    // Ready to receive the offer before telling the caller to send it.
    if (beginCall(isCaller = false)) sendSignal(Signal.Accept)
  }

  override fun rejectCall() = onWorker {
    if (role != Role.HOST || callState != "ringing") return@onWorker
    sendSignal(Signal.Reject)
    setCall("idle")
  }

  override fun endCall() = onWorker {
    when (callState) {
      "ringing" -> {
        sendSignal(Signal.Reject)
        setCall("idle")
      }
      "calling", "connecting", "active" -> {
        sendSignal(Signal.End)
        teardownCall()
        setCall("idle", "ended_local")
      }
    }
  }

  override fun switchCamera() = onWorker { call?.switchCamera() }

  override fun toggleMicrophone() = onWorker { call?.toggleMicrophone() }

  override fun toggleCamera() = onWorker { call?.toggleCamera() }

  private fun handleSignal(signal: Signal) {
    when (signal) {
      Signal.Call -> if (role == Role.HOST && callState == "idle") setCall("ringing")
      Signal.Accept -> if (role == Role.CLIENT && callState == "calling") {
        if (hasCallPermissions()) {
          beginCall(isCaller = true)
        } else {
          sendSignal(Signal.End)
          refuseForPermissions()
        }
      }
      Signal.Reject -> if (role == Role.CLIENT && callState == "calling") setCall("idle", "rejected")
      Signal.End -> if (callState != "idle") {
        teardownCall()
        setCall("idle", "ended_remote")
      }
      is Signal.Offer, is Signal.Answer, is Signal.Ice, is Signal.Video -> call?.handle(signal)
      else -> Unit
    }
  }

  /** Creates the WebRTC session and starts camera, mic and call audio. False (and call over) if WebRTC fails. */
  private fun beginCall(isCaller: Boolean): Boolean {
    val session = CallSession(reactApplicationContext, isCaller, ::sendSignal, CallEvents(), worker)
    call = session
    try {
      session.start()
    } catch (e: Exception) {
      Log.e(TAG, "could not start the call", e)
      emitError("E_WEBRTC", "Could not start the call: ${e.message}")
      sendSignal(Signal.End)
      teardownCall()
      setCall("idle", "error")
      return false
    }
    audio.start()
    // Keeps the mic alive in the background. Android won't start it from the background, so if the call began
    // while we were hidden, onHostResume starts it instead.
    if (reactApplicationContext.lifecycleState == LifecycleState.RESUMED) CallService.start(reactApplicationContext)
    setCall("connecting")
    mediaDown = true // not up until the first CONNECTED; keeps reportCallLink() from clearing the setup bound
    startLossTimer() // also bounds "Connecting…": no media within the window ends the call
    return true
  }

  private inner class CallEvents : CallSession.Listener {
    override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
      Log.i(TAG, "peer connection $state")
      when (state) {
        PeerConnection.PeerConnectionState.CONNECTED -> {
          mediaDown = false
          if (callState == "connecting") setCall("active")
          reportCallLink()
        }
        PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.FAILED -> {
          mediaDown = true
          reportCallLink()
          // The caller owns renegotiation; only worth trying while signaling still works.
          if (role == Role.CLIENT && state == PeerConnection.PeerConnectionState.FAILED && linkUp) call?.restartIce()
        }
        else -> Unit
      }
    }

    override fun onMediaState(
      micEnabled: Boolean,
      cameraEnabled: Boolean,
      frontCamera: Boolean,
      audioInterrupted: Boolean,
      remoteCameraEnabled: Boolean,
    ) {
      emitOnMediaState(Arguments.createMap().apply {
        putBoolean("micEnabled", micEnabled)
        putBoolean("cameraEnabled", cameraEnabled)
        putBoolean("frontCamera", frontCamera)
        putBoolean("audioInterrupted", audioInterrupted)
        putBoolean("remoteCameraEnabled", remoteCameraEnabled)
      })
    }

    override fun onError(code: String, message: String) = emitError(code, message)
  }

  private fun teardownCall() {
    call?.dispose()
    call = null
    cancelLossTimer()
    mediaDown = false
    CallService.stop(reactApplicationContext)
    audio.stop()
  }

  private fun inCall() = callState == "connecting" || callState == "active"

  /** In a call the status is "connected" only when both signaling and media are up; otherwise the loss window runs. */
  private fun reportCallLink() {
    if (linkUp && !mediaDown) {
      cancelLossTimer()
      emitConnection("connected")
    } else {
      emitConnection("reconnecting")
      startLossTimer()
    }
  }

  private fun startLossTimer() {
    if (lossTimer != null || worker.isShutdown) return
    // Runs on the worker thread itself (single-threaded scheduler), so cancel and fire never race.
    lossTimer = worker.schedule({ guarded(::onLossTimeout) }, LOSS_WINDOW_S, TimeUnit.SECONDS)
  }

  private fun cancelLossTimer() {
    lossTimer?.cancel(false)
    lossTimer = null
  }

  private fun onLossTimeout() {
    lossTimer = null
    if (!inCall()) return
    Log.i(TAG, "call did not (re)connect within ${LOSS_WINDOW_S}s")
    // Link state first: a later "connected" would clear the call's "Connection lost" notice in JS.
    when (role) {
      Role.HOST -> emitConnection(if (linkUp) "connected" else "waiting")
      Role.CLIENT -> emitConnection(if (linkUp) "connected" else "reconnecting")
      Role.NONE -> Unit
    }
    endCallLocally("connection_lost")
  }

  /** Ends any call in progress from our side (best-effort End to the peer). */
  private fun endCallLocally(reason: String) {
    if (callState == "idle") return
    sendSignal(Signal.End)
    teardownCall()
    setCall("idle", reason)
  }

  private fun refuseForPermissions() {
    emitError("E_PERMISSION", "Camera and microphone permission are required")
    setCall("idle", "permission")
  }

  private fun hasCallPermissions() = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).all {
    reactApplicationContext.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
  }

  private fun sendSignal(signal: Signal): Boolean = when (role) {
    Role.HOST -> server?.send(signal) ?: false
    Role.CLIENT -> client?.send(signal) ?: false
    Role.NONE -> false
  }

  private fun setCall(state: String, reason: String? = null) {
    callState = state
    Log.i(TAG, "call $state${reason?.let { " ($it)" } ?: ""}")
    emitOnCallState(Arguments.createMap().apply {
      putString("state", state)
      reason?.let { putString("reason", it) }
    })
  }

  // ---- Lifecycle ----

  override fun onHostResume() = onWorker {
    val ongoing = call ?: return@onWorker
    ongoing.resumeCapture()
    CallService.start(reactApplicationContext)
    audio.regainFocus()
  }

  override fun onHostPause() = onWorker { call?.pauseCapture() }

  /** The activity is gone (app closed or swiped away): the call service would otherwise keep a hidden call alive. */
  override fun onHostDestroy() = onWorker(::closeEverything)

  override fun invalidate() {
    reactApplicationContext.removeLifecycleEventListener(this)
    // Tear down synchronously while the worker still accepts tasks (WebRTC reports CLOSED during dispose).
    try {
      worker.submit(Runnable { guarded(::closeEverything) }).get(TEARDOWN_TIMEOUT_S, TimeUnit.SECONDS)
    } catch (e: Exception) {
      Log.w(TAG, "teardown did not finish", e)
    }
    worker.shutdown()
    super.invalidate()
  }

  /** End any call and stop hosting, joining and discovery. */
  private fun closeEverything() {
    leaveCurrentRole()
    nsd.stopDiscovery()
  }

  // ---- Helpers ----

  /** Stops whatever we were (server + NSD, or client) and forgets its state. */
  private fun leaveCurrentRole() {
    endCallLocally("ended_local")
    session++
    server?.stop()
    server = null
    client?.close()
    client = null
    if (role == Role.HOST) nsd.unregister()
    role = Role.NONE
    linkUp = false
    roomId = null
    address = null
  }

  private fun onWorker(block: () -> Unit) {
    if (worker.isShutdown) return
    worker.execute { guarded(block) }
  }

  private fun guarded(block: () -> Unit) {
    try {
      block()
    } catch (e: Exception) {
      Log.e(TAG, "unexpected error", e)
      emitError("E_INTERNAL", e.message ?: e.javaClass.simpleName)
    }
  }

  /** Runs [block] only if [mySession] is still current when it reaches the worker. */
  private fun onWorker(mySession: Int, block: () -> Unit) = onWorker { if (mySession == session) block() }

  private fun serverInfo() = Arguments.createMap().apply {
    putString("roomId", roomId)
    putString("ip", address?.substringBefore(':'))
    putDouble("port", address?.substringAfter(':')?.toDoubleOrNull() ?: 0.0)
  }

  private fun emitConnection(state: String, reason: String? = null) {
    Log.i(TAG, "connection $state${reason?.let { " ($it)" } ?: ""} room=$roomId address=$address")
    emitOnConnectionState(Arguments.createMap().apply {
      putString("state", state)
      roomId?.let { putString("roomId", it) }
      address?.let { putString("address", it) }
      reason?.let { putString("reason", it) }
    })
  }

  private fun emitHosts(hosts: List<NsdHelper.DiscoveredHost>) {
    emitOnHostsChanged(Arguments.createMap().apply {
      putArray("hosts", Arguments.createArray().apply {
        hosts.forEach { h ->
          pushMap(Arguments.createMap().apply {
            putString("name", h.name)
            putString("host", h.host)
            putInt("port", h.port)
          })
        }
      })
    })
  }

  private fun emitError(code: String, message: String) {
    Log.w(TAG, "$code: $message")
    emitOnError(Arguments.createMap().apply {
      putString("code", code)
      putString("message", message)
    })
  }

  companion object {
    const val NAME = NativeLocalCallSpec.NAME
    private const val TAG = "LocalCall"
    private const val PREFERRED_PORT = 8888
    private const val LOSS_WINDOW_S = 30L
    private const val TEARDOWN_TIMEOUT_S = 5L
  }
}
