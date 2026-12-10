package com.networkspeed.net

import android.app.AlertDialog
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** A tab of the main screen. onShow/onHide are called when it is shown/hidden or the app is paused. */
abstract class Tab(protected val activity: MainActivity, val root: View) {
    open fun onShow() {}
    open fun onHide() {}
    open fun onDestroy() {}

    /** View that takes remote-control focus when entering the tab. */
    abstract fun defaultFocus(): View

    /** Speed test visible in the tab (for the remote-control keys), or null. */
    open val speedTest: SpeedTestView? get() = null

    /** Back inside the tab. true if it consumed it. */
    open fun onBack(): Boolean = false

    /** The tab's own remote-control keys (TV only). true if it consumed the key. */
    open fun onKey(event: KeyEvent): Boolean = false
}

// --- 1. Internet ------------------------------------------------------------------------------------

class InternetTab(activity: MainActivity, root: View) : Tab(activity, root) {

    private val test = SpeedTestView(activity, root, onChangeServer = null)

    override val speedTest: SpeedTestView get() = test

    override fun onShow() {
        if (test.target == null) test.show(SpeedTestView.Target.Internet)
    }

    override fun onHide() = test.stopIfRunning()

    override fun defaultFocus(): View = test.defaultFocus()

    override fun onDestroy() = test.destroy()
}

// --- 2. Server mode --------------------------------------------------------------------------------

class ServerTab(activity: MainActivity, root: View) : Tab(activity, root) {

    private val status: TextView = root.findViewById(R.id.serverStatus)
    private val details: View = root.findViewById(R.id.serverDetails)
    private val urlList: LinearLayout = root.findViewById(R.id.urlList)
    private val stats: TextView = root.findViewById(R.id.serverStats)
    private val toggle: Button = root.findViewById(R.id.serverToggle)
    private val appHint: TextView = root.findViewById(R.id.serverAppHint)
    private var shownUrls: List<String>? = null

    init {
        val note = root.findViewById<TextView>(R.id.serverBackgroundNote)
        // The minutes come from the same setting the automatic shutdown uses.
        note.text = activity.resources.getQuantityString(
            R.plurals.server_background_note, ServerService.IDLE_MINUTES, ServerService.IDLE_MINUTES,
        )
        // On TV it doesn't fit without scrolling, and the notification it mentions is often not visible.
        if (Util.isTv(activity)) note.visibility = View.GONE

        toggle.setOnClickListener {
            if (ServerService.current != null) {
                ServerService.stop(activity)
            } else {
                activity.requestNotificationPermission()
                ServerService.start(activity)
            }
            root.postDelayed({ render() }, 150)
        }
    }

    private var ticks = 0

    private val ticker = object : Runnable {
        override fun run() {
            // Reading the device IPs costs a bit more: every 5 s is enough. The stats, every second.
            if (ticks++ % 5 == 0) ServerService.current?.refreshUrls()
            render()
            root.postDelayed(this, 1000)
        }
    }

    override fun onShow() {
        root.removeCallbacks(ticker)
        ticks = 0
        ticker.run()
    }

    override fun onHide() {
        root.removeCallbacks(ticker)
    }

    private fun render() {
        val svc = ServerService.current
        val state = svc?.state
        when {
            svc == null -> {
                val err = ServerService.lastError
                status.text = when {
                    err != null -> activity.getString(R.string.server_failed, err)
                    ServerService.stoppedForInactivity ->
                        activity.resources.getQuantityString(
                            R.plurals.server_stopped_idle, ServerService.IDLE_MINUTES, ServerService.IDLE_MINUTES,
                        )
                    else -> activity.getString(R.string.server_stopped)
                }
                status.setTextColor(activity.getColor(if (err != null) R.color.error else R.color.text_dim))
                details.visibility = View.GONE
                toggle.setText(R.string.start_server)
            }
            state is ServerService.State.Running -> {
                status.setText(R.string.server_running)
                status.setTextColor(activity.getColor(R.color.ok))
                details.visibility = View.VISIBLE
                showUrls(state.urls)
                // If it couldn't announce itself on the network, the other device has to type the address by hand.
                if (svc.advertiseFailed) {
                    appHint.setText(R.string.server_advertise_failed)
                    appHint.setTextColor(activity.getColor(R.color.error))
                } else {
                    appHint.setText(R.string.server_app_hint)
                    appHint.setTextColor(activity.getColor(R.color.text_dim))
                }
                svc.server?.let { s ->
                    stats.text = activity.getString(
                        R.string.server_stats,
                        s.activeConnections.get(),
                        Util.formatBytes(s.bytesSent.get()),
                        Util.formatBytes(s.bytesReceived.get()),
                    )
                }
                toggle.setText(R.string.stop_server)
            }
            else -> {
                status.setText(R.string.server_starting)
                status.setTextColor(activity.getColor(R.color.text_dim))
                details.visibility = View.GONE
                toggle.setText(R.string.stop_server)
            }
        }
    }

    private fun showUrls(urls: List<String>) {
        if (urls == shownUrls) return
        shownUrls = urls
        urlList.removeAllViews()
        if (urls.isEmpty()) {
            addUrlLine(activity.getString(R.string.server_no_network), small = true)
        } else {
            urls.forEach { addUrlLine(it, small = false) }
        }
    }

    private fun addUrlLine(text: String, small: Boolean) {
        urlList.addView(TextView(activity).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(activity.getColor(if (small) R.color.error else R.color.accent))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(if (small) R.dimen.body_size else R.dimen.url_size))
            typeface = AppFont.weight(500)
            setTextIsSelectable(!Util.isTv(activity))
            setPadding(0, 6, 0, 6)
        })
    }

    override fun defaultFocus(): View = toggle
}

// --- 3. Between devices ----------------------------------------------------------------------------

class DevicesTab(activity: MainActivity, root: View) : Tab(activity, root) {

    private val discoveryStatus: TextView = root.findViewById(R.id.discoveryStatus)
    private val serverList: LinearLayout = root.findViewById(R.id.discoveredList)
    private val serverInput: EditText = root.findViewById(R.id.serverInput)
    private val manualGo: Button = root.findViewById(R.id.manualGo)
    private val list: View = root.findViewById(R.id.devicesList)
    private val test = SpeedTestView(activity, root.findViewById(R.id.devicesTest), onChangeServer = { closeTest() }, onServerLost = { closeTest() })
    private val testVisible get() = test.root.visibility == View.VISIBLE

    private val recents = RecentServers(activity)
    private val names = ServerNames(activity)
    private val isTv = Util.isTv(activity)
    private var editing = false
    private var browser: ServiceBrowser? = null
    private val reachableRecents = LinkedHashSet<String>()
    private var probeRound = 0
    private var shownUrls: List<String> = emptyList()
    private var searchTimedOut = false // the first seconds of searching have passed
    private var discoveryUnavailable = false

    init {
        manualGo.setOnClickListener { startManual() }
        serverInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                stopEditing()
                // Same as the Test button: with no address typed it does nothing.
                if (manualGo.isEnabled) startManual()
                true
            } else false
        }
        if (isTv) {
            // On TV the box is selected like a button; OK opens the keyboard to type.
            serverInput.showSoftInputOnFocus = false
            serverInput.isCursorVisible = false
            serverInput.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) stopEditing() }
        }
        // Test stays disabled (and without remote-control focus) while there is no address.
        serverInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = updateManualGo()
        })
        recents.list().firstOrNull { !isOwn(it) }?.let { serverInput.setText(Util.displayHost(it)) }
        updateManualGo()
    }

    private fun updateManualGo() {
        val hasAddress = serverInput.text.isNotBlank()
        manualGo.isEnabled = hasAddress
        manualGo.isFocusable = hasAddress
        manualGo.alpha = if (hasAddress) 1f else 0.4f
    }

    override val speedTest: SpeedTestView? get() = if (testVisible) test else null

    override fun onShow() {
        if (testVisible) {
            test.resumeWatch()
            return
        }
        startDiscovery()
    }

    private fun startDiscovery() {
        browser?.stop()
        reachableRecents.clear()
        searchTimedOut = false
        discoveryUnavailable = false
        names.retainOnly(recents.list().toSet()) // names are only needed for the recent ones
        render()
        browser = ServiceBrowser(
            activity,
            onChanged = { render() },
            onUnavailable = {
                discoveryUnavailable = true
                updateStatus(serverList.childCount > 0)
            },
        ).also { it.start() }
        probeRecents()
        // If nothing shows up after a few seconds, say so instead of leaving "Searching…" forever.
        discoveryStatus.removeCallbacks(noServersYet)
        discoveryStatus.postDelayed(noServersYet, 6000)
    }

    override fun onHide() {
        test.stopIfRunning()
        test.pauseWatch()
        probeRound++ // discards recent-server checks in progress
        discoveryStatus.removeCallbacks(noServersYet)
        browser?.stop()
        browser = null
    }

    private val noServersYet = Runnable {
        searchTimedOut = true
        updateStatus(serverList.childCount > 0)
    }

    /** Text above the list: servers found / searching / none / search unavailable. */
    private fun updateStatus(hasServers: Boolean) {
        discoveryStatus.setText(
            when {
                hasServers -> R.string.discovery_found
                discoveryUnavailable -> R.string.discovery_unavailable
                searchTimedOut -> R.string.discovery_none
                else -> R.string.discovery_searching
            }
        )
    }

    override fun defaultFocus(): View = if (testVisible) test.defaultFocus() else listFocus()

    /** With no servers in the list, on TV focus starts in the address box. */
    private fun listFocus(): View = when {
        serverList.childCount > 0 -> serverList.getChildAt(0)
        isTv -> serverInput
        else -> manualGo
    }

    /**
     * TV, address box: while selected it isn't edited (no cursor or keyboard).
     * OK opens the keyboard; Back closes it (Android does it); Right goes to "Test" and Up to the tab bar.
     */
    override fun onKey(event: KeyEvent): Boolean {
        if (!serverInput.hasFocus() || testVisible) return false
        // With the on-screen keyboard, the arrows and OK go to the keyboard, not the app: if they arrive here,
        // the keyboard was already closed (with Back), so editing stops.
        if (editing) stopEditing()
        val down = event.action == KeyEvent.ACTION_DOWN
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.action == KeyEvent.ACTION_UP) startEditing()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // Test only takes focus when enabled (an address is typed).
                if (down) activity.moveFocus(manualGo, View.FOCUS_RIGHT)
                true
            }
            // Left doesn't leave the box (the tab bar is above).
            KeyEvent.KEYCODE_DPAD_LEFT -> true
            else -> false
        }
    }

    private fun startEditing() {
        editing = true
        serverInput.isCursorVisible = true
        serverInput.setSelection(serverInput.text.length)
        (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(serverInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun stopEditing() {
        if (!isTv) return
        editing = false
        serverInput.isCursorVisible = false
    }

    /**
     * Is it this same device? Several signals are combined because each one can be missing for a
     * moment: its network IPs / localhost, and the exact address its server mode listens on.
     */
    private fun isOwn(url: String, ownIps: List<String> = Util.localIpv4Addresses()): Boolean {
        if (Util.isOwnAddress(url, ownIps)) return true
        val running = ServerService.current?.state as? ServerService.State.Running ?: return false
        return url in running.urls
    }

    /** Name announced by this same device in server mode (confirmed, or the one it asked for). */
    private fun isOwnName(name: String): Boolean {
        val svc = ServerService.current ?: return false
        return name == svc.advertisedName || name == svc.announceName
    }

    /**
     * A single list of available servers: the ones announced on the network (with their IP known) and
     * the recent ones that respond. Each server appears once, always with the same name
     * (the announced one, or the one remembered for that address).
     */
    private fun render() {
        val entries = LinkedHashMap<String, String>() // url -> name
        val ownIps = Util.localIpv4Addresses() // read once per update
        browser?.resolvedServices().orEmpty().forEach { (name, url) ->
            names.put(url, name)
            if (!isOwnName(name) && !isOwn(url, ownIps)) entries[url] = name
        }
        recents.list().forEach { url ->
            if (url in reachableRecents && url !in entries && !isOwn(url, ownIps)) {
                entries[url] = names.get(url) ?: Util.displayHost(url)
            }
        }
        val urls = entries.keys.toList()
        val recentSet = recents.list().toSet()
        updateStatus(urls.isNotEmpty())
        if (urls == shownUrls && serverList.childCount == urls.size) {
            // Same list: only names and long press are updated (without losing focus).
            urls.forEachIndexed { i, url ->
                val button = serverList.getChildAt(i) as Button
                button.text = entries.getValue(url)
                setRemovable(button, url, url in recentSet)
            }
            return
        }
        shownUrls = urls
        val hadFocus = serverList.hasFocus()
        serverList.removeAllViews()
        entries.forEach { (url, name) ->
            val button = makeButton(name) { openTest(url, name) }
            setRemovable(button, url, url in recentSet)
            serverList.addView(button)
        }
        if (hadFocus) listFocus().requestFocus()
    }

    /** Long press to remove it from the recent ones (only if it is saved as recent). */
    private fun setRemovable(button: Button, url: String, removable: Boolean) {
        if (removable) {
            button.setOnLongClickListener { confirmRemove(url); true }
        } else {
            button.setOnLongClickListener(null)
            button.isLongClickable = false
        }
    }

    /** Checks in the background which recent servers respond; only those are shown. */
    private fun probeRecents() {
        val round = ++probeRound
        val ownIps = Util.localIpv4Addresses()
        recents.list().filterNot { isOwn(it, ownIps) }.forEach { url ->
            kotlin.concurrent.thread(name = "ost-probe") {
                val ok = Util.isServerReachable(url)
                root.post {
                    if (ok && round == probeRound) {
                        reachableRecents.add(url)
                        render()
                    }
                }
            }
        }
    }

    private fun confirmRemove(url: String) {
        AlertDialog.Builder(activity)
            .setTitle(names.get(url) ?: Util.displayHost(url))
            .setPositiveButton(android.R.string.cancel, null)
            .setNegativeButton(R.string.remove_recent) { _, _ ->
                recents.remove(url)
                reachableRecents.remove(url)
                render()
            }
            .show()
    }

    private fun makeButton(text: String, onClick: () -> Unit): Button {
        val button = LayoutInflater.from(activity).inflate(R.layout.item_server_button, serverList, false) as Button
        AppFont.apply(button)
        button.text = text
        button.setOnClickListener { onClick() }
        return button
    }

    private fun startManual() {
        val url = Util.normalizeServerUrl(serverInput.text.toString())
        if (url == null) {
            serverInput.error = activity.getString(R.string.invalid_address)
            serverInput.requestFocus()
            return
        }
        if (isOwn(url)) {
            serverInput.error = activity.getString(R.string.own_device_error)
            serverInput.requestFocus()
            return
        }
        (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(serverInput.windowToken, 0)
        openTest(url, names.get(url) ?: Util.displayHost(url))
    }

    /** Shows the test in this same tab, like the internet one. */
    private fun openTest(url: String, name: String) {
        if (isOwn(url)) {
            Toast.makeText(activity, R.string.own_device_error, Toast.LENGTH_LONG).show()
            return
        }
        recents.add(url)
        onHide() // stop looking for servers while testing
        // First the test is shown and focused; then the list is hidden. If the view holding focus
        // were hidden first, Android would send focus to the bar and the TV would jump to another tab.
        test.root.visibility = View.VISIBLE
        test.show(SpeedTestView.Target.Local(url, name))
        if (Util.isTv(activity)) test.defaultFocus().requestFocus()
        list.visibility = View.GONE
    }

    /** Back to the server list (same order: focus first, then hide). */
    private fun closeTest() {
        list.visibility = View.VISIBLE
        startDiscovery()
        listFocus().requestFocus()
        test.stop()
        test.root.visibility = View.GONE
    }

    override fun onBack(): Boolean {
        if (!testVisible) return false
        closeTest()
        return true
    }

    override fun onDestroy() = test.destroy()
}
