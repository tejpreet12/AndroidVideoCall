package com.localvideocall.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address

const val SERVICE_TYPE = "_localcall._tcp."

/**
 * Android NSD (mDNS): the Host registers its room, the Client lists rooms on the same network.
 * All methods are idempotent. Callbacks arrive on NSD's own thread.
 */
class NsdHelper(
  context: Context,
  private val onHostsChanged: (List<DiscoveredHost>) -> Unit,
  private val onError: (String) -> Unit,
) {
  data class DiscoveredHost(val name: String, val host: String, val port: Int)

  private val nsd = context.getSystemService(NsdManager::class.java)
  private val lock = Any()
  private var registration: NsdManager.RegistrationListener? = null
  @Volatile private var registeredName: String? = null
  private var discovery: NsdManager.DiscoveryListener? = null
  private val hosts = LinkedHashMap<String, DiscoveredHost>()
  private val resolveQueue = ArrayDeque<NsdServiceInfo>()
  private var resolving = false

  fun register(roomId: String, port: Int) {
    val listener = object : NsdManager.RegistrationListener {
      override fun onServiceRegistered(info: NsdServiceInfo) {
        registeredName = info.serviceName // NSD may rename on a clash
      }
      override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = onError("NSD registration failed ($code)")
      override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
      override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
    }
    synchronized(lock) {
      if (registration != null) return
      registration = listener
    }
    registeredName = roomId
    val info = NsdServiceInfo().apply {
      serviceName = roomId
      serviceType = SERVICE_TYPE
      setPort(port)
    }
    nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
  }

  fun unregister() {
    val listener = synchronized(lock) { registration.also { registration = null } } ?: return
    registeredName = null
    runCatching { nsd.unregisterService(listener) }
  }

  fun startDiscovery() {
    val listener = object : NsdManager.DiscoveryListener {
      override fun onServiceFound(info: NsdServiceInfo) {
        if (info.serviceName == registeredName) return
        synchronized(lock) { if (discovery === this) resolveQueue.addLast(info) else return }
        resolveNext()
      }
      override fun onServiceLost(info: NsdServiceInfo) {
        val list = synchronized(lock) {
          if (discovery !== this || hosts.remove(info.serviceName) == null) return
          hosts.values.toList()
        }
        onHostsChanged(list)
      }
      override fun onStartDiscoveryFailed(type: String, code: Int) {
        synchronized(lock) { if (discovery === this) discovery = null }
        onError("NSD discovery failed ($code)")
      }
      override fun onDiscoveryStarted(type: String) = Unit
      override fun onDiscoveryStopped(type: String) = Unit
      override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
    }
    synchronized(lock) {
      if (discovery != null) return
      discovery = listener
      hosts.clear()
    }
    onHostsChanged(emptyList())
    nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
  }

  fun stopDiscovery() {
    val listener = synchronized(lock) {
      resolveQueue.clear()
      hosts.clear()
      discovery.also { discovery = null }
    } ?: return
    runCatching { nsd.stopServiceDiscovery(listener) }
  }

  /** One resolve at a time: older Android versions fail a second concurrent resolve with FAILURE_ALREADY_ACTIVE. */
  private fun resolveNext() {
    val next = synchronized(lock) {
      if (resolving) return
      resolveQueue.removeFirstOrNull()?.also { resolving = true }
    } ?: return
    // shortcut: resolveService is deprecated on API 34+ (registerServiceInfoCallback) but still works; switch when minSdk >= 34.
    @Suppress("DEPRECATION")
    nsd.resolveService(next, object : NsdManager.ResolveListener {
      override fun onServiceResolved(info: NsdServiceInfo) {
        val ip = ipv4(info)
        val list = synchronized(lock) {
          resolving = false
          if (ip == null || discovery == null) null
          else hosts.apply { put(info.serviceName, DiscoveredHost(info.serviceName, ip, info.port)) }.values.toList()
        }
        list?.let(onHostsChanged)
        resolveNext()
      }
      override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
        synchronized(lock) { resolving = false }
        resolveNext()
      }
    })
  }

  private fun ipv4(info: NsdServiceInfo): String? {
    val addresses = if (Build.VERSION.SDK_INT >= 34) {
      info.hostAddresses
    } else {
      @Suppress("DEPRECATION")
      listOfNotNull(info.host)
    }
    return addresses.firstOrNull { it is Inet4Address }?.hostAddress
  }
}
