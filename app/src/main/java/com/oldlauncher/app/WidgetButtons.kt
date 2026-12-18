package com.oldlauncher.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.scale
import androidx.core.view.drawToBitmap

/** Finds, pictures and presses the buttons inside a widget's view. */
object WidgetButtons {
    /** Everything in the widget that does something when touched. */
    fun buttons(widget: View): List<View> {
        val found = mutableListOf<View>()
        fun walk(view: View) {
            if (view.visibility != View.VISIBLE) return
            val pressable = view.isClickable && (view.hasOnClickListeners() || view is CompoundButton)
            if (view !== widget && pressable) found += view
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(widget)
        return found
    }

    fun refOf(button: View): ButtonRef = ButtonRef(idName(button), labelOf(button))

    /** The button that best matches [ref], or null if the widget no longer has it. */
    fun find(widget: View, ref: ButtonRef): View? {
        val all = buttons(widget)
        return matchButton(all.map(::refOf), ref)?.let(all::get)
    }

    /** What the button looks like, with the widget's own background behind it. */
    fun picture(widget: View, button: View): Bitmap? = runCatching {
        val whole = widget.drawToBitmap()
        val area = Rect(0, 0, button.width, button.height)
        (widget as ViewGroup).offsetDescendantRectToMyCoords(button, area)
        check(area.intersect(0, 0, whole.width, whole.height))
        val cut = Bitmap.createBitmap(whole, area.left, area.top, area.width(), area.height())
        val shrink = minOf(1f, PICTURE_PX.toFloat() / maxOf(cut.width, cut.height))
        if (shrink < 1f) cut.scale((cut.width * shrink).toInt(), (cut.height * shrink).toInt()) else cut
    }.getOrNull()

    /** A name for the button: what it says, or what a screen reader would read out. */
    fun labelOf(view: View): String? {
        view.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        (view as? TextView)?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (view is ViewGroup) for (i in 0 until view.childCount) labelOf(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun idName(view: View): String? =
        if (view.id == View.NO_ID) null else runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()

    private const val PICTURE_PX = 400
}

/**
 * Which of [candidates] is the button [wanted] describes. A button with a name in the widget's app is only ever found
 * by that name, so if the app renames it the tile stops working rather than guess. What it says only chooses between
 * buttons with the same name, or finds one that has no name.
 */
fun matchButton(candidates: List<ButtonRef>, wanted: ButtonRef): Int? {
    val sameLabel = { i: Int -> wanted.label != null && candidates[i].label == wanted.label }
    if (wanted.idName != null) {
        val named = candidates.indices.filter { candidates[it].idName == wanted.idName }
        return named.firstOrNull(sameLabel) ?: named.firstOrNull()
    }
    return candidates.indices.firstOrNull { candidates[it].idName == null && sameLabel(it) }
}

/**
 * Shows a widget so the carer can choose one of its buttons. Each button is outlined, and touching one chooses it
 * rather than pressing it. The widget is shown at [widthPx] by [heightPx], shrunk if need be to fit.
 */
@SuppressLint("ViewConstructor")
class ButtonPicker(
    context: Context,
    private val widget: View,
    private val onPick: (View) -> Unit,
    private val onChange: () -> Unit,
) : FrameLayout(context) {
    var chosen: View? = null
        set(value) {
            field = value
            invalidate()
        }

    private var widthPx = 1
    private var heightPx = 1
    private val density = resources.displayMetrics.density
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3 * density
        color = Color.rgb(0x4C, 0xC2, 0x7A)
        pathEffect = DashPathEffect(floatArrayOf(10 * density, 6 * density), 0f)
    }
    private val chosenLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6 * density
        color = Color.rgb(0xFF, 0xB3, 0x00)
    }
    private val chosenFill = Paint().apply { color = Color.argb(0x40, 0xFF, 0xB3, 0x00) }

    // The widget's app can send a new layout at any time, so the outlines are redrawn whenever it changes.
    private val changed = ViewTreeObserver.OnGlobalLayoutListener {
        invalidate()
        onChange()
    }

    init {
        setWillNotDraw(false)
        (widget.parent as? ViewGroup)?.removeView(widget)
        addView(widget, LayoutParams(1, 1))
        widget.pivotX = 0f
        widget.pivotY = 0f
        widget.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun setWidgetSize(widthPx: Int, heightPx: Int) {
        this.widthPx = widthPx
        this.heightPx = heightPx
        widget.layoutParams = LayoutParams(widthPx, heightPx)
        requestLayout()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(changed)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalLayoutListener(changed)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        widget.measure(
            MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(heightPx, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            MeasureSpec.getSize(heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val shrink = minOf(1f, width.toFloat() / widthPx, height.toFloat() / heightPx)
        widget.scaleX = shrink
        widget.scaleY = shrink
        val x = ((width - widthPx * shrink) / 2).toInt()
        val y = ((height - heightPx * shrink) / 2).toInt()
        widget.layout(x, y, x + widthPx, y + heightPx)
    }

    /** Where a button inside the widget is on this view, allowing for the widget being shrunk. */
    private fun areaOf(button: View): RectF {
        val area = Rect(0, 0, button.width, button.height)
        (widget as ViewGroup).offsetDescendantRectToMyCoords(button, area)
        val s = widget.scaleX
        return RectF(
            widget.left + area.left * s, widget.top + area.top * s,
            widget.left + area.right * s, widget.top + area.bottom * s,
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val corner = 8 * density
        WidgetButtons.buttons(widget).forEach { canvas.drawRoundRect(areaOf(it), corner, corner, outline) }
        chosen?.takeIf { it.isAttachedToWindow }?.let {
            val area = areaOf(it)
            canvas.drawRoundRect(area, corner, corner, chosenFill)
            canvas.drawRoundRect(area, corner, corner, chosenLine)
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            // The smallest button under the finger, as buttons can sit inside bigger ones.
            WidgetButtons.buttons(widget)
                .map { it to areaOf(it) }
                .filter { (_, area) -> area.contains(event.x, event.y) }
                .minByOrNull { (_, area) -> area.width() * area.height() }
                ?.let { (button, _) -> onPick(button) }
        }
        return true
    }
}
