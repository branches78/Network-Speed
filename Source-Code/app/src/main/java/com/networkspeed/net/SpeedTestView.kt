package com.networkspeed.net

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * La prueba de velocidad, igual para internet y para la red local (layout/view_speedtest.xml):
 * la página de OpenSpeedTest incluida en la app, con la interfaz de la app encima ("Iniciar prueba" /
 * "Detener prueba" / "Repetir prueba", con el servidor debajo de las calidades) y pantalla de error.
 * En la prueba local hay además un botón "Cambiar servidor" encima de la página, en el borde de abajo.
 *
 * Siempre se muestra la página del APK, aunque el servidor local tenga otra versión: para un
 * servidor de la red se carga su dirección, pero la página y sus archivos se responden desde el APK;
 * solo las mediciones (/downloading y /upload) van al servidor. Así no hay problemas de CORS.
 *
 * En la prueba local se comprueba cada [WATCH_MS] si el servidor sigue respondiendo; si deja de
 * hacerlo, se avisa con [onServerLost] para cerrar la prueba ([watchServer]).
 *
 * @param onChangeServer si no es null, se muestra el botón "Cambiar servidor".
 * @param onServerLost el servidor local dejó de responder (la pestaña vuelve a la lista).
 */
class SpeedTestView(
    private val activity: MainActivity,
    val root: View,
    onChangeServer: (() -> Unit)?,
    private val onServerLost: () -> Unit = {},
) {
    sealed interface Target {
        data object Internet : Target
        data class Local(val baseUrl: String, val name: String) : Target
    }

    private val web: WebView = root.findViewById(R.id.stWeb)
    private val loading: ProgressBar = root.findViewById(R.id.stLoading)
    private val error: View = root.findViewById(R.id.stError)
    private val errorDetail: TextView = root.findViewById(R.id.stErrorDetail)
    private val retry: Button = root.findViewById(R.id.stRetry)
    private val change: Button = root.findViewById(R.id.stChange)

    /** "Servidor: …": lo pide la página (OSTApp.serverLabel) y lo muestra debajo de las calidades. */
    @Volatile
    private var serverText = ""

    var target: Target? = null
        private set
    private var finished = false

    /** true mientras hay una prueba en curso (entre "Iniciar prueba" y el final). */
    var isRunning = false
        private set

    /** Comprobaciones seguidas en que el servidor local no respondió. */
    private var misses = 0
    /** Hay una comprobación en curso: no se lanza otra hasta que responda (con la red lenta tarda ~3 s). */
    private var probing = false
    private var watchRound = 0
    private val watchTick = Runnable { watchServer() }

    init {
        configureWebView()
        retry.setOnClickListener { load(autoRun = false) }
        if (onChangeServer != null) {
            change.visibility = View.VISIBLE
            change.setOnClickListener { onChangeServer() }
            // La app no se vuelve a crear al girar el teléfono: se recoloca cada vez que cambia el tamaño.
            root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
                if (r - l != or_ - ol || b - t != ob - ot) placeChangeButton(r - l, b - t)
            }
        }
        PageTweaks.listen(
            web,
            onStarted = { isRunning = true },
            onFinished = { isRunning = false; finished = true },
            onStop = { stopTest() },
            onRepeat = { runAgain() },
            labelProvider = { serverText },
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        web.setBackgroundColor(activity.getColor(R.color.bg))
        web.isVerticalScrollBarEnabled = false
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportZoom(false)
            builtInZoomControls = false
            // La página no necesita leer archivos del dispositivo ni contenido de otras apps.
            allowFileAccess = false
            allowContentAccess = false
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.method != "GET") return null
                return when (val t = target) {
                    Target.Internet -> LocalWeb.intercept(activity, request.url)
                    is Target.Local -> LocalWeb.interceptServerPage(activity, request.url, t.baseUrl)
                    null -> null
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                loading.visibility = View.GONE
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (isTestPage(request.url)) return false
                // Solo enlaces web normales se abren fuera; nada de intent://, market://, etc.
                val scheme = request.url.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") return true
                try { // enlaces externos: fuera de la app
                    activity.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                }
                return true
            }
        }
    }

    private fun isTestPage(url: Uri): Boolean = when (val t = target) {
        Target.Internet -> url.host == LocalWeb.HOST
        is Target.Local -> sameOrigin(url, Uri.parse(t.baseUrl))
        null -> false
    }

    /** Mismo esquema, equipo y puerto (otro puerto del mismo equipo es otra página: se abre fuera). */
    private fun sameOrigin(a: Uri, b: Uri): Boolean {
        fun port(u: Uri) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
        return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && port(a) == port(b)
    }

    /**
     * "Cambiar servidor" va encima de la página, sin quitarle alto. Vertical (teléfono): centrado abajo,
     * donde la página deja espacio libre. Horizontal (TV o teléfono girado): la página ocupa todo el
     * alto y el botón taparía sus textos, así que va a la esquina inferior derecha.
     */
    private fun placeChangeButton(width: Int, height: Int) {
        val wide = width > height
        val lp = change.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.BOTTOM or (if (wide) Gravity.END else Gravity.CENTER_HORIZONTAL)
        val end = if (wide) activity.resources.getDimensionPixelSize(R.dimen.st_change_margin) else 0
        if (lp.gravity == gravity && lp.marginEnd == end) return
        lp.gravity = gravity
        lp.marginEnd = end
        // Se está dentro de una pasada de layout: el cambio se aplica en la siguiente.
        change.post { change.layoutParams = lp }
    }

    /** Muestra la prueba contra [t] (sin iniciarla: se espera a "Iniciar prueba"). */
    fun show(t: Target) {
        target = t
        serverText = activity.getString(
            R.string.server_label,
            when (t) {
                Target.Internet -> activity.getString(R.string.server_internet)
                is Target.Local -> {
                    val host = Util.displayHost(t.baseUrl)
                    if (t.name == host) host else "${t.name} · $host"
                }
            },
        )
        misses = 0
        watchRound++
        root.removeCallbacks(watchTick)
        load(autoRun = false)
        if (t is Target.Local) watchServer()
    }

    /**
     * Prueba local: comprueba en segundo plano si el servidor responde. Tras [WATCH_MISSES] fallos
     * seguidos (para no cerrar por un corte de un instante) avisa con [onServerLost]. No se comprueba
     * durante una prueba (el propio motor avisa si falla) ni con la vista oculta, y se detiene del todo
     * con la app en segundo plano o en otra pestaña ([pauseWatch]).
     */
    private fun watchServer() {
        val t = target as? Target.Local ?: return
        val round = watchRound
        if (!isRunning && root.isShown && !probing) {
            probing = true
            kotlin.concurrent.thread(name = "ost-watch") {
                val ok = Util.isServerReachable(t.baseUrl)
                root.post {
                    probing = false
                    if (round != watchRound) return@post
                    misses = if (ok) 0 else misses + 1
                    if (misses >= WATCH_MISSES) onServerLost() // stop() desde la pestaña corta la vigilancia
                }
            }
        }
        root.postDelayed(watchTick, WATCH_MS)
    }

    /** App en segundo plano u otra pestaña: deja de comprobar el servidor (sin red ni hilos de fondo). */
    fun pauseWatch() {
        watchRound++ // descarta la comprobación que esté en curso
        root.removeCallbacks(watchTick)
    }

    /** Al volver a verse la prueba local: retoma las comprobaciones desde cero. */
    fun resumeWatch() {
        if (target !is Target.Local) return
        pauseWatch()
        misses = 0
        watchServer()
    }

    private fun load(autoRun: Boolean) {
        val t = target ?: return
        finished = false
        isRunning = false
        if (t == Target.Internet && !Util.hasInternet(activity)) {
            showError(activity.getString(R.string.error_no_internet))
            return
        }
        error.visibility = View.GONE
        web.visibility = View.VISIBLE
        loading.visibility = View.VISIBLE
        val page = when (t) {
            Target.Internet -> LocalWeb.INTERNET_URL
            is Target.Local -> "${t.baseUrl}/"
        }
        web.loadUrl(if (autoRun) "$page?Run" else page)
    }

    private fun showError(detail: String) {
        loading.visibility = View.GONE
        web.stopLoading()
        web.visibility = View.INVISIBLE
        errorDetail.text = detail
        error.visibility = View.VISIBLE
    }

    fun webHasFocus() = web.hasFocus()

    /** El botón "Cambiar servidor", si se ve (solo en la prueba local). */
    fun changeButton(): View? = change.takeIf { it.isShown }

    fun changeHasFocus() = change.hasFocus()

    /** La página (el botón redondo del medidor), para devolverle el foco del control remoto. */
    fun page(): View = web

    /** Igual que pulsar el botón de la página: iniciar, detener (si está en curso) o repetir. */
    fun startTest() {
        when {
            finished -> runAgain()
            isRunning -> stopTest()
            else -> {
                // Se marca en curso ya, sin esperar el aviso de la página: así Atrás justo después
                // también la detiene.
                isRunning = true
                web.evaluateJavascript(PageTweaks.PRESS_ENTER, null)
            }
        }
    }

    /** Detiene la prueba en curso: la página vuelve a su estado inicial ("Iniciar prueba"). */
    fun stopTest() = load(autoRun = false)

    /** Al salir de la app o cambiar de pestaña: una prueba en curso no sigue gastando datos a escondidas. */
    fun stopIfRunning() {
        if (isRunning) stopTest()
    }

    /** Recarga la página e inicia la prueba de nuevo. */
    fun runAgain() {
        load(autoRun = true)
    }

    /** Detiene cualquier prueba en curso (al volver a la lista de servidores). */
    fun stop() {
        isRunning = false
        target = null
        misses = 0
        watchRound++
        root.removeCallbacks(watchTick)
        web.stopLoading()
        web.loadUrl("about:blank")
    }

    fun defaultFocus(): View = if (error.visibility == View.VISIBLE) retry else web

    fun destroy() {
        root.removeCallbacks(watchTick)
        web.stopLoading()
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.destroy()
    }

    private companion object {
        const val WATCH_MS = 3000L
        const val WATCH_MISSES = 2
    }
}
