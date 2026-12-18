package com.localvideocall.signaling

import org.json.JSONException
import org.json.JSONObject

/** Messages exchanged over the local TCP signaling link, one JSON object per line. */
sealed interface Signal {
  data class Join(val clientId: String) : Signal
  data class Joined(val roomId: String) : Signal
  data object Busy : Signal
  data object Call : Signal
  data object Accept : Signal
  data object Reject : Signal
  data object End : Signal
  data object Ping : Signal
  data object Pong : Signal
  data class Offer(val sdp: String) : Signal
  data class Answer(val sdp: String) : Signal
  data class Ice(val candidate: String, val sdpMid: String?, val sdpMLineIndex: Int) : Signal

  /** Whether the sender is currently sending camera video (off, backgrounded, or no camera = false). */
  data class Video(val on: Boolean) : Signal
}

/** One JSON object; JSONObject escapes newlines inside SDP, so the result never contains '\n'. */
fun Signal.encode(): String {
  val o = JSONObject()
  when (this) {
    is Signal.Join -> o.put("type", "join").put("clientId", clientId)
    is Signal.Joined -> o.put("type", "joined").put("roomId", roomId)
    Signal.Busy -> o.put("type", "busy")
    Signal.Call -> o.put("type", "call")
    Signal.Accept -> o.put("type", "accept")
    Signal.Reject -> o.put("type", "reject")
    Signal.End -> o.put("type", "end")
    Signal.Ping -> o.put("type", "ping")
    Signal.Pong -> o.put("type", "pong")
    is Signal.Offer -> o.put("type", "offer").put("sdp", sdp)
    is Signal.Answer -> o.put("type", "answer").put("sdp", sdp)
    is Signal.Video -> o.put("type", "video").put("on", on)
    is Signal.Ice -> {
      o.put("type", "ice").put("candidate", candidate).put("sdpMLineIndex", sdpMLineIndex)
      if (sdpMid != null) o.put("sdpMid", sdpMid)
    }
  }
  return o.toString()
}

/** Null for malformed JSON, an unknown type or a missing field: callers ignore such lines. */
fun decodeSignal(line: String): Signal? = try {
  val o = JSONObject(line)
  when (o.getString("type")) {
    "join" -> Signal.Join(o.getString("clientId"))
    "joined" -> Signal.Joined(o.getString("roomId"))
    "busy" -> Signal.Busy
    "call" -> Signal.Call
    "accept" -> Signal.Accept
    "reject" -> Signal.Reject
    "end" -> Signal.End
    "ping" -> Signal.Ping
    "pong" -> Signal.Pong
    "offer" -> Signal.Offer(o.getString("sdp"))
    "answer" -> Signal.Answer(o.getString("sdp"))
    "video" -> Signal.Video(o.getBoolean("on"))
    "ice" -> Signal.Ice(
      o.getString("candidate"),
      if (o.has("sdpMid") && !o.isNull("sdpMid")) o.getString("sdpMid") else null,
      o.getInt("sdpMLineIndex"),
    )
    else -> null
  }
} catch (e: JSONException) {
  null
}
