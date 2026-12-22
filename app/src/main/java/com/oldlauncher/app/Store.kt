package com.oldlauncher.app

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.oldlauncher.app.helper.Trouble
import com.oldlauncher.app.helper.TroubleNote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Holds the launcher's settings in private storage. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<Config> = _config.asStateFlow()

    private val _setUp = MutableStateFlow(prefs.getBoolean("setUp", false))

    /** Whether settings have ever been opened. */
    val setUp: StateFlow<Boolean> = _setUp.asStateFlow()

    init {
        // Earlier versions stayed with whichever model last worked, even once a better one was allowed again.
        if (prefs.contains("helperModel")) prefs.edit { remove("helperModel") }
        // Earlier versions kept settings behind a PIN, chosen the first time they were opened.
        if (prefs.contains("pin")) {
            prefs.edit { listOf("pin", "pinFailures", "pinLockedUntil").forEach(::remove) }
            markSetUp()
        }
    }

    fun markSetUp() {
        prefs.edit { putBoolean("setUp", true) }
        _setUp.value = true
    }

    /** True until the home screen has been given its starting set of apps. */
    val needsStarterApps: Boolean get() = !prefs.getBoolean("seeded", false)

    fun markSeeded() = prefs.edit { putBoolean("seeded", true) }

    /**
     * The carer's Gemini API key, for the voice helper. Kept out of [Config], so it is never written anywhere else.
     * The app is never backed up, so it stays on this device.
     */
    var geminiKey: String
        get() = prefs.getString("geminiKey", "").orEmpty()
        set(value) {
            if (value.trim() == geminiKey) return
            // What one key was refused, another may be allowed.
            prefs.edit { putString("geminiKey", value.trim()).remove("helperRefused") }
        }

    /** When each of the helper's ways of connecting was last refused, by its name. */
    val helperRefused: Map<String, Long>
        get() = runCatching {
            val saved = JSONObject(prefs.getString("helperRefused", null) ?: return emptyMap())
            saved.keys().asSequence().associateWith(saved::getLong)
        }.getOrDefault(emptyMap())

    fun noteHelperRefused(name: String, at: Long) =
        prefs.edit { putString("helperRefused", JSONObject(helperRefused + (name to at)).toString()) }

    private val _troubles = MutableStateFlow(
        runCatching { TroubleNote.fromJson(prefs.getString("helperTroubles", null) ?: "[]") }.getOrDefault(emptyList()),
    )

    /** What has gone wrong with the voice helper lately, oldest first. */
    val troubles: StateFlow<List<TroubleNote>> = _troubles.asStateFlow()

    @Synchronized
    fun noteTrouble(what: Trouble, during: String?, at: Long) = keepTroubles(TroubleNote.added(_troubles.value, TroubleNote(what, during, at)))

    @Synchronized
    fun clearTroubles() = keepTroubles(emptyList())

    private fun keepTroubles(notes: List<TroubleNote>) {
        _troubles.value = notes
        prefs.edit { putString("helperTroubles", TroubleNote.toJson(notes)) }
    }

    @Synchronized
    fun update(change: (Config) -> Config) {
        val next = change(_config.value)
        _config.value = next
        prefs.edit { putString("config", next.toJson()) }
    }

    private fun load(): Config {
        val text = prefs.getString("config", null) ?: return Config()
        return runCatching { Config.fromJson(text) }
            .onFailure { Log.e("Store", "Saved settings could not be read", it) }
            .getOrDefault(Config())
    }
}
