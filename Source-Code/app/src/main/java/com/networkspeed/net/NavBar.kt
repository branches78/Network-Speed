package com.networkspeed.net

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView

/** Una pestaña de la barra: icono y nombre. */
class NavTab(val icon: Int, val label: Int)

/**
 * Barra de pestañas. En el teléfono es la barra inferior ([PhoneNavBar]) y en la TV la barra
 * superior ([TvNavBar]). [items] son las vistas que se tocan o reciben el foco del control remoto.
 */
abstract class NavBar {
    abstract val items: List<View>
    abstract fun setSelected(index: Int)

    /** El foco del control remoto entró o salió de la barra (solo importa en la TV). */
    open fun onFocusChanged() {}

    companion object {
        fun create(activity: MainActivity, tabs: List<NavTab>, isTv: Boolean): NavBar =
            if (isTv) TvNavBar(activity, tabs) else PhoneNavBar(activity, tabs)
    }
}

/**
 * Teléfono: barra inferior al estilo de WhatsApp.
 *  - Las pestañas se reparten el ancho con el mismo espacio alrededor de cada una (space-around).
 *  - Activa: icono y nombre en el color de acento, en SemiBold (600), y la píldora con el fondo de acento.
 *  - Inactivas: icono y nombre en gris (Medium, 500) y la píldora transparente.
 *  - El color de la píldora cambia con una animación y el efecto ondulado queda dentro de la píldora.
 */
private class PhoneNavBar(activity: MainActivity, tabs: List<NavTab>) : NavBar() {

    private val accent = activity.getColor(R.color.accent)
    private val muted = activity.getColor(R.color.text_dim)
    private val pillColor = activity.getColor(R.color.accent_bg)
    private val pills = mutableListOf<GradientDrawable>()
    private val animators = mutableListOf<ValueAnimator?>()
    private var selected = -1

    override val items: List<View>

    init {
        val bar = activity.findViewById<LinearLayout>(R.id.nav)
        val inflater = LayoutInflater.from(activity)
        val radius = activity.resources.displayMetrics.density * 16
        // space-around: medio espacio en los extremos y un espacio entero entre pestañas.
        fun space(weight: Float) = bar.addView(Space(activity), LinearLayout.LayoutParams(0, 0, weight))
        items = tabs.mapIndexed { i, tab ->
            space(if (i == 0) 1f else 2f)
            val item = inflater.inflate(R.layout.item_nav_phone, bar, false)
            item.findViewById<ImageView>(R.id.navIcon).setImageResource(tab.icon)
            item.findViewById<TextView>(R.id.navLabel).setText(tab.label)
            val pill = GradientDrawable().apply {
                cornerRadius = radius
                setColor(0)
            }
            val mask = GradientDrawable().apply {
                cornerRadius = radius
                setColor(0xFFFFFFFF.toInt())
            }
            item.findViewById<View>(R.id.navPill).apply {
                background = pill
                foreground = RippleDrawable(ColorStateList.valueOf(activity.getColor(R.color.nav_ripple)), null, mask)
            }
            pills += pill
            animators += null
            bar.addView(item)
            item
        }
        space(1f)
    }

    override fun setSelected(index: Int) {
        if (index == selected) return
        val animate = selected >= 0
        selected = index
        items.forEachIndexed { i, item ->
            val on = i == index
            val color = if (on) accent else muted
            item.findViewById<ImageView>(R.id.navIcon).imageTintList = ColorStateList.valueOf(color)
            item.findViewById<TextView>(R.id.navLabel).apply {
                setTextColor(color)
                typeface = AppFont.weight(if (on) 600 else 500)
            }
            item.isSelected = on
            val target = if (on) pillColor else pillColor and 0x00FFFFFF
            animators[i]?.cancel()
            if (animate) {
                val pill = pills[i]
                val from = pill.color?.defaultColor ?: 0
                animators[i] = ValueAnimator.ofArgb(from, target).apply {
                    duration = 200
                    addUpdateListener { pill.setColor(it.animatedValue as Int) }
                    start()
                }
            } else {
                pills[i].setColor(target)
            }
        }
    }
}

/**
 * TV: barra superior, con las pestañas centradas y el logo a la derecha. Cada pestaña es icono + nombre; una píldora de 37 dp queda detrás de la
 * pestaña abierta y se desliza hasta la nueva (ajustando su ancho) en 250 ms.
 *  - Control sobre las pestañas: píldora blanca y la pestaña abierta casi negra.
 *  - Control en otra parte: píldora con el fondo de acento y la pestaña abierta en el color de acento.
 *  - Inactivas en gris. Cada pestaña cambia de color a medida que la píldora la cubre, no de golpe.
 */
private class TvNavBar(activity: MainActivity, tabs: List<NavTab>) : NavBar() {

    private val pill: PillView = activity.findViewById(R.id.navPill)
    private val accent = activity.getColor(R.color.accent)
    private val accentBg = activity.getColor(R.color.accent_bg)
    private val muted = activity.getColor(R.color.text_dim)
    private val pillFocused = activity.getColor(R.color.tv_pill_focused)
    private val onPill = activity.getColor(R.color.tv_tab_on_pill)
    private val argb = ArgbEvaluator()
    private var selected = -1
    private var slide: ValueAnimator? = null

    override val items: List<View>

    init {
        val row = activity.findViewById<LinearLayout>(R.id.navTabs)
        val inflater = LayoutInflater.from(activity)
        items = tabs.map { tab ->
            val item = inflater.inflate(R.layout.item_nav_tv, row, false)
            item.findViewById<ImageView>(R.id.navIcon).setImageResource(tab.icon)
            item.findViewById<TextView>(R.id.navLabel).apply {
                setText(tab.label)
                typeface = AppFont.weight(500)
            }
            row.addView(item)
            item
        }
        // Las pestañas van centradas en la barra; si llegan a tocar el logo (a la derecha), se corren
        // a la izquierda lo justo para dejar 24 dp de separación.
        val nav = activity.findViewById<View>(R.id.nav)
        val brand = activity.findViewById<View>(R.id.brand)
        val gap = activity.resources.displayMetrics.density * 24
        // Se mide en la barra completa: su aviso llega cuando las pestañas y el logo ya están colocados.
        activity.findViewById<View>(R.id.navBar).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val overlap = nav.right + gap - brand.left
            nav.translationX = if (overlap > 0) -minOf(overlap, nav.left.toFloat()) else 0f
        }
        // Al medir (o cambiar el tamaño del texto) la píldora se coloca sin animación.
        row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (slide?.isRunning != true && selected >= 0) {
                val item = items[selected]
                pill.place(item.left.toFloat(), item.width.toFloat())
                paint()
            }
        }
    }

    override fun setSelected(index: Int) {
        if (index == selected) return
        val first = selected < 0
        selected = index
        val item = items[index]
        if (first || item.width == 0) {
            pill.place(item.left.toFloat(), item.width.toFloat())
            paint()
            return
        }
        val fromX = pill.pillX
        val fromW = pill.pillWidth
        val toX = item.left.toFloat()
        val toW = item.width.toFloat()
        slide?.cancel()
        slide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedFraction
                pill.place(fromX + (toX - fromX) * t, fromW + (toW - fromW) * t)
                paint()
            }
            start()
        }
    }

    override fun onFocusChanged() = paint()

    /** Colores de la píldora y de cada pestaña según cuánto la cubre la píldora ahora. */
    private fun paint() {
        val onBar = items.any { it.hasFocus() }
        pill.color = if (onBar) pillFocused else accentBg
        val active = if (onBar) onPill else accent
        val left = pill.pillX
        val right = pill.pillX + pill.pillWidth
        items.forEach { item ->
            val w = item.width.toFloat()
            val covered = if (w <= 0f) 0f else
                ((minOf(right, item.right.toFloat()) - maxOf(left, item.left.toFloat())) / w).coerceIn(0f, 1f)
            val color = argb.evaluate(covered, muted, active) as Int
            item.findViewById<ImageView>(R.id.navIcon).imageTintList = ColorStateList.valueOf(color)
            item.findViewById<TextView>(R.id.navLabel).setTextColor(color)
        }
    }
}

/** Píldora de la barra de la TV: un rectángulo redondeado (radio = la mitad del alto) en [pillX]. */
class PillView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var pillX = 0f
        private set
    var pillWidth = 0f
        private set
    var color: Int
        get() = paint.color
        set(value) {
            if (paint.color != value) {
                paint.color = value
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // Sin esto, con match_parent dentro de un contenedor wrap_content la píldora pedía todo el ancho
    // disponible: la barra ocupaba la pantalla entera y dejaba el logo fuera. Así no pide nada y
    // toma el tamaño de las pestañas.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(0, widthMeasureSpec), resolveSize(0, heightMeasureSpec))
    }

    fun place(x: Float, width: Float) {
        pillX = x
        pillWidth = width
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (pillWidth <= 0f) return
        val r = height / 2f
        rect.set(pillX, 0f, pillX + pillWidth, height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
    }
}

/** Pestañas de la app, en orden. */
val APP_TABS = listOf(
    NavTab(R.drawable.ic_tab_internet, R.string.tab_internet),
    NavTab(R.drawable.ic_tab_server, R.string.tab_server),
    NavTab(R.drawable.ic_tab_devices, R.string.tab_devices),
    NavTab(R.drawable.ic_tab_about, R.string.tab_about),
)
