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

/** A tab in the bar: icon and label. */
class NavTab(val icon: Int, val label: Int)

/**
 * Tab bar. On the phone it's the bottom bar ([PhoneNavBar]) and on TV the top
 * bar ([TvNavBar]). [items] are the views that are tapped or take remote-control focus.
 */
abstract class NavBar {
    abstract val items: List<View>
    abstract fun setSelected(index: Int)

    /** Remote-control focus entered or left the bar (only matters on TV). */
    open fun onFocusChanged() {}

    companion object {
        fun create(activity: MainActivity, tabs: List<NavTab>, isTv: Boolean): NavBar =
            if (isTv) TvNavBar(activity, tabs) else PhoneNavBar(activity, tabs)
    }
}

/**
 * Phone: WhatsApp-style bottom bar.
 *  - The tabs share the width with the same space around each one (space-around).
 *  - Active: icon and label in the accent color, SemiBold (600), and the pill with the accent background.
 *  - Inactive: icon and label in gray (Medium, 500) and a transparent pill.
 *  - The pill color changes with an animation and the ripple stays inside the pill.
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
        // space-around: half a space at the ends and a full space between tabs.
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
 * TV: top bar, with the tabs centered and the logo on the right. Each tab is icon + label; a 37 dp pill sits behind the
 * open tab and slides to the new one (adjusting its width) in 250 ms.
 *  - Focus on the tabs: white pill and the open tab near-black.
 *  - Focus elsewhere: pill with the accent background and the open tab in the accent color.
 *  - Inactive tabs in gray. Each tab changes color as the pill covers it, not all at once.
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
        // The tabs are centered in the bar; if they would touch the logo (on the right), they shift
        // left just enough to leave 24 dp between them.
        val nav = activity.findViewById<View>(R.id.nav)
        val brand = activity.findViewById<View>(R.id.brand)
        val gap = activity.resources.displayMetrics.density * 24
        // Measured on the whole bar: its callback arrives once the tabs and the logo are laid out.
        activity.findViewById<View>(R.id.navBar).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val overlap = nav.right + gap - brand.left
            nav.translationX = if (overlap > 0) -minOf(overlap, nav.left.toFloat()) else 0f
        }
        // When measuring (or when the text size changes) the pill is placed without animation.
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

    /** Colors of the pill and of each tab depending on how much the pill covers it now. */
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

/** TV bar pill: a rounded rectangle (radius = half the height) at [pillX]. */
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

    // Without this, with match_parent inside a wrap_content container the pill asked for all the
    // available width: the bar took the whole screen and pushed the logo out. This way it asks for nothing and
    // takes the size of the tabs.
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

/** App tabs, in order. */
val APP_TABS = listOf(
    NavTab(R.drawable.ic_tab_internet, R.string.tab_internet),
    NavTab(R.drawable.ic_tab_server, R.string.tab_server),
    NavTab(R.drawable.ic_tab_devices, R.string.tab_devices),
    NavTab(R.drawable.ic_tab_about, R.string.tab_about),
)
