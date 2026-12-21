package com.oldlauncher.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.oldlauncher.app.helper.Helper
import com.oldlauncher.app.helper.HelperHost
import com.oldlauncher.app.helper.HelperTools
import com.oldlauncher.app.helper.ScreenHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import kotlin.concurrent.thread

/**
 * Debug builds only, for testing the helper on the emulator.
 * Types to the running helper as if she had spoken:
 * adb shell am broadcast -a com.oldlauncher.app.HELPER_SAY -p com.oldlauncher.app --es text "How do I open my emails?"
 * HELPER_TOOL does one thing Gemini could ask for, without Gemini, and logs the answer: --es name scroll --es args '{"direction":"down"}'
 * HELPER_LOOK logs what the screen helper reads. HELPER_MODELS logs the live models the saved key may use, without logging the key.
 */
class HelperDebugReceiver : BroadcastReceiver() {
    private companion object {
        var tools: HelperTools? = null
    }

    /** She never agrees to anything, so nothing that needs her yes can be done this way. */
    private object NobodyThere : HelperHost {
        override fun sendPicture(jpeg: ByteArray) = Unit
        override fun stopNow(why: String) = Unit
        override suspend fun agreedTo(what: String) = false
        override val lastSaid = ""
        override val lastAsked = ""
        override suspend fun think(question: String, jpeg: ByteArray?): String? = null
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.oldlauncher.app.HELPER_SAY" -> intent.getStringExtra("text")?.let(Helper::typed)
            // Only works with the home screen in front, as Android won't let the microphone start otherwise.
            "com.oldlauncher.app.HELPER_START" -> Helper.start(context)
            "com.oldlauncher.app.HELPER_STOP" -> Helper.stop(context, "a test")
            // Logs what the screen helper reads, as Gemini would get it.
            "com.oldlauncher.app.HELPER_WINDOWS" -> {
                val service = com.oldlauncher.app.helper.ScreenHelper.running ?: return
                service.windows.forEach { w ->
                    val r = android.graphics.Rect().also(w::getBoundsInScreen)
                    Log.i("HelperWindows", "type ${w.type} layer ${w.layer} $r title ${if (android.os.Build.VERSION.SDK_INT >= 24) w.title else ""}")
                }
            }
            "com.oldlauncher.app.HELPER_LOOK" -> {
                val seen = com.oldlauncher.app.helper.ScreenHelper.running?.look()
                Log.i("HelperLook", seen?.let { "${it.app}\n${it.text}" } ?: "The screen helper isn't running")
            }
            "com.oldlauncher.app.HELPER_TOOL" -> {
                val name = intent.getStringExtra("name") ?: return
                val args = JSONObject(intent.getStringExtra("args") ?: "{}")
                CoroutineScope(Dispatchers.Default).launch {
                    val tools = tools ?: HelperTools(context.applicationContext, NobodyThere).also { tools = it }
                    // What pointAt would ring for these words, as if it had just said them.
                    val answer = if (name == "said") withContext(Dispatchers.Main) { ScreenHelper.running?.pointAt(args.getString("words")).toString() }
                    else tools.run(name, args).toString(1)
                    answer.replace("\\n", "\n").lines().forEach { Log.i("HelperTool", it) }
                    Log.i("HelperTool", "--- $name finished")
                }
            }
            "com.oldlauncher.app.HELPER_MODELS" -> {
                val key = context.app.store.geminiKey
                val done = goAsync()
                thread {
                    runCatching {
                        var page: String? = ""
                        while (page != null) {
                            val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key=$key" +
                                if (page.isNotEmpty()) "&pageToken=$page" else ""
                            val o = JSONObject(URL(url).readText())
                            val models = o.optJSONArray("models")
                            for (i in 0 until (models?.length() ?: 0)) {
                                val m = models!!.getJSONObject(i)
                                val methods = m.optJSONArray("supportedGenerationMethods").toString()
                                if (methods.contains("bidi", ignoreCase = true) || m.getString("name").contains("live") ||
                                    m.getString("name").contains("audio")
                                ) Log.i("HelperModels", "${m.getString("name")} $methods")
                            }
                            page = o.optString("nextPageToken").takeIf { it.isNotEmpty() }
                        }
                    }.onFailure { Log.w("HelperModels", "Couldn't list: ${it.javaClass.simpleName}") }
                    done.finish()
                }
            }
        }
    }
}
