package com.localvideocall.signaling

import java.io.IOException
import java.io.Reader
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * One signaling connection: newline-delimited JSON over a socket, with a heartbeat.
 * Ping/Pong never reach the listener. onClosed fires at most once, and never after a local close().
 */
class SignalChannel(
  private val socket: Socket,
  private val listener: Listener,
  private val pingIntervalMs: Long = 5_000,
  private val maxMissedPings: Int = 3,
) {
  interface Listener {
    fun onSignal(signal: Signal)

    /** "closed" (peer hung up), "timeout" (no traffic for maxMissedPings intervals) or "error". */
    fun onClosed(reason: String)
  }

  private val closed = AtomicBoolean(false)
  private val missed = AtomicInteger(0)
  private val writeLock = Any()
  private val out = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
  private val heartbeat = Executors.newSingleThreadScheduledExecutor { r ->
    Thread(r, "signal-heartbeat").apply { isDaemon = true }
  }

  fun start() {
    thread(name = "signal-reader", isDaemon = true) { readLoop() }
    heartbeat.scheduleWithFixedDelay(::beat, pingIntervalMs, pingIntervalMs, TimeUnit.MILLISECONDS)
  }

  fun send(signal: Signal): Boolean {
    if (closed.get()) return false
    return try {
      synchronized(writeLock) {
        out.write(signal.encode())
        out.write("\n")
        out.flush()
      }
      true
    } catch (e: IOException) {
      finish("error")
      false
    }
  }

  fun close() {
    if (closed.compareAndSet(false, true)) release()
  }

  private fun beat() {
    if (missed.incrementAndGet() > maxMissedPings) finish("timeout") else send(Signal.Ping)
  }

  private fun readLoop() {
    val reason = try {
      val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
      val line = StringBuilder()
      while (readLine(reader, line)) {
        missed.set(0)
        when (val s = decodeSignal(line.toString())) {
          null, Signal.Pong -> Unit
          Signal.Ping -> send(Signal.Pong)
          else -> listener.onSignal(s)
        }
      }
      "closed"
    } catch (e: IOException) {
      "error"
    }
    finish(reason)
  }

  /** Reads one line into [into]; false at end of stream. Caps line length: the port is open to the LAN. */
  private fun readLine(reader: Reader, into: StringBuilder): Boolean {
    into.setLength(0)
    while (true) {
      val c = reader.read()
      if (c == -1) return false
      if (c == '\n'.code) return true
      if (into.length >= MAX_LINE_CHARS) throw IOException("signaling line longer than $MAX_LINE_CHARS chars")
      into.append(c.toChar())
    }
  }

  private fun finish(reason: String) {
    if (closed.compareAndSet(false, true)) {
      release()
      listener.onClosed(reason)
    }
  }

  private fun release() {
    heartbeat.shutdownNow()
    runCatching { socket.close() }
  }

  private companion object {
    const val MAX_LINE_CHARS = 64 * 1024 // a real SDP offer is a few KB
  }
}
