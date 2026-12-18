package com.localvideocall.media

import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * Connects video tracks ("local" / "remote") to whichever RTCVideoViews currently show them.
 * Tracks and views come and go independently (call start/end vs. React mounting), so either side can arrive first.
 */
object VideoRouter {
  /** One GL context for the whole app: capture, encode/decode and every renderer share it. */
  val egl: EglBase by lazy { EglBase.create() }

  private val tracks = HashMap<String, VideoTrack>()
  private val views = HashMap<SurfaceViewRenderer, String>()

  @Synchronized
  fun setTrack(kind: String, track: VideoTrack?) {
    val old = tracks[kind]
    if (old === track) return
    if (track == null) tracks.remove(kind) else tracks[kind] = track
    views.filterValues { it == kind }.keys.forEach { view ->
      old?.removeSink(view)
      if (track != null) track.addSink(view) else view.clearImage()
    }
  }

  @Synchronized
  fun attach(view: SurfaceViewRenderer, kind: String) {
    val previous = views.put(view, kind)
    if (previous == kind) return
    previous?.let { tracks[it]?.removeSink(view) }
    tracks[kind]?.addSink(view)
  }

  @Synchronized
  fun detach(view: SurfaceViewRenderer) {
    views.remove(view)?.let { tracks[it]?.removeSink(view) }
  }
}
