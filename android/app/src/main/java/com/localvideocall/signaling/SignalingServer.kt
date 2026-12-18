package com.localvideocall.signaling

import java.io.IOException
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Host side: accepts one client at a time. A socket must send `join` within [JOIN_TIMEOUT_MS] or it is
 * dropped, so stray or silent connections never block the real client. Callbacks fire on background threads.
 */
class SignalingServer(
  private val roomId: String,
  private val listener: Listener,
  private val pingIntervalMs: Long = 5_000,
) {
  interface Listener {
    /** rejoin = the same client replaced its own still-open connection (e.g. after a Wi-Fi blip). */
    fun onClientJoined(rejoin: Boolean)
    fun onClientLeft(reason: String)
    fun onSignal(signal: Signal)
  }

  private val lock = Any()
  private var serverSocket: ServerSocket? = null
  private var scheduler: ScheduledExecutorService? = null
  private var peer: Connection? = null
  private val pending = mutableSetOf<Connection>()

  val hasClient: Boolean get() = synchronized(lock) { peer != null }

  /** Idempotent: returns the bound port. Falls back to an ephemeral port if [preferredPort] is taken. */
  fun start(preferredPort: Int = 8888): Int = synchronized(lock) {
    serverSocket?.let { return it.localPort }
    val ss = try {
      bind(preferredPort)
    } catch (e: BindException) {
      if (preferredPort == 0) throw e
      bind(0)
    }
    serverSocket = ss
    scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "signal-server").apply { isDaemon = true } }
    thread(name = "signal-accept", isDaemon = true) { acceptLoop(ss) }
    ss.localPort
  }

  /** False when no client has joined. */
  fun send(signal: Signal): Boolean {
    val c = synchronized(lock) { peer } ?: return false
    return c.channel.send(signal)
  }

  /** Idempotent and restartable; no listener callbacks after it returns. */
  fun stop() {
    val toClose = synchronized(lock) {
      runCatching { serverSocket?.close() }
      serverSocket = null
      scheduler?.shutdownNow()
      scheduler = null
      val all = pending + listOfNotNull(peer)
      pending.clear()
      peer = null
      all
    }
    toClose.forEach { it.channel.close() }
  }

  private fun bind(port: Int): ServerSocket {
    val ss = ServerSocket()
    try {
      ss.reuseAddress = true // lets a restarted server take the same port straight away
      ss.bind(InetSocketAddress(port))
      return ss
    } catch (e: IOException) {
      runCatching { ss.close() }
      throw e
    }
  }

  private fun acceptLoop(ss: ServerSocket) {
    while (true) {
      val socket = try {
        ss.accept()
      } catch (e: IOException) {
        return // closed by stop()
      }
      val c = try {
        socket.tcpNoDelay = true
        Connection(socket)
      } catch (e: IOException) {
        runCatching { socket.close() }
        continue
      }
      val timer = synchronized(lock) {
        if (serverSocket !== ss) null else scheduler.also { pending += c }
      }
      if (timer == null) {
        c.channel.close()
        return
      }
      c.channel.start()
      timer.schedule({ if (c.clientId == null) drop(c) }, JOIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }
  }

  private fun admit(c: Connection, clientId: String) {
    var busy = false
    var replaced: Connection? = null
    var rejoin = false
    synchronized(lock) {
      if (!pending.remove(c)) return // timed out or server stopped meanwhile
      val current = peer
      if (current != null && current.clientId != clientId) {
        busy = true
      } else {
        c.clientId = clientId
        replaced = current
        rejoin = current != null
        peer = c
      }
    }
    if (busy) {
      c.channel.send(Signal.Busy)
      c.channel.close()
      return
    }
    replaced?.channel?.close() // silent: the same device is back on a new socket
    c.channel.send(Signal.Joined(roomId))
    listener.onClientJoined(rejoin)
  }

  private fun drop(c: Connection) {
    synchronized(lock) { pending -= c }
    c.channel.close()
  }

  private fun left(c: Connection, reason: String) {
    val wasPeer = synchronized(lock) {
      pending -= c
      if (peer === c) {
        peer = null
        true
      } else {
        false
      }
    }
    if (wasPeer) listener.onClientLeft(reason)
  }

  private fun isPeer(c: Connection) = synchronized(lock) { peer === c }

  private inner class Connection(socket: Socket) : SignalChannel.Listener {
    val channel = SignalChannel(socket, this, pingIntervalMs)

    @Volatile var clientId: String? = null

    override fun onSignal(signal: Signal) {
      when {
        clientId != null -> if (isPeer(this)) listener.onSignal(signal)
        signal is Signal.Join -> admit(this, signal.clientId)
        else -> drop(this) // must say hello first
      }
    }

    override fun onClosed(reason: String) = left(this, reason)
  }

  private companion object {
    const val JOIN_TIMEOUT_MS = 5_000L
  }
}
