package com.networkspeed.net

import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * Fuente de toda la app: la del sistema del teléfono o TV.
 *
 * Si el dispositivo trae Google Sans se usa, en este orden: Google Sans Flex, Google Sans Text o
 * Google Sans. Si no trae ninguna, queda la fuente por defecto de Android: Roboto en la mayoría, o
 * la que el usuario eligió en Samsung y otras marcas.
 */
object AppFont {
    private val GOOGLE_SANS = listOf("google-sans-flex", "google-sans-text", "google-sans")

    /** Familia base. Si una familia no existe, Android devuelve Typeface.DEFAULT tal cual. */
    val base: Typeface by lazy {
        GOOGLE_SANS.firstNotNullOfOrNull { name ->
            Typeface.create(name, Typeface.NORMAL).takeIf { it != Typeface.DEFAULT }
        } ?: Typeface.DEFAULT
    }

    /** La fuente base con un peso concreto (400 normal, 500 Medium, 600 SemiBold…). */
    fun weight(weight: Int): Typeface = Typeface.create(base, weight, false)

    /**
     * Aplica la fuente a [view] y a todo lo que contiene, manteniendo el peso que ya tenía cada texto
     * (p. ej. sans-serif-medium sigue en 500).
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
