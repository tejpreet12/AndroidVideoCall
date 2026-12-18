package com.localvideocall.signaling

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Reconnect backoff: 500 ms, 1 s, 2 s, 4 s, 4 s, … */
fun retryDelayMs(attempt: Int): Long = minOf(500L shl attempt.coerceIn(0, 4), 4_000L)

/**
 * Client side. The first connection either joins or fails fast ("unreachable" / "busy"); once joined, a lost
 * link is retried with [retryDelayMs] for [retryWindowMs] before giving up ("connection_lost").
 * Callbacks fire on background threads; none fire after [disconnect].
 */
class SignalingClient(
  private val clientId: String,
  private val listener: Listener,
  private val connectTimeoutMs: Int = 5_000,
  private val retryWindowMs: Long = 30_000,
  private val pingIntervalMs: Long = 5_000,
  /** Called on the unconnected socket before connect (Android binds it to the LAN network here). */
  private val prepareSocket: (Socket, String) -> Unit = { _, _ -> },
) {
  interface Listener {
    fun onConnected(roomId: String, reconnected: Boolean)
    fun onReconnecting()

    /** "unreachable", "busy" or "connection_lost". */
    fun onDisconnected(reason: String)
    fun onSignal(signal: Signal)
  }

  private val lock = Any()
  private val worker = Executors.newSingleThreadScheduledExecutor { r ->
    Thread(r, "signal-client").apply { isDaemon = true }
  }

  // Guarded by lock. generation changes on every connect()/disconnect()/give-up, so stale callbacks are ignored.
  private var generation = 0
  private var target: InetSocketAddress? = null
  private var channel: SignalChannel? = null
  private var joined = false
  private var everJoined = false
  private var lostAt = 0L
  private var attempt = 0

  fun connect(host: String, port: Int) {
    val (gen, old) = synchronized(lock) {
      generation++
      val old = channel
      channel = null
      joined = false
      everJoined = false
      attempt = 0
      target = InetSocketAddress.createUnresolved(host, port)
      generation to old
    }
    old?.close()
    worker.execute { attemptConnect(gen) }
  }

  fun send(signal: Signal): Boolean {
    val ch = synchronized(lock) { if (joined) channel else null } ?: return false
    return ch.send(signal)
  }

  /** [disconnect] and stop the worker thread; the instance can't be used again. */
  fun close() {
    disconnect()
    worker.shutdownNow()
  }

  /** Idempotent and silent. */
  fun disconnect() {
    val old = synchronized(lock) {
      generation++
      target = null
      joined = false
      channel.also { channel = null }
    }
    old?.close()
  }

  private fun attemptConnect(gen: Int) {
    val addr = synchronized(lock) { if (gen != generation) null else target } ?: return
    val socket = Socket()
    val ch = try {
      prepareSocket(socket, addr.hostString)
      // Resolve here, on the worker thread: InetSocketAddress(host, port) may do DNS.
      socket.connect(InetSocketAddress(addr.hostString, addr.port), connectTimeoutMs)
      socket.tcpNoDelay = true
      SignalChannel(socket, ChannelListener(gen), pingIntervalMs)
    } catch (e: IOException) {
      runCatching { socket.close() }
      attemptFailed(gen)
      return
    } catch (e: IllegalArgumentException) { // bad port or unresolvable host
      runCatching { socket.close() }
      attemptFailed(gen)
      return
    }
    val current = synchronized(lock) {
      if (gen != generation) {
        false
      } else {
        channel = ch
        joined = false
        true
      }
    }
    if (!current) {
      ch.close()
      return
    }
    ch.start()
    ch.send(Signal.Join(clientId))
    worker.schedule({ joinTimedOut(gen, ch) }, connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
  }

  private fun joinTimedOut(gen: Int, ch: SignalChannel) {
    val stuck = synchronized(lock) { gen == generation && channel === ch && !joined }
    if (stuck) {
      ch.close()
      attemptFailed(gen)
    }
  }

  /** A connect or join attempt failed: retry inside the window, otherwise report why we stopped. */
  private fun attemptFailed(gen: Int) {
    var giveUpReason: String? = null
    synchronized(lock) {
      if (gen != generation) return
      channel = null
      val delay = retryDelayMs(attempt)
      when {
        !everJoined -> giveUpReason = "unreachable"
        System.currentTimeMillis() + delay - lostAt > retryWindowMs -> giveUpReason = "connection_lost"
        else -> {
          attempt++
          worker.schedule({ attemptConnect(gen) }, delay, TimeUnit.MILLISECONDS)
        }
      }
      if (giveUpReason != null) generation++
    }
    giveUpReason?.let(listener::onDisconnected)
  }

  private inner class ChannelListener(private val gen: Int) : SignalChannel.Listener {
    override fun onSignal(signal: Signal) {
      var connected: Pair<String, Boolean>? = null
      var busyChannel: SignalChannel? = null
      var forward = false
      synchronized(lock) {
        if (gen != generation) return
        when {
          joined -> forward = true
          signal is Signal.Joined -> {
            connected = signal.roomId to everJoined
            joined = true
            everJoined = true
            attempt = 0
          }
          signal is Signal.Busy -> {
            generation++
            busyChannel = channel
            channel = null
          }
        }
      }
      val c = connected
      when {
        forward -> listener.onSignal(signal)
        c != null -> listener.onConnected(c.first, c.second)
        busyChannel != null -> {
          busyChannel?.close()
          listener.onDisconnected("busy")
        }
      }
    }

    override fun onClosed(reason: String) {
      var lost = false
      synchronized(lock) {
        if (gen != generation) return
        if (joined) {
          lost = true
          joined = false
          channel = null
          lostAt = System.currentTimeMillis()
          worker.schedule({ attemptConnect(gen) }, retryDelayMs(attempt++), TimeUnit.MILLISECONDS)
        }
      }
      if (lost) listener.onReconnecting() else attemptFailed(gen)
    }
  }
}
