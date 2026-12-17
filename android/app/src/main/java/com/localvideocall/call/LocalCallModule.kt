package com.localvideocall.call

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.localvideocall.NativeLocalCallSpec

// Stub: real behaviour arrives in Tasks 4–6.
class LocalCallModule(reactContext: ReactApplicationContext) : NativeLocalCallSpec(reactContext) {

  override fun startLocalServer(promise: Promise) {
    promise.resolve(Arguments.createMap().apply {
      putString("roomId", "STUB-00")
      putString("ip", "0.0.0.0")
      putDouble("port", 0.0)
    })
    emitOnConnectionState(Arguments.createMap().apply { putString("state", "waiting") })
  }

  override fun stopLocalServer() {}
  override fun startDiscovery() {}
  override fun stopDiscovery() {}
  override fun connectToHost(ip: String, port: Double) {}
  override fun disconnect() {}
  override fun startVideoCall() {}
  override fun acceptCall() {}
  override fun rejectCall() {}
  override fun endCall() {}
  override fun switchCamera() {}
  override fun toggleMicrophone() {}
  override fun toggleCamera() {}

  companion object {
    const val NAME = NativeLocalCallSpec.NAME
  }
}
