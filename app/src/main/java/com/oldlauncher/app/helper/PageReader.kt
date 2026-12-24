package com.oldlauncher.app.helper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element as Tag
import org.jsoup.nodes.TextNode
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/** A web page as it came from the website, not from the browser. */
class SitePage(val title: String, val address: String, val lines: List<Line>)

/**
 * Reads web pages without opening them in the browser, so that several can be gone through in the time one takes to
 * come up on the screen. Only the page with the answer on it is then opened for her. Nothing of hers is sent: no
 * cookies are kept, and no page that has to do with money, or that is inside the home, is read.
 */
object PageReader {
    suspend fun read(address: String): SitePage? = withContext(Dispatchers.IO) {
        // Chrome leaves out the www. when it shows an address, and some websites aren't there without it.
        listOf(address, address.replace(Regex("^https://(?!www\\.)"), "https://www.")).distinct().firstNotNullOfOrNull { runCatching { fetch(it) }.getOrNull() }
    }

    fun isPdf(address: String) = address.startsWith("http") && address.substringBefore('?').substringBefore('#').endsWith(".pdf", ignoreCase = true)

    /** A document from a website, such as a timetable, for Gemini to read. It isn't kept on the tablet. Null if it isn't one, or is too big. */
    suspend fun pdf(address: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { get(address, "application/pdf", "pdf") { c, _ -> c.inputStream.use { it.readNBytesUpTo(MOST_PDF + 1) } } }.getOrNull()
            ?.takeIf { it.size in 5..MOST_PDF && String(it, 0, 5, Charsets.US_ASCII) == "%PDF-" }
    }

    private fun fetch(first: String): SitePage? = get(first, "text/html", "html") { c, address ->
        val bytes = c.inputStream.use { it.readNBytesUpTo(MOST_BYTES) }
        read(bytes.toString(Regex("charset=\"?([\\w-]+)").find(c.contentType)?.let { runCatching { charset(it.groupValues[1]) }.getOrNull() } ?: Charsets.UTF_8), address)
    }

    private fun <T> get(first: String, accept: String, kind: String, use: (HttpURLConnection, String) -> T): T? {
        var address = first
        repeat(MOST_MOVES) {
            if (!mayRead(address)) return null
            val c = URL(address).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = CONNECT_MS
                c.readTimeout = READ_MS
                c.setRequestProperty("User-Agent", BROWSER)
                c.setRequestProperty("Accept", accept)
                c.setRequestProperty("Accept-Language", "en-GB,en")
                val code = c.responseCode
                // Followed here, so that each is checked.
                if (code in 300..399) {
                    address = URL(URL(address), c.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                if (code != 200 || c.contentType?.contains(kind) != true) return null
                return use(c, address)
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val some = ByteArray(16_384)
        while (out.size() < most) {
            val n = read(some)
            if (n < 0) break
            out.write(some, 0, n)
        }
        return out.toByteArray()
    }

    /** Never the router or anything else inside the home, which a page could otherwise send it to. */
    private fun mayRead(address: String): Boolean {
        if (!address.startsWith("https://") && !address.startsWith("http://")) return false
        if (HelperRules.isDownload(address) || HelperRules.handsOffSite(address) || Doer.isResults(address)) return false
        return InetAddress.getAllByName(URL(address).host).none { it.isSiteLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isAnyLocalAddress || (it.address.size == 16 && it.address[0].toInt() and 0xfe == 0xfc) }
    }

    fun read(html: String, address: String): SitePage {
        val doc = Jsoup.parse(html, address)
        val body = doc.body()
        val main = body.selectFirst("main, [role=main]")?.takeIf { it.text().length > MAIN_MIN }
        val pieces = if (main == null) gather(body, null) else gather(main, null) + gather(body, main)
        return SitePage(doc.title(), address, PageText.entries(PageText.tidy(pieces)).map { it.line })
    }

    /** What is in [tag], in order, leaving out [but]. */
    private fun gather(tag: Tag, but: Tag?): List<Piece<Tag>> {
        if (tag === but || tag.normalName() in UNSEEN || tag.hasAttr("hidden") || tag.attr("aria-hidden") == "true" || HIDDEN.containsMatchIn(tag.attr("style"))) return emptyList()
        if (tag.normalName() == "input" || tag.normalName() == "textarea") {
            if (tag.attr("type").lowercase() !in setOf("", "text", "search")) return emptyList()
            return listOf(Piece(Line(listOf(tag.attr("aria-label"), tag.attr("placeholder"), tag.attr("name")).firstOrNull { it.isNotBlank() } ?: "search", box = true), tag))
        }
        // Only the choice that is showing, as it can be the day that a timetable is for.
        if (tag.normalName() == "select") {
            val chosen = tag.selectFirst("option[selected]") ?: tag.selectFirst("option")
            return chosen?.text()?.takeIf { it.isNotBlank() }?.let { listOf(Piece(Line(it), tag)) }.orEmpty()
        }
        val to = if (tag.normalName() == "a") tag.absUrl("href") else ""
        if (tag.normalName() == "a" || tag.normalName() == "button") {
            val words = wordsOf(tag).ifBlank { tag.attr("aria-label").ifBlank { tag.attr("title") } }
            // Otherwise nothing says which day of a row of them the rest of the page is about.
            val chosen = listOfNotNull(tag, tag.parent()).any { it.attr("aria-selected") == "true" || it.attr("aria-current").let { c -> c.isNotEmpty() && c != "false" } || CHOSEN.containsMatchIn(it.className()) }
            val number = to.takeIf { it.startsWith("tel:") }?.removePrefix("tel:")?.takeIf { n -> n.filter(Char::isDigit).takeLast(6) !in words.filter(Char::isDigit) }
            return if (words.isBlank()) emptyList() else listOf(Piece(Line(words + number?.let { " $it" }.orEmpty() + if (chosen) " ${Days.SHOWING}" else "", true, to), tag))
        }
        // Words run together on one line are read together, with any links in them after.
        if (tag.children().none { isBlock(it) }) {
            val words = wordsOf(tag)
            val links = tag.select("a[href], input, textarea").flatMap { gather(it, but) }
            if (words.isBlank() || links.size == 1 && links[0].line.words == words) return links
            return listOf(Piece(Line(words), tag)) + links
        }
        val inside = mutableListOf<Pair<Tag, List<Piece<Tag>>>>()
        val run = StringBuilder()
        fun flush() {
            val words = run.toString().replace(SPACES, " ").trim()
            if (words.isNotEmpty()) inside += tag to listOf(Piece(Line(words), tag))
            run.clear()
        }
        for (node in tag.childNodes()) when (node) {
            is TextNode -> run.append(node.wholeText)
            is Tag -> {
                flush()
                inside += node to gather(node, but)
            }
            else -> Unit
        }
        flush()
        return PageText.rows(inside)
    }

    /** Whether it, or anything in it, starts on a line of its own. */
    private fun isBlock(tag: Tag): Boolean = tag.normalName() == "select" || tag.isBlock && tag.normalName() !in setOf("a", "button") || tag.children().any(::isBlock)

    /** Words side by side in tags of their own, with no space between, are not one word: they are only set out apart. */
    private fun wordsOf(tag: Tag): String {
        val out = StringBuilder()
        fun add(t: Tag) {
            if (t.normalName() in UNSEEN || t.hasAttr("hidden") || t.attr("aria-hidden") == "true") return
            for (node in t.childNodes()) when (node) {
                is TextNode -> out.append(node.wholeText)
                is Tag -> {
                    val apart = node.normalName() !in WITHIN_A_WORD
                    if (apart) out.append(' ')
                    if (node.normalName() == "img") out.append(node.attr("alt"))
                    add(node)
                    if (apart) out.append(' ')
                }
                else -> Unit
            }
        }
        add(tag)
        return out.toString().replace(SPACES, " ").replace(APART, "$1").replace(" ,", ",").trim()
    }

    /**
     * The line of [there] that is the same as line [at] of [page], which is the same page read another way, or -1. The same
     * boat can go at the same time on another day, so it has to be under the same day too. One that is only much like it,
     * at another time, is what is there when the page hasn't all come yet.
     */
    fun sameLine(page: List<Line>, at: Int, there: List<Line>, today: java.time.LocalDate): Int {
        val day = Days.of(page, today)[at]
        val days = Days.of(there, today)
        val byDay = day != null && days.any { it != null }
        val time = TIME.find(page[at].words)?.value
        return sameLine(page[at].words, there.mapIndexed { i, line -> if (byDay && days[i] != day || time != null && TIME.findAll(line.words).none { it.value == time }) "" else line.words })
    }

    /** The line of [lines] that says the same as [words], which came from the same page read another way, or -1. */
    fun sameLine(words: String, lines: List<String>): Int {
        fun parts(text: String) = Regex("""[\p{L}\p{N}]+(?:[:.]\d+)?""").findAll(text.lowercase()).map { it.value }.toList()
        val wanted = parts(words).toSet()
        if (wanted.isEmpty()) return -1
        val scored = lines.map { line ->
            val has = parts(line)
            if (has.isEmpty()) 0.0 else has.toSet().count { it in wanted }.let { both -> 2.0 * both / (wanted.size + has.toSet().size) }
        }
        val best = scored.indices.maxByOrNull { scored[it] } ?: return -1
        return if (scored[best] >= ALIKE) best else -1
    }

    private val TIME = Regex("""\b\d{1,2}[:.]\d\d\b""")
    /** The parts of a time, or of a price, are often set out each on its own. */
    private val APART = Regex("""(?<=\d) ?([:.]) ?(?=\d\d\b)|(?<=£) (?=\d)""")
    private val SPACES = Regex("[\\s\\u00a0\\u200b]+")
    private val CHOSEN = Regex("""(^|[ _-])(active|selected|current)( |$)""")
    private val HIDDEN = Regex("display: *none|visibility: *hidden")
    private val UNSEEN = setOf("script", "style", "noscript", "template", "svg", "iframe", "head", "video", "audio", "canvas", "object")
    private val WITHIN_A_WORD = setOf("b", "i", "em", "strong", "u", "sup", "sub", "mark", "font", "small", "wbr")
    private const val BROWSER = "Mozilla/5.0 (Linux; Android 14; Tablet) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
    private const val CONNECT_MS = 3000
    private const val READ_MS = 5000
    private const val MOST_PDF = 4_000_000
    private const val MOST_BYTES = 3_000_000
    private const val MOST_MOVES = 5
    private const val MAIN_MIN = 200
    private const val ALIKE = 0.6
}
