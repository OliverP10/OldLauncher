package com.oldlauncher.app.helper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import com.oldlauncher.app.app
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/** Something on screen the helper can point at or press, numbered for Gemini. */
class Element(val id: Int, val node: AccessibilityNodeInfo, val kind: String, val label: String, val bounds: Rect)

/** What was on screen when the helper last looked. [text] is what Gemini is told. */
class Snapshot(val app: String, val packageName: String, val text: String, val elements: Map<Int, Element>) {
    /** Too few words to go on, as in games, maps and some web pages: a picture is needed instead. */
    val needsPicture get() = elements.values.count { it.label.isNotBlank() } < 4
}

/**
 * The helper's eyes and hands: reads what is on screen, shows the glowing edge and the Stop button while the helper
 * is on, points at buttons, and presses them when Gemini has been asked to. The carer turns it on in Android's
 * accessibility settings. While the helper is off it only shows the big Back and Home buttons, if they are on.
 */
class ScreenHelper : AccessibilityService() {
    private lateinit var overlay: HelperOverlay
    private lateinit var navBar: BigNavBar
    private val scope = MainScope()
    @Volatile private var last: Snapshot? = null

    /** The lock screen coming and going, and the screen turning on, all of which the big buttons follow. */
    private val screenChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = navBar.refresh()
    }

    /** The carer switching between buttons and gestures in Android's settings. */
    private val navigationMode by lazy {
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = navBar.refresh()
        }
    }

    override fun onServiceConnected() {
        overlay = HelperOverlay(this)
        navBar = BigNavBar(this)
        running = this
        Helper.screenHelperChanged()
        scope.launch { app.store.config.collect { navBar.setWanted(it.bigNavBar) } }
        registerReceiver(screenChanges, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        contentResolver.registerContentObserver(Settings.Secure.getUriFor("navigation_mode"), false, navigationMode)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Turned round, or the display size changed: Android's bar has moved or changed size.
        if (::navBar.isInitialized) navBar.refresh()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        gone()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        if (running === this) running = null
        homeChecks.forEach(main::removeCallbacks)
        if (::overlay.isInitialized) overlay.hideAll()
        if (::navBar.isInitialized) {
            navBar.remove()
            runCatching { unregisterReceiver(screenChanges) }
            runCatching { contentResolver.unregisterContentObserver(navigationMode) }
        }
        scope.coroutineContext.cancelChildren()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Windows come and go as apps open, and as Android's bar hides for a full-screen video.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            navBar.refresh()
        }
        if (!Helper.isOn) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                Helper.noteTouch()
                val pointed = overlay.highlighted ?: return
                val source = event.source ?: return
                val bounds = Rect().also(source::getBoundsInScreen)
                if (Rect.intersects(bounds, pointed.bounds) && bounds.contains(pointed.bounds.centerX(), pointed.bounds.centerY())) {
                    pointedDone(pointed, pressed = true)
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED, AccessibilityEvent.TYPE_VIEW_SCROLLED -> Helper.noteTouch()
            // An app's window becoming the active one, which Android can report well after saying it opened.
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> checkHome()
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (isCallScreen(event.packageName?.toString().orEmpty(), event.className?.toString().orEmpty())) {
                    return Helper.callStarted(this)
                }
                checkHome()
                checkPointed()
            }
        }
    }

    /** A phone or WhatsApp call ringing or under way, which the helper must not talk over. */
    private fun isCallScreen(pkg: String, type: String): Boolean = when {
        pkg == com.oldlauncher.app.Reach.WHATSAPP -> type.contains("voip", ignoreCase = true)
        pkg.endsWith(".incallui") -> true
        pkg == "com.google.android.dialer" || pkg == "com.android.dialer" -> type.contains("InCall", ignoreCase = true)
        else -> false
    }

    // Reading the screen.

    fun look(): Snapshot {
        val elements = linkedMapOf<Int, Element>()
        val lines = StringBuilder()
        var keyboard = false
        val screen = screenSize()
        val windows = runCatching { windows }.getOrDefault(emptyList())
        val active = rootInActiveWindow
        val roots = windows.filter { w ->
            when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> true
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> {
                    keyboard = true
                    false
                }
                // Pop-ups from Android itself, and the notifications pulled down from the top.
                AccessibilityWindowInfo.TYPE_SYSTEM -> w.isActive || w.isFocused || area(w) > screen.width() * screen.height() * 0.3
                else -> false
            }
        }.sortedByDescending { it.layer }.mapNotNull { it.root }.ifEmpty { listOfNotNull(active) }

        val packageName = (active ?: roots.firstOrNull())?.packageName?.toString().orEmpty()
        val app = appName(packageName)
        for (root in roots) {
            if (elements.size >= MAX_ELEMENTS || lines.length > MAX_CHARS) break
            if (roots.size > 1) {
                val owner = root.packageName?.toString().orEmpty()
                lines.append("— ").append(if (owner == packageName) "main window" else "on top: ${appName(owner)}").append('\n')
            }
            walk(root, false, elements, lines, screen)
        }
        if (keyboard) lines.append("(The on-screen keyboard is showing.)\n")
        if (elements.isEmpty()) {
            Log.d(TAG, "Nothing readable. Windows: " + windows.joinToString { "${it.type}/${it.root?.packageName}/${it.isActive}" } +
                "; active root: ${active?.packageName}")
        }
        val snapshot = Snapshot(app, packageName, lines.toString(), elements)
        last = snapshot
        return snapshot
    }

    private fun walk(node: AccessibilityNodeInfo, inButton: Boolean, out: MutableMap<Int, Element>, lines: StringBuilder, screen: Rect) {
        if (out.size >= MAX_ELEMENTS || lines.length > MAX_CHARS) return
        if (!node.isVisibleToUser) return
        val own = (node.text ?: node.contentDescription)?.toString()?.takeIf { it.isNotBlank() }
        val acts = node.isClickable || node.isEditable || node.isCheckable
        var nowInButton = inButton
        if (acts && (!inButton || node.isEditable || node.isCheckable)) {
            val label = own ?: textsInside(node)
            add(node, kindOf(node), label, out, lines, screen)
            nowInButton = true
        } else if (own != null && !inButton) {
            add(node, if (node.className?.contains("Image") == true) "picture" else "text", own, out, lines, screen)
        } else if (node.isScrollable && !inButton) {
            add(node, "scrolling list", "", out, lines, screen)
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, nowInButton, out, lines, screen) }
    }

    private fun add(node: AccessibilityNodeInfo, kind: String, label: String, out: MutableMap<Int, Element>, lines: StringBuilder, screen: Rect) {
        val bounds = Rect().also(node::getBoundsInScreen)
        if (bounds.width() <= 1 || bounds.height() <= 1) return
        val id = out.size + 1
        val shown = HelperRules.clip(label, if (kind == "text") MAX_TEXT else MAX_LABEL)
        out[id] = Element(id, node, kind, shown, bounds)
        lines.append('[').append(id).append("] ").append(kind)
        if (shown.isNotEmpty()) lines.append(" \"").append(shown.replace('"', '\'')).append('"')
        val states = buildList {
            if (node.isPassword) add("password")
            if (node.isEditable && node.text.isNullOrEmpty()) add("empty")
            if (node.isEditable && Build.VERSION.SDK_INT >= 26) node.hintText?.let { add("hint: $it") }
            if (node.isCheckable) add(if (node.isChecked) "on" else "off")
            if (node.isSelected) add("selected")
            if (!node.isEnabled) add("greyed out")
            if (node.isScrollable) add("can scroll")
        }
        if (states.isNotEmpty()) lines.append(" (").append(states.joinToString(", ")).append(')')
        lines.append(" — ").append(HelperRules.where(bounds.left, bounds.top, bounds.right, bounds.bottom, screen.width(), screen.height()))
        lines.append('\n')
    }

    private fun textsInside(node: AccessibilityNodeInfo): String {
        val found = mutableListOf<String>()
        val waiting = ArrayDeque(listOf(node))
        var looked = 0
        while (waiting.isNotEmpty() && looked++ < 40 && found.sumOf { it.length } < MAX_LABEL) {
            val n = waiting.removeFirst()
            if (n !== node) (n.text ?: n.contentDescription)?.toString()?.takeIf { it.isNotBlank() }?.let(found::add)
            for (i in 0 until n.childCount) n.getChild(i)?.let(waiting::addLast)
        }
        return found.joinToString(", ")
    }

    private fun kindOf(node: AccessibilityNodeInfo): String {
        val type = node.className?.toString().orEmpty()
        return when {
            node.isEditable -> "text box"
            type.endsWith("Switch") -> "switch"
            type.endsWith("CheckBox") -> "tick box"
            type.endsWith("RadioButton") -> "choice"
            node.isCheckable -> "switch"
            else -> "button"
        }
    }

    private fun appName(packageName: String): String = when (packageName) {
        "" -> "unknown"
        this.packageName -> "the home screen"
        else -> runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
    }

    private fun area(w: AccessibilityWindowInfo): Long {
        val r = Rect().also(w::getBoundsInScreen)
        return r.width().toLong() * r.height()
    }

    @Suppress("DEPRECATION")
    fun screenSize(): Rect {
        val metrics = resources.displayMetrics
        return Rect(0, 0, metrics.widthPixels, metrics.heightPixels).also {
            val real = android.graphics.Point()
            getSystemService(android.view.WindowManager::class.java)?.defaultDisplay?.getRealSize(real)
            if (real.x > 0) it.set(0, 0, real.x, real.y)
        }
    }

    /** A JPEG of the screen, at most [MAX_PICTURE] across. Only Android 11 and newer allow it. */
    suspend fun picture(): ByteArray? {
        if (Build.VERSION.SDK_INT < 30) return null
        // Android allows only one a second, so try again once if the last was too recent.
        val bitmap = screenshot() ?: run {
            delay(SCREENSHOT_GAP_MS)
            screenshot()
        } ?: return null
        return withContext(Dispatchers.Default) {
            val scale = minOf(1f, MAX_PICTURE.toFloat() / maxOf(bitmap.width, bitmap.height))
            val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
            ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
        }
    }

    @androidx.annotation.RequiresApi(30)
    private suspend fun screenshot(): Bitmap? {
        val done = CompletableDeferred<Bitmap?>()
        withContext(Dispatchers.Main) {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    buffer.close()
                    done.complete(bitmap)
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "Screenshot failed: $errorCode")
                    done.complete(null)
                }
            })
        }
        return withTimeoutOrNull(3000) { done.await() }
    }

    // Pointing and pressing. Each returns null when done, or what went wrong, for Gemini.

    private fun find(id: Int): Pair<Element?, String?> {
        val snapshot = last ?: return null to "Call look_at_screen first, and wait for its answer before using a number."
        val element = snapshot.elements[id] ?: return null to "There is no number $id. Look at the screen again."
        if (!element.node.refresh() || !element.node.isVisibleToUser) return null to "That has gone from the screen. Look again."
        return element to null
    }

    fun forget() {
        last = null
        clearHighlight()
    }

    /** What the numbered thing said when the screen was last read. */
    fun labelOf(id: Int): String? = last?.elements?.get(id)?.label

    /** Every numbered thing's words, from when the screen was last read. */
    fun labels(): Map<Int, String> = last?.elements?.mapValues { it.value.label }.orEmpty()

    fun highlight(id: Int, caption: String): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        element.node.getBoundsInScreen(element.bounds)
        overlay.highlight(element, caption)
        main.removeCallbacks(watch)
        main.postDelayed(watch, WATCH_MS)
        return null
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Apps built with Jetpack Compose, this launcher among them, don't say when something is pressed. So while the
     * ring is showing, it watches for what it points at going or moving: she has most likely pressed it.
     */
    private val watch = object : Runnable {
        override fun run() {
            if (overlay.highlighted == null) return
            checkPointed()
            if (overlay.highlighted != null) main.postDelayed(this, WATCH_MS)
        }
    }

    /** A ring left on a screen that has changed would point at the wrong thing. */
    private fun checkPointed() {
        val pointed = overlay.highlighted ?: return
        val now = Rect()
        val there = pointed.node.refresh() && pointed.node.isVisibleToUser &&
            rootInActiveWindow?.packageName == pointed.node.packageName
        if (there) pointed.node.getBoundsInScreen(now)
        if (!there || now != pointed.bounds) pointedDone(pointed, pressed = false)
    }

    private fun pointedDone(pointed: Element, pressed: Boolean) {
        if (overlay.highlighted !== pointed) return
        overlay.clearHighlight()
        main.removeCallbacks(watch)
        // Once the new screen has had a moment to appear, so it can be looked at.
        main.postDelayed({
            val app = rootInActiveWindow?.packageName?.toString()?.let(::appName).orEmpty()
            Helper.highlightPressed(pointed.label, pressed, app)
        }, SETTLE_MS)
    }

    fun clearHighlight() = overlay.clearHighlight()

    /** Whether the app on screen is one the helper only shows her around. */
    fun handsOff(): String? {
        val snapshot = last ?: return null
        return if (HelperRules.handsOff(snapshot.packageName, snapshot.app)) {
            "The helper isn't allowed to press or type in ${snapshot.app}. Point things out with highlight and let her do it, or suggest she asks family."
        } else null
    }

    suspend fun press(id: Int): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        handsOff()?.let { return it }
        overlay.clearHighlight()
        var target: AccessibilityNodeInfo? = element.node
        val size = maxOf(1L, element.bounds.width().toLong() * element.bounds.height())
        repeat(4) {
            val here = target ?: return@repeat
            if (here.isClickable && here.isEnabled) {
                val r = Rect().also(here::getBoundsInScreen)
                if (r.width().toLong() * r.height() <= size * 8 && here.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return null
            }
            target = here.parent
        }
        // Nothing would take the press, so touch the middle of it instead, as a finger would.
        return if (tap(element.bounds.exactCenterX(), element.bounds.exactCenterY())) null else "It couldn't be pressed."
    }

    suspend fun type(id: Int, text: String): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        handsOff()?.let { return it }
        val node = element.node
        if (node.isPassword) return "Never type passwords. Ask her to type it herself, or to ask family."
        if (!node.isEditable) return "That isn't somewhere to type."
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) null else "It couldn't type there."
    }

    suspend fun scroll(down: Boolean, id: Int?): String? {
        val start = if (id != null) find(id).let { (e, p) -> e?.node ?: return p } else null
        var node = start
        while (node != null && !node.isScrollable) node = node.parent
        val list = node ?: biggestScrollable()
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (list != null && list.performAction(action)) return null
        // Some lists only move for a finger.
        val screen = screenSize()
        val x = screen.exactCenterX()
        val (from, to) = if (down) screen.height() * 0.7f to screen.height() * 0.3f else screen.height() * 0.3f to screen.height() * 0.7f
        return if (swipe(x, from, x, to)) null else "It couldn't scroll."
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    private suspend fun tap(x: Float, y: Float) = gesture(Path().apply { moveTo(x, y) }, 60)

    private suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) =
        gesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 350)

    private suspend fun gesture(path: Path, ms: Long): Boolean {
        val done = CompletableDeferred<Boolean>()
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val sent = withContext(Dispatchers.Main) {
            dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { done.complete(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { done.complete(false) }
            }, null)
        }
        return sent && (withTimeoutOrNull(2000) { done.await() } ?: false)
    }

    private fun biggestScrollable(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        val waiting = ArrayDeque(listOf(root))
        var looked = 0
        while (waiting.isNotEmpty() && looked++ < 600) {
            val n = waiting.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) {
                val r = Rect().also(n::getBoundsInScreen)
                val a = r.width().toLong() * r.height()
                if (a > bestArea) { best = n; bestArea = a }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(waiting::addLast)
        }
        return best
    }

    // The glowing edge and the Stop button.

    fun showOn(state: HelperState) {
        checkHome()
        overlay.show(state)
    }

    /**
     * Hides the Stop button on her home screen and shows it everywhere else. Android says a new window has opened
     * before it has finished opening it, so what is showing is checked again a little later too.
     */
    private fun checkHome() {
        homeChecks.forEach(main::removeCallbacks)
        main.post(homeChecks.first())
        HOME_CHECK_MS.zip(homeChecks.drop(1)).forEach { (ms, check) -> main.postDelayed(check, ms) }
    }

    private val homeChecks = List(HOME_CHECK_MS.size + 1) {
        Runnable { rootInActiveWindow?.packageName?.let { overlay.setOnHome(it == packageName) } }
    }

    fun hideAll() = overlay.hideAll()

    companion object {
        private const val TAG = "ScreenHelper"
        private const val MAX_ELEMENTS = 150
        private const val MAX_CHARS = 9000
        private const val MAX_LABEL = 120
        private const val MAX_TEXT = 400
        private const val MAX_PICTURE = 1024
        private const val WATCH_MS = 600L
        private const val SETTLE_MS = 1200L
        private const val SCREENSHOT_GAP_MS = 1100L
        private val HOME_CHECK_MS = listOf(500L, 1500L, 3000L)

        @Volatile var running: ScreenHelper? = null
            private set

        fun isTurnedOn(context: Context): Boolean {
            val me = ComponentName(context, ScreenHelper::class.java)
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return on.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
