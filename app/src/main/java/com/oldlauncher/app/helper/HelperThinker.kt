package com.oldlauncher.app.helper

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * The Gemini models that do the thinking, as the one that talks is quick with words and poor at working things out. Each
 * question goes with all it needs to know, and only gets back a choice: doing it goes through the app's own checks.
 */
class HelperThinker(private val key: String) {
    /** An answer in the shape asked for, or null if none came. */
    suspend fun decide(ask: Ask, jpeg: ByteArray? = null, careful: Boolean = false): JSONObject? =
        answer(ask, jpeg, ask.models ?: if (careful) MODELS else QUICK)?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** The same from one model alone, for trying them against each other. */
    suspend fun decideWith(model: String, ask: Ask, level: String): JSONObject? = withContext(Dispatchers.IO) { runCatching { ask(model, ask.question, null, ask.role, ask.shape, level)?.let(::JSONObject) }.getOrNull() }

    private suspend fun answer(ask: Ask, jpeg: ByteArray?, from: List<String>): String? = withContext(Dispatchers.IO) {
        val until = SystemClock.elapsedRealtime() + DECIDE_MS
        // They can all be busy for a moment, and be free the next.
        repeat(GOES) { go ->
            if (go > 0) delay(BUSY_MS)
            val now = SystemClock.elapsedRealtime()
            val models = from.filter { now >= (restsUntil[it] ?: 0L) }.ifEmpty { from }
            if (until - now > BUSY_MS) firstAnswer(models, until - now, if (from !== MODELS) QUICK_START_MS else HEAD_START_MS) { model ->
                runCatching { ask(model, ask.question, jpeg, ask.role, ask.shape, pdf = ask.pdf) }.onFailure { Log.w(TAG, "$model: ${it.message}") }.getOrNull()
            }?.let { return@withContext it }
        }
        Log.w(TAG, "No answer")
        null
    }

    private suspend fun ask(model: String, question: String, jpeg: ByteArray?, role: String, shape: JSONObject?, level: String = "low", pdf: ByteArray? = null): String? {
        val from = SystemClock.elapsedRealtime()
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(body(question, jpeg, role, shape, level, pdf).toRequestBody("application/json".toMediaType()))
            .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { waiting ->
            // Given up on straight away once another has answered, rather than when it gets round to it.
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resumeWith(Result.failure(e))

                override fun onResponse(call: Call, response: Response) = waiting.resumeWith(
                    response.use {
                        if (!it.isSuccessful) Log.w(TAG, "$model answered ${it.code}") else Log.i(TAG, "$model took ${SystemClock.elapsedRealtime() - from} ms")
                        val body = runCatching { it.body?.string() }.getOrNull().orEmpty()
                        // Out of its allowance for the minute or the day, or not open to this key: left alone for a while.
                        if (it.code in setOf(403, 404, 429)) {
                            val spent = Regex("\"(quotaId|quotaValue)\": *\"([^\"]+)\"").findAll(body).map { m -> m.groupValues[2] }.toList()
                            Log.w(TAG, "$model: $spent")
                            val minute = spent.isNotEmpty() && spent.none { id -> "PerDay" in id }
                            restsUntil[model] = SystemClock.elapsedRealtime() + if (minute) MINUTE_MS else if (spent.isEmpty()) REST_MS else DAY_MS
                        }
                        runCatching { if (it.isSuccessful) answerIn(body) else null }
                    },
                )
            })
        }
    }

    companion object {
        private const val TAG = "HelperThinker"
        /** After this it goes on without an answer, as she is waiting in silence. */
        private const val DECIDE_MS = 15_000L
        /** How long each model has to answer before the next is asked as well. */
        private const val HEAD_START_MS = 6000L
        private const val GOES = 3
        private const val BUSY_MS = 1200L
        private const val REST_MS = 10 * 60_000L
        private const val MINUTE_MS = 30_000L
        /** Its allowance for the day comes back once a day, so there is no use in asking it often. */
        private const val DAY_MS = 60 * 60_000L
        private const val QUICK_START_MS = 2500L
        private val restsUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
        /** For what is asked often, with somebody waiting: these answer in about a second. What they say is checked where it can be. */
        val QUICK = listOf("gemini-3.1-flash-lite", "gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.6-flash")

        /**
         * The first answer any of [models] gives. The next is asked as soon as one fails, or if it is slow, so that a
         * busy one doesn't use up all the time there is. Null once [longest] has gone by, or when all have failed.
         */
        suspend fun firstAnswer(models: List<String>, longest: Long, headStart: Long, ask: suspend (String) -> String?): String? = withTimeoutOrNull(longest) {
            channelFlow {
                val jobs = mutableListOf<Job>()
                val answered = java.util.concurrent.atomic.AtomicBoolean()
                for (model in models) {
                    val job = launch { ask(model)?.let { answered.set(true); send(it) } }
                    jobs += job
                    withTimeoutOrNull(headStart) { job.join() }
                    // Asking another now would only use up some of the day's allowance.
                    if (answered.get()) break
                }
                jobs.joinAll()
            }.firstOrNull()
        }

        /** For working out what to press, where being right matters more than being quick, and the glow shows that it is thinking.
         * A free key gets only 20 goes a day at Gemini 4 and 3.6 Flash, so this is kept for the start of a job, and for when it isn't going well.
         * Free keys can use all of these, quickest of those that think well first. The next is tried when one is slow or has run out for the day. */
        val MODELS = listOf("gemini-4-hydrogen", "gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.6-flash")

        private val client by lazy { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build() }

        fun body(question: String, jpeg: ByteArray?, role: String, shape: JSONObject? = null, level: String = "low", pdf: ByteArray? = null): String {
            val parts = JSONArray().put(JSONObject().put("text", question))
            if (jpeg != null) {
                val data = JSONObject().put("mimeType", "image/jpeg").put("data", Base64.getEncoder().encodeToString(jpeg))
                parts.put(JSONObject().put("inlineData", data))
            }
            if (pdf != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "application/pdf").put("data", Base64.getEncoder().encodeToString(pdf))))
            return JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", role))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", level)).apply {
                    if (shape != null) put("responseMimeType", "application/json").put("responseSchema", shape)
                })
                .toString()
        }

        fun answerIn(json: String): String? {
            val parts = JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return null
            return (0 until parts.length()).map { parts.getJSONObject(it) }.filter { !it.optBoolean("thought") }
                .joinToString("") { it.optString("text") }.trim().ifEmpty { null }
        }
    }
}
