package com.oldlauncher.app.helper

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import kotlin.math.abs

/**
 * What the helper draws over every app while it is on: a glowing edge round the whole screen, a Stop button that can
 * be dragged out of the way, and a ring that points at the button she should press. Drawn by [ScreenHelper], as only
 * an accessibility service may draw over other apps without a separate permission.
 */
class HelperOverlay(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("helperOverlay", Context.MODE_PRIVATE)

    private var edge: EdgeView? = null
    private var stop: LinearLayout? = null
    private var stopStatus: TextView? = null
    private var stopLayout: WindowManager.LayoutParams? = null
    private var ring: RingView? = null

    /** What the ring points at, if anything. */
    @Volatile var highlighted: Element? = null
        private set

    private val clearLater = Runnable {
        Log.i(TAG, "Ring taken away: it has been there a long time")
        clearHighlight()
    }

    /** On the home screen its own Help button says Stop, so the floating one would only be in the way. */
    @Volatile private var onHome = false

    fun setOnHome(home: Boolean) = main.post {
        if (onHome == home) return@post
        onHome = home
        Log.d(TAG, if (home) "Stop button hidden on her home screen" else "Stop button showing")
        stop?.visibility = if (home) View.GONE else View.VISIBLE
    }

    fun show(state: HelperState) = main.post {
        if (state == HelperState.OFF) return@post hideAllNow()
        if (edge == null) addEdge()
        if (stop == null) addStop()
        edge?.state = state
        stopStatus?.text = state.says
        (stop?.background as? GradientDrawable)?.setColor(state.colour)
    }

    fun hideAll() = main.post { hideAllNow() }

    private fun hideAllNow() {
        clearHighlightNow()
        listOf(edge, stop).forEach { v -> v?.let { runCatching { windows.removeView(it) } } }
        edge?.stopPulse()
        edge = null
        stop = null
        stopStatus = null
    }

    private fun params(width: Int, height: Int, touchable: Boolean) = WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun add(view: View, layout: WindowManager.LayoutParams): Boolean =
        runCatching { windows.addView(view, layout) }.onFailure { Log.w(TAG, "Couldn't draw over the screen", it) }.isSuccess

    private fun addEdge() {
        val view = EdgeView(context, density)
        if (add(view, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, false))) {
            edge = view
            view.startPulse()
        }
    }

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun addStop() {
        val pad = (14 * density).toInt()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad * 2, pad, pad * 2, pad)
            background = GradientDrawable().apply {
                setColor(HelperState.STARTING.colour)
                cornerRadius = 40 * density
                setStroke((3 * density).toInt(), Color.WHITE)
            }
            elevation = 12 * density
            contentDescription = "Stop the helper"
        }
        box.addView(TextView(context).apply {
            text = "■  Stop helper"
            textSize = 24f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
        })
        val status = TextView(context).apply {
            textSize = 20f
            paint.isFakeBoldText = true
            setTextColor(Color.argb(230, 255, 255, 255))
            gravity = Gravity.CENTER
        }
        box.addView(status)

        val layout = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, true)
        val screen = screen()
        // Halfway down the left edge, by default: clear of the bars along the top and bottom, where most apps keep
        // their buttons, and of the send and new-message buttons apps put at the bottom right.
        val left = prefs.getBoolean("left", true)
        layout.y = (screen.height() * prefs.getFloat("down", 0.5f)).toInt() - (40 * density).toInt()
        layout.x = 0
        box.setOnTouchListener(DragOrTap(layout, box))
        if (!add(box, layout)) return
        stop = box
        stopStatus = status
        if (onHome) box.visibility = View.GONE
        stopLayout = layout
        box.post { snap(box, layout, left) }
    }

    /** Moves the Stop button to the left or right edge. */
    private fun snap(view: View, layout: WindowManager.LayoutParams, left: Boolean) {
        val screen = screen()
        val margin = (10 * density).toInt()
        layout.x = if (left) margin else screen.width() - view.width - margin
        layout.y = layout.y.coerceIn((80 * density).toInt(), screen.height() - view.height - (90 * density).toInt())
        runCatching { windows.updateViewLayout(view, layout) }
    }

    private fun screen(): Rect = (context as? ScreenHelper)?.screenSize()
        ?: Rect(0, 0, context.resources.displayMetrics.widthPixels, context.resources.displayMetrics.heightPixels)

    /** Dragging moves the button and leaves it at the nearer edge. A tap without moving stops the helper. */
    private inner class DragOrTap(private val layout: WindowManager.LayoutParams, private val view: View) : View.OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = layout.x; startY = layout.y; dragging = false
                    view.alpha = 0.8f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        layout.x = (startX + dx).toInt()
                        layout.y = (startY + dy).toInt()
                        runCatching { windows.updateViewLayout(view, layout) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.alpha = 1f
                    if (dragging) {
                        val left = layout.x + view.width / 2 < screen().width() / 2
                        snap(view, layout, left)
                        prefs.edit {
                            putBoolean("left", left)
                            putFloat("down", (layout.y + view.height / 2f) / screen().height())
                        }
                    } else {
                        Helper.stop(context, "the Stop button")
                    }
                }
                MotionEvent.ACTION_CANCEL -> view.alpha = 1f
            }
            return true
        }
    }

    // The ring that points at what to press.

    /** [view] is the part of the screen that can be seen, above any keyboard. */
    fun highlight(element: Element, caption: String, view: Rect) {
        // Set straight away, so the screen helper starts watching it at once.
        highlighted = element
        main.post { showRing(element, caption, view) }
    }

    private fun showRing(element: Element, caption: String, inView: Rect) {
        if (highlighted !== element) return
        ring?.let {
            it.stopPulse()
            runCatching { windows.removeView(it) }
        }
        main.removeCallbacks(clearLater)
        val view = RingView(context, density, Rect(element.bounds), caption, inView)
        if (!add(view, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, false))) return
        ring = view
        view.startPulse()
        moveStopOutOfTheWay(element.bounds)
        main.postDelayed(clearLater, HIGHLIGHT_MS)
    }

    fun clearHighlight() {
        highlighted = null
        // Not if there is a new one by then, which this was never meant for.
        main.post { if (highlighted == null) clearHighlightNow() }
    }

    private fun clearHighlightNow() {
        main.removeCallbacks(clearLater)
        ring?.let {
            it.stopPulse()
            runCatching { windows.removeView(it) }
        }
        ring = null
        highlighted = null
    }

    /** The Stop button must never cover what she has been asked to press. */
    private fun moveStopOutOfTheWay(target: Rect) {
        val view = stop ?: return
        val layout = stopLayout ?: return
        val mine = Rect(layout.x, layout.y, layout.x + view.width, layout.y + view.height)
        mine.inset((-20 * density).toInt(), (-20 * density).toInt())
        if (!Rect.intersects(mine, target)) return
        val onLeft = layout.x < screen().width() / 2
        val otherSide = Rect(mine).apply { offsetTo(screen().width() - mine.left - mine.width(), mine.top) }
        if (!Rect.intersects(otherSide, target)) return snap(view, layout, !onLeft)
        // Something as wide as the screen, such as a text box: go below it, or above if that would cover the keyboard.
        val gap = (24 * density).toInt()
        val below = target.bottom + gap
        layout.y = if (below < screen().height() / 2) below else maxOf(0, target.top - gap - view.height)
        runCatching { windows.updateViewLayout(view, layout) }
    }

    companion object {
        private const val TAG = "HelperOverlay"
        private const val HIGHLIGHT_MS = 180_000L

        val RING_COLOUR = Color.rgb(255, 200, 0)
    }
}

/** A glowing band round the edge of the screen, in the colour of what the helper is doing. It breathes slowly while listening, and faster while speaking. */
private class EdgeView(context: Context, private val density: Float) : View(context) {
    var state = HelperState.STARTING
        set(value) {
            field = value
            invalidate()
        }
    private var glow = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            glow = it.animatedValue as Float
            invalidate()
        }
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun startPulse() = animator.start()
    fun stopPulse() = animator.cancel()

    override fun onDraw(canvas: Canvas) {
        val speaking = state == HelperState.SPEAKING
        animator.duration = if (speaking) 600 else 1400
        val width = (if (speaking) 14 else 10) * density
        val outer = width + glow * 6 * density
        // A soft outer glow, then a solid band.
        paint.color = state.glow
        paint.alpha = (90 + 100 * glow).toInt()
        paint.strokeWidth = outer * 2
        canvas.drawRect(0f, 0f, this.width.toFloat(), height.toFloat(), paint)
        paint.color = state.colour
        paint.alpha = 255
        paint.strokeWidth = width
        canvas.drawRect(0f, 0f, this.width.toFloat(), height.toFloat(), paint)
    }
}

/** A thick, pulsing ring round one thing on screen, with words beside it saying what to do. */
private class RingView(
    context: Context, private val density: Float, private val target: Rect, private val caption: String, private val inView: Rect,
) : View(context) {
    private var pulse = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 700
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    /** All of the screen but what is inside the ring. */
    private val dimmed = Path()
    private val labelBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HelperOverlay.RING_COLOUR }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = 26 * density
        isFakeBoldText = true
    }
    private val origin = IntArray(2)

    fun startPulse() = animator.start()
    fun stopPulse() = animator.cancel()

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(origin)
        val r = RectF(target).apply { offset(-origin[0].toFloat(), -origin[1].toFloat()) }
        val seen = RectF(inView).apply { offset(-origin[0].toFloat(), -origin[1].toFloat()) }
        fun ringAt(pulse: Float): RectF {
            val grow = (10 + pulse * 10) * density
            // Kept in sight round something as big as the screen, or partly under the keyboard.
            val edge = (6 + (1 - pulse) * 10) * density
            return RectF(
                maxOf(r.left - grow, seen.left + edge), maxOf(r.top - grow, seen.top + edge),
                minOf(r.right + grow, seen.right - edge), minOf(r.bottom + grow, seen.bottom - edge),
            )
        }
        val box = ringAt(pulse).takeIf { it.width() > 0 && it.height() > 0 } ?: RectF(r)

        // Dims everything else a little, so the eye goes to the ring.
        // With the same round corners as the ring, or dark or bright bits show at each of them.
        val round = 24 * density
        dimmed.reset()
        // Set each time, as only some ways of emptying it keep this, and without it the inside is dimmed too.
        dimmed.fillType = Path.FillType.EVEN_ODD
        dimmed.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        dimmed.addRoundRect(box, round, round, Path.Direction.CW)
        canvas.drawPath(dimmed, shade)

        ring.color = Color.BLACK
        ring.strokeWidth = 12 * density
        canvas.drawRoundRect(box, round, round, ring)
        ring.color = HelperOverlay.RING_COLOUR
        ring.strokeWidth = 8 * density
        canvas.drawRoundRect(box, round, round, ring)

        if (caption.isBlank()) return
        val maxWidth = (width * 0.6f).toInt().coerceAtLeast((200 * density).toInt())
        val words = StaticLayout.Builder.obtain(caption, 0, caption.length, text, maxWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val pad = 14 * density
        val w = (0 until words.lineCount).maxOf { words.getLineWidth(it) } + pad * 2
        val h = words.height + pad * 2
        // Below the ring if there is room, otherwise above it, or inside it if that is all there is. Going by the ring at
        // its largest, so the words stay still while it pulses.
        val largest = ringAt(1f)
        val gap = 12 * density
        val top = when {
            largest.bottom + gap + h < seen.bottom -> largest.bottom + gap
            largest.top - gap - h > seen.top -> largest.top - gap - h
            else -> largest.bottom - gap * 2 - h
        }
        val left = (largest.centerX() - w / 2).coerceIn(8 * density, width - w - 8 * density)
        val back = RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(back, 18 * density, 18 * density, labelBack)
        canvas.save()
        canvas.translate(left + pad + (w - pad * 2 - words.width) / 2, top + pad)
        words.draw(canvas)
        canvas.restore()
    }
}
