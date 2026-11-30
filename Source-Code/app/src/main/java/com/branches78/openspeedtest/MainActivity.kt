package com.branches78.openspeedtest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/**
 * Pantalla principal con tres pestañas:
 *  1. Internet: prueba de velocidad de internet (motor OpenSpeedTest + servidores de Cloudflare).
 *  2. Servidor: este dispositivo sirve la prueba a los demás equipos de la red.
 *  3. Dispositivos: medir contra otro dispositivo/servidor de la red local.
 *
 * Teléfono: logo centrado bajo la cámara y barra de pestañas abajo (layout/activity_main.xml).
 * TV: riel lateral con las pestañas centradas y el logo abajo a la izquierda (layout-television/).
 */
class MainActivity : Activity() {

    private lateinit var tabs: List<Tab>
    private lateinit var navItems: List<TextView>
    private var current = -1
    private var resumed = false
    private var isTv = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTv = Util.isTv(this)
        drawEdgeToEdge()
        setContentView(R.layout.activity_main)
        applySystemInsets()

        tabs = listOf(
            InternetTab(this, findViewById(R.id.tabInternet)),
            ServerTab(this, findViewById(R.id.tabServer)),
            DevicesTab(this, findViewById(R.id.tabDevices)),
        )
        navItems = listOf(findViewById(R.id.navInternet), findViewById(R.id.navServer), findViewById(R.id.navDevices))
        navItems.forEachIndexed { index, item ->
            item.setOnClickListener {
                select(index)
                // En TV, OK sobre una pestaña entra en su contenido.
                if (isTv) tabs[index].defaultFocus().requestFocus()
            }
        }
        // En TV la pestaña cambia con solo moverse por el riel (Arriba/Abajo, como en las apps de TV).
        // Solo cuenta si el foco ya estaba en el riel: si llega desde el contenido (Izquierda) o porque
        // Android lo reubicó al ocultarse una vista, no se cambia de pestaña.
        if (isTv) {
            window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { oldFocus, newFocus ->
                val index = navItems.indexOf(newFocus)
                when {
                    index < 0 -> Unit
                    oldFocus in navItems -> select(index)
                    // Al entrar al riel desde fuera, el foco va a la pestaña actual (no a la más cercana).
                    index != current -> navItems[current].post { navItems[current].requestFocus() }
                }
            }
        }

        select(savedInstanceState?.getInt(KEY_TAB) ?: intent.getIntExtra(EXTRA_TAB, TAB_INTERNET))
        if (isTv) navItems[current].requestFocus()
        registerBackHandler()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) select(intent.getIntExtra(EXTRA_TAB, TAB_INTERNET))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, current)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        tabs[current].onShow()
    }

    override fun onPause() {
        tabs[current].onHide()
        resumed = false
        super.onPause()
    }

    override fun onDestroy() {
        tabs.forEach { it.onDestroy() }
        super.onDestroy()
    }

    private fun select(index: Int) {
        val target = index.coerceIn(tabs.indices)
        if (target == current) return
        if (current >= 0 && resumed) tabs[current].onHide()
        current = target
        tabs.forEachIndexed { i, tab -> tab.root.visibility = if (i == target) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { i, item -> item.isSelected = i == target }
        if (resumed) tabs[target].onShow()
    }

    // --- Control remoto ---------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Antes de Android 13 no hay OnBackInvokedDispatcher: Atrás llega como tecla. Desde Android 13
        // lo atiende el callback de registerBackHandler() (activado en el manifiesto con
        // android:enableOnBackInvokedCallback="true"; sin eso, Android 13–15 cerraba la app).
        if (Build.VERSION.SDK_INT < 33 && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
            return true
        }
        if (isTv && tabs[current].onKey(event)) return true
        if (isTv && moveBetweenRailAndContent(event)) return true
        // Mismas teclas en las dos pruebas (Internet y Dispositivos) mientras la página tiene el foco.
        val test = tabs[current].speedTest
        if (test != null && test.webHasFocus()) {
            when (event.keyCode) {
                // La página no usa las flechas: izquierda vuelve al menú de pestañas.
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) moveFocus(navItems[current], View.FOCUS_LEFT)
                    return true
                }
                // Arriba: al botón "Cambiar servidor", si lo hay.
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) test.headerButton()?.let { moveFocus(it, View.FOCUS_UP) }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.action == KeyEvent.ACTION_UP) test.startTest()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (event.action == KeyEvent.ACTION_UP) test.runAgain()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * TV: Derecha desde el riel entra siempre al elemento principal de la pestaña, e Izquierda desde
     * el contenido vuelve siempre al botón de la pestaña actual (no al que quede más cerca en pantalla).
     * Arriba/Abajo en el borde superior o inferior del contenido no sacan el foco hacia el riel.
     */
    private fun moveBetweenRailAndContent(event: KeyEvent): Boolean {
        val focused = currentFocus ?: return false
        val inNav = focused in navItems
        when (event.keyCode) {
            // Riel: en la primera pestaña Arriba se queda ahí, y en la última Abajo también.
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (inNav) {
                val i = navItems.indexOf(focused)
                val up = event.keyCode == KeyEvent.KEYCODE_DPAD_UP
                if ((up && i == 0) || (!up && i == navItems.lastIndex)) return true
                return false
            } else {
                val dir = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN
                val next = focused.focusSearch(dir)
                // Hay algo más en el contenido en esa dirección: se navega normal.
                if (next != null && next !in navItems) return false
                // Sin más elementos, pero la página aún se puede desplazar: que la desplace.
                if (scrollableAncestor(focused, if (dir == View.FOCUS_UP) -1 else 1)) return false
                // Borde del contenido: el foco se queda donde está.
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (inNav) {
                if (event.action == KeyEvent.ACTION_DOWN) moveFocus(tabs[current].defaultFocus(), View.FOCUS_RIGHT)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!inNav) {
                // En un campo de texto, Izquierda mueve el cursor hasta llegar al principio.
                if (focused is android.widget.EditText && focused.selectionStart > 0) return false
                val next = focused.focusSearch(View.FOCUS_LEFT)
                // Si a la izquierda queda otro elemento del contenido, se navega normal.
                if (next != null && next !in navItems) return false
                if (event.action == KeyEvent.ACTION_DOWN) moveFocus(navItems[current], View.FOCUS_LEFT)
                return true
            }
        }
        return false
    }

    /** true si algún contenedor de [view] (ScrollView) todavía puede desplazarse en esa dirección. */
    private fun scrollableAncestor(view: View, direction: Int): Boolean {
        var p = view.parent
        while (p is View) {
            if (p is android.widget.ScrollView && p.canScrollVertically(direction)) return true
            p = p.parent
        }
        return false
    }

    /**
     * Atrás.
     *  - Si hay una prueba en curso, la detiene (en TV y teléfono).
     *  - TV: desde el contenido vuelve al botón de la pestaña actual; desde el riel sale de la app.
     *  - Teléfono: cierra la prueba local abierta (vuelve a la lista); si no, va a la pestaña
     *    Internet; y desde Internet sale.
     */
    private fun handleBack() {
        // Con una prueba en curso, Atrás primero la detiene.
        tabs[current].speedTest?.takeIf { it.isRunning }?.let {
            it.stopTest()
            return
        }
        if (isTv) {
            if (navItems.any { it.hasFocus() }) finish() else navItems[current].requestFocus()
            return
        }
        when {
            tabs[current].onBack() -> Unit
            current != TAB_INTERNET -> select(TAB_INTERNET)
            else -> finish()
        }
    }

    private fun registerBackHandler() {
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
    }


    // --- Pantalla de borde a borde ----------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun drawEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /**
     * Aplica los márgenes de la barra de estado, la cámara (notch/agujero) y la barra de navegación.
     * Así el logo queda centrado justo debajo de la cámara en cualquier modelo de teléfono.
     */
    private fun applySystemInsets() {
        val root = findViewById<View>(R.id.root)
        val nav = findViewById<View>(R.id.nav)
        val navBottom = nav.paddingBottom
        root.setOnApplyWindowInsetsListener { v, insets ->
            val (bars, ime) = systemAndImeInsets(insets)
            if (isTv) {
                v.setPadding(bars[0], bars[1], bars[2], bars[3])
            } else if (ime > bars[3]) {
                // Teclado abierto: se oculta la barra de pestañas y el contenido queda sobre el teclado.
                nav.visibility = View.GONE
                v.setPadding(bars[0], bars[1], bars[2], ime)
            } else {
                nav.visibility = View.VISIBLE
                v.setPadding(bars[0], bars[1], bars[2], 0)
                nav.setPadding(nav.paddingLeft, nav.paddingTop, nav.paddingRight, navBottom + bars[3])
            }
            insets
        }
        root.requestApplyInsets()
    }

    /** [izq, arriba, der, abajo] de barras del sistema + recorte de cámara, y alto del teclado. */
    @Suppress("DEPRECATION")
    private fun systemAndImeInsets(insets: WindowInsets): Pair<IntArray, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            intArrayOf(b.left, b.top, b.right, b.bottom) to insets.getInsets(WindowInsets.Type.ime()).bottom
        } else {
            intArrayOf(
                insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.stableInsetBottom,
            ) to insets.systemWindowInsetBottom
        }
    }

    /** Lleva el foco del control remoto al botón de la pestaña actual (riel de la TV), con sonido. */
    fun focusCurrentTab() {
        moveFocus(navItems[current], View.FOCUS_LEFT)
    }

    /**
     * Mueve el foco por código como si fuera con las flechas: Android solo suena en los movimientos
     * que hace él, así que aquí se reproduce el mismo sonido de navegación.
     */
    fun moveFocus(target: View, direction: Int) {
        if (target.hasFocus() || !target.requestFocus()) return
        val sound = when (direction) {
            View.FOCUS_LEFT -> SoundEffectConstants.NAVIGATION_LEFT
            View.FOCUS_RIGHT -> SoundEffectConstants.NAVIGATION_RIGHT
            View.FOCUS_UP -> SoundEffectConstants.NAVIGATION_UP
            else -> SoundEffectConstants.NAVIGATION_DOWN
        }
        target.playSoundEffect(sound)
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_INTERNET = 0
        const val TAB_SERVER = 1
        private const val KEY_TAB = "tab"
    }
}
