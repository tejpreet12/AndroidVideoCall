package com.localvideocall.media

import com.facebook.react.module.annotations.ReactModule
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.ViewManagerDelegate
import com.facebook.react.viewmanagers.RTCVideoViewManagerDelegate
import com.facebook.react.viewmanagers.RTCVideoViewManagerInterface
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/** <RTCVideoView streamKind="local" | "remote" mirror /> backed by WebRTC's SurfaceViewRenderer. */
@ReactModule(name = RTCVideoViewManager.NAME)
class RTCVideoViewManager : SimpleViewManager<SurfaceViewRenderer>(), RTCVideoViewManagerInterface<SurfaceViewRenderer> {

  private val delegate = RTCVideoViewManagerDelegate(this)

  override fun getDelegate(): ViewManagerDelegate<SurfaceViewRenderer> = delegate

  override fun getName() = NAME

  override fun createViewInstance(context: ThemedReactContext) = SurfaceViewRenderer(context).apply {
    init(VideoRouter.egl.eglBaseContext, null)
    setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
    setEnableHardwareScaler(true)
    // Only the call screen shows video: without this the screen times out, the activity pauses and the camera stops.
    keepScreenOn = true
  }

  override fun setStreamKind(view: SurfaceViewRenderer, value: String?) {
    val kind = value ?: "remote"
    // Both views are SurfaceViews; the small local preview must draw above the full-screen remote one.
    view.setZOrderMediaOverlay(kind == "local")
    VideoRouter.attach(view, kind)
  }

  override fun setMirror(view: SurfaceViewRenderer, value: Boolean) = view.setMirror(value)

  override fun onDropViewInstance(view: SurfaceViewRenderer) {
    VideoRouter.detach(view)
    view.release()
    super.onDropViewInstance(view)
  }

  companion object {
    const val NAME = "RTCVideoView"
  }
}
