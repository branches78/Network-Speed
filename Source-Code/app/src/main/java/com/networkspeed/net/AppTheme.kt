package com.networkspeed.net

import android.content.Context
import android.content.res.Configuration

/**
 * App theme on the phone: automatic (the system's), light or dark. It is changed with the button
 * in the top-left corner and saved. The TV always uses the dark theme.
 *
 * Each theme's colors are in values/ (dark) and values-notnight/ (light); the app picks one
 * by forcing the night mode of its configuration ([override]).
 */
object AppTheme {
    const val AUTO = 0
    const val LIGHT = 1
    const val DARK = 2

    private const val PREFS = "settings"
    private const val KEY = "theme"

    fun get(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, AUTO).coerceIn(AUTO, DARK)

    /** Moves to the next one: automatic -> light -> dark -> automatic. Returns the new one. */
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
     * Configuration that forces the chosen night mode, or null to follow the system (automatic).
     * On TV it always forces dark.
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
