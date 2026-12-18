package com.localvideocall.net

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException

/** The address the other phone can reach us on: the Wi-Fi or hotspot IPv4, never mobile data or VPN. */
object LocalIp {
  private val SKIP = listOf("rmnet", "ccmni", "v4-rmnet", "tun", "ppp", "dummy")
  private val PREFER = listOf("wlan", "ap", "swlan", "softap")

  fun current(): String? = try {
    val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
      .filter { it.isUp && !it.isLoopback }
      .flatMap { nif -> nif.inetAddresses.toList().map { nif.name to it } }
    pick(candidates)
  } catch (e: SocketException) {
    null
  }

  private fun pick(candidates: List<Pair<String, InetAddress>>): String? {
    val lan = candidates.filter { (name, addr) ->
      addr is Inet4Address && addr.isSiteLocalAddress && SKIP.none { name.startsWith(it) }
    }
    val best = lan.firstOrNull { (name, _) -> PREFER.any { name.startsWith(it) } } ?: lan.firstOrNull()
    return best?.second?.hostAddress
  }
}
