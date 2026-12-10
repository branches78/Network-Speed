package com.networkspeed.net

import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * Font for the whole app: the system font of the phone or TV.
 *
 * If the device ships Google Sans it is used, in this order: Google Sans Flex, Google Sans Text or
 * Google Sans. If it has none, Android's default font stays: Roboto on most devices, or
 * the one the user picked on Samsung and other brands.
 */
object AppFont {
    private val GOOGLE_SANS = listOf("google-sans-flex", "google-sans-text", "google-sans")

    /** Base family. If a family doesn't exist, Android returns Typeface.DEFAULT as is. */
    val base: Typeface by lazy {
        GOOGLE_SANS.firstNotNullOfOrNull { name ->
            Typeface.create(name, Typeface.NORMAL).takeIf { it != Typeface.DEFAULT }
        } ?: Typeface.DEFAULT
    }

    /** The base font with a given weight (400 normal, 500 Medium, 600 SemiBold…). */
    fun weight(weight: Int): Typeface = Typeface.create(base, weight, false)

    /**
     * Applies the font to [view] and everything inside it, keeping the weight each text already had
     * (e.g. sans-serif-medium stays at 500).
     */
    fun apply(view: View) {
        when (view) {
            is TextView -> {
                val current = view.typeface ?: Typeface.DEFAULT
                view.typeface = Typeface.create(base, current.weight.coerceIn(1, 1000), current.isItalic)
            }
            is ViewGroup -> for (i in 0 until view.childCount) apply(view.getChildAt(i))
        }
    }
}
