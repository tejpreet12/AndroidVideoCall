package com.localvideocall.media

import android.content.Context
import com.localvideocall.signaling.Signal
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * One call's WebRTC objects: camera + mic tracks, the peer connection, and offer/answer/ICE handling.
 * The caller (Client) makes offers; the callee (Host) answers. No ICE servers: host candidates on the LAN only.
 *
 * Every public method must be called on [worker]; WebRTC's own callbacks are posted back to it, so all state here is
 * touched by one thread. After [dispose] nothing is reported.
 */
class CallSession(
  private val context: Context,
  private val isCaller: Boolean,
  private val send: (Signal) -> Unit,
  private val listener: Listener,
  private val worker: Executor,
) {
  interface Listener {
    fun onConnectionChange(state: PeerConnection.PeerConnectionState)
    fun onMediaState(
      micEnabled: Boolean,
      cameraEnabled: Boolean,
      frontCamera: Boolean,
      audioInterrupted: Boolean,
      remoteCameraEnabled: Boolean,
    )
    fun onError(code: String, message: String)
  }

  private var adm: JavaAudioDeviceModule? = null
  private var factory: PeerConnectionFactory? = null
  private var pc: PeerConnection? = null
  private var capturer: CameraVideoCapturer? = null
  private var textureHelper: SurfaceTextureHelper? = null
  private var videoSource: VideoSource? = null
  private var audioSource: AudioSource? = null
  private var videoTrack: VideoTrack? = null
  private var audioTrack: AudioTrack? = null

  // Remote ICE candidates can arrive before the remote description; WebRTC rejects them until it is set.
  private val pendingIce = mutableListOf<IceCandidate>()
  private var remoteDescriptionSet = false

  private var micEnabled = true
  private var cameraEnabled = true
  private var frontCamera = true
  private var audioInterrupted = false
  private var capturing = false
  private var paused = false
  private var remoteCameraEnabled = true
  private var sentVideoOn: Boolean? = null // last state told to the peer; null = tell it again
  private var disposed = false

  /** Throws if WebRTC can't be set up; the caller tears the call down. */
  fun start() {
    initializeOnce(context)
    val egl = VideoRouter.egl.eglBaseContext
    val audioModule = JavaAudioDeviceModule.builder(context)
      .setUseHardwareAcousticEchoCanceler(true)
      .setUseHardwareNoiseSuppressor(true)
      .createAudioDeviceModule()
    adm = audioModule
    val f = PeerConnectionFactory.builder()
      .setAudioDeviceModule(audioModule)
      .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, true, true))
      .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
      .createPeerConnectionFactory()
    factory = f

    audioSource = f.createAudioSource(MediaConstraints())
    audioTrack = f.createAudioTrack("audio0", audioSource)
    startCamera(f)

    val config = PeerConnection.RTCConfiguration(emptyList()).apply {
      sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
      // Keep gathering so a phone that rejoins Wi-Fi offers its new address for an ICE restart.
      continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
    }
    val connection = f.createPeerConnection(config, observer) ?: error("createPeerConnection returned null")
    pc = connection
    connection.addTrack(audioTrack, listOf(STREAM_ID))
    val local = videoTrack
    if (local != null) {
      connection.addTrack(local, listOf(STREAM_ID))
    } else {
      // No camera here: still ask for the other side's video.
      connection.addTransceiver(
        MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
        RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY),
      )
    }
    reportMedia()
    if (isCaller) makeOffer()
  }

  fun handle(signal: Signal) {
    val connection = pc ?: return
    when (signal) {
      is Signal.Offer -> connection.setRemoteDescription(
        sdpObserver {
          remoteDescriptionReady()
          connection.setLocalDescription(sdpObserver { sendLocalDescription() })
        },
        SessionDescription(SessionDescription.Type.OFFER, signal.sdp),
      )
      is Signal.Answer -> {
        // An answer to an offer we already replaced (re-offer after a lost link) would fail; ignore it.
        if (connection.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return
        connection.setRemoteDescription(
          sdpObserver { remoteDescriptionReady() },
          SessionDescription(SessionDescription.Type.ANSWER, signal.sdp),
        )
      }
      is Signal.Video -> {
        remoteCameraEnabled = signal.on
        reportMedia()
      }
      is Signal.Ice -> {
        val candidate = IceCandidate(signal.sdpMid ?: "", signal.sdpMLineIndex, signal.candidate)
        if (remoteDescriptionSet) connection.addIceCandidate(candidate) else pendingIce += candidate
      }
      else -> Unit
    }
  }

  /**
   * Caller only: new ICE credentials, so both sides gather and pair again (after a network change). Also re-offers
   * when an earlier offer or its answer was lost with the link (state still HAVE_LOCAL_OFFER).
   */
  fun restartIce() {
    val connection = pc ?: return
    if (!isCaller) return
    connection.restartIce()
    makeOffer()
  }

  fun toggleMicrophone() {
    micEnabled = !micEnabled
    applyMic()
    reportMedia()
  }

  fun toggleCamera() {
    val track = videoTrack ?: return
    cameraEnabled = !cameraEnabled
    track.setEnabled(cameraEnabled)
    // Stop the camera itself (not just the track) so the privacy indicator turns off.
    if (cameraEnabled && !paused) startCapture() else stopCapture()
    syncVideoState()
    reportMedia()
  }

  fun switchCamera() {
    val cam = capturer ?: return
    cam.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
      override fun onCameraSwitchDone(isFrontCamera: Boolean) = post {
        frontCamera = isFrontCamera
        reportMedia()
      }

      override fun onCameraSwitchError(error: String) = post {
        listener.onError("E_CAMERA", "Could not switch camera: $error")
      }
    })
  }

  /** App went to the background: stop sending video (the other side shows "camera off"). Audio continues. */
  fun pauseCapture() {
    paused = true
    stopCapture()
    syncVideoState()
  }

  fun resumeCapture() {
    paused = false
    if (cameraEnabled) startCapture()
    syncVideoState()
  }

  fun setAudioInterrupted(interrupted: Boolean) {
    if (audioInterrupted == interrupted) return
    audioInterrupted = interrupted
    applyMic()
    reportMedia()
  }

  /** Idempotent. Releases everything in dependency order; no callbacks afterwards. */
  fun dispose() {
    if (disposed) return
    disposed = true
    VideoRouter.setTrack("local", null)
    VideoRouter.setTrack("remote", null)
    stopCapture()
    capturer?.dispose()
    pc?.dispose()
    videoTrack?.dispose()
    audioTrack?.dispose()
    videoSource?.dispose()
    audioSource?.dispose()
    textureHelper?.dispose()
    factory?.dispose()
    adm?.release()
    capturer = null
    pc = null
    videoTrack = null
    audioTrack = null
    videoSource = null
    audioSource = null
    textureHelper = null
    factory = null
    adm = null
    pendingIce.clear()
  }

  private fun startCamera(f: PeerConnectionFactory) {
    val enumerator = Camera2Enumerator(context)
    val names = enumerator.deviceNames
    val name = names.firstOrNull { enumerator.isFrontFacing(it) } ?: names.firstOrNull()
    if (name == null) {
      cameraEnabled = false
      listener.onError("E_CAMERA", "No camera found; continuing with audio only")
      return
    }
    frontCamera = enumerator.isFrontFacing(name)
    val cam = enumerator.createCapturer(name, cameraEvents)
    val helper = SurfaceTextureHelper.create("CaptureThread", VideoRouter.egl.eglBaseContext)
    val source = f.createVideoSource(false)
    cam.initialize(helper, context, source.capturerObserver)
    capturer = cam
    textureHelper = helper
    videoSource = source
    startCapture()
    videoTrack = f.createVideoTrack("video0", source).also { VideoRouter.setTrack("local", it) }
  }

  private fun startCapture() {
    if (capturing) return
    capturer?.startCapture(CAPTURE_WIDTH, CAPTURE_HEIGHT, CAPTURE_FPS) ?: return
    capturing = true
  }

  private fun stopCapture() {
    if (!capturing) return
    try {
      capturer?.stopCapture()
    } catch (e: InterruptedException) {
      Thread.currentThread().interrupt()
    }
    capturing = false
  }

  private fun applyMic() {
    audioTrack?.setEnabled(micEnabled && !audioInterrupted)
  }

  private fun reportMedia() =
    listener.onMediaState(micEnabled, cameraEnabled, frontCamera, audioInterrupted, remoteCameraEnabled)

  /**
   * A stopped camera sends no frames, so the other side would freeze on the last one. Tell it explicitly whenever
   * whether we send video changes (and again after every (re)connect, in case a message was lost with the link).
   */
  private fun syncVideoState() {
    val on = videoTrack != null && cameraEnabled && !paused
    if (on == sentVideoOn) return
    sentVideoOn = on
    send(Signal.Video(on))
  }

  /** setLocalDescription() with no argument creates the offer or answer that fits the current state. */
  private fun makeOffer() {
    pc?.setLocalDescription(sdpObserver { sendLocalDescription() })
  }

  private fun sendLocalDescription() {
    val description = pc?.localDescription ?: return
    send(
      if (description.type == SessionDescription.Type.OFFER) Signal.Offer(description.description)
      else Signal.Answer(description.description),
    )
  }

  private fun remoteDescriptionReady() {
    remoteDescriptionSet = true
    pendingIce.forEach { pc?.addIceCandidate(it) }
    pendingIce.clear()
  }

  private fun sdpObserver(onSet: () -> Unit) = object : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription?) = Unit
    override fun onSetSuccess() = post(onSet)
    override fun onCreateFailure(error: String?) = fail("create", error)
    override fun onSetFailure(error: String?) = fail("set", error)
  }

  private fun fail(step: String, error: String?) = post {
    listener.onError("E_WEBRTC", "Session description $step failed: $error")
  }

  /**
   * Hands a WebRTC/camera callback (they arrive on WebRTC's threads) to the worker. Dropped after dispose, and when
   * the module has shut the worker down: throwing back into a native callback would abort the process.
   */
  private fun post(block: () -> Unit) {
    try {
      worker.execute { if (!disposed) block() }
    } catch (e: RejectedExecutionException) {
      // module torn down
    }
  }

  private val cameraEvents = object : CameraVideoCapturer.CameraEventsHandler {
    override fun onCameraError(error: String) = post { listener.onError("E_CAMERA", error) }
    override fun onCameraDisconnected() = Unit
    override fun onCameraFreezed(error: String) = Unit
    override fun onCameraOpening(cameraName: String) = Unit
    override fun onFirstFrameAvailable() = Unit
    override fun onCameraClosed() = Unit
  }

  private val observer = object : PeerConnection.Observer {
    override fun onIceCandidate(candidate: IceCandidate) = post {
      send(Signal.Ice(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex))
    }

    override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = post {
      if (newState == PeerConnection.PeerConnectionState.CONNECTED) {
        sentVideoOn = null
        syncVideoState()
      }
      listener.onConnectionChange(newState)
    }

    override fun onTrack(transceiver: RtpTransceiver) {
      val track = transceiver.receiver.track() // read now: the receiver may be gone once the worker runs
      post { if (track is VideoTrack) VideoRouter.setTrack("remote", track) }
    }

    override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
    override fun onAddStream(stream: MediaStream) = Unit
    override fun onRemoveStream(stream: MediaStream) = Unit
    override fun onDataChannel(channel: DataChannel) = Unit
    override fun onRenegotiationNeeded() = Unit
  }

  private companion object {
    const val STREAM_ID = "stream0"
    const val CAPTURE_WIDTH = 640
    const val CAPTURE_HEIGHT = 480
    const val CAPTURE_FPS = 30

    @Volatile var initialized = false

    fun initializeOnce(context: Context) {
      if (initialized) return
      synchronized(this) {
        if (initialized) return
        PeerConnectionFactory.initialize(
          PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
        )
        initialized = true
      }
    }
  }
}
