package com.oldlauncher.app.helper

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** Something Gemini sent during a live session. */
sealed interface LiveEvent {
    data object SetupComplete : LiveEvent

    /** Speech to play: 16-bit mono PCM at [OUTPUT_RATE]. */
    class Audio(val pcm: ByteArray) : LiveEvent

    /** What it heard her say, a piece at a time. */
    data class Heard(val text: String) : LiveEvent

    /** What it is saying, a piece at a time. */
    data class Said(val text: String) : LiveEvent

    data object TurnComplete : LiveEvent

    /** She spoke over it: whatever is still waiting to be played should be dropped. */
    data object Interrupted : LiveEvent

    data class ToolCall(val id: String, val name: String, val args: JSONObject)
    data class ToolCalls(val calls: List<ToolCall>) : LiveEvent
    data class ToolCancelled(val ids: List<String>) : LiveEvent

    /** The connection will close soon. A new one can carry on from the last [Resumable] handle. */
    data class GoAway(val timeLeft: String) : LiveEvent
    data class Resumable(val handle: String) : LiveEvent
    data class Usage(val totalTokens: Int) : LiveEvent
}

/**
 * The messages of Gemini's Live API (BidiGenerateContent), sent over a WebSocket as JSON. Audio goes up as 16-bit
 * mono PCM at [INPUT_RATE] and comes back at [OUTPUT_RATE].
 */
object LiveProtocol {
    const val URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    /**
     * Gemini's live models, best first. A key on the free plan may not be allowed the newest, or may have used up
     * its allowance for today, so the next is tried when one is refused.
     */
    val MODELS = listOf(
        "models/gemini-4-live",
        "models/gemini-3.8-live",
        "models/gemini-3.1-flash-live-preview",
        "models/gemini-2.5-flash-native-audio-preview-12-2025",
        "models/gemini-2.5-flash-native-audio-latest",
    )
    const val INPUT_RATE = 16_000
    const val OUTPUT_RATE = 24_000

    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    /**
     * The first message. The sliding window keeps the session going past its usual limit (15 minutes of talk, or
     * 2 with pictures), and [handle], when there is one, carries on an earlier session after a reconnection.
     */
    fun setup(model: String, system: String, voice: String, tools: JSONArray, handle: String?): String = JSONObject().put(
        "setup",
        JSONObject()
            .put("model", model)
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject()
                            .put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))
                            // The 2.5 models refuse a language, and take the accent from the instructions instead.
                            .apply { if (!model.contains("2.5")) put("languageCode", "en-GB") },
                    ),
            )
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)).apply {
                // Free keys get no Google Search on the newer models, which then refuse the whole session as over quota.
                if (model.contains("2.5")) put(JSONObject().put("googleSearch", JSONObject()))
            })
            .put(
                "realtimeInputConfig",
                // Otherwise any sound, such as its own echo, cuts off what it is saying and cancels what it was about
                // to do. The microphone is off while it speaks, so she couldn't talk over it anyway.
                JSONObject().put("activityHandling", "NO_INTERRUPTION").put(
                    "automaticActivityDetection",
                    // Older people often pause mid-sentence, so it waits a little longer before answering.
                    JSONObject().put("silenceDurationMs", 900).put("prefixPaddingMs", 300),
                ),
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
            .put("sessionResumption", JSONObject().apply { if (handle != null) put("handle", handle) }),
    ).toString()

    fun audio(pcm: ByteArray): String = realtime(
        "audio", JSONObject().put("data", encoder.encodeToString(pcm)).put("mimeType", "audio/pcm;rate=$INPUT_RATE"),
    )

    /** A picture of the screen. */
    fun image(jpeg: ByteArray): String =
        realtime("video", JSONObject().put("data", encoder.encodeToString(jpeg)).put("mimeType", "image/jpeg"))

    /** Words typed instead of spoken. Only used for testing. */
    fun text(text: String): String = realtime("text", text)

    /**
     * A note from the app, such as that she has been quiet for a while. With [reply] it answers straight away,
     * otherwise it only keeps it in mind.
     */
    fun note(text: String, reply: Boolean): String = JSONObject().put(
        "clientContent",
        JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", reply),
    ).toString()

    fun toolResponses(answers: List<Pair<LiveEvent.ToolCall, JSONObject>>): String = JSONObject().put(
        "toolResponse",
        JSONObject().put(
            "functionResponses",
            JSONArray().apply {
                answers.forEach { (call, response) ->
                    put(JSONObject().put("id", call.id).put("name", call.name).put("response", response))
                }
            },
        ),
    ).toString()

    private fun realtime(key: String, value: Any) = JSONObject().put("realtimeInput", JSONObject().put(key, value)).toString()

    /** Everything in one message from Gemini, in the order it should be dealt with. */
    fun parse(text: String): List<LiveEvent> {
        val o = JSONObject(text)
        val events = mutableListOf<LiveEvent>()
        if (o.has("setupComplete")) events += LiveEvent.SetupComplete
        o.optJSONObject("serverContent")?.let { content ->
            content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { events += LiveEvent.Heard(it) }
            if (content.optBoolean("interrupted")) events += LiveEvent.Interrupted
            content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val data = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    if (data.optString("mimeType").startsWith("audio/") || data.has("data")) {
                        events += LiveEvent.Audio(decoder.decode(data.getString("data")))
                    }
                }
            }
            content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { events += LiveEvent.Said(it) }
            if (content.optBoolean("turnComplete")) events += LiveEvent.TurnComplete
        }
        o.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            events += LiveEvent.ToolCalls(
                List(calls.length()) {
                    val call = calls.getJSONObject(it)
                    LiveEvent.ToolCall(call.optString("id"), call.getString("name"), call.optJSONObject("args") ?: JSONObject())
                },
            )
        }
        o.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { ids ->
            events += LiveEvent.ToolCancelled(List(ids.length()) { ids.getString(it) })
        }
        o.optJSONObject("goAway")?.let { events += LiveEvent.GoAway(it.optString("timeLeft")) }
        o.optJSONObject("sessionResumptionUpdate")?.let { update ->
            val handle = update.optString("newHandle")
            if (update.optBoolean("resumable") && handle.isNotEmpty()) events += LiveEvent.Resumable(handle)
        }
        o.optJSONObject("usageMetadata")?.let { events += LiveEvent.Usage(it.optInt("totalTokenCount")) }
        return events
    }

    /**
     * A function Gemini can ask the app to run. [params] are name to (type, description); [required] must be given.
     * Types are Gemini's: STRING, INTEGER, BOOLEAN. [choices] limits a STRING to those values.
     */
    fun function(
        name: String,
        description: String,
        params: List<Param> = emptyList(),
    ): JSONObject = JSONObject().put("name", name).put("description", description).apply {
        if (params.isNotEmpty()) {
            val properties = JSONObject()
            params.forEach { p ->
                properties.put(
                    p.name,
                    JSONObject().put("type", p.type).put("description", p.description)
                        .apply { if (p.choices.isNotEmpty()) put("enum", JSONArray(p.choices)) },
                )
            }
            put(
                "parameters",
                JSONObject().put("type", "OBJECT").put("properties", properties)
                    .put("required", JSONArray(params.filter { it.required }.map { it.name })),
            )
        }
    }

    data class Param(
        val name: String,
        val type: String,
        val description: String,
        val required: Boolean = true,
        val choices: List<String> = emptyList(),
    )
}
