package com.oldlauncher.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.oldlauncher.app.helper.Helper
import com.oldlauncher.app.helper.HelperHost
import com.oldlauncher.app.helper.HelperTools
import com.oldlauncher.app.helper.ScreenHelper
import com.oldlauncher.app.helper.Trouble
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

/**
 * Debug builds only, for testing the helper on the emulator.
 * Types to the running helper as if she had spoken:
 * adb shell am broadcast -a com.oldlauncher.app.HELPER_SAY -p com.oldlauncher.app --es text "How do I open my emails?"
 * HELPER_TOOL does one thing Gemini could ask for, without Gemini, and logs the answer: --es name scroll --es args '{"direction":"down"}'
 * HELPER_HEAR does the same with a file of real speech, which is heard in place of the microphone.
 * HELPER_PAUSE sets how long she has to be quiet before it answers, from the next time it starts: --ei ms 700
 * HELPER_LOOK logs what the screen helper reads. HELPER_MODELS logs the live models the saved key may use, without logging the key.
 */
class HelperDebugReceiver : BroadcastReceiver() {
    private companion object {
        var tools: HelperTools? = null
    }

    /** She never agrees to anything, so nothing that needs her yes can be done this way. */
    private class NobodyThere(key: String) : HelperHost {
        private val thinker = com.oldlauncher.app.helper.HelperThinker(key)
        override suspend fun decide(ask: com.oldlauncher.app.helper.Ask, jpeg: ByteArray?, careful: Boolean) = thinker.decide(ask, jpeg, careful)
        override fun sendPicture(jpeg: ByteArray) = Unit
        override fun stopNow(why: String) = Unit
        override suspend fun agreedTo(what: String, around: List<String>) = false
        override val lastSaid = ""
        override val saidLately = ""
        override val lastAsked = ""
        override suspend fun think(question: String, jpeg: ByteArray?, plan: Boolean): String? = null
        override fun trouble(what: Trouble, during: String?) = Unit
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.oldlauncher.app.HELPER_SAY" -> intent.getStringExtra("text")?.let(Helper::typed)
            // --es file is sound to be heard as if she had said it, and --es text the words in it, for the log.
            "com.oldlauncher.app.HELPER_HEAR" -> {
                val text = intent.getStringExtra("text").orEmpty()
                runCatching { File(intent.getStringExtra("file").orEmpty()).readBytes() }
                    .onSuccess { Helper.hears(it) { Log.i("Helper", "Her (spoken): $text") } }
                    .onFailure { Log.w("Helper", "Couldn't read the sound: $it") }
            }
            "com.oldlauncher.app.HELPER_PAUSE" -> com.oldlauncher.app.helper.LiveProtocol.quietMs = intent.getIntExtra("ms", 900)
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
            // What is really in the page a browser is showing, seen or not, and what brings it back: --es try focus, scroll or refresh.
            "com.oldlauncher.app.HELPER_WEB" -> {
                val service = com.oldlauncher.app.helper.ScreenHelper.running ?: return
                fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
                    if (n == null || n.className?.contains("WebView") == true) return n
                    return (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it)) }
                }
                fun tell(n: android.view.accessibility.AccessibilityNodeInfo, deep: Int) {
                    val r = android.graphics.Rect().also(n::getBoundsInScreen)
                    Log.i("HelperWeb", "  ".repeat(deep) + "${n.className} '${n.text ?: n.contentDescription ?: ""}' seen ${n.isVisibleToUser} $r children ${n.childCount}, there ${(0 until n.childCount).count { n.getChild(it) != null }}")
                    if (deep < 3) for (i in 0 until minOf(n.childCount, 6)) n.getChild(i)?.let { tell(it, deep + 1) }
                }
                val web = find(service.rootInActiveWindow) ?: service.rootInActiveWindow ?: return Unit.also { Log.i("HelperWeb", "No page") }
                when (intent.getStringExtra("try")) {
                    "focus" -> Log.i("HelperWeb", "focus ${web.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)}")
                    "scroll" -> Log.i("HelperWeb", "scroll ${web.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)}")
                    // Tells Android, and so the browser, that what this service wants to know has changed, then changes it back.
                    "info" -> service.serviceInfo.let { info ->
                        val (types, flags) = info.eventTypes to info.flags
                        info.eventTypes = android.view.accessibility.AccessibilityEvent.TYPES_ALL_MASK
                        info.flags = flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS.inv()
                        service.serviceInfo = info
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            info.eventTypes = types
                            info.flags = flags
                            service.serviceInfo = info
                        }, 500)
                        Log.i("HelperWeb", "info")
                    }
                    "all" -> service.serviceInfo.let { info ->
                        info.eventTypes = android.view.accessibility.AccessibilityEvent.TYPES_ALL_MASK
                        service.serviceInfo = info
                        Log.i("HelperWeb", "all")
                    }
                    "refresh" -> Log.i("HelperWeb", "refresh ${web.refresh()}")
                    else -> tell(web, 0)
                }
            }
            "com.oldlauncher.app.HELPER_LOOK" -> {
                // --ez fresh true forgets Android's own copy of the screen first.
                val seen = com.oldlauncher.app.helper.ScreenHelper.running?.also { if (intent.getBooleanExtra("fresh", false)) it.lookAfresh() }?.look()
                Log.i("HelperLook", seen?.let { "${it.app}\n${it.text}" } ?: "The screen helper isn't running")
            }
            "com.oldlauncher.app.HELPER_TOOL" -> {
                val name = intent.getStringExtra("name") ?: return
                val args = JSONObject(intent.getStringExtra("args") ?: "{}")
                CoroutineScope(Dispatchers.Default).launch {
                    val tools = tools ?: HelperTools(context.applicationContext, NobodyThere(context.app.store.geminiKey)).also { tools = it }
                    // What pointAt would ring for these words, as if it had just said them.
                    val answer = if (name == "said") withContext(Dispatchers.Main) { ScreenHelper.running?.pointAt(args.getString("words")).toString() }
                    else tools.run(name, args).toString(1)
                    answer.replace("\\n", "\n").lines().forEach { Log.i("HelperTool", it) }
                    Log.i("HelperTool", "--- $name finished")
                }
            }
            // Asks each of --es models one small question that needs a tool, and logs how long it took, or which limit refused it. Never the key.
            "com.oldlauncher.app.HELPER_QUOTA" -> {
                val key = context.app.store.geminiKey
                val times = intent.getIntExtra("times", 1)
                val done = goAsync()
                thread {
                    if (intent.getStringExtra("models") == null) runCatching {
                        val o = JSONObject(java.net.URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200").openConnection().apply { setRequestProperty("x-goog-api-key", key) }.getInputStream().bufferedReader().readText())
                        val models = o.getJSONArray("models")
                        Log.i("HelperQuota", (0 until models.length()).map(models::getJSONObject).filter { "generateContent" in it.optString("supportedGenerationMethods") }.joinToString(" ") { it.getString("name").removePrefix("models/") })
                    }.onFailure { Log.w("HelperQuota", "Couldn't list: ${it.javaClass.simpleName}") }
                    for (model in intent.getStringExtra("models")?.split(",").orEmpty()) repeat(times) {
                        val body = """{"contents":[{"role":"user","parts":[{"text":"She said: what time is the last boat to Heysham tonight?"}]}],"tools":[{"functionDeclarations":[{"name":"look_up","description":"Looks something up on the web","parameters":{"type":"OBJECT","properties":{"what":{"type":"STRING"}},"required":["what"]}}]}]}"""
                        val from = System.currentTimeMillis()
                        runCatching {
                            val c = java.net.URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as java.net.HttpURLConnection
                            c.requestMethod = "POST"
                            c.doOutput = true
                            c.setRequestProperty("x-goog-api-key", key)
                            c.setRequestProperty("Content-Type", "application/json")
                            c.outputStream.use { it.write(body.toByteArray()) }
                            val answer = (if (c.responseCode == 200) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
                            val said = if (c.responseCode == 200) Regex("\"functionCall\"").containsMatchIn(answer).let { if (it) "used the tool" else "no tool" }
                            else Regex("\"(quotaId|quotaValue|status)\": *\"([^\"]+)\"").findAll(answer).joinToString(" ") { it.groupValues[2] }
                            Log.i("HelperQuota", "$model ${c.responseCode} in ${System.currentTimeMillis() - from} ms: $said")
                        }.onFailure { Log.w("HelperQuota", "$model: ${it.javaClass.simpleName}") }
                    }
                    done.finish()
                }
            }
            // Asks each of --es models what the page in --es page answers to each line of --es questions, as at --es now, and logs it.
            "com.oldlauncher.app.HELPER_ASK" -> {
                val page = File(intent.getStringExtra("page") ?: return).readText()
                val questions = File(intent.getStringExtra("questions") ?: return).readLines().filter { it.isNotBlank() }
                val models = intent.getStringExtra("models").orEmpty().split(",")
                val now = intent.getStringExtra("now").orEmpty()
                CoroutineScope(Dispatchers.IO).launch {
                    val thinker = com.oldlauncher.app.helper.HelperThinker(context.app.store.geminiKey)
                    for (question in questions) for (model in models) {
                        val ask = com.oldlauncher.app.helper.Doer.read(question, "", page.lines().drop(2).joinToString("\n"), page.lines().first(), "It is $now.", emptyList())
                        val from = System.currentTimeMillis()
                        val answer = thinker.decideWith(model.substringBefore(':'), ask, model.substringAfter(':', "low"))
                        Log.i("HelperAsk", "$model ${System.currentTimeMillis() - from} ms: $question => $answer")
                    }
                    Log.i("HelperAsk", "finished")
                }
            }
            // All of the web page in front as the helper reads it, to --es file in the app's own folder.
            "com.oldlauncher.app.HELPER_PAGE" -> CoroutineScope(Dispatchers.Default).launch {
                val from = System.currentTimeMillis()
                val page = ScreenHelper.running?.wholePage()
                val took = System.currentTimeMillis() - from
                val text = page?.let { com.oldlauncher.app.helper.PageText.numbered(it.lines) } ?: "no page"
                File(context.filesDir, "page.txt").writeText("${page?.title}\n${page?.address}\n$text\n" + page?.lines.orEmpty().mapIndexedNotNull { i, l -> l.to.takeIf { it.isNotEmpty() }?.let { "${i + 1}: $it" } }.joinToString("\n"))
                Log.i("HelperPage", "Read ${page?.lines?.size} lines in $took ms")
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
