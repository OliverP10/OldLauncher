package com.oldlauncher.app.helper

/** Rules that keep the helper safe, kept apart from Android so they can be tested. */
object HelperRules {
    private val risky = Regex(
        """\b(send|delete|remove|bin|trash|discard|pay|buy|purchase|order|checkout|install|uninstall|allow|accept|agree|""" +
            """confirm|call|dial|answer|decline|sign out|log out|logout|reset|erase|format|block|report|unsubscribe|sos|""" +
            """subscribe|forward|reply all|share|post|publish|transfer|donate|book)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Pressing these does something that can't be taken back, so she has to have said yes first. */
    fun needsHerYes(label: String): Boolean = risky.containsMatchIn(label)

    private val money = Regex(
        """bank|paypal|wallet|monzo|revolut|starling|nationwide|halifax|barclays|lloyds|natwest|santander|hsbc|""" +
            """\btsb\b|first ?direct|metro ?bank|building society|coinbase|crypto|binance|western ?union|""" +
            """remitly|wise\.com|com\.transferwise|teamviewer|anydesk|quicksupport|rustdesk|remote ?desktop""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Apps the helper may show her around but never press or type in: banks and other ways to move money, and
     * apps that let a stranger control the tablet, which scammers ask people to install.
     */
    fun handsOff(packageName: String, appName: String): Boolean =
        money.containsMatchIn(packageName) || money.containsMatchIn(appName) ||
            packageName.endsWith(".packageinstaller")

    /** Where something is on the screen, in words she can follow. */
    fun where(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return ""
        val x = (left + right) / 2f / width
        val y = (top + bottom) / 2f / height
        val across = when {
            x < 0.34f -> "left"
            x > 0.66f -> "right"
            else -> "middle"
        }
        val down = when {
            y < 0.2f -> "top"
            y > 0.8f -> "bottom"
            else -> "middle"
        }
        return when {
            down == "middle" && across == "middle" -> "middle"
            down == "middle" -> "$across side"
            across == "middle" -> down
            else -> "$down $across"
        }
    }

    /** The app whose name is most like [asked], if any is close enough. */
    fun <T> bestMatch(asked: String, options: List<T>, name: (T) -> String): T? {
        val want = simple(asked)
        if (want.isEmpty()) return null
        options.find { simple(name(it)) == want }?.let { return it }
        options.filter { simple(name(it)).startsWith(want) }.minByOrNull { name(it).length }?.let { return it }
        options.filter { simple(name(it)).contains(want) }.minByOrNull { name(it).length }?.let { return it }
        // "the email" for Gmail, "whats app" for WhatsApp and so on.
        val words = want.split(' ').filter { it.length > 2 && it !in FILLER }
        options.find { option -> words.isNotEmpty() && words.all { simple(name(option)).replace(" ", "").contains(it) } }
            ?.let { return it }
        return (listOf(want.replace(" ", "")) + words).firstNotNullOfOrNull { word ->
            ALIASES[word]?.let { alias -> options.filter { simple(name(it)).contains(alias) }.minByOrNull { name(it).length } }
        }
    }

    private fun simple(text: String) = text.lowercase().replace(Regex("[^a-z0-9 ]"), "").replace(Regex(" +"), " ").trim()

    private val FILLER = setOf("the", "app", "my", "open")
    private val ALIASES = mapOf(
        "email" to "gmail", "emails" to "gmail", "mail" to "gmail", "internet" to "chrome", "web" to "chrome",
        "browser" to "chrome", "pictures" to "photos", "videos" to "youtube", "video" to "youtube",
    )

    /** Keeps what is read out from the screen short enough to send. */
    /**
     * Which element Gemini means, given the number and the words it gave for it. It sometimes gets the number wrong,
     * so the words win: the number is kept only if its words match, otherwise the element with those words is used.
     * Null when nothing on screen has those words.
     */
    fun whichElement(id: Int, name: String, labels: Map<Int, String>): Int? {
        val wanted = plain(name)
        if (wanted.isEmpty()) return id.takeIf { it in labels }
        fun matches(label: String) = plain(label).let { it.isNotEmpty() && (it == wanted || it.contains(wanted) || wanted.contains(it)) }
        labels[id]?.let { if (matches(it)) return id }
        labels.entries.firstOrNull { plain(it.value) == wanted }?.let { return it.key }
        return labels.entries.filter { matches(it.value) }.minByOrNull { plain(it.value).length }?.key
    }

    private fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun clip(text: String, max: Int): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max - 1).trimEnd() + "…"
    }
}
