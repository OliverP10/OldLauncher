package com.oldlauncher.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
 * after this app has opened a chat.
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
        pending?.let(::tryToPress)
    }

    override fun onInterrupt() = Unit

    private fun whatsAppWindow(): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.packageName == Reach.WHATSAPP }

    private fun tryToPress(job: Pending) {
        if (job.done.isCompleted) return
        val window = whatsAppWindow() ?: return
        val target = if (job.button == Button.SEND) sendButton(window) else callButton(window, job.button)
        if (target != null && press(target)) {
            Log.i(TAG, "Pressed ${job.button} in WhatsApp")
            job.done.complete(true)
        }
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

    private fun press(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        return (target ?: node).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private class Pending(val button: Button, val done: CompletableDeferred<Boolean> = CompletableDeferred())

    companion object {
        private const val TAG = "WhatsAppHelper"

        /** Long enough for WhatsApp to start from cold on a slow tablet, short enough not to hold things up for long. */
        private const val WAIT_MS = 10_000L
        private const val CONFIRM_MS = 3_000L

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
         * Calls [open], which should open a WhatsApp chat, then presses [button] in it.
         * Returns whether it was pressed, giving up after a few seconds.
         */
        suspend fun openAndPress(button: Button, open: suspend () -> Boolean): Boolean = withContext(Dispatchers.Main) {
            val service = running ?: return@withContext false
            val job = Pending(button)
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
            pressed
        }
    }
}
