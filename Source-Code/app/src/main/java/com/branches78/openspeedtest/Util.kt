package com.branches78.openspeedtest

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.URI
import java.net.NetworkInterface
import java.util.Locale

object Util {

    /**
     * true en Android TV / Google TV. Es el mismo criterio que usa Android para elegir el diseño de
     * layout-television, así el diseño (riel lateral) y las teclas del control remoto siempre coinciden.
     */
    fun isTv(context: Context): Boolean {
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        return ui.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    /** true si la red activa dice tener acceso a internet. */
    fun hasInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** IPv4 de la LAN de este dispositivo (WiFi, Ethernet…), sin loopback. */
    fun localIpv4Addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            .map { it.hostAddress.orEmpty() }
            .filter { it.isNotEmpty() }
            .distinct()
            // Primero las privadas típicas de una LAN doméstica.
            .sortedBy { if (it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.")) 0 else 1 }
    }.getOrDefault(emptyList())

    /**
     * Acepta "192.168.1.10", "192.168.1.10:3000", "http://host:3000/" … y devuelve una URL base
     * sin barra final, o null si no es válida.
     */
    fun normalizeServerUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "http://$s"
        }
        // Solo la dirección base: sin parámetros (?x=1) ni fragmento (#…).
        s = s.substringBefore('#').substringBefore('?').trimEnd('/')
        if (s.any { it.isWhitespace() }) return null
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank()) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        return s
    }

    /**
     * true si [url] apunta a este mismo dispositivo (localhost, 127.x, ::1 o una de sus IP de red).
     * Medir contra uno mismo no pasa por la red: solo mide el procesador y la memoria.
     */
    fun isOwnAddress(url: String, ownIps: List<String> = localIpv4Addresses()): Boolean {
        val host = runCatching { URI(url).host }.getOrNull()?.trim('[', ']')?.lowercase() ?: return false
        return host == "localhost" || host.endsWith(".localhost") || host.startsWith("127.") ||
            host == "::1" || host == "0.0.0.0" || host in ownIps
    }

    /**
     * true si en [baseUrl] responde un servidor OpenSpeedTest (GET /upload, igual que el ping de la
     * prueba). Bloquea: llamar fuera del hilo principal.
     */
    fun isServerReachable(baseUrl: String, timeoutMs: Int = 1500): Boolean = runCatching {
        val conn = java.net.URL("$baseUrl/upload?n=probe").openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.useCaches = false
        try {
            conn.responseCode in 200..399
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    fun displayHost(url: String): String = url.removePrefix("http://").removePrefix("https://")

    fun formatBytes(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (unit == 0) "$bytes B" else String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
    }
}

/**
 * Nombre de cada servidor por su dirección (p. ej. "http://192.168.1.4:8080" -> "Motorola edge 50"),
 * para mostrarlo con su nombre aunque todavía no se haya encontrado en la red.
 */
class ServerNames(context: Context) {
    private val prefs = context.getSharedPreferences("server_names", Context.MODE_PRIVATE)

    fun get(url: String): String? = prefs.getString(url, null)

    fun put(url: String, name: String) {
        if (get(url) != name) prefs.edit().putString(url, name).apply()
    }

    /** Olvida los nombres de las direcciones que no están en [keep] (para que no crezca sin límite). */
    fun retainOnly(keep: Set<String>) {
        val stale = prefs.all.keys.filter { it !in keep }
        if (stale.isEmpty()) return
        prefs.edit().apply { stale.forEach { remove(it) } }.apply()
    }
}

/** Últimos servidores usados, para no tener que escribir la IP con el control remoto cada vez. */
class RecentServers(context: Context) {
    private val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)

    fun list(): List<String> =
        prefs.getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun add(url: String) {
        val updated = (listOf(url) + list().filter { it != url }).take(MAX)
        prefs.edit().putString(KEY, updated.joinToString("\n")).apply()
    }

    fun remove(url: String) {
        prefs.edit().putString(KEY, list().filter { it != url }.joinToString("\n")).apply()
    }

    private companion object {
        const val KEY = "recent"
        const val MAX = 5
    }
}
