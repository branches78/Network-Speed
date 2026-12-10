package com.networkspeed.net

import android.content.Context

/**
 * Colors of the OpenSpeedTest page inside the app.
 *
 * The styles injected into the page ([InternetConfig.injectTweaks]) are written with the
 * fallback palette from values/colors.xml. From Android 12 on the app uses the system colors
 * (Material You), so before injecting them each fallback color is replaced with the current one.
 */
object PageColors {
    /** Fallback color written in the styles -> resource that replaces it. */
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

    /** Reads the current colors (the system's or the fallback ones). Called when the app opens. */
    fun load(context: Context) {
        replacements = RESOURCES.mapValues { (_, res) -> String.format("#%06X", context.getColor(res) and 0xFFFFFF) }
    }

    /** Replaces every fallback color in [text] with the current one, in a single pass. */
    fun apply(text: String): String {
        val map = replacements
        if (map.isEmpty()) return text
        return PATTERN.replace(text) { map[it.value.uppercase()] ?: it.value }
    }
}
