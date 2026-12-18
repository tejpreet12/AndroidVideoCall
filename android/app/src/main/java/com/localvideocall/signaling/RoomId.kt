package com.localvideocall.signaling

import java.security.SecureRandom
import java.util.Random

object RoomId {
  // No I, L, O, 0 or 1: easy to read out loud and type.
  private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

  /** Six characters shown as "K7P-29Q". */
  fun generate(random: Random = SecureRandom()): String {
    val c = CharArray(6) { ALPHABET[random.nextInt(ALPHABET.length)] }
    return String(c, 0, 3) + "-" + String(c, 3, 3)
  }
}
