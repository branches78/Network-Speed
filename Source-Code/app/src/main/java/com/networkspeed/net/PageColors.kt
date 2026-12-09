package com.networkspeed.net

import android.content.Context

/**
 * Colores de la página de OpenSpeedTest dentro de la app.
 *
 * Los estilos que se inyectan en la página ([InternetConfig.injectTweaks]) están escritos con la
 * paleta de respaldo de values/colors.xml. Desde Android 12 la app usa los colores del sistema
 * (Material You), así que antes de inyectarlos se cambia cada color de respaldo por el actual.
 */
object PageColors {
    /** Color de respaldo escrito en los estilos -> recurso que lo reemplaza. */
    private val RESOURCES = mapOf(
        "#101826" to R.color.bg,
        "#1B2638" to R.color.surface,
        "#24324A" to R.color.surface_focused,
        "#3DA6FF" to R.color.accent,
        "#F2F5F9" to R.color.text,
        "#A9B6C8" to R.color.text_dim,
        "#1F7ACC" to R.color.primary_btn,
        "#4CD08A" to R.color.ok,
        "#FF6B6B" to R.color.error,
    )
    private val PATTERN = Regex(RESOURCES.keys.joinToString("|"), RegexOption.IGNORE_CASE)

    @Volatile
    private var replacements: Map<String, String> = emptyMap()

    /** Lee los colores actuales (los del sistema o los de respaldo). Se llama al abrir la app. */
    fun load(context: Context) {
        replacements = RESOURCES.mapValues { (_, res) -> String.format("#%06X", context.getColor(res) and 0xFFFFFF) }
    }

    /** Cambia en [text] cada color de respaldo por el actual, en una sola pasada. */
    fun apply(text: String): String {
        val map = replacements
        if (map.isEmpty()) return text
        return PATTERN.replace(text) { map[it.value.uppercase()] ?: it.value }
    }
}
