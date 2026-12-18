package com.localvideocall.net

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import java.net.InetAddress
import java.net.Socket

object LanNetwork {
  /**
   * Routes [socket] through the network whose subnet contains [host]. Without this, a Wi-Fi or hotspot that has no
   * internet is not Android's default network while mobile data is on, so a connection to 192.168.x.x goes out over
   * cellular and fails. No match (e.g. 127.0.0.1) leaves the default routing. Never throws.
   */
  fun bind(context: Context, socket: Socket, host: String) {
    try {
      val target = InetAddress.getByName(host)
      val cm = context.getSystemService(ConnectivityManager::class.java)
      // shortcut: allNetworks is deprecated (API 31) but still lists every network; switch to a NetworkCallback
      // registry if Google removes it.
      @Suppress("DEPRECATION")
      val network = cm.allNetworks.firstOrNull { n ->
        cm.getLinkProperties(n)?.linkAddresses?.any { sameSubnet(it.address, target, it.prefixLength) } == true
      } ?: return
      network.bindSocket(socket)
    } catch (e: Exception) {
      Log.w("LocalCall", "could not bind the signaling socket to the LAN; using default routing", e)
    }
  }

  private fun sameSubnet(a: InetAddress, b: InetAddress, prefixLength: Int): Boolean {
    val x = a.address
    val y = b.address
    if (x.size != y.size) return false
    var bits = prefixLength
    for (i in x.indices) {
      if (bits <= 0) return true
      val mask = if (bits >= 8) 0xFF else (0xFF shl (8 - bits)) and 0xFF
      if ((x[i].toInt() and mask) != (y[i].toInt() and mask)) return false
      bits -= 8
    }
    return true
  }
}
