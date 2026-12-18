package com.localvideocall.call

import android.util.Log
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.localvideocall.NativeLocalCallSpec
import com.localvideocall.discovery.NsdHelper
import com.localvideocall.net.LocalIp
import com.localvideocall.signaling.RoomId
import com.localvideocall.signaling.Signal
import com.localvideocall.signaling.SignalingClient
import com.localvideocall.signaling.SignalingServer
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The only class JS talks to. Every state change runs on [worker], so no locks are needed here; every method is a
 * silent no-op when its precondition isn't met (double taps, out-of-order calls).
 */
class LocalCallModule(reactContext: ReactApplicationContext) : NativeLocalCallSpec(reactContext) {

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
      emitConnection("connected")
    }

    override fun onClientLeft(reason: String) = onWorker(mySession) {
      emitConnection("waiting", reason = "client_left")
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
    val c = SignalingClient(clientId, ClientEvents(++session))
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
      emitConnection("connected")
    }

    override fun onReconnecting() = onWorker(mySession) { emitConnection("reconnecting") }

    override fun onDisconnected(reason: String) = onWorker(mySession) {
      leaveCurrentRole()
      emitConnection("failed", reason = reason)
    }

    override fun onSignal(signal: Signal) = onWorker(mySession) { handleSignal(signal) }
  }

  // ---- Call (Task 5) ----

  private fun handleSignal(signal: Signal) {
    Log.d(TAG, "signal ${signal.javaClass.simpleName} (call handling arrives in Task 5)")
  }

  override fun startVideoCall() {}
  override fun acceptCall() {}
  override fun rejectCall() {}
  override fun endCall() {}
  override fun switchCamera() {}
  override fun toggleMicrophone() {}
  override fun toggleCamera() {}

  // ---- Lifecycle ----

  override fun invalidate() {
    onWorker {
      leaveCurrentRole()
      nsd.stopDiscovery()
    }
    worker.shutdown() // runs the teardown above, then stops
    super.invalidate()
  }

  // ---- Helpers ----

  /** Stops whatever we were (server + NSD, or client) and forgets its state. */
  private fun leaveCurrentRole() {
    session++
    server?.stop()
    server = null
    client?.close()
    client = null
    if (role == Role.HOST) nsd.unregister()
    role = Role.NONE
    roomId = null
    address = null
  }

  private fun onWorker(block: () -> Unit) {
    if (worker.isShutdown) return
    worker.execute {
      try {
        block()
      } catch (e: Exception) {
        Log.e(TAG, "unexpected error", e)
        emitError("E_INTERNAL", e.message ?: e.javaClass.simpleName)
      }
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
  }
}
