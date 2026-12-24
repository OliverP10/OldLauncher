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
import android.provider.Telephony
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
    /** Set for what the app can't see itself: it is the gap from [node] to this, as with the box in the messages app. */
    val upTo: AccessibilityNodeInfo? = null,
    /** Set for a row that is several things side by side: the last of them. */
    val end: AccessibilityNodeInfo? = null,
) {
    /** Puts where it is now in [to]. */
    fun place(to: Rect = Rect()): Rect {
        node.getBoundsInScreen(to)
        if (end != null && end.refresh()) {
            val last = Rect().also(end::getBoundsInScreen)
            // Not if it goes on down the page, as the ring would be round far more than what she is to look at.
            if (!last.isEmpty && last.bottom - to.top in 1..to.height() * MOST_ROWS) to.union(last)
        }
        val next = Rect().also { (upTo ?: return to).getBoundsInScreen(it) }
        to.set(to.right, minOf(to.top, next.top), next.left, maxOf(to.bottom, next.bottom))
        return to
    }

    private companion object {
        const val MOST_ROWS = 4
    }
}

/** What was on screen when the helper last looked. [text] is what Gemini is told. */
class Snapshot(
    val app: String, val packageName: String, val text: String, val elements: Map<Int, Element>,
    /** Whether something is in front that Android won't let the helper read, as with its own questions about allowing things. */
    val hidden: Boolean = false,
    /** Whether it is about money, or lets someone else in: the helper may only point things out there. */
    val handsOff: Boolean = false,
    /** Whether a browser is showing but nothing in its page can be read, though she may see it perfectly well. */
    val pageMissing: Boolean = false,
) {
    /** Too few words to go on, as in games, maps and some web pages: a picture is needed instead. */
    val needsPicture get() = pageMissing || elements.values.count { it.label.isNotBlank() && it.hasWords } < 4

    /** Whether the app that has just been opened has nothing of its own on the screen yet, only what was there before it. */
    val opening get() = elements.isNotEmpty() && elements.values.none { it.node.packageName == packageName }

    val boxes get() = elements.values.mapNotNull { it.box }

    /** Everything it says, apart from what is in the text boxes. */
    val words get() = elements.values.filter { it.box == null }.map { it.label }
}

/** A web page as it can be read, with what each of its [lines] is on the screen. */
class WebPage(val title: String, val address: String, val lines: List<Line>, val nodes: List<AccessibilityNodeInfo>, val ends: List<AccessibilityNodeInfo>)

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
        val every = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        val wanted = if (on) info.eventTypes or every else info.eventTypes and every.inv()
        if (wanted == info.eventTypes) return
        info.eventTypes = wanted
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return noteArrived(event)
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
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                Helper.noteTouch()
                // Moving the page isn't pressing what the ring is round, though it does move or hide it.
                if (pointedIn != null && event.source.let { it == null || it == pointedIn }) pointedMoved = true
            }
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
    private inner class Reading(val screen: Rect, val money: Boolean, val browser: Boolean) {
        /** Tabs that aren't the one open, which are only counted. She may have dozens. */
        var otherTabs = 0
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

    /** Something new has come in, most often with a sound that she may ask about. Only which app it is goes any further. */
    private fun noteArrived(event: AccessibilityEvent) {
        val what = event.parcelableData as? android.app.Notification ?: return
        if (!Helper.isOn || event.packageName == packageName || what.flags and (android.app.Notification.FLAG_ONGOING_EVENT or android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
        Helper.arrived(appName(event.packageName?.toString().orEmpty()))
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
        val reading = Reading(screen, money, browser = site.isNotEmpty())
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
        if (packageName == Telephony.Sms.getDefaultSmsPackage(this)) addHiddenBox(reading)
        // Once chosen, who it is to is shown beside the To box, which then looks empty.
        HelperChecks.recipients(elements.values.map { it.label })?.let { who ->
            elements.values.filter { it.box?.typed?.isBlank() == true && HelperChecks.isForAddress(it.box.name) }.forEach { to ->
                val at = lines.indexOf("\n[${to.id}] ").takeIf { it >= 0 } ?: return@forEach
                val from = lines.indexOf(EMPTY_BOX, at)
                if (from in at..<lines.indexOf("\n", at + 1)) lines.replace(from, from + EMPTY_BOX.length, "DONE: it is going to ${HelperRules.clip(who, 100)}")
            }
        }
        HelperChecks.rows(elements.values.filter { it.kind == "text" || it.kind == "button" }.map { HelperChecks.Cell(it.label, it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom, it.kind == "button") })
            .takeIf { it.isNotEmpty() }?.let { rows -> lines.append("Reading across, each line here is one row of what is listed above:\n").append(rows.joinToString("\n").take(MAX_ROWS)).append('\n') }
        if (reading.otherTabs > 0) lines.append("(${reading.otherTabs} other tabs are open in the browser, not listed here.)\n")
        val pageMissing = reading.browser && HelperChecks.pageMissing(
            // The page as a whole is listed too, or a stand-in for it called "Web View" until Chrome is ready to say what is in it.
            elements.values.filter { it.kind != "text" || it.bounds.height() < screen.height() / 2 }.map { it.bounds.centerY() }, screen.height(),
        )
        if (pageMissing) lines.append(PAGE_MISSING)
        if (keyboard) lines.append("(The on-screen keyboard is showing.)\n")
        if (elements.isEmpty()) {
            Log.d(TAG, "Nothing readable. Windows: " + windows.joinToString { "${it.type}/${it.root?.packageName}/${it.isActive}" } +
                "; active root: ${active?.packageName}")
        }
        return Snapshot(app, packageName, lines.toString(), elements, elements.isEmpty() && isHidden, money, pageMissing)
    }

    /** Google's messages app hides its box from other apps, but not the buttons either side of it. */
    private fun addHiddenBox(to: Reading) {
        if (to.elements.values.any { it.box != null }) return
        val buttons = to.elements.values.filter { it.kind == "button" }
        val left = buttons.filter { ATTACH.containsMatchIn(it.label) }.minByOrNull { it.bounds.left } ?: return
        val right = buttons.filter { it.bounds.left > left.bounds.right && kotlin.math.abs(it.bounds.centerY() - left.bounds.centerY()) < left.bounds.height() }
            .minByOrNull { it.bounds.left } ?: return
        if (right.bounds.left - left.bounds.right < to.screen.width() / 10) return
        val id = to.number("hidden box")
        val box = Element(id, left.node, "text box", TEXT_BOX, Rect(), upTo = right.node).also { it.place(it.bounds) }
        to.elements[id] = box
        val at = box.bounds
        to.lines.append("[$id] text box \"$TEXT_BOX\" (the app can't see what is in it) — ")
            .append(HelperRules.where(at.left, at.top, at.right, at.bottom, to.screen.width(), to.screen.height())).append('\n')
    }

    /** The number that the open chat is with, when it isn't in the contacts: it is beside the button to call it. */
    fun numberOpen(): String? {
        val all = read().elements.values
        val call = all.find { it.kind == "button" && it.label.trim().equals("call", ignoreCase = true) } ?: return null
        return all.filter { kotlin.math.abs(it.bounds.centerY() - call.bounds.centerY()) < call.bounds.height() && it.bounds.right <= call.bounds.left && it.label.none(Char::isLetter) }
            .sortedByDescending { it.bounds.left }.firstNotNullOfOrNull { HelperRules.numberIn(it.label) }
    }

    /** The message lowest down in the chat that is open, which is the newest. */
    fun newestInChat(): String? {
        val all = last?.elements?.values ?: return null
        // What is beside the box to write in isn't one.
        val end = all.filter { it.kind == "button" && ATTACH.containsMatchIn(it.label) }.minOfOrNull { it.bounds.top } ?: Int.MAX_VALUE
        val list = all.filter { it.kind == "scrolling list" }.maxByOrNull { it.bounds.width().toLong() * it.bounds.height() } ?: return null
        return all.filter { (it.kind == "button" || it.kind == "text") && it.label.length > 1 && it.bounds.bottom <= end && !JUST_A_TIME.matches(it.label.trim()) && list.bounds.contains(it.bounds.centerX(), it.bounds.centerY()) }
            .maxByOrNull { it.bounds.bottom }?.label?.removePrefix("Unread, ")
    }

    /** Presses the first thing in the list numbered [id], for one whose rows can't be seen by the app. */
    suspend fun pressFirstIn(id: Int): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        handsOff()?.let { return it }
        val at = element.place()
        pressedAt = android.os.SystemClock.elapsedRealtime()
        return if (tap(at.left + at.width() * 0.4f, at.top + FIRST_ROW_DP * resources.displayMetrics.density)) null else "It couldn't be pressed."
    }

    /** [button] is what the button round [node] says, or null when it isn't in one. */
    private fun walk(node: AccessibilityNodeInfo, button: String?, to: Reading) {
        if (to.elements.size >= MAX_ELEMENTS || to.lines.length > MAX_CHARS) return
        val inButton = button != null
        if (!node.isVisibleToUser) return
        val own = (node.text ?: node.contentDescription)?.toString()?.takeIf { it.isNotBlank() }
        if (to.browser && own != null && HelperRules.isOtherTab(own)) {
            to.otherTabs++
            return
        }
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
            if (box != null && box.typed.isBlank()) add(EMPTY_BOX)
            if (box != null && node.isFocused) add("ready to type in")
            if (node.isCheckable) add(if (node.isChecked) "on" else "off")
            if (node.isSelected) add("selected")
            if (!node.isEnabled) add("greyed out")
            if (node.isScrollable) add(if (goesDown(node)) "can scroll" else "only scrolls sideways")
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
        val name = listOf(hint, node.contentDescription?.toString(), node.labeledBy?.text?.toString(), text.takeIf { showingHint || HelperChecks.isPrompt(it) })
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

    /** Where the numbered thing is, in words she can follow. */
    fun whereIs(id: Int): String {
        val r = last?.elements?.get(id)?.bounds ?: return ""
        val screen = screenSize()
        return HelperRules.where(r.left, r.top, r.right, r.bottom, screen.width(), screen.height())
    }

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

    /** The web page in front, if it is one that may hold what she wants to know. */
    fun pageOpen(): String? = site.takeIf { frontPackage() == siteIn && HelperRules.isOwnPage(it) }

    /** The address of the last web page seen, though the browser may no longer be in front. */
    fun lastPage(): String = site

    fun frontPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** Every numbered thing's words, from when the screen was last read. */
    fun labels(): Map<Int, String> = last?.elements?.mapValues { it.value.label }.orEmpty()

    fun highlight(id: Int, caption: String): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        element.place(element.bounds)
        val screen = screenSize()
        if (element.box == null && element.bounds.width().toLong() * element.bounds.height() > screen.width().toLong() * screen.height() / 3) {
            return "That is the whole page, not something to press. Look at the screen again, as it may have only just opened, and highlight the one thing she needs."
        }
        this.caption = caption
        pressedInstead = null
        pointedIn = scrollerOf(element.node)
        pointedMoved = false
        looksAgain = 0
        wordsInside = insideOf(pointedIn)
        follow(element, focusedBox())
        keyboardWasUp = isKeyboardUp
        overlay.highlight(element, caption, inView())
        Log.i(TAG, "Ring round ${element.kind} \"${HelperRules.clip(element.box?.name ?: element.label, 60)}\" at ${element.bounds.centerX()},${element.bounds.centerY()}")
        main.removeCallbacks(watch)
        main.postDelayed(watch, WATCH_MS)
        return null
    }

    /**
     * Puts the ring round what the helper has just asked her to press, going by what it [said], without waiting for
     * Gemini to ask for it, which can take several seconds or not happen at all. Returns its words, or null if it
     * can't be told for certain which thing was meant.
     */
    fun pointAt(said: String): String? {
        val things = look().elements.values.map { e ->
            val r = e.bounds
            val screen = screenSize()
            HelperRules.Thing(e.id, e.box?.name ?: e.label, e.kind, HelperRules.where(r.left, r.top, r.right, r.bottom, screen.width(), screen.height()))
        }
        val id = HelperRules.meantBy(said, things) ?: return null
        val element = last?.elements?.get(id) ?: return null
        if (overlay.highlighted?.node == element.node) return element.label
        return if (highlight(id, if (element.box != null) "Type here" else "Press here") == null) element.label else null
    }

    /** The part of the screen not covered by the keyboard or the bar along the bottom. */
    private fun inView(): Rect {
        val view = Rect(screenSize())
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }.forEach { w ->
            val r = Rect().also(w::getBoundsInScreen)
            if (r.top > view.height() / 4 && r.top < view.bottom) view.bottom = r.top
        }
        // The big Back and Home buttons.
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.forEach { w ->
            val r = Rect().also(w::getBoundsInScreen)
            if (r.width() >= view.width() * 0.9 && r.top > view.height() * 3 / 4 && r.top < view.bottom) view.bottom = r.top
        }
        return view
    }

    /** What the thing with the ring round it moves with when the page is scrolled, and whether it has been. */
    @Volatile private var pointedIn: AccessibilityNodeInfo? = null
    @Volatile private var pointedMoved = false
    private var looksAgain = 0

    /** What is said inside the list or page the ring is on, to tell scrolling from a new page. */
    private var wordsInside = emptySet<String>()

    private fun insideOf(list: AccessibilityNodeInfo?): Set<String> {
        val area = Rect().also { (list ?: return emptySet()).getBoundsInScreen(it) }
        return read().elements.values.filter { it.node != list && area.contains(it.bounds) }.map { it.label }.toSet()
    }

    private fun scrollerOf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var up = node.parent
        while (up != null && !up.isScrollable) up = up.parent
        return up
    }

    /** Whether she is part way through typing in a box, when she is best left alone. */
    val isTyping get() = boxWatch?.let { it.started && !it.allTold } == true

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

    /** The box that was ready to type in when this one was pointed out, and its name then, as a name can change. */
    private var focusWas: AccessibilityNodeInfo? = null
    private var focusWasCalled: String? = null

    /** How many looks running the box hasn't been there. */
    private var missing = 0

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
    private fun follow(element: Element, focusBefore: AccessibilityNodeInfo?) {
        wordsWhenPointed = read().words.toSet()
        val box = if (element.node.isEditable) boxOf(element.node) else null
        boxWatch = box?.let { BoxWatch(it.name, it.typed, focusBefore?.let { was -> boxOf(was).name }) }
        focusWas = focusBefore
        focusWasCalled = boxWatch?.focusBefore
        missing = 0
        watchedBox = element.takeIf { box != null }
    }

    /** Tells Gemini when the text box she was shown is pressed, when something has been typed in it, or when it hasn't. */
    private fun followBox() {
        val box = watchedBox ?: return
        val following = boxWatch ?: return
        val typed = following.typedByHer
        if (typed != null && ++looks % MOVED_ON_EVERY == 0 && hasMovedOn(typed)) return
        val there = stillThere(box)
        // A box can be out of reach for a moment while the app draws itself again.
        if (there) missing = 0 else if (++missing < GONE_AFTER) return
        val focused = focusedBox()
        // Some boxes lose their name once something has been typed in them.
        val focus = focused?.let { if (it == box.node) following.name else if (it == focusWas) focusWasCalled else boxOf(it).name }
        val told = following.allTold
        following.expected = Helper.expectedIn(following.name)
        val news = following.update(
            android.os.SystemClock.elapsedRealtime(), if (there) boxOf(box.node).typed else null, focus, ::becameButton,
        )
        if (following.started || news != null || !there) {
            // She has got to it, or it has gone, so the ring has done its job.
            if (news !is BoxNews.LeftEmpty) ringOff(if (there) "she has got to \"${following.name}\"" else "\"${following.name}\" has gone from the screen")
        } else if (overlay.highlighted === box) keepRingOn(box)
        if (!there) {
            watchedBox = null
            boxWatch = null
        }
        if (news is BoxNews.LeftEmpty && focused != null && HelperChecks.isBefore(news.other, following.name, read().boxes)) {
            // She has gone back to one she missed, which is just right.
            Log.i(TAG, "She went back to \"${news.other}\" from \"${following.name}\"")
            watchHerOwn(focused, touched = true)
            return
        }
        if (news != null) {
            val now = read()
            // An address box folds away once she goes on from it, with the rest of the email still there.
            if (!there && HelperChecks.isForAddress(following.name) && !HelperChecks.movedOn(wordsWhenPointed, now.words)) {
                Log.i(TAG, "Box \"${following.name}\" folded away")
                val typed = following.typedByHer
                if (typed != null && !told) Helper.boxNews(following.name, BoxNews.Typed(typed, accepted = true), emptyList(), HelperChecks.stillEmpty(now.boxes))
                return
            }
            Helper.boxNews(
                following.name, news, if (there) HelperChecks.passedOver(following.name, now.boxes) else emptyList(),
                if (there) HelperChecks.stillEmpty(now.boxes) else emptyList(),
            )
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
        focusWas = null
        missing = 0
        main.removeCallbacks(watch)
        main.post(watch)
    }

    /** What she types in these is never read, nor told to Gemini. */
    private fun isPrivate(node: AccessibilityNodeInfo): Boolean {
        val owner = node.packageName?.toString().orEmpty()
        return node.isPassword || HelperRules.handsOff(owner, appName(owner)) || (owner == siteIn && HelperRules.handsOffSite(site))
    }

    private fun watchHerOwn(node: AccessibilityNodeInfo, touched: Boolean) {
        val box = boxOf(node)
        ringOff("she has gone to \"${box.name}\"")
        follow(Element(-1, node, "text box", box.name, Rect().also(node::getBoundsInScreen), box), node)
        if (touched) boxWatch?.touched()
    }

    /** An address that has gone in turns into a button beside its box. */
    private fun becameButton(typed: String): String? {
        val beside = Rect().also { watchedBox?.node?.getBoundsInScreen(it) }
        val now = read()
        now.elements.values.firstOrNull {
            it.kind == "button" && it.label !in wordsWhenPointed && it.label.contains(typed.trim(' ', ',', ';'), ignoreCase = true) &&
                it.bounds.bottom > beside.top - beside.height() && it.bounds.top < beside.bottom + beside.height()
        }?.let { return it.label }
        // Somebody chosen from those offered shows by name, not by what was typed.
        return if (HelperChecks.isForAddress(boxWatch?.name.orEmpty())) HelperChecks.recipients(now.words) else null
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
        if (HelperChecks.isForAddress(boxOf(box.node).name) && HelperChecks.recipients(read().words) != null) return null
        return if (boxWatch?.filled != null) null else boxOf(box.node).name.ifEmpty { "text box" }
    }

    /** Moves the ring along when what it is round moves, such as when the keyboard opens. */
    private fun keepRingOn(pointed: Element) {
        val now = pointed.place()
        if (now == pointed.bounds) return
        pointed.bounds.set(now)
        overlay.highlight(pointed, caption, inView())
    }

    /** A ring left on a screen that has changed would point at the wrong thing. */
    private fun checkPointed() {
        val pointed = overlay.highlighted ?: return
        if (pointed.box != null) return
        if (pointed.upTo != null) return followHidden(pointed)
        val there = stillThere(pointed)
        val at = pointed.place()
        // Once it has gone, Send turns into something else in the very same place.
        if (there && HelperChecks.isSend(pointed.label) && !HelperChecks.isSend((pointed.node.text ?: pointed.node.contentDescription)?.toString() ?: textsInside(pointed.node))) return pointedDone(pointed, pressed = true)
        if (there && at == pointed.bounds) return
        val listThere = pointedIn?.let { it.refresh() && it.isVisibleToUser } == true
        // Out of sight but still on the page: it has been scrolled away.
        val outOfSight = !there && pointed.node.refresh()
        // Android can be a moment behind in saying the page has been scrolled, so it is looked at again first.
        if (listThere && !pointedMoved && !outOfSight && ++looksAgain <= LOOKS_AGAIN) return
        looksAgain = 0
        if (listThere && (pointedMoved || outOfSight)) {
            pointedMoved = false
            val now = insideOf(pointedIn)
            // Still in sight: the ring goes with it. If not, it goes quietly, as she has only moved the page. Pressing
            // something can move the page too, but then what was on it has gone.
            if (there) {
                wordsInside = now
                return keepRingOn(pointed)
            }
            if (outOfSight || HelperChecks.onlyScrolled(wordsInside, now)) return ringOff("the page was scrolled")
        }
        if (!there) return pointedDone(pointed, pressed = false)
        // The same things in new places is only the page moving. Anything else, and she has probably pressed it.
        if (read().words.toSet() == wordsWhenPointed) keepRingOn(pointed) else pointedDone(pointed, pressed = false)
    }

    private val isKeyboardUp get() = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    private var keyboardWasUp = false

    /** A box that the app can't see: she has got to it once the keyboard comes up, or Send does, as that means she is typing. */
    private fun followHidden(pointed: Element) {
        val typing = read().elements.values.any { it.kind == "button" && HelperChecks.isSend(it.label) && it.label !in wordsWhenPointed }
        if (typing || isKeyboardUp && !keyboardWasUp) {
            ringOff("she has got to \"${pointed.label}\"")
            Helper.boxNews(pointed.label, BoxNews.Pressed, emptyList(), emptyList())
        } else if (stillThere(pointed) && pointed.upTo?.refresh() == true) keepRingOn(pointed)
        else pointedDone(pointed, pressed = false)
    }

    private fun pointedDone(pointed: Element, pressed: Boolean) {
        if (overlay.highlighted !== pointed) return
        ringOff(if (pressed) "she pressed it" else "the screen changed")
        // Only there to show her something, so she isn't being waited for, and going on to something else is no mistake.
        if (!pressed && pointed === onlyShown) return
        main.removeCallbacks(watch)
        val instead = pressedInstead
        val at = android.os.SystemClock.elapsedRealtime()
        // Once the new screen has had a moment to appear, so it can be looked at.
        main.postDelayed({
            val app = rootInActiveWindow?.packageName?.toString()?.let(::appName).orEmpty()
            Helper.highlightPressed(pointed.label, pressed, app, instead, at)
        }, NEXT_MS)
    }

    /** Takes the ring away and says [why] in the log, as one that goes for no reason leaves her stuck. */
    private fun ringOff(why: String) {
        if (overlay.highlighted != null) Log.i(TAG, "Ring taken away: $why")
        overlay.clearHighlight()
    }

    /** Whether nothing is being pointed at or followed, so nothing she does would be noticed. */
    val isIdle get() = overlay.highlighted == null && watchedBox == null

    fun wordsNow(): Set<String> = read().words.toSet()

    /** What the screen said when something was last pointed out. */
    val pointedWords: Set<String> get() = wordsWhenPointed

    /** Whether something has a ring round it now. */
    val isPointing get() = overlay.highlighted != null

    /** What the ring is round, or null if there is no ring. */
    val pointedLabel: String? get() = overlay.highlighted?.label

    /** Takes the ring away, and stops following any text box it was round. */
    fun clearHighlight() {
        watchedBox = null
        boxWatch = null
        ringOff("it was asked to, or is moving on")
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
        element.place(element.bounds)
        overlay.highlight(element, "", inView())
        delay(SHOW_FIRST_MS)
        overlay.clearHighlight()
        element.node.refresh()
    }

    /** With [hold], pressed for a moment longer, which opens a menu in some apps. */
    /** When the helper last pressed anything for her. */
    @Volatile var pressedAt = 0L
        private set

    suspend fun press(id: Int, hold: Boolean = false): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        handsOff()?.let { return it }
        showFirst(element)
        pressedAt = android.os.SystemClock.elapsedRealtime()
        if (hold) {
            if (element.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return null
            return if (tap(element.bounds.exactCenterX(), element.bounds.exactCenterY(), HOLD_MS)) null else "It couldn't be held."
        }
        if (element.upTo != null) return if (tap(element.bounds.exactCenterX(), element.bounds.exactCenterY())) null else "It couldn't be pressed."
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
        pressedAt = android.os.SystemClock.elapsedRealtime()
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
        if (element.upTo != null) return "The app can't type in this box. To write a text for her, use write_message."
        if (node.isPassword) return "Never type passwords. Ask her to type it herself, or to ask family."
        if (!node.isEditable) return "That isn't somewhere to type."
        showFirst(element)
        val before = read().words.toSet()
        val old = boxOf(node).typed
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
            if (wentIn(node, text, before, old)) return null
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
    private suspend fun wentIn(node: AccessibilityNodeInfo, text: String, before: Set<String>, old: String): Boolean {
        var seen = 0
        repeat(TYPED_CHECKS) {
            delay(TYPED_CHECK_MS)
            // The old words may have the new ones among them, so they have to have gone.
            val there = node.refresh() && boxOf(node).typed.let { HelperChecks.holds(text, it) && !(it == old && HelperChecks.addedTo(old, text)) } ||
                text.isNotBlank() && read().words.any { it !in before && HelperChecks.holds(text, it) }
            seen = if (there) seen + 1 else 0
            if (seen == 2) return true
        }
        return false
    }

    /**
     * Moves up or down the page. The list Gemini names may only go sideways, such as the tabs along the top of a
     * browser or pages of news side by side, so the nearest thing that goes up and down is moved instead.
     */
    suspend fun scroll(down: Boolean, id: Int?): String? {
        lookAfresh()
        // If that number has gone, as they do while a page loads, the page itself is what was meant.
        val start = id?.let { find(it).first?.node }
        var node = start
        while (node != null && !(node.isScrollable && goesDown(node))) node = node.parent
        val list = node ?: biggestScrollable(start) ?: biggestScrollable(null)
        val before = read().text
        if (list != null) {
            val towards = if (down) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP
            val action = if (list.actionList.any { it.id == towards.id }) towards.id
            else if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (list.performAction(action)) {
                delay(MOVED_MS)
                if (read().text != before) return null
                lookAfresh()
                if (read().text != before) return null
            }
        }
        // Some only move for a finger, or say they have moved when they haven't.
        val area = Rect(screenSize())
        list?.let { Rect().also(it::getBoundsInScreen) }?.takeIf { it.height() > area.height() / 4 && it.width() > area.width() / 8 }?.let(area::set)
        area.intersect(inView())
        val x = area.exactCenterX()
        val (low, high) = area.top + area.height() * 0.8f to area.top + area.height() * 0.25f
        return if (if (down) swipe(x, low, x, high) else swipe(x, high, x, low)) null else "It couldn't scroll."
    }

    /**
     * Forgets what Android has remembered of the screen, so the next look is at what is really there. It keeps a copy,
     * and a busy browser can move its page without saying so.
     */
    fun lookAfresh() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clearCache() else rootInActiveWindow?.refresh()
    }

    /** Whether something that scrolls goes up and down, rather than only from side to side. */
    private fun goesDown(node: AccessibilityNodeInfo): Boolean {
        val actions = node.actionList.map { it.id }
        val sideways = listOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT, AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT)
        val upright = listOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP, AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN)
        if (upright.any { it.id in actions }) return true
        if (sideways.any { it.id in actions }) return false
        val type = node.className?.toString().orEmpty()
        if (type.contains("Horizontal") || type.contains("Pager")) return false
        // One row of many things goes sideways.
        node.collectionInfo?.let { if (it.rowCount == 1 && it.columnCount > 1) return false }
        val r = Rect().also(node::getBoundsInScreen)
        return r.height() * 4 > r.width()
    }

    /** Moves the page just enough for all of the numbered thing, such as a picture, to be in sight. */
    suspend fun showAll(id: Int): String? {
        val (element, problem) = find(id)
        if (element == null) return problem
        return bringIn(element.node) ?: null.also { pointOut(element) }
    }

    /** A ring round something she asked to see, for long enough to find it. There is nothing to press, so it isn't watched. */
    /** The last thing pointed out to be looked at rather than pressed. */
    private var onlyShown: Element? = null

    private fun pointOut(element: Element, long: Long = SEEN_MS) {
        element.place(element.bounds)
        clearHighlight()
        main.removeCallbacks(watch)
        onlyShown = element
        overlay.highlight(element, "", inView())
        main.postDelayed({ if (overlay.highlighted === element) ringOff("she has had time to see it") }, long)
    }

    /**
     * Finds [words] anywhere on the page, even far out of sight, and moves it there. Browsers list the whole page, so
     * this is far quicker than scrolling down it a screen at a time.
     */
    suspend fun findOnPage(words: String): String? {
        lookAfresh()
        val root = rootInActiveWindow ?: return "Nothing can be read just now."
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val texts = mutableListOf<String>()
        withContext(Dispatchers.Default) {
            val until = android.os.SystemClock.elapsedRealtime() + SEARCH_MS
            val waiting = ArrayDeque(listOf(root))
            var looked = 0
            while (waiting.isNotEmpty() && looked++ < MAX_SEARCHED && android.os.SystemClock.elapsedRealtime() < until) {
                val n = waiting.removeFirst()
                (n.text ?: n.contentDescription)?.toString()?.takeIf { it.isNotBlank() && !n.isEditable }?.let { nodes += n; texts += it }
                // In the order it is read, so that what is in one row stays together.
                for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let(waiting::addFirst)
            }
        }
        val found = HelperChecks.findWords(words, texts)
        if (found.isEmpty()) return "\"${HelperRules.clip(words, 60)}\" isn't anywhere on this page. Try fewer words, exactly as a page would put them, or scroll to look."
        // The first may be in a menu that is shut, so nothing would show.
        val at = found.take(MAX_SHOWN).firstOrNull { bringToScreen(nodes[it]) } ?: return "It is on the page, but couldn't be brought into sight. Scroll to it."
        val node = nodes[at]
        bringIn(node)?.let { return it }
        pointOut(Element(-1, node, "text", texts[at], Rect(), null))
        return null
    }

    /** All of the web page in front, however far down it goes, or null if there isn't one to be read. */
    suspend fun wholePage(): WebPage? = withContext(Dispatchers.Default) {
        lookAfresh()
        // The window in front can be the keyboard, or not say what is in it for a moment while the browser comes up.
        val root = (listOf(rootInActiveWindow) + windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.map { it.root })
            .firstOrNull { it != null && it.packageName != packageName } ?: return@withContext null.also { Log.i(TAG, "No page: nothing in front can be read") }
        val packageName = root.packageName?.toString().orEmpty()
        val address = siteOf(root, packageName)
        // Several can be there, with only one of them the page itself.
        val webs = mutableListOf<AccessibilityNodeInfo>()
        val until = android.os.SystemClock.elapsedRealtime() + SEARCH_MS
        fun find(node: AccessibilityNodeInfo, depth: Int) {
            if (node.className?.toString()?.endsWith("WebView") == true) webs += node
            else if (depth < 40) for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, depth + 1) }
        }
        find(root, 0)
        val web = webs.filter { it.isVisibleToUser }.maxByOrNull { Rect().also(it::getBoundsInScreen).let { r -> r.width().toLong() * r.height() } }
            ?: return@withContext null.also { Log.i(TAG, "No page: ${webs.size} hidden ones in $packageName") }
        val money = HelperRules.handsOff(packageName, appName(packageName)) || HelperRules.handsOffSite(address)
        var looked = 0
        fun gather(node: AccessibilityNodeInfo): List<Piece<AccessibilityNodeInfo>> {
            if (looked++ > MAX_SEARCHED || android.os.SystemClock.elapsedRealtime() > until) return emptyList()
            val own = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
            if (node.isEditable) return if (node.isPassword) emptyList() else listOf(Piece(Line(boxOf(node).name.ifBlank { "search" }, box = true), node))
            val link = node.isClickable && !isWholePanel(node, screenSize())
            // A search box is often inside something that can itself be pressed.
            val words = if (node === web) "" else if (link && !hasBox(node)) own.ifEmpty { textsInside(node, MAX_LINK) } else own
            val mine = if (words.isEmpty()) emptyList() else listOf(Piece(Line(if (money) HelperRules.withoutNumbers(words) else words, link, if (link) goesTo(node) else ""), node))
            if (words.isNotEmpty() && (link && !hasBox(node) || node.childCount == 0)) return mine
            val inside = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { it to gather(it) } }
            // Browsers say the same words again in the parts of a line.
            return mine + PageText.rows(inside).filterNot { it.line.words == words }
        }
        val pieces = PageText.entries(PageText.tidy(gather(web)))
        WebPage(web.text?.toString() ?: web.contentDescription?.toString().orEmpty(), address, pieces.map { it.line }, pieces.map { it.at }, pieces.map { it.end })
    }

    /** Where a link goes. What can be pressed is sometimes a whole panel, with the link itself somewhere inside. */
    private fun goesTo(node: AccessibilityNodeInfo, depth: Int = 0): String =
        node.extras?.getCharSequence(TARGET_URL)?.toString()?.takeIf { it.isNotEmpty() }
            ?: if (depth > 12) "" else (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let { goesTo(it, depth + 1) }?.takeIf { it.isNotEmpty() } }.orEmpty()

    private fun hasBox(node: AccessibilityNodeInfo, depth: Int = 0): Boolean =
        node.isEditable || depth < 6 && (0 until node.childCount).any { i -> node.getChild(i)?.let { hasBox(it, depth + 1) } == true }

    /** Types into a box on the page and presses Enter. */
    suspend fun typeInPage(page: WebPage, line: Int, words: String): Boolean {
        val node = page.nodes.getOrNull(line)?.takeIf { page.lines[line].box && handsOff() == null } ?: return false
        bringToScreen(node)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        delay(MOVED_MS)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val set = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, words) })
        delay(MOVED_MS * 2)
        if (Build.VERSION.SDK_INT >= 30) node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return set
    }

    /** Moves the page to one of its lines, with a ring round it for her to see. */
    suspend fun showLine(page: WebPage, line: Int, heading: Boolean = false): Boolean {
        val node = page.nodes.getOrNull(line) ?: return false
        if (!bringToScreen(node)) return false
        bringIn(node)
        // What she wants to see is under it.
        if (heading) raise(node)
        // She is told about it while it is there, which takes longer than finding it.
        pointOut(Element(-1, node, "text", page.lines[line].words, Rect(), end = page.ends.getOrNull(line)?.takeIf { it != node }), HEARD_MS)
        return true
    }

    /** Presses a link or button on the page, wherever it is. */
    suspend fun followLine(page: WebPage, line: Int): Boolean {
        val node = page.nodes.getOrNull(line) ?: return false
        bringToScreen(node)
        /** What can be pressed may be inside it, or around it. */
        fun inside(n: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? = if (n.isClickable) n else if (depth > 6) null else (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { inside(it, depth + 1) } }
        val pressed = inside(node, 0) ?: generateSequence(node.parent) { it.parent }.take(4).firstOrNull { it.isClickable } ?: node
        return pressed.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private suspend fun bringToScreen(node: AccessibilityNodeInfo): Boolean {
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        repeat(3) {
            delay(MOVED_MS)
            lookAfresh()
            if (node.refresh() && node.isVisibleToUser) return true
        }
        return false
    }

    /** Moves the page so that [node] is near the top, with as much as there is room for below it. */
    private suspend fun raise(node: AccessibilityNodeInfo) {
        val view = Rect(inView())
        scrollerOf(node)?.let { view.intersect(Rect().also(it::getBoundsInScreen)) }
        val at = Rect().also(node::getBoundsInScreen).top
        val by = (at - view.top - view.height() * HEADING_AT).coerceAtMost(view.height() * 0.7f)
        if (by < EDGE_PX) return
        val low = view.top + view.height() * 0.88f
        gesture(Path().apply { moveTo(view.exactCenterX(), low); lineTo(view.exactCenterX(), low - by) }, SLOW_MS)
        delay(MOVED_MS)
        node.refresh()
    }

    /** Whether any of a line of the page can be seen, by where it is and not only by what the browser says. */
    fun isInSight(page: WebPage, line: Int): Boolean {
        val node = page.nodes.getOrNull(line)?.takeIf { it.refresh() && it.isVisibleToUser } ?: return false
        return Rect().also(node::getBoundsInScreen).let { !it.isEmpty && Rect.intersects(it, inView()) }
    }

    /** Moves the page just enough for all of [node] to be in sight. */
    private suspend fun bringIn(node: AccessibilityNodeInfo): String? {
        val view = Rect(inView())
        scrollerOf(node)?.let { view.intersect(Rect().also(it::getBoundsInScreen)) }
        repeat(2) {
            val now = Rect().also(node::getBoundsInScreen)
            // What is on screen is cut off at the edge of the list, but this is its whole height.
            @Suppress("DEPRECATION") val height = Rect().also(node::getBoundsInParent).height()
            if (height > view.height()) return "It is too tall to fit on the screen in one go. Press it to open it on its own, or highlight it for her to press if she is being guided."
            val move = HelperChecks.toBringIn(now.top, now.bottom, height, view.top, view.bottom)
            if (move == 0) return null
            val by = (if (move > 0) move + EDGE_PX else move - EDGE_PX).toFloat().coerceIn(-view.height() * 0.7f, view.height() * 0.7f)
            val middle = view.exactCenterY()
            // Slowly, so it stops where the finger does.
            gesture(Path().apply { moveTo(view.exactCenterX(), middle + by / 2); lineTo(view.exactCenterX(), middle - by / 2) }, SLOW_MS)
            delay(MOVED_MS)
            if (!node.refresh()) return null
        }
        return null
    }

    /** Moves sideways, as through photos. [right] shows what is further to the right. */
    suspend fun scrollSideways(right: Boolean, id: Int?): String? {
        val area = Rect(screenSize())
        if (id != null) find(id).let { (e, p) -> e?.node?.getBoundsInScreen(area) ?: return p }
        val (from, to) = area.left + area.width() * 0.8f to area.left + area.width() * 0.2f
        val y = area.exactCenterY()
        return if (if (right) swipe(from, y, to, y) else swipe(to, y, from, y)) null else "It couldn't scroll."
    }

    /** Whose WhatsApp chat is open, as WhatsApp itself has it along the top. */
    fun chatTitle(): String? = rootInActiveWindow?.let { root ->
        CHAT_TITLES.firstNotNullOfOrNull { root.findAccessibilityNodeInfosByViewId("${Errand.WHATSAPP}:id/$it").firstOrNull()?.text?.toString()?.ifBlank { null } }
    }

    /** Closes the keyboard, if it is showing, which is all that Back does then. */
    fun closeKeyboard(): Boolean = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } && back()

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

    /** The biggest thing inside [within], or on the whole screen, that goes up and down. */
    private fun biggestScrollable(within: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val root = within ?: rootInActiveWindow ?: return null
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        val waiting = ArrayDeque(listOf(root))
        var looked = 0
        while (waiting.isNotEmpty() && looked++ < 600) {
            val n = waiting.removeFirst()
            if (n.isScrollable && n.isVisibleToUser && goesDown(n)) {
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
        private const val MAX_ROWS = 2500
        /** How much of a page is searched for some words, and for how long. */
        private const val MAX_SEARCHED = 5000
        private const val MAX_LINK = 160
        /** Where Chrome says a link goes. */
        private const val TARGET_URL = "AccessibilityNodeInfo.targetUrl"
        private const val SEARCH_MS = 5000L
        private const val MAX_SHOWN = 3
        private const val MAX_LABEL = 120
        private const val MAX_TEXT = 400
        private const val MAX_FULL = 4000
        /** Things on a long page scrolled through each get a number, so it starts again before they get too big. */
        private const val MAX_NUMBERS = 600
        private const val MAX_PICTURE = 1024
        private const val HOLD_MS = 800L
        private const val SLOW_MS = 900L
        private const val LOOKS_AGAIN = 2
        /** Looks running, about half a second apart, before a text box counts as gone. */
        private const val GONE_AFTER = 2
        private const val MOVED_MS = 700L
        private const val EDGE_PX = 40
        private const val HEADING_AT = 0.15f
        /** Chrome sometimes shows a page without telling Android what is in it, most often when one page follows another. */
        const val PAGE_MISSING = "(The browser isn't letting the page itself be read, so it isn't listed here. That does NOT mean it is empty: she can probably see it. Go by the picture. Loading it again usually puts this right, but loses anything typed in the page, so ask her first, then use the \"Reload this page\" button.)\n"
        private const val EMPTY_BOX = "EMPTY, nothing typed in it"
        private val CHAT_TITLES = listOf("conversation_contact_name", "conversation_contact_name_text")
        private val ADDRESS_BARS = listOf("url_bar", "location_bar_edit_text", "mozac_browser_toolbar_url_view")
        private const val WATCH_MS = 600L
        private val ATTACH = Regex("attach", RegexOption.IGNORE_CASE)
        private const val TEXT_BOX = "Text message"
        private val JUST_A_TIME = Regex("""(\w+ ?(\d+)?,? ?)?\d{1,2}[:.]\d\d ?([ap]\.?m\.?)?|unread|now""", RegexOption.IGNORE_CASE)
        /** Half way down the first row of a list of messages. */
        private const val FIRST_ROW_DP = 50f
        /** Every so many looks at the box, whether the whole screen has changed, which takes longer to tell. */
        private const val MOVED_ON_EVERY = 4
        private const val HIDDEN = "(something private)"
        private const val SHOW_FIRST_MS = 1200L
        private const val SEEN_MS = 8000L
        private const val HEARD_MS = 30_000L
        private const val TYPED_CHECK_MS = 250L
        private const val TYPED_CHECKS = 8
        /** Long enough for whatever else she pressed to be reported. The screen is waited for when it is read. */
        private const val NEXT_MS = 300L
        private const val SCREENSHOT_GAP_MS = 1100L
        private val HOME_CHECK_MS = listOf(500L, 1500L, 3000L)

        @Volatile var running: ScreenHelper? = null
            private set

        /** Whether it is switched on but Android isn't running it, which only turning the tablet off and on again puts right. */
        fun isLost(context: Context) = running == null && isTurnedOn(context)

        fun isTurnedOn(context: Context): Boolean {
            val me = ComponentName(context, ScreenHelper::class.java)
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return on.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
