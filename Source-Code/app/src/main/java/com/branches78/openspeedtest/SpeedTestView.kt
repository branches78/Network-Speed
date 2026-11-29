package com.branches78.openspeedtest

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView

/**
 * La prueba de velocidad, igual para internet y para la red local (layout/view_speedtest.xml):
 * la página de OpenSpeedTest incluida en la app ("Iniciar prueba" / "Detener prueba" / "Repetir
 * prueba", con el servidor debajo de la tarjeta de ping), aviso de teclas en TV y pantalla de error.
 * En la prueba local hay además una franja arriba con "Cambiar servidor".
 *
 * Siempre se muestra la página del APK, aunque el servidor local tenga otra versión: para un
 * servidor de la red se carga su dirección, pero la página y sus archivos se responden desde el APK;
 * solo las mediciones (/downloading y /upload) van al servidor. Así no hay problemas de CORS.
 *
 * @param onChangeServer si no es null, se muestra el botón "Cambiar servidor".
 */
class SpeedTestView(
    private val activity: MainActivity,
    val root: View,
    onChangeServer: (() -> Unit)?,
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
    private val hint: TextView = root.findViewById(R.id.stHint)
    private val change: Button = root.findViewById(R.id.stChange)

    /** "Servidor: …": lo pide la página (OSTApp.serverLabel) y lo dibuja bajo la tarjeta de ping. */
    @Volatile
    private var serverText = ""

    var target: Target? = null
        private set
    private var finished = false

    /** true mientras hay una prueba en curso (entre "Iniciar prueba" y el final). */
    var isRunning = false
        private set

    init {
        configureWebView()
        if (Util.isTv(activity)) hint.visibility = View.INVISIBLE
        retry.setOnClickListener { load(autoRun = false) }
        if (onChangeServer != null) {
            // La franja de arriba solo existe para "Cambiar servidor" (prueba local).
            root.findViewById<View>(R.id.stHeader).visibility = View.VISIBLE
            change.setOnClickListener { onChangeServer() }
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
        load(autoRun = false)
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

    /** Muestra el aviso de teclas del control remoto (solo TV) y lo desvanece tras unos segundos. */
    fun showRemoteHint() {
        if (!Util.isTv(activity)) return
        hint.animate().cancel()
        hint.alpha = 1f
        hint.visibility = View.VISIBLE
        hint.animate().alpha(0f).setStartDelay(8000).setDuration(600).start()
    }

    fun webHasFocus() = web.hasFocus()

    /** Lleva el foco al botón "Cambiar servidor" (si existe). */
    fun focusHeader() {
        if (change.isShown) change.requestFocus()
    }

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
    fun runAgain() = load(autoRun = true)

    /** Detiene cualquier prueba en curso (al volver a la lista de servidores). */
    fun stop() {
        isRunning = false
        target = null
        web.stopLoading()
        web.loadUrl("about:blank")
    }

    fun defaultFocus(): View = if (error.visibility == View.VISIBLE) retry else web

    fun destroy() {
        web.stopLoading()
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.destroy()
    }
}
