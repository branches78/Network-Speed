package com.networkspeed.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import kotlin.concurrent.thread

/**
 * Server mode as a foreground service: keeps serving the test even when switching
 * tabs, leaving the app or turning off the screen. It is stopped from the tab or the notification.
 */
class ServerService : Service() {

    sealed interface State {
        data object Starting : State
        data class Running(val port: Int, val urls: List<String>) : State
    }

    @Volatile
    var state: State = State.Starting
        private set

    var server: SpeedTestServer? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private var advertiser: ServiceAdvertiser? = null

    /** Name this server shows on the network (so it doesn't list itself). */
    val advertisedName: String? get() = advertiser?.registeredName

    /** true if it couldn't announce itself on the network: other devices won't see it in their list on their own. */
    val advertiseFailed: Boolean get() = advertiser?.failed == true
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private var started = false

    override fun onCreate() {
        super.onCreate()
        current = this
        lastError = null
        // startForegroundService() requires calling startForeground() right away, even if the command
        // turns out to be "stop".
        goForeground(getString(R.string.server_starting))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // "Stop" from an old notification must not end up starting the server.
            stopSelf()
        } else if (!started) {
            started = true
            startServer()
        }
        return START_NOT_STICKY
    }

    private fun startServer() {
        acquireLocks()
        val s = SpeedTestServer { path -> assets.open(path) }
        server = s
        thread(name = "ost-start") {
            val result = runCatching { s.start() }
            main.post {
                if (current !== this) {
                    thread { s.stop() }; return@post
                }
                result.onSuccess { port -> onStarted(port) }.onFailure { e ->
                    lastError = e.message ?: e.javaClass.simpleName
                    stopSelf()
                }
            }
        }
    }

    private fun onStarted(port: Int) {
        val urls = Util.localIpv4Addresses().map { "http://$it:$port" }
        state = State.Running(port, urls)
        advertiser = ServiceAdvertiser(this).also { it.register(deviceName(), port) }
        val where = urls.firstOrNull()?.let(Util::displayHost) ?: ":$port"
        notificationManager().notify(NOTIFICATION_ID, buildNotification(getString(R.string.notif_running, where)))
        lastActivity = System.currentTimeMillis()
        main.postDelayed(idleCheck, IDLE_CHECK_MS)
    }

    /**
     * Re-reads the device IPs (they can change if the network changes or the router assigns another one)
     * and updates the status and the notification if they changed. Call on the main thread.
     */
    fun refreshUrls() {
        val running = state as? State.Running ?: return
        val urls = Util.localIpv4Addresses().map { "http://$it:${running.port}" }
        if (urls == running.urls) return
        state = State.Running(running.port, urls)
        val where = urls.firstOrNull()?.let(Util::displayHost) ?: ":${running.port}"
        notificationManager().notify(NOTIFICATION_ID, buildNotification(getString(R.string.notif_running, where)))
    }

    // --- Idle shutdown ----------------------------------------------------------------------------

    private var lastActivity = 0L
    private var lastTraffic = 0L

    /**
     * Every 30 s: if there are open connections or data went through since the last check, there was activity.
     * After [IDLE_TIMEOUT_MS] without activity, the server shuts itself down.
     */
    private val idleCheck = object : Runnable {
        override fun run() {
            val s = server ?: return
            val traffic = s.bytesSent.get() + s.bytesReceived.get()
            val now = System.currentTimeMillis()
            if (s.activeConnections.get() > 0 || traffic != lastTraffic) {
                lastActivity = now
                lastTraffic = traffic
            }
            refreshUrls()
            if (now - lastActivity >= IDLE_TIMEOUT_MS) {
                stoppedForInactivity = true
                stopSelf()
                return
            }
            main.postDelayed(this, IDLE_CHECK_MS)
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(idleCheck)
        if (current === this) current = null
        advertiser?.unregister()
        advertiser = null
        server?.let { s -> thread { s.stop() } }
        server = null
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    // --- Notification -----------------------------------------------------------------------------

    private fun goForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notificationManager() = getSystemService(NotificationManager::class.java)

    private fun buildNotification(text: String): Notification {
        notificationManager().createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_SERVER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notification), getString(R.string.stop_server), stop
        ).build()
        return builder
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.section_server))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(stopAction)
            .build()
    }

    // --- Resources --------------------------------------------------------------------------------

    private fun acquireLocks() {
        val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        wifiLock = runCatching { wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "ost-server").apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val power = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = runCatching {
            power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "networkspeed:server").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    /** Name this server asks to announce on the network (the network may confirm a different one). */
    val announceName: String get() = deviceName()

    private fun deviceName(): String =
        listOfNotNull(Build.MANUFACTURER?.replaceFirstChar(Char::uppercase), Build.MODEL)
            .distinct().joinToString(" ").ifBlank { "Network Speed" }

    companion object {
        private const val CHANNEL_ID = "server"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.networkspeed.net.STOP_SERVER"

        /** Running service (or null). Only read and written on the main thread. */
        var current: ServerService? = null
            private set

        /** Reason for the last start failure, to show it in the tab. */
        var lastError: String? = null
            private set

        /** true if the last server shut itself down for inactivity (to say so in the tab). */
        var stoppedForInactivity = false
            private set

        /** Minutes without activity after which the server shuts itself down. */
        const val IDLE_MINUTES = 15
        private const val IDLE_TIMEOUT_MS = IDLE_MINUTES * 60_000L
        private const val IDLE_CHECK_MS = 30_000L

        fun start(context: Context) {
            lastError = null
            stoppedForInactivity = false
            val intent = Intent(context, ServerService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            stoppedForInactivity = false
            context.stopService(Intent(context, ServerService::class.java))
        }
    }
}
