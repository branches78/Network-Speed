package com.networkspeed.net

import android.content.Context
import android.content.res.Configuration

/**
 * Tema de la app en el teléfono: automático (el del sistema), claro u oscuro. Se cambia con el botón
 * de la esquina superior izquierda y se guarda. La TV siempre usa el tema oscuro.
 *
 * Los colores de cada tema están en values/ (oscuro) y values-notnight/ (claro); la app elige uno
 * forzando el modo noche de su configuración ([override]).
 */
object AppTheme {
    const val AUTO = 0
    const val LIGHT = 1
    const val DARK = 2

    private const val PREFS = "settings"
    private const val KEY = "theme"

    fun get(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, AUTO).coerceIn(AUTO, DARK)

    /** Pasa al siguiente: automático -> claro -> oscuro -> automático. Devuelve el nuevo. */
    fun cycle(context: Context): Int {
        val next = (get(context) + 1) % 3
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, next).apply()
        return next
    }

    fun icon(mode: Int) = when (mode) {
        LIGHT -> R.drawable.ic_theme_light
        DARK -> R.drawable.ic_theme_dark
        else -> R.drawable.ic_theme_auto
    }

    fun label(mode: Int) = when (mode) {
        LIGHT -> R.string.theme_light
        DARK -> R.string.theme_dark
        else -> R.string.theme_auto
    }

    /**
     * Configuración que fuerza el modo noche elegido, o null para seguir al sistema (automático).
     * En la TV siempre fuerza el oscuro.
     */
    fun override(base: Context, isTv: Boolean): Configuration? {
        val night = when {
            isTv -> Configuration.UI_MODE_NIGHT_YES
            get(base) == LIGHT -> Configuration.UI_MODE_NIGHT_NO
            get(base) == DARK -> Configuration.UI_MODE_NIGHT_YES
            else -> return null
        }
        val uiMode = base.resources.configuration.uiMode
        return Configuration().apply { this.uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night }
    }
}
