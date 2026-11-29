package com.branches78.openspeedtest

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
 * Anuncio y búsqueda de servidores en la LAN con mDNS/DNS-SD (NsdManager, incluido en Android).
 * Así el TV encuentra al teléfono en modo servidor (o al revés) sin escribir ninguna IP.
 */
const val SERVICE_TYPE = "_openspeedtest._tcp."

/** Anuncia el servidor de este dispositivo en la red. */
class ServiceAdvertiser(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    /** Nombre con el que quedó anunciado en la red (puede diferir del pedido si ya existía). */
    @Volatile
    var registeredName: String? = null
        private set

    /** true si Android no pudo anunciar el servicio en la red. */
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

/** Busca servidores anunciados en la red y avisa (en el hilo principal) cada vez que cambia la lista. */
class ServiceBrowser(
    context: Context,
    private val onChanged: () -> Unit,
    private val onUnavailable: () -> Unit,
) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val main = Handler(Looper.getMainLooper())
    private val found = LinkedHashMap<String, NsdServiceInfo>()
    private val resolved = HashMap<String, String>() // nombre -> http://ip:puerto
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolvingNow = false
    private var listener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (listener != null) return
        // Algunos dispositivos filtran el multicast por WiFi si nadie lo pide explícitamente.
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

    /** Servidores encontrados cuya dirección ya se conoce: nombre -> http://ip:puerto (en orden). */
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

    /** Obtiene IP y puerto del servicio y devuelve su URL base (http://ip:puerto), o null. */
    @Suppress("DEPRECATION") // resolveService sigue funcionando en todas las versiones.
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
