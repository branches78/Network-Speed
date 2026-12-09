package com.networkspeed.net

import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView

// --- 4. Acerca de -----------------------------------------------------------------------------------

/**
 * Versión de la app, créditos y licencia MIT de OpenSpeedTest (el mismo License.md del repositorio, que se copia
 * al APK en assets/web/), aviso sobre los servidores de Cloudflare y privacidad.
 *
 * TV: con el control remoto el foco recorre "Ver licencia", el texto de la licencia (si está abierta) y las
 * tarjetas de abajo, y la página se desplaza con él. Si el bloque con foco no cabe entero, Arriba/Abajo
 * primero lo desplazan hasta su borde ([onKey]).
 */
class AboutTab(activity: MainActivity, root: View) : Tab(activity, root) {

    private val licenseToggle: Button = root.findViewById(R.id.aboutLicenseToggle)
    private val license: TextView = root.findViewById(R.id.aboutLicense)
    private val scroll = root as ScrollView

    init {
        val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        root.findViewById<TextView>(R.id.aboutVersion).text = activity.getString(R.string.about_version, version)
        // "SpeedTest by OpenSpeedTest™ is a Free and Open-Source HTML5 Network Speed Test Software.",
        // en el idioma de la app.
        root.findViewById<TextView>(R.id.aboutCredits).text = listOf(
            R.string.credits_name, R.string.credits_is, R.string.credits_oss, R.string.credits_end,
        ).joinToString("") { activity.getString(it) }

        licenseToggle.setOnClickListener {
            val show = license.visibility != View.VISIBLE
            if (show && license.text.isEmpty()) license.text = readLicense()
            license.visibility = if (show) View.VISIBLE else View.GONE
            licenseToggle.setText(if (show) R.string.about_hide_license else R.string.about_show_license)
        }

        if (Util.isTv(activity)) {
            // Antes solo "Ver licencia" podía tener el foco: al bajar, la página se desplazaba con el
            // foco quieto en el botón, y al subir saltaba a la barra.
            listOf(license, root.findViewById(R.id.aboutInternetCard), root.findViewById<View>(R.id.aboutPrivacyCard))
                .forEach { it.isFocusable = true }
            // El botón está en la primera tarjeta: al volver a él se ve la tarjeta entera desde arriba.
            licenseToggle.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) scroll.post { scroll.smoothScrollTo(0, 0) }
            }
        }
    }

    override fun onKey(event: KeyEvent): Boolean {
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> return false
        }
        val focused = activity.currentFocus ?: return false
        if (focused === licenseToggle || !isInside(focused)) return false
        // Parte del bloque con foco que queda fuera de la pantalla en esa dirección.
        val r = Rect()
        focused.getDrawingRect(r)
        scroll.offsetDescendantRectToMyCoords(focused, r)
        val top = scroll.scrollY + scroll.paddingTop
        val bottom = scroll.scrollY + scroll.height - scroll.paddingBottom
        val hidden = if (dir > 0) r.bottom - bottom else top - r.top
        if (hidden <= 0) return false // cabe: el foco pasa al bloque siguiente
        if (event.action == KeyEvent.ACTION_DOWN) scroll.smoothScrollBy(0, dir * minOf(hidden, scroll.height / 3))
        return true
    }

    private fun isInside(view: View): Boolean {
        var p = view.parent
        while (p is View) {
            if (p === scroll) return true
            p = p.parent
        }
        return false
    }

    private fun readLicense(): String =
        runCatching { activity.assets.open("web/License.md").bufferedReader().use { it.readText().trim() } }
            .getOrDefault("MIT License\n\nCopyright (c) 2022 OpenSpeedTest™")

    override fun defaultFocus(): View = licenseToggle
}
