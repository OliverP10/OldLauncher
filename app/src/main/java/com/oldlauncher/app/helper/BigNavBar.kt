package com.oldlauncher.app.helper

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** A strip of the screen, in pixels. */
data class Strip(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    /** Along the bottom, rather than down one side as on some phones held sideways. */
    val across get() = width >= height
}

/** Where the big Back and Home buttons go. Kept apart from Android so it can be tested. */
object NavBarRules {
    /**
     * Where Android's own navigation bar is, from its size on each edge of a [width] by [height] screen.
     * Null when it is too thin to cover with buttons, as with gesture navigation's line.
     */
    fun strip(width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int, thinnest: Int): Strip? = when {
        bottom >= thinnest -> Strip(0, height - bottom, width, height)
        right >= thinnest -> Strip(width - right, 0, width, height)
        left >= thinnest -> Strip(0, 0, left, height)
        else -> null
    }

    /** Android's setting for its navigation: 0 is the Back, Home and Recents buttons; 1 two buttons; 2 gestures. */
    const val THREE_BUTTONS = 0
}

/**
 * Two big buttons, Back and Home, laid exactly over Android's own small navigation buttons. They are always there,
 * on every screen, so she can always find them. Apps already keep clear of that bar, so nothing is covered but the
 * bottom of an app that fills the whole screen, such as a video. Android can't be asked to make its bar taller, so
 * the buttons are as tall as it is, and each takes half its width.
 */
class BigNavBar(private val service: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density

    private var bar: LinearLayout? = null
    private var at: Strip? = null

    @Volatile private var wanted = false

    /** Switched on in settings. */
    fun setWanted(on: Boolean) {
        wanted = on
        refresh()
    }

    /**
     * Puts the buttons over Android's bar, wherever it is now, and checks again a few times over the next few
     * seconds, as the bar can take a while to move after the tablet is turned round.
     */
    fun refresh() {
        main.post { refreshNow() }
        SETTLE_MS.forEach { main.removeCallbacks(again[it]!!); main.postDelayed(again[it]!!, it) }
    }

    private val again = SETTLE_MS.associateWith { Runnable { refreshNow() } }

    fun remove() {
        again.values.forEach(main::removeCallbacks)
        main.post { removeNow() }
    }

    private fun refreshNow() {
        val strip = if (wanted && threeButtons()) where() else null
        if (strip == null) return removeNow()
        if (bar == null || strip != at) {
            removeNow()
            add(strip)
        }
    }

    private fun threeButtons() = isThreeButton(service)

    private fun press(name: String, action: Int) {
        service.performGlobalAction(action)
        Helper.navPressed(name)
    }

    /** Where Android's bar is now, which changes when the tablet is turned round. */
    private fun where(): Strip? {
        val thinnest = (THINNEST_DP * density).toInt()
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
            return NavBarRules.strip(bounds.width(), bounds.height(), insets.left, insets.top, insets.right, insets.bottom, thinnest)
        }
        // Older Android only says how tall the bar is, and on a tablet it is along the bottom.
        val id = service.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val height = if (id > 0) service.resources.getDimensionPixelSize(id) else 0
        val screen = service.resources.displayMetrics
        @Suppress("DEPRECATION")
        val real = android.graphics.Point().also { windows.defaultDisplay.getRealSize(it) }
        val w = if (real.x > 0) real.x else screen.widthPixels
        val h = if (real.y > 0) real.y else screen.heightPixels
        return NavBarRules.strip(w, h, 0, 0, 0, height, thinnest)
    }

    private fun add(strip: Strip) {
        val layout = WindowManager.LayoutParams(
            strip.width, strip.height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = strip.left
            y = strip.top
            // Exactly where Android's bar is, not kept out of it as windows usually are.
            if (Build.VERSION.SDK_INT >= 30) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            title = "OldLauncher Back and Home"
        }
        val view = LinearLayout(service).apply {
            orientation = if (strip.across) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(DIVIDER)
            val size = if (strip.across) strip.height else strip.width
            addView(button("◀  Back", "Back", size) { press("Back", AccessibilityService.GLOBAL_ACTION_BACK) }, half(strip))
            addView(View(service).apply { setBackgroundColor(DIVIDER) }, gap(strip))
            addView(button("●  Home", "Home", size) { press("Home", AccessibilityService.GLOBAL_ACTION_HOME) }, half(strip))
        }
        if (runCatching { windows.addView(view, layout) }.onFailure { Log.w(TAG, "Couldn't cover the navigation bar", it) }.isSuccess) {
            bar = view
            at = strip
        }
    }

    private fun half(strip: Strip) =
        if (strip.across) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)

    private fun gap(strip: Strip): LinearLayout.LayoutParams {
        val line = (2 * density).toInt().coerceAtLeast(1)
        return if (strip.across) LinearLayout.LayoutParams(line, LinearLayout.LayoutParams.MATCH_PARENT)
        else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, line)
    }

    private fun button(text: String, name: String, size: Int, press: () -> Unit) = TextView(service).apply {
        this.text = text
        contentDescription = name
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        // As big as the bar allows, with room above and below.
        setTextSize(TypedValue.COMPLEX_UNIT_PX, (size * 0.42f).coerceAtMost(40 * density))
        paint.isFakeBoldText = true
        isClickable = true
        isFocusable = false
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(PRESSED))
            addState(intArrayOf(), ColorDrawable(BAR))
        }
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            Log.d(TAG, "Pressed $name")
            press()
        }
    }

    private fun removeNow() {
        bar?.let { runCatching { windows.removeView(it) } }
        bar = null
        at = null
    }

    companion object {
        private const val TAG = "BigNavBar"
        /** Thinner than this is gesture navigation's line, too thin for buttons. */
        private const val THINNEST_DP = 40
        private val SETTLE_MS = listOf(700L, 1500L, 3000L)
        private val BAR = Color.rgb(32, 33, 36)
        private val PRESSED = Color.rgb(95, 99, 104)
        private val DIVIDER = Color.rgb(140, 140, 140)

        /** Whether Android shows its Back, Home and Recents buttons, rather than gestures. */
        fun isThreeButton(context: Context) =
            Settings.Secure.getInt(context.contentResolver, "navigation_mode", NavBarRules.THREE_BUTTONS) == NavBarRules.THREE_BUTTONS
    }
}
