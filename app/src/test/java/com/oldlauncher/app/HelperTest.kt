package com.oldlauncher.app

import com.oldlauncher.app.helper.HelperPrompt
import com.oldlauncher.app.helper.HelperRules
import com.oldlauncher.app.helper.LiveEvent
import com.oldlauncher.app.helper.LiveProtocol
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class HelperTest {
    @Test fun setupAsksForSpeechInBritishEnglish() {
        val tools = JSONArray().put(LiveProtocol.function("go_home", "Home"))
        val setup = JSONObject(LiveProtocol.setup(LiveProtocol.MODELS.first(), "Be kind", "Sulafat", tools, null)).getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        val generation = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", generation.getJSONArray("responseModalities").getString(0))
        val speech = generation.getJSONObject("speechConfig")
        assertEquals("en-GB", speech.getString("languageCode"))
        assertEquals("Sulafat", speech.getJSONObject("voiceConfig").getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
        assertEquals("Be kind", setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals("go_home", setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0).getString("name"))
        // Free keys get no Google Search on the newer models, which then refuse the session.
        assertEquals(1, setup.getJSONArray("tools").length())
        // Without these, a session ends after 15 minutes, or 2 once a picture has been sent.
        assertTrue(setup.getJSONObject("contextWindowCompression").has("slidingWindow"))
        assertFalse(setup.getJSONObject("sessionResumption").has("handle"))
        val older = JSONObject(LiveProtocol.setup("models/gemini-2.5-flash-native-audio-latest", "x", "Kore", tools, null))
        assertFalse(older.getJSONObject("setup").getJSONObject("generationConfig").getJSONObject("speechConfig").has("languageCode"))
        assertTrue(older.getJSONObject("setup").getJSONArray("tools").getJSONObject(1).has("googleSearch"))
        val resumed = JSONObject(LiveProtocol.setup("models/m", "x", "Kore", tools, "abc")).getJSONObject("setup")
        assertEquals("abc", resumed.getJSONObject("sessionResumption").getString("handle"))
    }

    @Test fun functionsListWhatIsRequired() {
        val f = LiveProtocol.function(
            "scroll", "Scrolls",
            listOf(
                LiveProtocol.Param("direction", "STRING", "Which way", choices = listOf("down", "up")),
                LiveProtocol.Param("element", "INTEGER", "Which list", required = false),
            ),
        )
        val params = f.getJSONObject("parameters")
        assertEquals("OBJECT", params.getString("type"))
        assertEquals(listOf("direction"), params.getJSONArray("required").let { a -> List(a.length()) { a.getString(it) } })
        assertEquals("up", params.getJSONObject("properties").getJSONObject("direction").getJSONArray("enum").getString(1))
        assertFalse(LiveProtocol.function("go_home", "Home").has("parameters"))
    }

    @Test fun messagesUp() {
        val audio = JSONObject(LiveProtocol.audio(byteArrayOf(1, 2, 3))).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertEquals("AQID", audio.getString("data"))
        val image = JSONObject(LiveProtocol.image(byteArrayOf(9))).getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", image.getString("mimeType"))
        val note = JSONObject(LiveProtocol.note("[App: hi]", reply = true)).getJSONObject("clientContent")
        assertTrue(note.getBoolean("turnComplete"))
        assertEquals("user", note.getJSONArray("turns").getJSONObject(0).getString("role"))
        val answer = JSONObject(LiveProtocol.toolResponse("7", "press", JSONObject().put("result", "ok")))
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("7", answer.getString("id"))
        assertEquals("ok", answer.getJSONObject("response").getString("result"))
    }

    @Test fun messagesDown() {
        assertEquals(listOf(LiveEvent.SetupComplete), LiveProtocol.parse("""{"setupComplete":{}}"""))
        val pcm = byteArrayOf(5, 6, 7, 8)
        val speech = LiveProtocol.parse(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(pcm)}"}}]},
               "outputTranscription":{"text":"Hello"},"turnComplete":true}}""",
        )
        assertTrue((speech[0] as LiveEvent.Audio).pcm.contentEquals(pcm))
        assertEquals(LiveEvent.Said("Hello"), speech[1])
        assertEquals(LiveEvent.TurnComplete, speech[2])
        // Being interrupted comes before any audio in the same message, so it isn't dropped with the old speech.
        assertEquals(
            listOf(LiveEvent.Heard("stop"), LiveEvent.Interrupted),
            LiveProtocol.parse("""{"serverContent":{"interrupted":true,"inputTranscription":{"text":"stop"}}}"""),
        )
        val calls = LiveProtocol.parse("""{"toolCall":{"functionCalls":[{"id":"a","name":"press","args":{"element":3}}]}}""")
        val call = (calls.single() as LiveEvent.ToolCalls).calls.single()
        assertEquals("press", call.name)
        assertEquals(3, call.args.getInt("element"))
        assertEquals(listOf(LiveEvent.ToolCancelled(listOf("a"))), LiveProtocol.parse("""{"toolCallCancellation":{"ids":["a"]}}"""))
        assertEquals(listOf(LiveEvent.GoAway("10s")), LiveProtocol.parse("""{"goAway":{"timeLeft":"10s"}}"""))
        assertEquals(listOf(LiveEvent.Resumable("h")), LiveProtocol.parse("""{"sessionResumptionUpdate":{"newHandle":"h","resumable":true}}"""))
        // A handle that can't be resumed from is no use.
        assertEquals(emptyList<LiveEvent>(), LiveProtocol.parse("""{"sessionResumptionUpdate":{"newHandle":"h","resumable":false}}"""))
    }

    @Test fun pressingWhatCantBeUndoneNeedsHerYes() {
        listOf("Send", "Delete email", "Call Mary", "Install", "Pay now", "SOS. Get help.", "Allow").forEach {
            assertTrue(it, HelperRules.needsHerYes(it))
        }
        listOf("Compose", "Inbox", "Search in mail", "Back", "Sender: Sue", "Recall", "Settings").forEach {
            assertFalse(it, HelperRules.needsHerYes(it))
        }
    }

    @Test fun banksAndRemoteControlAppsAreHandsOff() {
        assertTrue(HelperRules.handsOff("uk.co.hsbc.hsbcukmobilebanking", "HSBC UK"))
        assertTrue(HelperRules.handsOff("com.example", "Nationwide"))
        assertTrue(HelperRules.handsOff("com.anydesk.anydeskandroid", "AnyDesk"))
        assertTrue(HelperRules.handsOff("com.google.android.packageinstaller", "Package installer"))
        assertFalse(HelperRules.handsOff("com.google.android.gm", "Gmail"))
        assertFalse(HelperRules.handsOff("com.whatsapp", "WhatsApp"))
    }

    @Test fun placesInWords() {
        assertEquals("bottom right", HelperRules.where(900, 900, 1000, 1000, 1000, 1000))
        assertEquals("top left", HelperRules.where(0, 0, 100, 100, 1000, 1000))
        assertEquals("middle", HelperRules.where(450, 450, 550, 550, 1000, 1000))
        assertEquals("left side", HelperRules.where(0, 450, 100, 550, 1000, 1000))
        assertEquals("bottom", HelperRules.where(450, 900, 550, 1000, 1000, 1000))
    }

    @Test fun theWordsGeminiGivesWinOverAWrongNumber() {
        val home = mapOf(2 to "Sunday, December 20", 4 to "Stop the helper", 16 to "Gmail", 17 to "Maps", 20 to "Gmail settings")
        assertEquals(16, HelperRules.whichElement(16, "Gmail", home))
        assertEquals(16, HelperRules.whichElement(4, "Gmail", home)) // the number was wrong
        assertEquals(16, HelperRules.whichElement(2, "gmail.", home))
        assertEquals(17, HelperRules.whichElement(17, "", home)) // no words given: trust the number
        assertEquals(null, HelperRules.whichElement(16, "Outlook", home))
        assertEquals(null, HelperRules.whichElement(99, "", home))
        assertEquals(4, HelperRules.whichElement(4, "Stop", home))
    }

    @Test fun findsAppsTheWaySheSaysThem() {
        val apps = listOf("Gmail", "WhatsApp", "Chrome", "Google Photos", "YouTube", "Camera")
        fun find(said: String) = HelperRules.bestMatch(said, apps) { it }
        assertEquals("Gmail", find("gmail"))
        assertEquals("Gmail", find("my email"))
        assertEquals("WhatsApp", find("whats app"))
        assertEquals("Chrome", find("the internet"))
        assertEquals("Google Photos", find("photos"))
        assertEquals("YouTube", find("You Tube"))
        assertNull(find("Facebook"))
        assertNull(find(""))
    }

    @Test fun promptKnowsHerAndWhatItCanDo() {
        val prompt = HelperPrompt.build("Nan", "tablet", listOf("Sue (WhatsApp video call)"), listOf("Gmail"), "Sue is her daughter.", true, "Sunday")
        assertTrue(prompt.contains("Nan's Android tablet"))
        assertTrue(prompt.contains("look_at_screen"))
        assertTrue(prompt.contains("Sue (WhatsApp video call)"))
        assertTrue(prompt.contains("Sue is her daughter."))
        assertTrue(prompt.contains("British English"))
        assertFalse(prompt.contains("big Back button"))
        assertTrue(HelperPrompt.build("Nan", "tablet", emptyList(), emptyList(), "", true, "Sunday", bigButtons = true).contains("big Back button"))
        val blind = HelperPrompt.build("", "tablet", emptyList(), emptyList(), "", false, "Sunday")
        assertFalse(blind.contains("look_at_screen"))
        assertFalse(blind.contains("Notes from her family"))
        assertTrue(blind.contains("the person using it"))
    }

    @Test fun remindersLeadToGoodbye() {
        assertTrue(HelperPrompt.reminder(1, 3).contains("a minute"))
        assertTrue(HelperPrompt.reminder(2, 3).contains("switch off in a minute"))
        assertTrue(HelperPrompt.reminder(3, 3).contains("stop_helper"))
    }

    @Test fun helperSettingsSurviveSaving() {
        val config = Config(helperOn = true, helperName = "Nan", helperVoice = "Kore", helperNotes = "Likes \"Strictly\"\n")
        assertEquals(config, Config.fromJson(config.toJson()))
        // A voice Gemini no longer has goes back to the usual one.
        assertEquals(DEFAULT_HELPER_VOICE, Config.fromJson("""{"helperVoice":"Gone"}""").helperVoice)
    }
}
