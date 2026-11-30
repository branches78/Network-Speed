package com.branches78.openspeedtest

import android.app.AlertDialog
import android.graphics.Typeface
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

/** Una pestaña de la pantalla principal. onShow/onHide se llaman al mostrarse/ocultarse o al pausar la app. */
abstract class Tab(protected val activity: MainActivity, val root: View) {
    open fun onShow() {}
    open fun onHide() {}
    open fun onDestroy() {}

    /** Vista que recibe el foco del control remoto al entrar en la pestaña. */
    abstract fun defaultFocus(): View

    /** Prueba de velocidad visible en la pestaña (para las teclas del control remoto), o null. */
    open val speedTest: SpeedTestView? get() = null

    /** Atrás dentro de la pestaña. true si lo consumió. */
    open fun onBack(): Boolean = false

    /** Teclas del control remoto propias de la pestaña (solo TV). true si la consumió. */
    open fun onKey(event: KeyEvent): Boolean = false
}

// --- 1. Internet ------------------------------------------------------------------------------------

class InternetTab(activity: MainActivity, root: View) : Tab(activity, root) {

    private val test = SpeedTestView(activity, root, onChangeServer = null)

    override val speedTest: SpeedTestView get() = test

    override fun onShow() {
        if (test.target == null) test.show(SpeedTestView.Target.Internet)
        test.showRemoteHint()
    }

    override fun onHide() = test.stopIfRunning()

    override fun defaultFocus(): View = test.defaultFocus()

    override fun onDestroy() = test.destroy()
}

// --- 2. Modo servidor -------------------------------------------------------------------------------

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
        // Los minutos salen de la misma configuración que usa el apagado automático.
        note.text = activity.resources.getQuantityString(
            R.plurals.server_background_note, ServerService.IDLE_MINUTES, ServerService.IDLE_MINUTES,
        )
        // En TV no cabe sin desplazar, y la notificación que menciona muchas veces no se ve.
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
            // Leer las IP del dispositivo cuesta algo más: cada 5 s basta. Las estadísticas, cada segundo.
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
                // Si no se pudo anunciar en la red, el otro equipo debe escribir la dirección a mano.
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
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextIsSelectable(!Util.isTv(activity))
            setPadding(0, 6, 0, 6)
        })
    }

    override fun defaultFocus(): View = toggle
}

// --- 3. Entre dispositivos --------------------------------------------------------------------------

class DevicesTab(activity: MainActivity, root: View) : Tab(activity, root) {

    private val discoveryStatus: TextView = root.findViewById(R.id.discoveryStatus)
    private val serverList: LinearLayout = root.findViewById(R.id.discoveredList)
    private val serverInput: EditText = root.findViewById(R.id.serverInput)
    private val manualGo: Button = root.findViewById(R.id.manualGo)
    private val list: View = root.findViewById(R.id.devicesList)
    private val test = SpeedTestView(activity, root.findViewById(R.id.devicesTest), onChangeServer = { closeTest() })
    private val testVisible get() = test.root.visibility == View.VISIBLE

    private val recents = RecentServers(activity)
    private val names = ServerNames(activity)
    private val isTv = Util.isTv(activity)
    private var editing = false
    private var browser: ServiceBrowser? = null
    private val reachableRecents = LinkedHashSet<String>()
    private var probeRound = 0
    private var shownUrls: List<String> = emptyList()
    private var searchTimedOut = false // pasaron los primeros segundos de búsqueda
    private var discoveryUnavailable = false

    init {
        manualGo.setOnClickListener { startManual() }
        serverInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                stopEditing()
                // Igual que el botón Medir: sin dirección escrita no hace nada.
                if (manualGo.isEnabled) startManual()
                true
            } else false
        }
        if (isTv) {
            // En TV el cuadro se selecciona como un botón; OK abre el teclado para escribir.
            serverInput.showSoftInputOnFocus = false
            serverInput.isCursorVisible = false
            serverInput.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) stopEditing() }
        }
        // Medir queda desactivado (y sin foco del control remoto) mientras no haya una dirección.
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
            test.showRemoteHint()
            return
        }
        startDiscovery()
    }

    private fun startDiscovery() {
        browser?.stop()
        reachableRecents.clear()
        searchTimedOut = false
        discoveryUnavailable = false
        names.retainOnly(recents.list().toSet()) // los nombres solo hacen falta para los recientes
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
        // Si tras unos segundos no hay nada, lo decimos en vez de dejar "Buscando…" para siempre.
        discoveryStatus.removeCallbacks(noServersYet)
        discoveryStatus.postDelayed(noServersYet, 6000)
    }

    override fun onHide() {
        test.stopIfRunning()
        probeRound++ // descarta comprobaciones de recientes en curso
        discoveryStatus.removeCallbacks(noServersYet)
        browser?.stop()
        browser = null
    }

    private val noServersYet = Runnable {
        searchTimedOut = true
        updateStatus(serverList.childCount > 0)
    }

    /** Texto sobre la lista: hay servidores / buscando / no hay / búsqueda no disponible. */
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

    /** Sin servidores en la lista, en TV el foco empieza en el cuadro de la dirección. */
    private fun listFocus(): View = when {
        serverList.childCount > 0 -> serverList.getChildAt(0)
        isTv -> serverInput
        else -> manualGo
    }

    /**
     * TV, cuadro de la dirección: seleccionado no se escribe (sin cursor ni teclado).
     * OK abre el teclado; Atrás lo cierra (lo hace Android); Derecha va a "Medir" e Izquierda al riel.
     */
    override fun onKey(event: KeyEvent): Boolean {
        if (!serverInput.hasFocus() || testVisible) return false
        // Con el teclado en pantalla, las flechas y OK van al teclado, no a la app: si llegan aquí,
        // el teclado ya se cerró (con Atrás), así que se deja de editar.
        if (editing) stopEditing()
        val down = event.action == KeyEvent.ACTION_DOWN
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.action == KeyEvent.ACTION_UP) startEditing()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // Medir solo recibe el foco si está activo (hay una dirección escrita).
                if (down) activity.moveFocus(manualGo, View.FOCUS_RIGHT)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (down) activity.focusCurrentTab()
                true
            }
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
     * ¿Es este mismo dispositivo? Se combinan varias señales porque cada una puede faltar un
     * instante: sus IP de red / localhost, y la dirección exacta donde escucha su modo servidor.
     */
    private fun isOwn(url: String, ownIps: List<String> = Util.localIpv4Addresses()): Boolean {
        if (Util.isOwnAddress(url, ownIps)) return true
        val running = ServerService.current?.state as? ServerService.State.Running ?: return false
        return url in running.urls
    }

    /** Nombre anunciado por este mismo dispositivo en modo servidor (confirmado o el que pidió). */
    private fun isOwnName(name: String): Boolean {
        val svc = ServerService.current ?: return false
        return name == svc.advertisedName || name == svc.announceName
    }

    /**
     * Una sola lista de servidores disponibles: los anunciados en la red (ya con su IP conocida) y
     * los recientes que responden. Cada servidor aparece una vez, siempre con el mismo nombre
     * (el anunciado, o el que se recuerda de antes para esa dirección).
     */
    private fun render() {
        val entries = LinkedHashMap<String, String>() // url -> nombre
        val ownIps = Util.localIpv4Addresses() // una sola lectura por actualización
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
            // Misma lista: solo se actualizan nombres y pulsación larga (sin perder el foco).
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

    /** Pulsación larga para quitarlo de los recientes (solo si está guardado como reciente). */
    private fun setRemovable(button: Button, url: String, removable: Boolean) {
        if (removable) {
            button.setOnLongClickListener { confirmRemove(url); true }
        } else {
            button.setOnLongClickListener(null)
            button.isLongClickable = false
        }
    }

    /** Comprueba en segundo plano qué servidores recientes responden; solo esos se muestran. */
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

    /** Muestra la prueba en esta misma pestaña, igual que la de internet. */
    private fun openTest(url: String, name: String) {
        if (isOwn(url)) {
            Toast.makeText(activity, R.string.own_device_error, Toast.LENGTH_LONG).show()
            return
        }
        recents.add(url)
        onHide() // deja de buscar servidores mientras se mide
        // Primero se muestra la prueba y se le da el foco; después se oculta la lista. Si se oculta
        // primero la vista que tiene el foco, Android lo manda al riel y la TV saltaría de pestaña.
        test.root.visibility = View.VISIBLE
        test.show(SpeedTestView.Target.Local(url, name))
        test.showRemoteHint()
        if (Util.isTv(activity)) test.defaultFocus().requestFocus()
        list.visibility = View.GONE
    }

    /** Vuelve a la lista de servidores (mismo orden: primero el foco, después ocultar). */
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
