package com.oldlauncher.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Presses buttons in WhatsApp that it doesn't let apps press any other way: send, for the SOS message, and its call
 * buttons, for when WhatsApp hasn't put calls in the tablet's contacts (as when it is linked to a phone). The carer
 * turns it on in Android's accessibility settings. It only ever looks at WhatsApp, and only acts in the few seconds
 * after this app has opened a chat, once that chat is on screen and shows the right person.
 */
class WhatsAppHelper : AccessibilityService() {

    /** A button to press, found by WhatsApp's name for it, or failing that by what it says to screen readers. */
    enum class Button(val ids: List<String>, val labels: List<String> = emptyList()) {
        SEND(listOf("send")),
        VOICE_CALL(listOf("menuitem_call", "voice_call", "audio_call"), listOf("Voice call", "Audio call")),
        VIDEO_CALL(listOf("menuitem_video_call", "video_call"), listOf("Video call")),
        ;

        val isCall get() = this != SEND
    }

    override fun onServiceConnected() {
        running = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        running = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val job = pending ?: return
        // Only a screen WhatsApp shows after the chat was opened counts, never one left over from before.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName == Reach.WHATSAPP) {
            job.newScreen = true
        }
        tryToPress(job)
    }

    override fun onInterrupt() = Unit

    private fun whatsAppWindow(): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.packageName == Reach.WHATSAPP }

    private fun tryToPress(job: Pending) {
        if (job.done.isCompleted || !job.newScreen) return
        val window = whatsAppWindow() ?: return
        if (!isRightChat(window, job)) return
        val target = if (job.button == Button.SEND) sendButton(window) else callButton(window, job.button)
        if (target != null && press(target)) {
            Log.i(TAG, "Pressed ${job.button} in WhatsApp")
            job.done.complete(true)
        }
    }

    /**
     * The top of the chat shows who it is with: their name, or their number if WhatsApp has no name for it.
     * Nothing is pressed until it shows the person this was opened for, so a chat with someone else is never
     * messaged or called, and nor is one whose person it can't make out.
     */
    private fun isRightChat(window: AccessibilityNodeInfo, job: Pending): Boolean {
        val title = CHAT_TITLES.firstNotNullOfOrNull { id ->
            window.findAccessibilityNodeInfosByViewId("${Reach.WHATSAPP}:id/$id").firstOrNull { !it.text.isNullOrBlank() }
        }?.text?.toString()
        // Where WhatsApp has renamed that part, their name or number has to be somewhere along the top instead.
        val shown = if (title != null) listOf(title) else textsAlongTheTop(window)
        if (shown.any(job.chat::matches)) return true
        if (job.shown != title || !job.looked) {
            job.shown = title
            job.looked = true
            Log.i(TAG, "Not pressing: waiting for ${job.chat.who}'s chat, WhatsApp shows ${title?.let { "\"$it\"" } ?: "no name"}")
        }
        return false
    }

    /** The words in the bar across the top of the window, where WhatsApp shows who a chat is with. */
    private fun textsAlongTheTop(window: AccessibilityNodeInfo): List<String> {
        val area = Rect().also(window::getBoundsInScreen)
        val bottom = area.top + area.height() * TOP_SHARE
        val found = mutableListOf<String>()
        val waiting = ArrayDeque(listOf(window))
        var looked = 0
        while (waiting.isNotEmpty() && looked++ < MAX_NODES) {
            val node = waiting.removeFirst()
            val bounds = Rect().also(node::getBoundsInScreen)
            if (bounds.top >= bottom) continue
            // Wholly within the bar, and not something being typed.
            if (node.isVisibleToUser && bounds.bottom <= bottom && !node.isEditable) {
                node.text?.toString()?.takeIf { it.isNotBlank() }?.let(found::add)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(waiting::addLast)
        }
        return found
    }

    private fun sendButton(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // Never presses send on an empty message box. Where WhatsApp has renamed it, the send button is enough.
        val typed = window.findAccessibilityNodeInfosByViewId("${Reach.WHATSAPP}:id/entry").firstOrNull()
        if (typed != null && typed.text.isNullOrBlank()) return null
        return byId(window, Button.SEND)
    }

    /**
     * Found by WhatsApp's name for the button, or else by the name it gives screen readers, which for the call
     * buttons is exactly "Voice call" or "Video call". A call mentioned in a message shows those words as its text
     * instead, so it is never mistaken for the button.
     */
    private fun callButton(window: AccessibilityNodeInfo, button: Button): AccessibilityNodeInfo? {
        byId(window, button)?.let { return it }
        return button.labels.firstNotNullOfOrNull { label ->
            window.findAccessibilityNodeInfosByText(label).firstOrNull { node ->
                node.contentDescription?.toString()?.trim().equals(label, ignoreCase = true) && node.isVisibleToUser
            }
        }
    }

    private fun byId(window: AccessibilityNodeInfo, button: Button): AccessibilityNodeInfo? =
        button.ids.firstNotNullOfOrNull { id ->
            window.findAccessibilityNodeInfosByViewId("${Reach.WHATSAPP}:id/$id")
                .firstOrNull { it.isVisibleToUser && it.isEnabled }
        }

    /** Some versions of WhatsApp ask before calling. This answers yes. */
    private fun confirmCall(): Boolean {
        val window = whatsAppWindow() ?: return false
        val yes = window.findAccessibilityNodeInfosByViewId("android:id/button1")
            .firstOrNull { it.text?.toString()?.contains("call", ignoreCase = true) == true } ?: return false
        return press(yes).also { if (it) Log.i(TAG, "Confirmed the call in WhatsApp") }
    }

    /**
     * Presses the button itself. Where it is only a picture inside the button, presses what holds it, but only if
     * that is about the same size, never a whole bar or the chat around it.
     */
    private fun press(node: AccessibilityNodeInfo): Boolean {
        val size = area(node)
        if (size == 0L) return false
        var target: AccessibilityNodeInfo? = node
        repeat(MAX_STEPS_OUT + 1) {
            val here = target ?: return false
            if (here.isClickable) {
                if (area(here) > size * MAX_GROWTH) return false
                return here.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            target = here.parent
        }
        return false
    }

    /**
     * A message along the bottom of the screen, over WhatsApp, for a few seconds. Android doesn't show an app's
     * pop-up messages while another app is in front, but it does show this, as it comes from an accessibility service.
     */
    private fun showNote(text: String) {
        val windows = getSystemService(WindowManager::class.java) ?: return
        val density = resources.displayMetrics.density
        val note = TextView(this).apply {
            this.text = text
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            val pad = (24 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 30, 30, 30))
                cornerRadius = 20 * density
            }
        }
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (96 * density).toInt()
        }
        val shown = runCatching { windows.addView(note, layout) }
            .onFailure { Log.w(TAG, "Couldn't show the message", it) }.isSuccess
        if (shown) Handler(Looper.getMainLooper()).postDelayed({ runCatching { windows.removeView(note) } }, NOTE_MS)
    }

    private fun area(node: AccessibilityNodeInfo): Long {
        val bounds = Rect().also(node::getBoundsInScreen)
        return bounds.width().coerceAtLeast(0).toLong() * bounds.height().coerceAtLeast(0)
    }

    /**
     * Who a chat should be with: the digits of their number, the names they may be shown under, and [who], the
     * name to use when saying so.
     */
    class Chat(val digits: String, names: Collection<String>, val who: String) {
        private val names = names.map(::plain).filter { it.isNotEmpty() }.toSet()

        /**
         * A number has to be the same number, written either way, and nothing else, so a message that mentions it
         * doesn't count. A name has to be one of theirs, exactly.
         */
        fun matches(title: String): Boolean {
            val shown = title.filter { it.isDigit() }.trimStart('0')
            if (title.trim().all { it.isDigit() || it in NUMBER_MARKS } && shown.length >= MIN_DIGITS) {
                val mine = digits.trimStart('0')
                // With or without the country code: 07700 900123 is +44 7700 900123.
                return if (shown.length <= mine.length) mine.endsWith(shown) else shown.endsWith(mine)
            }
            return plain(title) in names
        }

        private companion object {
            const val MIN_DIGITS = 9
            const val NUMBER_MARKS = "+-() .\u00A0\u202A\u202C"

            /** WhatsApp marks names that aren't saved in contacts with a ~ in front. */
            fun plain(name: String) = name.trim().removePrefix("~").trim().lowercase()
        }
    }

    private class Pending(val button: Button, val chat: Chat) {
        val done = CompletableDeferred<Boolean>()
        @Volatile var newScreen = false
        /** What the top of the chat showed, when it wasn't them. */
        @Volatile var shown: String? = null
        /** Whether it got as far as looking at whose chat it was. */
        @Volatile var looked = false
    }

    companion object {
        private const val TAG = "WhatsAppHelper"

        /** Long enough for WhatsApp to start from cold on a slow tablet, short enough not to hold things up for long. */
        private const val WAIT_MS = 10_000L
        private const val CONFIRM_MS = 3_000L
        private const val NOTE_MS = 7_000L
        private const val MAX_STEPS_OUT = 2
        private const val MAX_GROWTH = 4

        /** WhatsApp's names for the person's name or number at the top of a chat. */
        private val CHAT_TITLES = listOf("conversation_contact_name", "conversation_contact_name_text")

        /** How far down the window the bar with their name can be, and how much of the window to look through. */
        private const val TOP_SHARE = 0.15f
        private const val MAX_NODES = 400

        @Volatile private var running: WhatsAppHelper? = null
        @Volatile private var pending: Pending? = null

        /** Whether the carer has turned it on in Android's settings. */
        fun isTurnedOn(context: Context): Boolean {
            val me = ComponentName(context, WhatsAppHelper::class.java)
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return on.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        /** Whether it is ready to press buttons now. */
        val isRunning get() = running != null

        fun settingsIntent() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

        /**
         * Calls [open], which should open a WhatsApp chat with [chat], then presses [button] in it.
         * Returns whether it was pressed, giving up after a few seconds with a short message on screen.
         */
        suspend fun openAndPress(button: Button, chat: Chat, open: suspend () -> Boolean): Boolean =
            withContext(Dispatchers.Main) {
            val service = running ?: return@withContext false
            val job = Pending(button, chat)
            pending = job
            val pressed = try {
                if (!open()) return@withContext false
                // WhatsApp's own changes usually trigger a press, and looking every so often catches the rest.
                withTimeoutOrNull(WAIT_MS) {
                    while (!job.done.isCompleted) {
                        service.tryToPress(job)
                        delay(300)
                    }
                } != null
            } finally {
                pending = null
            }
            if (pressed && button.isCall) {
                withTimeoutOrNull(CONFIRM_MS) {
                    while (!service.confirmCall()) delay(300)
                }
            }
            if (!pressed) {
                Log.i(TAG, "Couldn't press $button in WhatsApp")
                service.showNote(failure(job))
            }
            pressed
        }

        /** What went wrong, then what to do about it. */
        private fun failure(job: Pending): String {
            val didnt = if (job.button == Button.SEND) "the SOS message wasn't sent" else "it didn't call"
            val why = when {
                job.shown != null -> "This chat shows \"${job.shown}\", not ${job.chat.who}, so $didnt."
                job.looked -> "It couldn't check this chat is ${job.chat.who}'s, so $didnt."
                job.button == Button.SEND -> "The SOS message couldn't be sent by itself."
                else -> "The call couldn't start by itself."
            }
            val tap = when (job.button) {
                Button.SEND -> return why
                Button.VOICE_CALL -> "tap the phone at the top of WhatsApp."
                Button.VIDEO_CALL -> "tap the camera at the top of WhatsApp."
            }
            return if (job.looked) "$why If it is them, $tap" else "$why ${tap.replaceFirstChar { it.uppercase() }}"
        }
    }
}
