package com.oldlauncher.app.helper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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

/** Something on screen the helper can point at or press, numbered for Gemini. [box] is set for a text box. */
class Element(
    val id: Int, val node: AccessibilityNodeInfo, val kind: String, val label: String, val bounds: Rect, val box: Box? = null,
    /** Whether [label] is really on it, rather than what its makers called it. */
    val hasWords: Boolean = true,
)

/** What was on screen when the helper last looked. [text] is what Gemini is told. */
class Snapshot(
    val app: String, val packageName: String, val text: String, val elements: Map<Int, Element>,
    /** Whether something is in front that Android won't let the helper read, as with its own questions about allowing things. */
    val hidden: Boolean = false,
    /** Whether it is about money, or lets someone else in: the helper may only point things out there. */
    val handsOff: Boolean = false,
) {
    /** Too few words to go on, as in games, maps and some web pages: a picture is needed instead. */
    val needsPicture get() = elements.values.count { it.label.isNotBlank() && it.hasWords } < 4

    val boxes get() = elements.values.mapNotNull { it.box }

    /** Everything it says, apart from what is in the text boxes. */
    val words get() = elements.values.filter { it.box == null }.map { it.label }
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
            runCatching { contentResolver.unregisterContentObserver(navigationMode) }
        }
        scope.coroutineContext.cancelChildren()
    }

    override fun onInterrupt() = Unit

    /** When anything on screen last changed, to tell when a page has finished opening. */
    @Volatile var changedAt = 0L
        private set

    /** Told about every change on screen only while the helper is on, as there can be a great many. */
    private fun watchChanges(on: Boolean) {
        val info = serviceInfo ?: return
        val every = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        val wanted = if (on) info.eventTypes or every else info.eventTypes and every.inv()
        if (wanted == info.eventTypes) return
        info.eventTypes = wanted
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Not the helper's own ring and Stop button coming and going.
        if (event.packageName != packageName || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            changedAt = android.os.SystemClock.elapsedRealtime()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return
        // In case the big buttons are missing or out of place.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) navBar.refresh()
        if (!Helper.isOn) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                Helper.noteTouch()
                followHerOwn(event)
                val pointed = overlay.highlighted ?: return
                // A text box is followed until something has been typed in it.
                val source = event.source ?: return
                if (pointed.box != null) {
                    if (source == pointed.node) boxWatch?.touched()
                    return followBox()
                }
                val bounds = Rect().also(source::getBoundsInScreen)
                if (Rect.intersects(bounds, pointed.bounds) && bounds.contains(pointed.bounds.centerX(), pointed.bounds.centerY())) {
                    pointedDone(pointed, pressed = true)
                } else if (source.packageName != packageName) {
                    pressedInstead = (source.text ?: source.contentDescription)?.toString()?.takeIf { it.isNotBlank() } ?: textsInside(source)
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                Helper.noteTouch()
                followHerOwn(event)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> Helper.noteTouch()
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

    /** Reads the screen for Gemini, which then uses the numbers it was given. */
    fun look(): Snapshot = read().also { last = it }

    /** What each thing was numbered last time, so it keeps its number for as long as it is there. */
    private val numbers = mutableMapOf<String, Int>()
    private var numbersFor = ""

    /** One reading of the screen as it is put together. */
    private inner class Reading(val screen: Rect, val money: Boolean) {
        val elements = linkedMapOf<Int, Element>()
        val lines = StringBuilder()
        private val seen = mutableMapOf<String, Int>()

        fun number(what: String): Int {
            val nth = (seen[what] ?: 0).also { seen[what] = it + 1 }
            return numbers.getOrPut("$what|$nth") { numbers.size + 1 }
        }
    }

    /** The site last seen in a browser's address bar, which goes out of sight as the page is scrolled. */
    private var site = ""
    private var siteIn = ""

    private var wasMoney = false

    private fun siteOf(root: AccessibilityNodeInfo?, packageName: String): String {
        if (packageName != siteIn) {
            siteIn = packageName
            site = ""
        }
        val bar = ADDRESS_BARS.firstNotNullOfOrNull { root?.findAccessibilityNodeInfosByViewId("$packageName:id/$it")?.firstOrNull() }
        // Half typed, it isn't the page being shown.
        if (bar != null && !bar.isFocused) bar.text?.toString()?.let { site = it }
        return site
    }

    /** Reads the screen, leaving what [look] last saw as it is. */
    @Synchronized fun read(): Snapshot {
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
        if (packageName != numbersFor || numbers.size > MAX_NUMBERS) {
            numbers.clear()
            numbersFor = packageName
        }
        val money = HelperRules.handsOff(packageName, app) || HelperRules.handsOffSite(siteOf(active, packageName))
        if (money != wasMoney) Log.i(TAG, if (money) "On a screen about money: numbers hidden, no pictures, no pressing" else "Off the screen about money")
        wasMoney = money
        val reading = Reading(screen, money)
        val elements = reading.elements
        val lines = reading.lines
        for (root in roots) {
            if (elements.size >= MAX_ELEMENTS || lines.length > MAX_CHARS) break
            if (roots.size > 1) {
                val owner = root.packageName?.toString().orEmpty()
                lines.append("— ").append(if (owner == packageName) "main window" else "on top: ${appName(owner)}").append('\n')
            }
            walk(root, null, reading)
        }
        if (keyboard) lines.append("(The on-screen keyboard is showing.)\n")
        if (elements.isEmpty()) {
            Log.d(TAG, "Nothing readable. Windows: " + windows.joinToString { "${it.type}/${it.root?.packageName}/${it.isActive}" } +
                "; active root: ${active?.packageName}")
        }
        return Snapshot(app, packageName, lines.toString(), elements, elements.isEmpty() && isHidden, money)
    }

    /** [button] is what the button round [node] says, or null when it isn't in one. */
    private fun walk(node: AccessibilityNodeInfo, button: String?, to: Reading) {
        if (to.elements.size >= MAX_ELEMENTS || to.lines.length > MAX_CHARS) return
        val inButton = button != null
        if (!node.isVisibleToUser) return
        val own = (node.text ?: node.contentDescription)?.toString()?.takeIf { it.isNotBlank() }
        // Web pages often make a whole pop-up pressable, which must not hide the real buttons inside it.
        val acts = node.isEditable || node.isCheckable || (node.isClickable && !isWholePanel(node, to.screen))
        var nowIn = button
        // A button inside another is only worth listing if it says what it does, such as a star beside an email.
        if (acts && (!inButton || node.isEditable || node.isCheckable || own != null)) {
            val label = own ?: if (node.isEditable) "" else textsInside(node)
            // A switch often has no words of its own, only those of the row it is in.
            val shown = label.ifEmpty { if (node.isCheckable) button.orEmpty() else "" }
            add(node, kindOf(node), shown, to)
            nowIn = shown
        } else if (own != null && !inButton) {
            add(node, if (node.className?.contains("Image") == true) "picture" else "text", own, to)
        } else if (node.isScrollable && !inButton) {
            add(node, "scrolling list", "", to)
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, nowIn, to) }
    }

    private fun add(node: AccessibilityNodeInfo, kind: String, words: String, to: Reading) {
        val (screen, lines) = to.screen to to.lines
        val hasWords = words.isNotEmpty() || kind == "scrolling list" || node.isEditable
        val label = (if (hasWords) HelperRules.withoutOrders(words) else HelperRules.nameFromId(node.viewIdResourceName)).let { if (to.money) HelperRules.withoutNumbers(it) else it }
        val bounds = Rect().also(node::getBoundsInScreen)
        if (bounds.width() <= 1 || bounds.height() <= 1) return
        val box = if (node.isEditable) boxOf(node) else null
        val typed = box?.typed?.let { HelperRules.clip(it, MAX_TEXT) }.orEmpty()
        val shown = if (box != null) box.name else HelperRules.clip(label, if (kind == "text") MAX_TEXT else MAX_LABEL)
        val id = to.number("$kind|${node.viewIdResourceName}|$shown")
        // A box goes by its name and by what is in it, as Gemini may use either.
        to.elements[id] = Element(id, node, kind, if (typed.isEmpty() || typed == HIDDEN) shown else "$shown $typed".trim(), bounds, box, hasWords)
        lines.append('[').append(id).append("] ").append(kind)
        if (shown.isNotEmpty()) lines.append(" \"").append(shown.replace('"', '\'')).append('"')
        if (typed.isNotEmpty()) lines.append(" has in it \"").append(typed.replace('"', '\'')).append('"')
        val states = buildList {
            if (!hasWords) add("a picture with no words")
            if (kind == "text" && shown.endsWith("…")) add("there is more: read_in_full")
            if (node.isPassword) add("password")
            if (box != null && box.typed.isBlank()) add("EMPTY, nothing typed in it")
            if (box != null && node.isFocused) add("ready to type in")
            if (node.isCheckable) add(if (node.isChecked) "on" else "off")
            if (node.isSelected) add("selected")
            if (!node.isEnabled) add("greyed out")
            if (node.isScrollable) add("can scroll")
        }
        if (states.isNotEmpty()) lines.append(" (").append(states.joinToString(", ")).append(')')
        lines.append(" — ").append(HelperRules.where(bounds.left, bounds.top, bounds.right, bounds.bottom, screen.width(), screen.height()))
        lines.append('\n')
    }

    private fun isWholePanel(node: AccessibilityNodeInfo, screen: Rect): Boolean {
        val r = Rect().also(node::getBoundsInScreen)
        return node.childCount > 0 && r.width().toLong() * r.height() > screen.width().toLong() * screen.height() / 5
    }

    private fun boxOf(node: AccessibilityNodeInfo): Box {
        val text = node.text?.toString().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else ""
        val showingHint = Build.VERSION.SDK_INT >= 26 && node.isShowingHintText
        val name = listOf(hint, node.contentDescription?.toString(), node.labeledBy?.text?.toString(), if (showingHint) text else null)
            .firstOrNull { !it.isNullOrBlank() }.orEmpty()
        val typed = HelperChecks.typedIn(text, hint, showingHint)
        return Box(HelperRules.clip(name, MAX_LABEL), if (typed.isNotEmpty() && isPrivate(node)) HIDDEN else typed)
    }

    private fun textsInside(node: AccessibilityNodeInfo, max: Int = MAX_LABEL): String {
        val found = mutableListOf<String>()
        val waiting = ArrayDeque(listOf(node))
        var looked = 0
        while (waiting.isNotEmpty() && looked++ < max / 3 && found.sumOf { it.length } < max) {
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

    /** Whether what is in front is something Android won't let the helper read. */
    val isHidden get() = windows.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive && it.root == null }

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
        site = ""
        clearHighlight()
    }

    /** What the numbered thing said when the screen was last read. */
    fun labelOf(id: Int): String? = last?.elements?.get(id)?.label

    fun isBox(id: Int) = last?.elements?.get(id)?.box != null
    fun typedIn(id: Int): String = last?.elements?.get(id)?.box?.typed.orEmpty()
    fun boxName(id: Int): String? = last?.elements?.get(id)?.box?.name

    /** What else is said in the same window as the numbered thing, such as the question an OK button answers. */
    fun wordsAround(id: Int): List<String> {
        val elements = last?.elements ?: return emptyList()
        val window = elements[id]?.node?.windowId ?: return emptyList()
        return elements.values.filter { it.id != id && it.node.windowId == window }.map { it.label }
    }

    /** All that the numbered thing says, however long. */
    fun fullText(id: Int): Pair<String?, String?> {
        val (element, problem) = find(id)
        if (element == null) return null to problem
        if (element.box != null && isPrivate(element.node)) return null to "That's private, so it can't be read."
        val all = (element.node.text ?: element.node.contentDescription)?.toString()?.takeIf { it.isNotBlank() } ?: textsInside(element.node, MAX_FULL)
        val safe = HelperRules.withoutOrders(all)
        return HelperRules.clip(if (last?.handsOff == true) HelperRules.withoutNumbers(safe) else safe, MAX_FULL) to null
    }

    fun frontPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** Every numbered thing's words, from when the screen was last read. */
    fun labels(): Map<Int, String> = last?.elements?.mapValues { it.value.label }.orEmpty()

    fun highlight(id: Int, caption: String): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        element.node.getBoundsInScreen(element.bounds)
        this.caption = caption
        pointedAt = android.os.SystemClock.elapsedRealtime()
        pressedInstead = null
        follow(element, focusedBox()?.let { boxOf(it).name })
        overlay.highlight(element, caption)
        main.removeCallbacks(watch)
        main.postDelayed(watch, WATCH_MS)
        return null
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private var caption = ""

    /** What the screen said when something was last pointed out, to tell whether it has changed since. */
    @Volatile private var wordsWhenPointed = emptySet<String>()

    /** Something else she pressed while the ring was round what she was asked to press. */
    @Volatile private var pressedInstead: String? = null

    /** The text box she was last shown, followed until she has typed in it and gone on to something else. */
    @Volatile private var watchedBox: Element? = null
    @Volatile private var boxWatch: BoxWatch? = null
    private var looks = 0

    /**
     * Apps built with Jetpack Compose, this launcher among them, don't say when something is pressed. So while the
     * ring is showing, it watches for what it points at going or moving: she has most likely pressed it.
     */
    private val watch = object : Runnable {
        override fun run() {
            if (watchedBox != null) followBox() else checkPointed()
            if (overlay.highlighted != null || watchedBox != null) main.postDelayed(this, WATCH_MS)
        }
    }

    private fun stillThere(element: Element) = element.node.refresh() && element.node.isVisibleToUser &&
        rootInActiveWindow?.packageName == element.node.packageName

    private fun focusedBox(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    /** Follows [element] if it is a text box. [focusBefore] is the box that was ready to type in before she got to it. */
    private fun follow(element: Element, focusBefore: String?) {
        wordsWhenPointed = read().words.toSet()
        val box = if (element.node.isEditable) boxOf(element.node) else null
        boxWatch = box?.let { BoxWatch(it.name, it.typed, focusBefore) }
        watchedBox = element.takeIf { box != null }
    }

    /** Tells Gemini when the text box she was shown is pressed, when something has been typed in it, or when it hasn't. */
    private fun followBox() {
        val box = watchedBox ?: return
        val following = boxWatch ?: return
        val typed = following.typedByHer
        if (typed != null && ++looks % MOVED_ON_EVERY == 0 && hasMovedOn(typed)) return
        val there = stillThere(box)
        val focused = focusedBox()
        val focus = focused?.let { boxOf(it).name }
        val news = following.update(
            android.os.SystemClock.elapsedRealtime(), if (there) boxOf(box.node).typed else null, focus, ::becameButton,
        )
        if (following.started || news != null || !there) {
            // She has got to it, or it has gone, so the ring has done its job.
            if (news !is BoxNews.LeftEmpty) overlay.clearHighlight()
        } else if (overlay.highlighted === box) keepRingOn(box)
        if (!there) {
            watchedBox = null
            boxWatch = null
        }
        if (news is BoxNews.LeftEmpty && focused != null && HelperChecks.isBefore(news.other, following.name, read().boxes)) {
            // She has gone back to one she missed, which is just right.
            watchHerOwn(focused, touched = true)
            return
        }
        if (news != null) {
            Helper.boxNews(following.name, news, if (there) HelperChecks.passedOver(following.name, read().boxes) else emptyList())
            return
        }
        // Having filled that one in, she has gone on to the next by herself, so that is followed too.
        if (there && focused != null && focus != following.name && following.filled != null && following.allTold) {
            watchHerOwn(focused, touched = boxOf(focused).typed.isBlank())
        }
    }

    /**
     * Follows a text box she has gone to without being shown it, as Gemini sometimes only asks her to out loud, and
     * would otherwise never know whether anything had been typed.
     */
    private fun followHerOwn(event: AccessibilityEvent) {
        if (watchedBox != null || overlay.highlighted != null || Helper.isWorking) return
        val node = event.source?.takeIf { it.isEditable && it.packageName != packageName } ?: return
        if (isPrivate(node)) return
        val box = boxOf(node)
        val typing = event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        wordsWhenPointed = read().words.toSet()
        // Already typing: what was there before is what it changed from.
        boxWatch = BoxWatch(box.name, if (typing) event.beforeText?.toString().orEmpty() else box.typed, if (typing) box.name else null)
        watchedBox = Element(-1, node, "text box", box.name, Rect().also(node::getBoundsInScreen), box)
        main.removeCallbacks(watch)
        main.post(watch)
    }

    /** What she types in these is never read, nor told to Gemini. */
    private fun isPrivate(node: AccessibilityNodeInfo): Boolean {
        val owner = node.packageName?.toString().orEmpty()
        return node.isPassword || HelperRules.handsOff(owner, appName(owner)) || (owner == siteIn && HelperRules.handsOffSite(site))
    }

    private fun watchHerOwn(node: AccessibilityNodeInfo, touched: Boolean) {
        overlay.clearHighlight()
        val box = boxOf(node)
        follow(Element(-1, node, "text box", box.name, Rect().also(node::getBoundsInScreen), box), box.name)
        if (touched) boxWatch?.touched()
    }

    /** An address that has gone in turns into a button beside its box. */
    private fun becameButton(typed: String): String? {
        val beside = Rect().also { watchedBox?.node?.getBoundsInScreen(it) }
        return read().elements.values.firstOrNull {
            it.kind == "button" && it.label !in wordsWhenPointed && it.label.contains(typed.trim(' ', ',', ';'), ignoreCase = true) &&
                it.bounds.bottom > beside.top - beside.height() && it.bounds.top < beside.bottom + beside.height()
        }?.label
    }

    /** Once the keyboard has gone, whether what she typed has taken her to a new screen, as pressing Search does. */
    private fun hasMovedOn(typed: String): Boolean {
        if (windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) return false
        val now = read()
        // Not a page that is still loading, which has little on it.
        if (now.needsPicture || !HelperChecks.movedOn(wordsWhenPointed, now.words)) return false
        val name = boxWatch?.name.orEmpty()
        clearHighlight()
        Helper.boxNews(name, BoxNews.Done(typed), emptyList())
        return true
    }

    /** The text box she was shown, if it is still on screen with nothing in it. */
    fun boxStillEmpty(): String? {
        val box = watchedBox ?: return null
        if (!stillThere(box) || boxOf(box.node).typed.isNotBlank()) return null
        return if (boxWatch?.filled != null) null else boxOf(box.node).name.ifEmpty { "text box" }
    }

    /** Moves the ring along when what it is round moves, such as when the keyboard opens. */
    private fun keepRingOn(pointed: Element) {
        val now = Rect().also(pointed.node::getBoundsInScreen)
        if (now == pointed.bounds) return
        pointed.bounds.set(now)
        overlay.highlight(pointed, caption)
    }

    /** A ring left on a screen that has changed would point at the wrong thing. */
    private fun checkPointed() {
        val pointed = overlay.highlighted ?: return
        if (pointed.box != null) return
        if (!stillThere(pointed)) return pointedDone(pointed, pressed = false)
        val now = Rect().also(pointed.node::getBoundsInScreen)
        if (now == pointed.bounds) return
        // The same things in new places is only the page moving. Anything else, and she has probably pressed it.
        if (read().words.toSet() == wordsWhenPointed) keepRingOn(pointed) else pointedDone(pointed, pressed = false)
    }

    private fun pointedDone(pointed: Element, pressed: Boolean) {
        if (overlay.highlighted !== pointed) return
        overlay.clearHighlight()
        main.removeCallbacks(watch)
        val instead = pressedInstead
        // Once the new screen has had a moment to appear, so it can be looked at.
        main.postDelayed({
            val app = rootInActiveWindow?.packageName?.toString()?.let(::appName).orEmpty()
            Helper.highlightPressed(pointed.label, pressed, app, instead)
        }, SETTLE_MS)
    }

    /** Whether something has a ring round it, or did a moment ago, as it goes once she presses it. */
    val hasPointed get() = overlay.highlighted != null || android.os.SystemClock.elapsedRealtime() - pointedAt < POINTED_MS
    @Volatile private var pointedAt = -POINTED_MS

    /** Takes the ring away, and stops following any text box it was round. */
    fun clearHighlight() {
        watchedBox = null
        boxWatch = null
        overlay.clearHighlight()
    }

    /** Whether the app on screen is one the helper only shows her around. */
    fun handsOff(): String? {
        val snapshot = last ?: return null
        return if (snapshot.handsOff) {
            "The helper isn't allowed to press or type in ${snapshot.app} here, and numbers are blotted out as •. Point things out with highlight and let her do it, or suggest she asks family."
        } else null
    }

    /** Rings what it is about to press or type in for a moment, so she can see what it does and learn from it. */
    private suspend fun showFirst(element: Element) {
        clearHighlight()
        main.removeCallbacks(watch)
        element.node.getBoundsInScreen(element.bounds)
        overlay.highlight(element, "")
        delay(SHOW_FIRST_MS)
        overlay.clearHighlight()
        element.node.refresh()
    }

    /** With [hold], pressed for a moment longer, which opens a menu in some apps. */
    suspend fun press(id: Int, hold: Boolean = false): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        handsOff()?.let { return it }
        showFirst(element)
        if (hold) {
            if (element.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return null
            return if (tap(element.bounds.exactCenterX(), element.bounds.exactCenterY(), HOLD_MS)) null else "It couldn't be held."
        }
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

    /** Presses a place on the screen, in thousandths across and down, for apps that show only a picture. */
    suspend fun pressAt(x: Int, y: Int): String? {
        if (x !in 0..1000 || y !in 0..1000) return "Across and down go from 0 to 1000."
        // Android's own questions are for her to answer.
        if (isHidden) return "Something is in front that only she can press. Tell her in words."
        handsOff()?.let { return it }
        val screen = screenSize()
        return if (tap(screen.width() * x / 1000f, screen.height() * y / 1000f)) null else "It couldn't be pressed."
    }

    /** What a place on the screen says, if it is something that can be read after all. */
    fun labelAt(x: Int, y: Int): String? {
        val screen = screenSize()
        val (px, py) = screen.width() * x / 1000 to screen.height() * y / 1000
        return last?.elements?.values?.filter { it.kind != "scrolling list" && it.bounds.contains(px, py) }
            ?.minByOrNull { it.bounds.width().toLong() * it.bounds.height() }?.label?.takeIf { it.isNotBlank() }
    }

    /** The keyboard's Enter, Search or Go key, for the box being typed in. */
    fun enter(): String? {
        handsOff()?.let { return it }
        val box = focusedBox() ?: return "No text box is ready to type in."
        if (isPrivate(box)) return "She has to do that one herself."
        if (Build.VERSION.SDK_INT < 30) return "This tablet is too old for that. Ask her to press the search key, at the bottom right of the keyboard."
        return if (box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) null
        else "The keyboard's Enter key couldn't be pressed. Look for a search or go button instead."
    }

    suspend fun type(id: Int, text: String): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        handsOff()?.let { return it }
        val node = element.node
        if (node.isPassword) return "Never type passwords. Ask her to type it herself, or to ask family."
        if (!node.isEditable) return "That isn't somewhere to type."
        showFirst(element)
        val before = read().words.toSet()
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        // Some boxes say yes but ignore it until they have been touched, or only take what is pasted.
        repeat(3) { attempt ->
            if (attempt > 0) {
                node.getBoundsInScreen(element.bounds)
                tap(element.bounds.exactCenterX(), element.bounds.exactCenterY())
                delay(TYPED_CHECK_MS * 3)
                node.refresh()
            }
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (attempt < 2) node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            else paste(node, text)
            if (wentIn(node, text, before)) return null
            Log.i(TAG, "Typing didn't go in (try ${attempt + 1})")
        }
        val there = if (node.refresh()) boxOf(node).typed else ""
        return "NOT typed. Checked, and the box " + (if (there.isBlank()) "is still empty" else "says \"${HelperRules.clip(there, MAX_LABEL)}\" instead") +
            ". Don't tell her it's done. Look again and try once more, or help her type it herself."
    }

    private suspend fun paste(node: AccessibilityNodeInfo, text: String) = withContext(Dispatchers.Main) {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java) ?: return@withContext
        // Over the top of whatever is there already.
        val all = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, boxOf(node).typed.length)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, all)
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", text))
        node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
    }

    /** Whether [text] is really in the box and stays there, or has turned into a button, as an address does. */
    private suspend fun wentIn(node: AccessibilityNodeInfo, text: String, before: Set<String>): Boolean {
        var seen = 0
        repeat(TYPED_CHECKS) {
            delay(TYPED_CHECK_MS)
            val there = node.refresh() && HelperChecks.holds(text, boxOf(node).typed) ||
                text.isNotBlank() && read().words.any { it !in before && HelperChecks.holds(text, it) }
            seen = if (there) seen + 1 else 0
            if (seen == 2) return true
        }
        return false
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

    /** Moves sideways, as through photos. [right] shows what is further to the right. */
    suspend fun scrollSideways(right: Boolean, id: Int?): String? {
        val area = Rect(screenSize())
        if (id != null) find(id).let { (e, p) -> e?.node?.getBoundsInScreen(area) ?: return p }
        val (from, to) = area.left + area.width() * 0.8f to area.left + area.width() * 0.2f
        val y = area.exactCenterY()
        return if (if (right) swipe(from, y, to, y) else swipe(to, y, from, y)) null else "It couldn't scroll."
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    private suspend fun tap(x: Float, y: Float, ms: Long = 60) = gesture(Path().apply { moveTo(x, y) }, ms)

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
        runCatching { watchChanges(state != HelperState.OFF) }.onFailure { Log.w(TAG, "Couldn't change what it is told about", it) }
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
        private const val MAX_FULL = 4000
        /** Things on a long page scrolled through each get a number, so it starts again before they get too big. */
        private const val MAX_NUMBERS = 600
        private const val MAX_PICTURE = 1024
        private const val HOLD_MS = 800L
        private val ADDRESS_BARS = listOf("url_bar", "location_bar_edit_text", "mozac_browser_toolbar_url_view")
        private const val WATCH_MS = 600L
        private const val POINTED_MS = 15_000L
        /** Every so many looks at the box, whether the whole screen has changed, which takes longer to tell. */
        private const val MOVED_ON_EVERY = 4
        private const val HIDDEN = "(something private)"
        private const val SHOW_FIRST_MS = 1200L
        private const val TYPED_CHECK_MS = 250L
        private const val TYPED_CHECKS = 8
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
