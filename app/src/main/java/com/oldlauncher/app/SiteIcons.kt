package com.oldlauncher.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Gives each web page on the home page its site's own icon, unless the carer chose a photo. */
class SiteIcons(private val store: Store, private val photos: Photos, private val scope: CoroutineScope) {
    /** Addresses already tried since the app started, so a site without an icon isn't asked again and again. */
    private val tried = mutableSetOf<String>()

    init {
        scope.launch { store.config.collect { fetchMissing(it) } }
    }

    private fun fetchMissing(config: Config) {
        config.items.filterIsInstance<WebLink>()
            .filter { it.photo == null && it.icon == null && tried.add(it.url) }
            .forEach { link ->
                scope.launch {
                    val bitmap = withContext(Dispatchers.IO) { fetch(link.url) } ?: return@launch
                    val name = photos.save(bitmap) ?: return@launch
                    // Only if the link still goes to the same place.
                    store.update { c ->
                        val now = c.items.find { it.id == link.id } as? WebLink
                        if (now?.url == link.url) c.with(now.copy(icon = name)) else c
                    }
                    photos.prune(store.config.value)
                }
            }
    }

    private fun fetch(url: String): Bitmap? = runCatching {
        val (html, page) = open(url) { it.readCapped(MAX_PAGE_BYTES).toString(Charsets.UTF_8) }
        iconAddresses(html, page).firstNotNullOfOrNull { address ->
            runCatching { open(address) { BitmapFactory.decodeStream(it.readCapped(MAX_ICON_BYTES).inputStream()) }.first }
                .getOrNull()
                ?.takeIf { it.width >= MIN_ICON_PX && it.height >= MIN_ICON_PX }
        }
    }.onFailure { Log.i("SiteIcons", "No icon for $url: $it") }.getOrNull()

    /** Reads from [address], following redirects. Returns what [read] made and the address it ended up at. */
    private fun <T> open(address: String, read: (InputStream) -> T): Pair<T, String> {
        var current = address
        repeat(MAX_REDIRECTS) {
            val connection = URL(current).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                when (connection.responseCode) {
                    in 300..399 -> current = URI(current).resolve(checkNotNull(connection.getHeaderField("Location"))).toString()
                    in 200..299 -> return connection.inputStream.use { read(it) } to current
                    else -> error("HTTP ${connection.responseCode}")
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Too many redirects")
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val MAX_REDIRECTS = 5
        const val MAX_PAGE_BYTES = 512 * 1024
        const val MAX_ICON_BYTES = 1024 * 1024
        const val MIN_ICON_PX = 16
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Mobile"
    }
}

/** Reads at most [max] bytes, so a huge page or picture can't use up the memory. */
private fun InputStream.readCapped(max: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < max) {
        val read = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private val linkTag = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)

private fun attribute(tag: String, name: String): String? =
    Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(tag)
        ?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.trim()

/**
 * Where a page's icons are, biggest first, ending with the usual /favicon.ico. Pictures Android can't draw, such as
 * SVG, are left out.
 */
fun iconAddresses(html: String, pageUrl: String): List<String> {
    val page = URI(pageUrl)
    val found = linkTag.findAll(html).mapNotNull { match ->
        val tag = match.value
        val rel = attribute(tag, "rel")?.lowercase() ?: return@mapNotNull null
        if ("icon" !in rel.split(Regex("\\s+")).flatMap { it.split('-') }) return@mapNotNull null
        val href = attribute(tag, "href")?.replace("&amp;", "&") ?: return@mapNotNull null
        if (href.startsWith("data:")) return@mapNotNull null
        val type = attribute(tag, "type").orEmpty()
        if ("svg" in type || href.substringBefore('?').endsWith(".svg", ignoreCase = true)) return@mapNotNull null
        val size = attribute(tag, "sizes")?.lowercase()?.split(Regex("\\s+"))
            ?.mapNotNull { it.substringBefore('x').toIntOrNull() }?.maxOrNull()
            // Apple's icons are big even when they don't say so.
            ?: if ("apple" in rel) 180 else 32
        val address = runCatching { page.resolve(href).toString() }.getOrNull() ?: return@mapNotNull null
        address.takeIf { it.startsWith("http") }?.let { it to size }
    }.sortedByDescending { it.second }.map { it.first }.toList()
    return (found + page.resolve("/favicon.ico").toString()).distinct()
}
