package com.networkspeed.net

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
     * true on Android TV / Google TV. It's the same rule Android uses to pick the
     * layout-television layouts, so the layout (top bar) and the remote-control keys always match.
     */
    fun isTv(context: Context): Boolean {
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        return ui.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    /** true if the active network reports internet access. */
    fun hasInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** This device's LAN IPv4 addresses (Wi-Fi, Ethernet…), without loopback. */
    fun localIpv4Addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            .map { it.hostAddress.orEmpty() }
            .filter { it.isNotEmpty() }
            .distinct()
            // Typical private home-LAN addresses first.
            .sortedBy { if (it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.")) 0 else 1 }
    }.getOrDefault(emptyList())

    /**
     * Accepts "192.168.1.10", "192.168.1.10:3000", "http://host:3000/" … and returns a base URL
     * without a trailing slash, or null if it isn't valid.
     */
    fun normalizeServerUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "http://$s"
        }
        // Base address only: no query (?x=1) or fragment (#…).
        s = s.substringBefore('#').substringBefore('?').trimEnd('/')
        if (s.any { it.isWhitespace() }) return null
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank()) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        return s
    }

    /**
     * true if [url] points to this same device (localhost, 127.x, ::1 or one of its network IPs).
     * Testing against yourself doesn't go through the network: it only measures the CPU and memory.
     */
    fun isOwnAddress(url: String, ownIps: List<String> = localIpv4Addresses()): Boolean {
        val host = runCatching { URI(url).host }.getOrNull()?.trim('[', ']')?.lowercase() ?: return false
        return host == "localhost" || host.endsWith(".localhost") || host.startsWith("127.") ||
            host == "::1" || host == "0.0.0.0" || host in ownIps
    }

    /**
     * true if an OpenSpeedTest server answers at [baseUrl] (GET /upload, like the test's
     * ping). Blocking: call it off the main thread.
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
 * Name of each server by its address (e.g. "http://192.168.1.4:8080" -> "Motorola edge 50"),
 * so it shows with its name even before it has been found on the network.
 */
class ServerNames(context: Context) {
    private val prefs = context.getSharedPreferences("server_names", Context.MODE_PRIVATE)

    fun get(url: String): String? = prefs.getString(url, null)

    fun put(url: String, name: String) {
        if (get(url) != name) prefs.edit().putString(url, name).apply()
    }

    /** Forgets the names of addresses not in [keep] (so it doesn't grow without limit). */
    fun retainOnly(keep: Set<String>) {
        val stale = prefs.all.keys.filter { it !in keep }
        if (stale.isEmpty()) return
        prefs.edit().apply { stale.forEach { remove(it) } }.apply()
    }
}

/** Recently used servers, so the IP doesn't have to be typed with the remote every time. */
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
