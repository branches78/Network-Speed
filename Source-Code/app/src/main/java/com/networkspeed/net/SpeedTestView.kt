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
 * The speed test, the same for the internet and the local network (layout/view_speedtest.xml):
 * the OpenSpeedTest page bundled in the app, with the app's UI on top ("Start test" /
 * "Stop test" / "Run test again", with the server below the qualities) and an error screen.
 * The local test also has a "Change server" button over the page, at the bottom edge.
 *
 * The APK's page is always shown, even if the local server has another version: for a
 * network server its address is loaded, but the page and its files are served from the APK;
 * only the measurements (/downloading and /upload) go to the server. This avoids CORS problems.
 *
 * In the local test, every [WATCH_MS] it checks whether the server still responds; if it stops
 * responding, [onServerLost] is called to close the test ([watchServer]).
 *
 * @param onChangeServer if not null, the "Change server" button is shown.
 * @param onServerLost the local server stopped responding (the tab goes back to the list).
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

    /** "Server: …": the page asks for it (OSTApp.serverLabel) and shows it below the qualities. */
    @Volatile
    private var serverText = ""

    var target: Target? = null
        private set
    private var finished = false

    /** true while a test is running (between "Start test" and the end). */
    var isRunning = false
        private set

    /** Consecutive checks in which the local server didn't respond. */
    private var misses = 0
    /** A check is in progress: no other one starts until it answers (on a slow network it takes ~3 s). */
    private var probing = false
    private var watchRound = 0
    private val watchTick = Runnable { watchServer() }

    init {
        configureWebView()
        retry.setOnClickListener { load(autoRun = false) }
        if (onChangeServer != null) {
            change.visibility = View.VISIBLE
            change.setOnClickListener { onChangeServer() }
            // The app isn't recreated when the phone rotates: the button is repositioned whenever the size changes.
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
            // The page doesn't need to read device files or other apps' content.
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
                // Only normal web links open outside; no intent://, market://, etc.
                val scheme = request.url.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") return true
                try { // external links: outside the app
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

    /** Same scheme, host and port (another port on the same host is another page: it opens outside). */
    private fun sameOrigin(a: Uri, b: Uri): Boolean {
        fun port(u: Uri) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
        return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && port(a) == port(b)
    }

    /**
     * "Change server" sits over the page, without taking height from it. Portrait (phone): centered at the bottom,
     * where the page leaves free space. Landscape (TV or rotated phone): the page takes the full
     * height and the button would cover its text, so it goes to the bottom-right corner.
     */
    private fun placeChangeButton(width: Int, height: Int) {
        val wide = width > height
        val lp = change.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.BOTTOM or (if (wide) Gravity.END else Gravity.CENTER_HORIZONTAL)
        val end = if (wide) activity.resources.getDimensionPixelSize(R.dimen.st_change_margin) else 0
        if (lp.gravity == gravity && lp.marginEnd == end) return
        lp.gravity = gravity
        lp.marginEnd = end
        // We're inside a layout pass: the change is applied on the next one.
        change.post { change.layoutParams = lp }
    }

    /** Shows the test against [t] (without starting it: it waits for "Start test"). */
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
     * Local test: checks in the background whether the server responds. After [WATCH_MISSES] failures
     * in a row (so a momentary drop doesn't close it) it calls [onServerLost]. It doesn't check
     * during a test (the engine itself reports failures) or while the view is hidden, and it stops completely
     * with the app in the background or on another tab ([pauseWatch]).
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
                    if (misses >= WATCH_MISSES) onServerLost() // stop() from the tab ends the watch
                }
            }
        }
        root.postDelayed(watchTick, WATCH_MS)
    }

    /** App in the background or another tab: stops checking the server (no network or background threads). */
    fun pauseWatch() {
        watchRound++ // discards the check in progress
        root.removeCallbacks(watchTick)
    }

    /** When the local test is visible again: restarts the checks from zero. */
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

    /** The "Change server" button, if visible (local test only). */
    fun changeButton(): View? = change.takeIf { it.isShown }

    fun changeHasFocus() = change.hasFocus()

    /** The page (the gauge's round button), to give remote-control focus back to it. */
    fun page(): View = web

    /** Same as pressing the page's button: start, stop (if running) or repeat. */
    fun startTest() {
        when {
            finished -> runAgain()
            isRunning -> stopTest()
            else -> {
                // Marked as running right away, without waiting for the page's callback: that way Back right after
                // also stops it.
                isRunning = true
                web.evaluateJavascript(PageTweaks.PRESS_ENTER, null)
            }
        }
    }

    /** Stops the running test: the page goes back to its initial state ("Start test"). */
    fun stopTest() = load(autoRun = false)

    /** When leaving the app or switching tabs: a running test doesn't keep using data in the background. */
    fun stopIfRunning() {
        if (isRunning) stopTest()
    }

    /** Reloads the page and starts the test again. */
    fun runAgain() {
        load(autoRun = true)
    }

    /** Stops any running test (when going back to the server list). */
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
