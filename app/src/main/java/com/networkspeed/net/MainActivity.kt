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
 * Main screen with four tabs:
 *  1. Internet: internet speed test (OpenSpeedTest engine + Cloudflare servers).
 *  2. Server: this device serves the test to the other devices on the network.
 *  3. Devices: test against another device/server on the local network.
 *  4. About: version, licenses and credits.
 *
 * Phone: logo centered below the camera and the tab bar at the bottom (layout/activity_main.xml).
 * TV: tab bar on top, with the logo on the right (layout-television/). See NavBar.kt.
 */
class MainActivity : Activity() {

    private lateinit var tabs: List<Tab>
    private lateinit var navBar: NavBar
    private lateinit var navItems: List<View>
    private var current = -1
    private var resumed = false
    private var isTv = false
    private var nightMode = 0

    // The chosen theme (light or dark) is applied by changing the configuration's night mode before
    // loading resources. In automatic it isn't touched and the system's applies.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppTheme.override(newBase, Util.isTv(newBase))?.let { applyOverrideConfiguration(it) }
    }

    // The app handles uiMode changes itself (manifest): in automatic, if the system switches from
    // light to dark (or the other way around) the screen is recreated with the new colors.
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
                // On TV, OK on a tab enters its content.
                if (isTv) tabs[index].defaultFocus().requestFocus()
            }
        }
        // On TV the tab that has focus is the open one: it changes just by moving along the
        // bar (Left/Right). It only counts if focus was already on the bar: if it arrives from the
        // content (Up) or because Android relocated it when a view was hidden, the tab doesn't change.
        if (isTv) {
            window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { oldFocus, newFocus ->
                navBar.onFocusChanged()
                val index = navItems.indexOf(newFocus)
                when {
                    index < 0 -> Unit
                    oldFocus in navItems -> select(index)
                    // When entering the bar from outside, focus goes to the current tab (not the nearest one).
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
     * Phone: About already has the logo and the name, so the ones on top are removed and the
     * tab also uses that space (so its content fits without scrolling). The theme button is
     * moved down as much as the content moves up, so it stays put. On TV the bar logo stays.
     */
    private fun showBrand(show: Boolean) {
        val brand = findViewById<View>(R.id.brand)
        val themeButton = findViewById<View?>(R.id.themeButton)
        if (show) {
            themeButton?.translationY = 0f
        } else {
            // Logo height with its margins; measured here in case it hasn't been drawn yet (app opened on About).
            brand.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val lp = brand.layoutParams as android.view.ViewGroup.MarginLayoutParams
            themeButton?.translationY = (brand.measuredHeight + lp.topMargin + lp.bottomMargin).toFloat()
        }
        brand.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * Tab change like Android TV tabs: the content slides left
     * or right depending on which way the tab moved. The old one leaves and the new one comes in from the
     * other side, with a fade. TV only; on the phone, and when the app opens, it changes without animation.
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

    /** Phone: the theme button switches to automatic, light or dark and recreates the screen. */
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

    // --- Remote control ---------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Before Android 13 there's no OnBackInvokedDispatcher: Back arrives as a key. From Android 13 on
        // the registerBackHandler() callback handles it (enabled in the manifest with
        // android:enableOnBackInvokedCallback="true"; without it, Android 13–15 closed the app).
        if (Build.VERSION.SDK_INT < 33 && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
            return true
        }
        if (isTv && tabs[current].onKey(event)) return true
        val test = tabs[current].speedTest
        val down = event.action == KeyEvent.ACTION_DOWN
        // TV, on "Change server" (local test, bottom right): Left or Up go back to the
        // page's button (Back goes to the tab, see handleBack). It is reached with Right or Down from the page (see below).
        if (isTv && test != null && test.changeHasFocus()) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) moveFocus(test.page(), View.FOCUS_UP)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> return true
            }
        }
        // Same keys in both tests (Internet and Devices) while the page has focus.
        if (test != null && test.webHasFocus()) {
            when (event.keyCode) {
                // Right or Down: to "Change server" (below the page) if there is one. The page doesn't use
                // Left/Right.
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val change = test.changeButton()
                    if (down && change != null) moveFocus(change, View.FOCUS_DOWN)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> return true
                // Up: on TV, to the tab bar.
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
     * TV: the tab bar is on top.
     *  - On the bar, Left/Right switch tabs (without wrapping around at the ends), Down
     *    always enters the tab's main element and Up does nothing.
     *  - In the content, Up from the top edge always goes back to the current tab (not to the
     *    nearest one on screen). Down, Left and Right at the edge don't move focus out.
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
        // In a text field, Left/Right move the cursor.
        if (focused is android.widget.EditText && (dir == View.FOCUS_LEFT || dir == View.FOCUS_RIGHT)) return false
        val next = focused.focusSearch(dir)
        // There is something else in the content in that direction: navigate normally.
        if (next != null && next !in navItems) return false
        // No more elements, but the page can still scroll: let it scroll.
        if ((dir == View.FOCUS_UP || dir == View.FOCUS_DOWN) &&
            scrollableAncestor(focused, if (dir == View.FOCUS_UP) -1 else 1)
        ) return false
        // Top edge: to the current tab. At the other edges focus stays where it is.
        if (dir == View.FOCUS_UP && down) moveFocus(navItems[current], View.FOCUS_UP)
        return true
    }

    /** true if some container of [view] (ScrollView) can still scroll in that direction. */
    private fun scrollableAncestor(view: View, direction: Int): Boolean {
        var p = view.parent
        while (p is View) {
            if (p is android.widget.ScrollView && p.canScrollVertically(direction)) return true
            p = p.parent
        }
        return false
    }

    /**
     * Back.
     *  - If a test is running, it stops it (on TV and phone).
     *  - TV: from the content it goes back to the current tab on the bar; from the bar it exits the app.
     *  - Phone: closes the open local test (back to the list); otherwise it goes to the
     *    Internet tab; and from Internet it exits.
     */
    private fun handleBack() {
        // With a test running, Back stops it first.
        tabs[current].speedTest?.takeIf { it.isRunning }?.let {
            it.stopTest()
            return
        }
        // TV: from the content (also from "Change server"), to the bar's tab; from the
        // bar, to Internet; from Internet on the bar, exit the app.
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


    // --- Edge-to-edge screen ----------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun drawEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        // Draw behind the camera cutout. SHORT_EDGES is deprecated from Android 15 on (Google Play
        // flags it), so ALWAYS is used where it exists (Android 11+); the insets keep content clear.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /**
     * Applies the insets of the status bar, the camera (notch/hole) and the navigation bar.
     * This way the logo sits centered right below the camera on any phone model.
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
                // Keyboard open: the tab bar is hidden and the content sits above the keyboard.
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

    /** [left, top, right, bottom] of system bars + camera cutout, and keyboard height. */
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
     * Moves focus in code as if with the arrows: Android only plays a sound for the moves
     * it makes itself, so the same navigation sound is played here.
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
