package com.localvideocall.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Call audio: communication mode, loudspeaker, and audio focus. Another app or a phone call taking focus is reported
 * through [onInterrupted] (true = mute our mic, false = restore it). Not thread-safe: call from one thread.
 */
class AudioController(context: Context, private val onInterrupted: (Boolean) -> Unit) {

  private val am = context.getSystemService(AudioManager::class.java)
  private var active = false
  private var savedMode = AudioManager.MODE_NORMAL
  private var savedSpeaker = false
  private var focusRequest: AudioFocusRequest? = null

  private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
    when (change) {
      AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onInterrupted(true)
      AudioManager.AUDIOFOCUS_GAIN -> onInterrupted(false)
    }
  }

  fun start() {
    if (active) return
    active = true
    savedMode = am.mode
    @Suppress("DEPRECATION")
    savedSpeaker = am.isSpeakerphoneOn
    am.mode = AudioManager.MODE_IN_COMMUNICATION
    setSpeaker(true)
    requestFocus()
  }

  fun stop() {
    if (!active) return
    active = false
    abandonFocus()
    setSpeaker(savedSpeaker)
    am.mode = savedMode
  }

  /** After a permanent focus loss Android never gives focus back by itself; ask again (e.g. on returning to the app). */
  fun regainFocus() {
    if (active) requestFocus()
  }

  private fun requestFocus() {
    val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build(),
        )
        .setOnAudioFocusChangeListener(focusListener)
        .build()
        .also { focusRequest = it }
      am.requestAudioFocus(request)
    } else {
      @Suppress("DEPRECATION")
      am.requestAudioFocus(focusListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
    }
    if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) onInterrupted(false)
  }

  private fun abandonFocus() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      focusRequest?.let { am.abandonAudioFocusRequest(it) }
    } else {
      @Suppress("DEPRECATION")
      am.abandonAudioFocus(focusListener)
    }
  }

  private fun setSpeaker(on: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      if (on) {
        am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
          ?.let { am.setCommunicationDevice(it) }
      } else {
        am.clearCommunicationDevice()
      }
    } else {
      @Suppress("DEPRECATION")
      am.isSpeakerphoneOn = on
    }
  }
}
