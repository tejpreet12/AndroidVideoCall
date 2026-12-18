package com.localvideocall.media

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.localvideocall.MainActivity

/**
 * Keeps the microphone alive while a call runs and the app is in the background (Android 11+ cuts mic access for
 * background apps without one). Shows the ongoing "Video call in progress" notification. Start it only while the app
 * is in the foreground: Android 12+ refuses to start it from the background.
 */
class CallService : Service() {

  override fun onBind(intent: Intent?) = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val manager = getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Calls", NotificationManager.IMPORTANCE_LOW))
    }
    val openApp = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.sym_call_outgoing)
      .setContentTitle("Video call in progress")
      .setContentText("Tap to return to the call")
      .setOngoing(true)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setContentIntent(openApp)
      .build()
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
      } else {
        startForeground(NOTIFICATION_ID, notification)
      }
    } catch (e: RuntimeException) {
      // e.g. mic permission revoked meanwhile: the call goes on, it just won't keep the mic in the background.
      Log.w(TAG, "could not enter the foreground", e)
    }
    return START_NOT_STICKY
  }

  companion object {
    private const val TAG = "LocalCall"
    private const val CHANNEL_ID = "call"
    private const val NOTIFICATION_ID = 1

    /** Call only while the app is in the foreground. startService (not startForegroundService) sets no
     *  "must call startForeground in time" deadline, so a stop that wins the race can't crash the app. */
    fun start(context: Context) {
      try {
        context.startService(Intent(context, CallService::class.java))
      } catch (e: RuntimeException) { // IllegalStateException if Android already considers us backgrounded
        Log.w(TAG, "could not start the call service", e)
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, CallService::class.java))
    }
  }
}
