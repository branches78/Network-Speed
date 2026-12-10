package com.networkspeed.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Announcing and finding servers on the LAN with mDNS/DNS-SD (NsdManager, built into Android).
 * This way the TV finds the phone in server mode (or the other way around) without typing any IP.
 */
const val SERVICE_TYPE = "_openspeedtest._tcp."

/** Announces this device's server on the network. */
class ServiceAdvertiser(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    /** Name it was announced with on the network (may differ from the requested one if it already existed). */
    @Volatile
    var registeredName: String? = null
        private set

    /** true if Android couldn't announce the service on the network. */
    @Volatile
    var failed = false
        private set

    fun register(name: String, port: Int) {
        unregister()
        val info = NsdServiceInfo().apply {
            serviceName = name.take(60)
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredName = info.serviceName
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                failed = true
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        listener = l
        failed = false
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { failed = true }
    }

    fun unregister() {
        listener?.let { runCatching { nsd.unregisterService(it) } }
        listener = null
        registeredName = null
    }
}

/** Looks for servers announced on the network and reports (on the main thread) every time the list changes. */
class ServiceBrowser(
    context: Context,
    private val onChanged: () -> Unit,
    private val onUnavailable: () -> Unit,
) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val main = Handler(Looper.getMainLooper())
    private val found = LinkedHashMap<String, NsdServiceInfo>()
    private val resolved = HashMap<String, String>() // name -> http://ip:port
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolvingNow = false
    private var listener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (listener != null) return
        // Some devices filter Wi-Fi multicast unless someone explicitly asks for it.
        multicastLock = runCatching {
            wifi.createMulticastLock("ost-discovery").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()

        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                main.post { listener = null; onUnavailable() }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                main.post {
                    found[info.serviceName] = info
                    enqueueResolve(info)
                    onChanged()
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                main.post {
                    found.remove(info.serviceName)
                    resolved.remove(info.serviceName)
                    onChanged()
                }
            }
        }
        listener = l
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { listener = null; onUnavailable() }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        runCatching { multicastLock?.release() }
        multicastLock = null
        found.clear()
        resolved.clear()
        pending.clear()
        resolvingNow = false
    }

    /** Servers found whose address is already known: name -> http://ip:port (in order). */
    fun resolvedServices(): Map<String, String> =
        found.keys.mapNotNull { name -> resolved[name]?.let { name to it } }.toMap()

    private fun enqueueResolve(info: NsdServiceInfo) {
        if (resolved.containsKey(info.serviceName) || pending.any { it.serviceName == info.serviceName }) return
        pending.addLast(info)
        resolveNext()
    }

    private fun resolveNext() {
        if (resolvingNow || listener == null) return
        val next = pending.removeFirstOrNull() ?: return
        resolvingNow = true
        resolve(next) { url ->
            resolvingNow = false
            if (listener == null) return@resolve
            if (url != null && found.containsKey(next.serviceName)) {
                resolved[next.serviceName] = url
                onChanged()
            }
            resolveNext()
        }
    }

    /** Gets the service's IP and port and returns its base URL (http://ip:port), or null. */
    @Suppress("DEPRECATION") // resolveService still works on every version.
    private fun resolve(info: NsdServiceInfo, callback: (String?) -> Unit) {
        val l = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                main.post { callback(null) }
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val address = pickAddress(serviceInfo)
                val url = address?.let { "http://${formatHost(it)}:${serviceInfo.port}" }
                main.post { callback(url) }
            }
        }
        runCatching { nsd.resolveService(info, l) }.onFailure { main.post { callback(null) } }
    }

    @Suppress("DEPRECATION")
    private fun pickAddress(info: NsdServiceInfo): InetAddress? {
        val all = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        return all.firstOrNull { it is Inet4Address } ?: all.firstOrNull()
    }

    private fun formatHost(address: InetAddress): String {
        val host = address.hostAddress.orEmpty()
        return if (address is Inet6Address) "[${host.substringBefore('%')}]" else host
    }
}
