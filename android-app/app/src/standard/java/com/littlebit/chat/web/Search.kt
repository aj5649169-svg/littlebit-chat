package com.littlebit.chat.web

import org.jsoup.Jsoup
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

object Search {
    fun fetch(query: String, provider: String, instance: String): List<SearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searx = provider == "SearXNG"
        val url = if (searx) {
            val base = requireNotNull(SearchResult.https(instance)) { "Enter a valid HTTPS SearXNG instance in Plugins & Tools." }
            require(base.fragment == null && base.query == null)
            URI(base.toString().trimEnd('/') + "/search?format=json&q=" + encoded)
        } else URI("https://html.duckduckgo.com/html/?q=$encoded")
        val conn = url.toURL().openConnection() as HttpURLConnection
        val body = try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 6000
            conn.readTimeout = 8000
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", "LittleBitChat/3.2")
            conn.setRequestProperty("Accept", if (searx) "application/json" else "text/html")
            check(conn.responseCode == 200) { "Search provider returned HTTP ${conn.responseCode}" }
            val limit = 512 * 1024
            conn.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder()
                val buf = CharArray(4096)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    require(text.length + n <= limit) { "Search response too large." }
                    text.append(buf, 0, n)
                }
                text.toString()
            }
        } finally { conn.disconnect() }
        return parseResults(body, url, searx)
            .also { check(it.isNotEmpty()) { "No usable web excerpts from $provider." } }
    }

    internal fun parseResults(body: String, requestUrl: URI, searx: Boolean): List<SearchResult> {
        val entries = if (searx) {
            val rows = JSONObject(body).getJSONArray("results")
            (0 until minOf(30, rows.length())).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                SearchResult(
                    row.optString("url").trim(),
                    Jsoup.parse(row.optString("title")).text(),
                    Jsoup.parse(row.optString("content")).text(),
                )
            }
        } else Jsoup.parse(body, requestUrl.toString()).select(".result").mapNotNull { row ->
            val anchor = row.selectFirst("a.result__a") ?: return@mapNotNull null
            val target = SearchResult.https(anchor.absUrl("href")) ?: return@mapNotNull null
            val redirect = target.rawQuery.orEmpty().split("&").firstOrNull { it.startsWith("uddg=") }
            val host = target.host.lowercase()
            val link = if ((host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")) && redirect != null)
                runCatching { URLDecoder.decode(redirect.substringAfter('='), "UTF-8") }.getOrNull()
                    ?: return@mapNotNull null
            else target.toString()
            SearchResult(link, anchor.text(), row.select(".result__snippet").text())
        }
        return entries.asSequence()
            .filter { it.url.length <= 500 && SearchResult.https(it.url) != null && it.excerpt.isNotBlank() }
            .distinctBy { it.url }
            .take(3)
            .map { it.copy(title = it.title.take(140).trim(), excerpt = it.excerpt.take(240).trim()) }
            .toList()
    }
}
