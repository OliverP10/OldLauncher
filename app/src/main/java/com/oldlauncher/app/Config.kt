package com.oldlauncher.app

import org.json.JSONArray
import org.json.JSONObject

/** How tapping a person, or pressing SOS, gets in touch. */
enum class Method(val label: String) {
    PHONE("Phone call"),
    WHATSAPP_CALL("WhatsApp voice call"),
    WHATSAPP_VIDEO("WhatsApp video call"),
    WHATSAPP_MESSAGE("WhatsApp message"),
    ;

    val isWhatsAppCall get() = this == WHATSAPP_CALL || this == WHATSAPP_VIDEO
}

/** Something on the home page. */
sealed interface HomeItem {
    val id: String
}

/** Something whose size the carer can change. [columns] and [rows] are counted in ordinary tiles. */
sealed interface Sized : HomeItem {
    val columns: Int
    val rows: Int
    val minColumns: Int
    val maxRows: Int
    fun resized(columns: Int, rows: Int): Sized
}

/** [photo] is a file name inside the app's private photo folder. */
data class Person(
    override val id: String,
    val name: String,
    val number: String,
    val photo: String? = null,
    val method: Method = Method.PHONE,
) : HomeItem

/** [id] is the app's flattened component name. */
data class AppLink(override val id: String) : HomeItem

/** [photo] is one the carer chose. [icon] is the site's own, fetched from it, and shown when there is no photo. */
data class WebLink(
    override val id: String,
    val name: String,
    val url: String,
    val photo: String? = null,
    val icon: String? = null,
) : HomeItem

data class Widget(
    override val id: String,
    val widgetId: Int,
    override val columns: Int,
    override val rows: Int,
) : Sized {
    override val minColumns get() = 1
    override val maxRows get() = 8
    override fun resized(columns: Int, rows: Int) = copy(columns = columns, rows = rows)
}

/**
 * Which button inside a widget a [WidgetButton] presses. [idName] is the name the widget's app gave the button, and
 * [label] is what it says or what a screen reader would read out. Where it sits is never used, so that a change to the
 * widget can't make the tile press a different button.
 */
data class ButtonRef(val idName: String?, val label: String?) {
    /** Whether there is anything to find the button by later. */
    val canBeFound get() = idName != null || label != null
}

/**
 * A tile that presses one button inside a widget, such as the button that starts a voice chat. The widget is kept out
 * of sight at [widthDp] by [heightDp], the size it was when the button was chosen, as some only show a button at
 * certain sizes. [picture] is what the button looked like then.
 */
data class WidgetButton(
    override val id: String,
    val widgetId: Int,
    val name: String,
    val button: ButtonRef,
    val widthDp: Int,
    val heightDp: Int,
    val picture: String? = null,
) : HomeItem

/** Where the volume and brightness buttons go. */
enum class ControlsPlace(val label: String, val detail: String) {
    TILE("As a tile", "Like an app. Tapping it opens the big buttons"),
    PAGE("On the page", "With everything else, at the size you choose"),
    TOP("Fixed at the top", "Under the clock, where they never scroll away"),
}

/** Big Quieter, Louder, Darker and Brighter buttons. There is only ever one set. Its size only counts on the page. */
data class Controls(
    override val id: String = CONTROLS_ID,
    val place: ControlsPlace = ControlsPlace.PAGE,
    override val columns: Int = FULL_WIDTH,
    override val rows: Int = 1,
) : Sized {
    override val minColumns get() = 2
    override val maxRows get() = 4
    override fun resized(columns: Int, rows: Int) = copy(columns = columns, rows = rows)
}

/** Big Previous, Play and Next buttons for whatever is playing. There is only ever one set. */
data class MediaButtons(override val columns: Int = 3, override val rows: Int = 1) : Sized {
    override val id get() = "media"
    override val minColumns get() = 2
    /** One for the buttons, and one for what is playing. */
    override val maxRows get() = 2
    override fun resized(columns: Int, rows: Int) = copy(columns = columns, rows = rows)
}

const val CONTROLS_ID = "controls"

/** Opens the list of every app. There is only ever one, and it can go anywhere on the page. */
data object AllApps : HomeItem {
    override val id = "allApps"
}

/** Wider than any page, so it is narrowed to the page's full width. */
const val FULL_WIDTH = 99

/** Gemini's voices that suit the helper, with how each sounds. All are women's voices. */
val HELPER_VOICES = listOf(
    "Sulafat" to "Warm",
    "Vindemiatrix" to "Gentle",
    "Achernar" to "Soft",
    "Aoede" to "Breezy",
    "Kore" to "Firm",
)
const val DEFAULT_HELPER_VOICE = "Sulafat"

/** A job the family has written down for the voice helper to follow, one step to a line. */
data class HelperJob(val name: String, val steps: String)

const val DEFAULT_SOS_MESSAGE = "This is an SOS. I need help. Please call me or come to me."

/** Everything the carer can set. */
data class Config(
    /** The home page, from top to bottom. */
    val items: List<HomeItem> = emptyList(),
    /** Packages left out of the All apps list. */
    val hiddenPackages: Set<String> = emptySet(),
    val sosPersonId: String? = null,
    val sosMethod: Method = Method.WHATSAPP_CALL,
    val sosMessage: String = DEFAULT_SOS_MESSAGE,
    /** Sends [sosMessage] on WhatsApp before calling, by pressing send with [WhatsAppHelper]. */
    val sosAutoSend: Boolean = false,
    val batteryThreshold: Int = 20,
    val textScale: Float = 1.2f,
    /** Makes the home page's tiles bigger or smaller, along with the icons and photos in them. */
    val iconScale: Float = 0.8f,
    val dark: Boolean = false,
    /** The Darker button stops at this brightness step, from 1 to [BRIGHTNESS_LEVELS]. */
    val lowestBrightness: Int = 1,
    /** The Quieter button stops at this percentage of the loudest. 0 means one step above silent. */
    val lowestVolume: Int = 0,
    /** Items kept in a top corner of the page, by id. */
    val pins: Map<String, Corner> = emptyMap(),
    /** Shows the voice helper's button by the clock. Its Gemini key is kept apart, in [Store.geminiKey]. */
    val helperOn: Boolean = false,
    /** What the helper calls her. */
    val helperName: String = "",
    val helperVoice: String = DEFAULT_HELPER_VOICE,
    /** Anything the helper should know, written by the family. */
    val helperNotes: String = "",
    val helperJobs: List<HelperJob> = emptyList(),
    /** How long the helper waits, in thousandths of a second, before taking her to have finished speaking. */
    val helperWait: Int = 1200,
    /** Whether a television or radio is often on, so that quieter sounds are left alone. */
    val helperNoisy: Boolean = false,
    /** Big Back and Home buttons over Android's own, shown by the screen helper. */
    val bigNavBar: Boolean = false,
    /** Rings, and starts calls, as loud as they go. On unless the carer turns it off. */
    val loudCalls: Boolean = true,
) {
    val people: List<Person> get() = items.filterIsInstance<Person>()
    val sosPerson: Person? get() = people.find { it.id == sosPersonId }

    val showAllApps: Boolean get() = AllApps in items

    /** Replaces the item with the same id, or adds it to the end of the page. All apps stays last if it was, as it always used to be. */
    fun with(item: HomeItem): Config = when {
        items.any { it.id == item.id } -> copy(items = items.map { if (it.id == item.id) item else it })
        items.lastOrNull() == AllApps -> copy(items = items.dropLast(1) + item + AllApps)
        else -> copy(items = items + item)
    }

    fun without(id: String): Config = copy(
        items = items.filterNot { it.id == id }, sosPersonId = sosPersonId.takeIf { it != id }, pins = pins - id,
    )

    /** Pins the item to [corner], or unpins it when that is null. */
    fun pinned(id: String, corner: Corner?): Config = copy(pins = if (corner == null) pins - id else pins + (id to corner))

    /** Puts one item where another is. The ones in between shift along. */
    fun withMoved(id: String, toId: String): Config {
        val from = items.indexOfFirst { it.id == id }
        val to = items.indexOfFirst { it.id == toId }
        return if (from < 0 || to < 0) this else copy(items = items.moved(from, to - from))
    }

    fun toJson(): String = JSONObject().apply {
        put("items", JSONArray(items.map(::itemToJson)))
        put("showAllApps", showAllApps)
        put("hiddenPackages", JSONArray(hiddenPackages.toList()))
        putOpt("sosPersonId", sosPersonId)
        put("sosMethod", sosMethod.name)
        put("sosMessage", sosMessage)
        put("sosAutoSend", sosAutoSend)
        put("batteryThreshold", batteryThreshold)
        put("textScale", textScale.toDouble())
        put("iconScale", iconScale.toDouble())
        put("dark", dark)
        put("lowestBrightness", lowestBrightness)
        put("lowestVolume", lowestVolume)
        put("pins", JSONObject(pins.mapValues { it.value.name }))
        put("helperOn", helperOn)
        put("helperName", helperName)
        put("helperVoice", helperVoice)
        put("helperNotes", helperNotes)
        put("helperWait", helperWait)
        put("helperNoisy", helperNoisy)
        put("helperJobs", JSONArray(helperJobs.map { JSONObject().put("name", it.name).put("steps", it.steps) }))
        put("bigNavBar", bigNavBar)
        put("loudCalls", loudCalls)
    }.toString()

    companion object {
        fun fromJson(text: String): Config {
            val o = JSONObject(text)
            val d = Config()
            val saved = o.optJSONArray("items")
            val items = saved?.objects()?.mapNotNull(::itemFromJson) ?: firstVersionItems(o)
            // It used to be a setting, with the button always at the end. The first version always had it, but it is
            // now optional and off to begin with. It is still saved, for if an older version is put back.
            val hadAllApps = saved != null && AllApps !in items && o.optBoolean("showAllApps")
            return Config(
                items = if (hadAllApps) items + AllApps else items,
                hiddenPackages = o.optJSONArray("hiddenPackages").strings().toSet(),
                sosPersonId = o.stringOrNull("sosPersonId") ?: o.stringOrNull("sosCallId"),
                sosMethod = methodOf(o.optString("sosMethod"), if (o.has("sosCallId")) Method.PHONE else d.sosMethod),
                sosMessage = o.stringOrNull("sosMessage") ?: d.sosMessage,
                sosAutoSend = o.optBoolean("sosAutoSend", d.sosAutoSend),
                batteryThreshold = o.optInt("batteryThreshold", d.batteryThreshold),
                textScale = o.optDouble("textScale", d.textScale.toDouble()).toFloat(),
                iconScale = o.optDouble("iconScale", d.iconScale.toDouble()).toFloat(),
                dark = o.optBoolean("dark", d.dark),
                lowestBrightness = o.optInt("lowestBrightness", d.lowestBrightness).coerceIn(1, BRIGHTNESS_LEVELS),
                lowestVolume = o.optInt("lowestVolume", d.lowestVolume).coerceIn(0, 100),
                pins = o.optJSONObject("pins")?.let { p ->
                    p.keys().asSequence().mapNotNull { id ->
                        Corner.entries.find { it.name == p.optString(id) }?.let { id to it }
                    }.toMap()
                }.orEmpty(),
                helperOn = o.optBoolean("helperOn", d.helperOn),
                helperName = o.optString("helperName", d.helperName),
                helperVoice = HELPER_VOICES.find { it.first == o.optString("helperVoice") }?.first ?: d.helperVoice,
                helperNotes = o.optString("helperNotes", d.helperNotes),
                helperWait = o.optInt("helperWait", d.helperWait).coerceIn(500, 4000),
                helperNoisy = o.optBoolean("helperNoisy", d.helperNoisy),
                helperJobs = o.optJSONArray("helperJobs").objects().map { HelperJob(it.optString("name"), it.optString("steps")) },
                bigNavBar = o.optBoolean("bigNavBar", d.bigNavBar),
                loudCalls = o.optBoolean("loudCalls", d.loudCalls),
            )
        }

        /** The first version kept people and apps in separate lists. */
        private fun firstVersionItems(o: JSONObject): List<HomeItem> =
            o.optJSONArray("contacts").objects().map(::personFromJson) +
                o.optJSONArray("homeApps").strings().map(::AppLink)

        private fun itemToJson(item: HomeItem): JSONObject = JSONObject().put("id", item.id).apply {
            when (item) {
                is Person -> put("type", "person").put("name", item.name).put("number", item.number)
                    .putOpt("photo", item.photo).put("method", item.method.name)
                is AppLink -> put("type", "app")
                AllApps -> put("type", "allApps")
                is WebLink -> put("type", "link").put("name", item.name).put("url", item.url)
                    .putOpt("photo", item.photo).putOpt("icon", item.icon)
                is Widget -> put("type", "widget").put("widgetId", item.widgetId)
                    .put("columns", item.columns).put("rows", item.rows)
                is Controls -> put("type", "controls").put("place", item.place.name)
                    .put("columns", item.columns).put("rows", item.rows)
                is MediaButtons -> put("type", "media").put("columns", item.columns).put("rows", item.rows)
                is WidgetButton -> put("type", "widgetButton").put("widgetId", item.widgetId).put("name", item.name)
                    .putOpt("idName", item.button.idName).putOpt("label", item.button.label)
                    .put("widthDp", item.widthDp).put("heightDp", item.heightDp).putOpt("picture", item.picture)
            }
        }

        private fun itemFromJson(o: JSONObject): HomeItem? = when (o.optString("type")) {
            "person" -> personFromJson(o)
            "app" -> AppLink(o.getString("id"))
            "allApps" -> AllApps
            "link" -> WebLink(
                o.getString("id"), o.getString("name"), o.getString("url"),
                o.stringOrNull("photo"), o.stringOrNull("icon"),
            )
            "widget" -> Widget(o.getString("id"), o.getInt("widgetId"), o.getInt("columns"), o.getInt("rows"))
            "controls" -> Controls(
                o.getString("id"),
                ControlsPlace.entries.find { it.name == o.optString("place") } ?: ControlsPlace.PAGE,
                o.optInt("columns", FULL_WIDTH), o.optInt("rows", 1),
            )
            "media" -> MediaButtons(o.optInt("columns", 3), o.optInt("rows", 1))
            "widgetButton" -> WidgetButton(
                o.getString("id"), o.getInt("widgetId"), o.getString("name"),
                ButtonRef(o.stringOrNull("idName"), o.stringOrNull("label")),
                o.getInt("widthDp"), o.getInt("heightDp"), o.stringOrNull("picture"),
            )
            else -> null
        }

        private fun personFromJson(o: JSONObject) = Person(
            id = o.getString("id"),
            name = o.getString("name"),
            number = o.getString("number"),
            photo = o.stringOrNull("photo"),
            method = methodOf(o.optString("method"), Method.PHONE),
        )

        private fun methodOf(name: String, default: Method) = Method.entries.find { it.name == name } ?: default
        private fun JSONObject.stringOrNull(key: String) = if (isNull(key)) null else getString(key)
        private fun JSONArray?.strings() = this?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
        private fun JSONArray?.objects() = this?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
    }
}

/** Returns the list with the item at [index] moved by [by] places, or unchanged if it can't move. */
fun <T> List<T>.moved(index: Int, by: Int): List<T> {
    val target = index + by
    if (index !in indices || target !in indices) return this
    return toMutableList().apply { add(target, removeAt(index)) }
}

/** Keeps only characters that can be dialled. */
fun cleanNumber(raw: String): String = raw.filter { it.isDigit() || it in "+*#" }

private val webAddress = Regex("""https?://[^\s/?#]+\.[^\s/?#]+(?:[/?#]\S*)?""", RegexOption.IGNORE_CASE)

/** Turns what someone typed, such as "bbc.co.uk/news", into a full web address. Null if it isn't one. */
fun cleanUrl(raw: String): String? {
    val text = raw.trim()
    val full = if (text.contains("://")) text else "https://$text"
    return full.takeIf { webAddress.matches(it) }
}

/** Finds the web address in text shared from a browser. */
fun urlIn(text: String): String? = webAddress.find(text)?.value
