package com.branches78.openspeedtest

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
 * Modo servidor como servicio en primer plano: sigue sirviendo la prueba aunque se cambie de
 * pestaña, se salga de la app o se apague la pantalla. Se detiene desde la pestaña o la notificación.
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

    /** Nombre con el que este servidor aparece en la red (para no listarse a sí mismo). */
    val advertisedName: String? get() = advertiser?.registeredName

    /** true si no se pudo anunciar en la red: los demás equipos no lo verán solos en su lista. */
    val advertiseFailed: Boolean get() = advertiser?.failed == true
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private var started = false

    override fun onCreate() {
        super.onCreate()
        current = this
        lastError = null
        // startForegroundService() exige llamar a startForeground() enseguida, también si la orden
        // resulta ser "detener".
        goForeground(getString(R.string.server_starting))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // "Detener" desde una notificación vieja no debe llegar a arrancar el servidor.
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
     * Vuelve a leer las IP del dispositivo (pueden cambiar si cambia la red o el router asigna otra)
     * y actualiza el estado y la notificación si cambiaron. Llamar en el hilo principal.
     */
    fun refreshUrls() {
        val running = state as? State.Running ?: return
        val urls = Util.localIpv4Addresses().map { "http://$it:${running.port}" }
        if (urls == running.urls) return
        state = State.Running(running.port, urls)
        val where = urls.firstOrNull()?.let(Util::displayHost) ?: ":${running.port}"
        notificationManager().notify(NOTIFICATION_ID, buildNotification(getString(R.string.notif_running, where)))
    }

    // --- Apagado por inactividad ------------------------------------------------------------------

    private var lastActivity = 0L
    private var lastTraffic = 0L

    /**
     * Cada 30 s: si hay conexiones abiertas o pasaron datos desde la última revisión, hubo actividad.
     * Tras [IDLE_TIMEOUT_MS] sin actividad, el servidor se apaga solo.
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

    // --- Notificación -----------------------------------------------------------------------------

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
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            notificationManager().createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            )
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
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

    // --- Recursos ---------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = runCatching { wifi.createWifiLock(mode, "ost-server").apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val power = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = runCatching {
            power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openspeedtest:server").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    /** Nombre que este servidor pide anunciar en la red (la red puede confirmarlo con otro). */
    val announceName: String get() = deviceName()

    private fun deviceName(): String =
        listOfNotNull(Build.MANUFACTURER?.replaceFirstChar(Char::uppercase), Build.MODEL)
            .distinct().joinToString(" ").ifBlank { "Network Speed" }

    companion object {
        private const val CHANNEL_ID = "server"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.branches78.openspeedtest.STOP_SERVER"

        /** Servicio en marcha (o null). Solo se lee y escribe en el hilo principal. */
        var current: ServerService? = null
            private set

        /** Motivo del último fallo al arrancar, para mostrarlo en la pestaña. */
        var lastError: String? = null
            private set

        /** true si el último servidor se apagó solo por inactividad (para avisarlo en la pestaña). */
        var stoppedForInactivity = false
            private set

        /** Minutos sin actividad tras los que el servidor se apaga solo. */
        const val IDLE_MINUTES = 15
        private const val IDLE_TIMEOUT_MS = IDLE_MINUTES * 60_000L
        private const val IDLE_CHECK_MS = 30_000L

        fun start(context: Context) {
            lastError = null
            stoppedForInactivity = false
            val intent = Intent(context, ServerService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }

        fun stop(context: Context) {
            stoppedForInactivity = false
            context.stopService(Intent(context, ServerService::class.java))
        }
    }
}
