package com.localvideocall.media

import android.graphics.Color
import android.view.View
import com.facebook.react.module.annotations.ReactModule
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.ViewManagerDelegate
import com.facebook.react.viewmanagers.RTCVideoViewManagerDelegate
import com.facebook.react.viewmanagers.RTCVideoViewManagerInterface

// Stub: becomes a SurfaceViewRenderer in Task 5.
@ReactModule(name = RTCVideoViewManager.NAME)
class RTCVideoViewManager : SimpleViewManager<View>(), RTCVideoViewManagerInterface<View> {

  private val delegate = RTCVideoViewManagerDelegate(this)

  override fun getDelegate(): ViewManagerDelegate<View> = delegate

  override fun getName() = NAME

  override fun createViewInstance(context: ThemedReactContext): View =
    View(context).apply { setBackgroundColor(Color.BLACK) }

  override fun setStreamKind(view: View, value: String?) {}

  override fun setMirror(view: View, value: Boolean) {}

  companion object {
    const val NAME = "RTCVideoView"
  }
}
