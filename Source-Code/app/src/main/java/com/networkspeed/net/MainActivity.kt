package com.networkspeed.net

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.Toast
import android.view.animation.DecelerateInterpolator
import android.window.OnBackInvokedDispatcher

/**
 * Pantalla principal con cuatro pestañas:
 *  1. Internet: prueba de velocidad de internet (motor OpenSpeedTest + servidores de Cloudflare).
 *  2. Servidor: este dispositivo sirve la prueba a los demás equipos de la red.
 *  3. Dispositivos: medir contra otro dispositivo/servidor de la red local.
 *  4. Acerca de: versión, licencias y créditos.
 *
 * Teléfono: logo centrado bajo la cámara y barra de pestañas abajo (layout/activity_main.xml).
 * TV: barra de pestañas arriba, con el logo a la derecha (layout-television/). Ver NavBar.kt.
 */
class MainActivity : Activity() {

    private lateinit var tabs: List<Tab>
    private lateinit var navBar: NavBar
    private lateinit var navItems: List<View>
    private var current = -1
    private var resumed = false
    private var isTv = false
    private var nightMode = 0

    // El tema elegido (claro u oscuro) se aplica cambiando el modo noche de la configuración antes de
    // cargar recursos. En automático no se toca y vale el del sistema.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppTheme.override(newBase, Util.isTv(newBase))?.let { applyOverrideConfiguration(it) }
    }

    // La app maneja ella misma los cambios de uiMode (manifiesto): en automático, si el sistema pasa de
    // claro a oscuro (o al revés) se vuelve a crear la pantalla con los colores nuevos.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (!isTv && night != nightMode && AppTheme.get(this) == AppTheme.AUTO) recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTv = Util.isTv(this)
        drawEdgeToEdge()
        PageColors.load(this)
        setContentView(R.layout.activity_main)
        AppFont.apply(findViewById(R.id.root))
        applySystemInsets()
        nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        setUpThemeButton()

        tabs = listOf(
            InternetTab(this, findViewById(R.id.tabInternet)),
            ServerTab(this, findViewById(R.id.tabServer)),
            DevicesTab(this, findViewById(R.id.tabDevices)),
            AboutTab(this, findViewById(R.id.tabAbout)),
        )
        navBar = NavBar.create(this, APP_TABS, isTv)
        navItems = navBar.items
        navItems.forEachIndexed { index, item ->
            item.setOnClickListener {
                select(index)
                // En TV, OK sobre una pestaña entra en su contenido.
                if (isTv) tabs[index].defaultFocus().requestFocus()
            }
        }
        // En TV la pestaña que tiene el control es la que queda abierta: cambia con solo moverse por la
        // barra (Izquierda/Derecha). Solo cuenta si el foco ya estaba en la barra: si llega desde el
        // contenido (Arriba) o porque Android lo reubicó al ocultarse una vista, no cambia de pestaña.
        if (isTv) {
            window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { oldFocus, newFocus ->
                navBar.onFocusChanged()
                val index = navItems.indexOf(newFocus)
                when {
                    index < 0 -> Unit
                    oldFocus in navItems -> select(index)
                    // Al entrar a la barra desde fuera, el foco va a la pestaña actual (no a la más cercana).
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
        val previous = current
        current = target
        slideTo(previous, target)
        if (!isTv) showBrand(target != TAB_ABOUT)
        navBar.setSelected(target)
        if (resumed) tabs[target].onShow()
    }

    /**
     * Teléfono: en Acerca de ya están el logo y el nombre, así que se quitan los de arriba y la
     * pestaña usa también ese espacio (así su contenido cabe sin desplazarse). El botón de tema se
     * baja lo mismo que sube el contenido, para que no se mueva. En la TV el logo de la barra se queda.
     */
    private fun showBrand(show: Boolean) {
        val brand = findViewById<View>(R.id.brand)
        val themeButton = findViewById<View?>(R.id.themeButton)
        if (show) {
            themeButton?.translationY = 0f
        } else {
            // Alto del logo con sus márgenes; se mide aquí por si aún no se ha dibujado (app abierta en Acerca de).
            brand.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val lp = brand.layoutParams as android.view.ViewGroup.MarginLayoutParams
            themeButton?.translationY = (brand.measuredHeight + lp.topMargin + lp.bottomMargin).toFloat()
        }
        brand.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * Cambio de pestaña como en las pestañas de Android TV: el contenido se desliza hacia la izquierda
     * o la derecha según hacia dónde se movió la pestaña. La anterior sale y la nueva entra desde el
     * otro lado, con un desvanecido. Solo en la TV; en el teléfono, y al abrir la app, cambia sin animación.
     */
    private fun slideTo(from: Int, to: Int) {
        tabs.forEachIndexed { i, tab ->
            tab.root.animate().cancel()
            tab.root.translationX = 0f
            tab.root.alpha = 1f
            tab.root.visibility = if (i == to) View.VISIBLE else View.GONE
        }
        if (from < 0 || !isTv) return
        val dir = if (to > from) 1 else -1
        val distance = findViewById<View>(R.id.content).width * SLIDE_FRACTION
        val old = tabs[from].root
        old.visibility = View.VISIBLE
        old.animate().translationX(-dir * distance).alpha(0f).setDuration(SLIDE_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (current != from) old.visibility = View.GONE
                old.translationX = 0f
                old.alpha = 1f
            }.start()
        val new = tabs[to].root
        new.translationX = dir * distance
        new.alpha = 0f
        new.animate().translationX(0f).alpha(1f).setDuration(SLIDE_MS)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    /** Teléfono: el botón de tema pasa a automático, claro u oscuro y vuelve a crear la pantalla. */
    private fun setUpThemeButton() {
        val button = findViewById<ImageButton?>(R.id.themeButton) ?: return
        fun show(mode: Int) {
            button.setImageResource(AppTheme.icon(mode))
            button.contentDescription = getString(AppTheme.label(mode))
            button.tooltipText = button.contentDescription
        }
        show(AppTheme.get(this))
        button.setOnClickListener {
            val mode = AppTheme.cycle(this)
            show(mode)
            Toast.makeText(this, AppTheme.label(mode), Toast.LENGTH_SHORT).show()
            recreate()
        }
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
        val test = tabs[current].speedTest
        val down = event.action == KeyEvent.ACTION_DOWN
        // TV, en "Cambiar servidor" (prueba local, abajo a la derecha): Izquierda o Arriba vuelven al
        // botón de la página (Atrás va a la pestaña, ver handleBack). Se llega con Derecha o Abajo desde la página (ver abajo).
        if (isTv && test != null && test.changeHasFocus()) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) moveFocus(test.page(), View.FOCUS_UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> return true
            }
        }
        // Mismas teclas en las dos pruebas (Internet y Dispositivos) mientras la página tiene el foco.
        if (test != null && test.webHasFocus()) {
            when (event.keyCode) {
                // Derecha o Abajo: a "Cambiar servidor" (debajo de la página) si lo hay. La página no usa
                // Izquierda/Derecha.
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val change = test.changeButton()
                    if (down && change != null) moveFocus(change, View.FOCUS_DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> return true
                // Arriba: en TV, a la barra de pestañas.
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down && isTv) moveFocus(navItems[current], View.FOCUS_UP)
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
        if (isTv && moveBetweenBarAndContent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /**
     * TV: la barra de pestañas está arriba.
     *  - En la barra, Izquierda/Derecha cambian de pestaña (sin dar la vuelta en los extremos), Abajo
     *    entra siempre al elemento principal de la pestaña y Arriba no hace nada.
     *  - En el contenido, Arriba desde el borde superior vuelve siempre a la pestaña actual (no a la
     *    que quede más cerca en pantalla). Abajo, Izquierda y Derecha en el borde no sacan el foco.
     */
    private fun moveBetweenBarAndContent(event: KeyEvent): Boolean {
        val focused = currentFocus ?: return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val i = navItems.indexOf(focused)
        if (i >= 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down && i > 0) moveFocus(navItems[i - 1], View.FOCUS_LEFT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down && i < navItems.lastIndex) moveFocus(navItems[i + 1], View.FOCUS_RIGHT)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) moveFocus(tabs[current].defaultFocus(), View.FOCUS_DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> return true
            }
            return false
        }
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return false
        }
        // En un campo de texto, Izquierda/Derecha mueven el cursor.
        if (focused is android.widget.EditText && (dir == View.FOCUS_LEFT || dir == View.FOCUS_RIGHT)) return false
        val next = focused.focusSearch(dir)
        // Hay algo más en el contenido en esa dirección: se navega normal.
        if (next != null && next !in navItems) return false
        // Sin más elementos, pero la página aún se puede desplazar: que la desplace.
        if ((dir == View.FOCUS_UP || dir == View.FOCUS_DOWN) &&
            scrollableAncestor(focused, if (dir == View.FOCUS_UP) -1 else 1)
        ) return false
        // Borde superior: a la pestaña actual. En los demás bordes el foco se queda donde está.
        if (dir == View.FOCUS_UP && down) moveFocus(navItems[current], View.FOCUS_UP)
        return true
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
     *  - TV: desde el contenido vuelve a la pestaña actual de la barra; desde la barra sale de la app.
     *  - Teléfono: cierra la prueba local abierta (vuelve a la lista); si no, va a la pestaña
     *    Internet; y desde Internet sale.
     */
    private fun handleBack() {
        // Con una prueba en curso, Atrás primero la detiene.
        tabs[current].speedTest?.takeIf { it.isRunning }?.let {
            it.stopTest()
            return
        }
        // TV: desde el contenido (también desde "Cambiar servidor"), a la pestaña de la barra; desde la
        // barra, a Internet; desde Internet en la barra, sale de la app.
        if (isTv) {
            when {
                navItems.none { it.hasFocus() } -> navItems[current].requestFocus()
                current != TAB_INTERNET -> {
                    select(TAB_INTERNET)
                    navItems[TAB_INTERNET].requestFocus()
                }
                else -> finish()
            }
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
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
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
        const val TAB_ABOUT = 3
        private const val SLIDE_MS = 250L
        private const val SLIDE_FRACTION = 0.25f
        private const val KEY_TAB = "tab"
    }
}
