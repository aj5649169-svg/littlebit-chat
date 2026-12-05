package com.littlebit.chat.ui.rich

/**
 * T410: the structured visual components a chat model may request.
 *
 * The wire format is deliberately line-oriented rather than JSON: it is easy for
 * a model to emit, needs no parser dependency and is validated the same way on
 * the JVM tests and on the device. Every field is checked here, so a renderer
 * only ever receives an already-safe value. Anything that fails validation
 * returns `null` and the caller falls back to the plain fenced code block, i.e.
 * ordinary Markdown.
 *
 * ```
 * ```littlebit-rich
 * type: chart
 * kind: line
 * title: Latency by quant
 * unit: ms
 * Q4_K_M | 41
 * Q8_0 | 63
 * ```
 * ```
 */
sealed interface RichSpec {

    data class Link(
        val url: String,
        val title: String,
        val description: String,
    ) : RichSpec

    data class Map(
        val latitude: Double,
        val longitude: Double,
        val label: String,
        val zoom: Int,
    ) : RichSpec

    data class Chart(
        val title: String,
        val kind: Kind,
        val points: List<Point>,
        val unit: String,
    ) : RichSpec {
        data class Point(val label: String, val value: Double)

        enum class Kind { LINE, BAR, PIE }

        fun isValid(): Boolean = points.size in 2..RichSpecParser.MAX_POINTS && points.all {
            it.label.isNotBlank() && it.value.isFinite() && (kind != Kind.PIE || it.value > 0.0)
        }
    }

    data class Math(val tex: String) : RichSpec
}

/** Parses and validates the body of a ```` ```littlebit-rich ```` fence. */
object RichSpecParser {

    /** Canonical fence language plus the aliases a model may reasonably pick. */
    private val LANGUAGES = setOf("littlebit-rich", "lb-rich", "lb-card", "rich")

    const val MAX_URL_CHARS = 2048
    const val MAX_TITLE_CHARS = 80
    const val MAX_DESCRIPTION_CHARS = 140
    const val MAX_LABEL_CHARS = 28
    const val MAX_POINTS = 24
    const val MAX_MATH_CHARS = 2000

    fun isRichLanguage(language: String): Boolean = language.trim().lowercase() in LANGUAGES

    const val MAX_BODY_CHARS = 8_000

    fun parse(body: String): RichSpec? {
        if (body.length > MAX_BODY_CHARS) return null
        val lines = body.lines()
        val headers = HashMap<String, String>(8)
        val data = ArrayList<String>(16)

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val sep = line.indexOf(':')
            if (sep > 0) {
                val key = line.substring(0, sep).trim().lowercase()
                if (key in HEADER_KEYS) {
                    // A duplicated field is ambiguous, so the whole block falls
                    // back to Markdown instead of letting the last one win.
                    if (headers.put(key, line.substring(sep + 1).trim()) != null) return null
                    continue
                }
            }
            data += line
        }

        return when (headers["type"]?.lowercase()) {
            "link" -> if (data.isEmpty() && headers.keys.all { it in LINK_KEYS }) parseLink(headers) else null
            "map" -> if (data.isEmpty() && headers.keys.all { it in MAP_KEYS }) parseMap(headers) else null
            "chart" -> if (headers.keys.all { it in CHART_KEYS }) parseChart(headers, data) else null
            "math" -> if (headers.keys.all { it in MATH_KEYS }) parseMath(data, headers) else null
            else -> null
        }
    }

    private val LINK_KEYS = setOf("type", "url", "title", "description")
    private val MAP_KEYS = setOf("type", "lat", "lon", "lng", "longitude", "label", "zoom")
    private val CHART_KEYS = setOf("type", "title", "kind", "unit")
    private val MATH_KEYS = setOf("type", "tex")
    private val HEADER_KEYS = LINK_KEYS + MAP_KEYS + CHART_KEYS + MATH_KEYS

    private fun parseLink(headers: Map<String, String>): RichSpec.Link? {
        val url = safeHttpsUrl(headers["url"] ?: return null) ?: return null
        val title = clean(headers["title"], MAX_TITLE_CHARS).ifBlank { hostOf(url) }
        val description = clean(headers["description"], MAX_DESCRIPTION_CHARS)
        return RichSpec.Link(url, title, description)
    }

    private fun parseMap(headers: Map<String, String>): RichSpec.Map? {
        val lat = headers["lat"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return null
        val lon = listOfNotNull(headers["lon"], headers["lng"], headers["longitude"]).singleOrNull()
            ?.toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return null
        val label = clean(headers["label"], MAX_TITLE_CHARS).ifBlank { "Location" }
        val zoom = headers["zoom"]?.let { it.toIntOrNull()?.coerceIn(1, 19) ?: return null } ?: 12
        return RichSpec.Map(lat, lon, label, zoom)
    }

    private fun parseChart(headers: Map<String, String>, data: List<String>): RichSpec.Chart? {
        val points = ArrayList<RichSpec.Chart.Point>(data.size)
        for (row in data) {
            val point = parsePoint(row) ?: return null
            points += point
        }
        if (points.size < 2 || points.size > MAX_POINTS) return null
        val kind = when (headers["kind"]?.lowercase()) {
            null, "", "bar" -> RichSpec.Chart.Kind.BAR
            "line" -> RichSpec.Chart.Kind.LINE
            "pie" -> RichSpec.Chart.Kind.PIE
            else -> return null
        }
        // A pie of non-positive values cannot be drawn honestly.
        if (kind == RichSpec.Chart.Kind.PIE && points.any { it.value <= 0.0 }) return null
        val title = clean(headers["title"], MAX_TITLE_CHARS).ifBlank { "Chart" }
        val unit = clean(headers["unit"], 12)
        return RichSpec.Chart(title, kind, points, unit)
    }

    private fun parseMath(data: List<String>, headers: Map<String, String>): RichSpec.Math? {
        if ("tex" in headers && data.isNotEmpty()) return null
        val tex = (headers["tex"]?.let { listOf(it) } ?: data).joinToString("\n").trim()
        if (tex.isEmpty() || tex.length > MAX_MATH_CHARS) return null
        return RichSpec.Math(tex)
    }

    /** `label | 12.5` (preferred) or `label: 12.5`. */
    internal fun parsePoint(row: String): RichSpec.Chart.Point? {
        val bar = row.lastIndexOf('|').takeIf { it > 0 }
            ?: row.lastIndexOf(':').takeIf { it > 1 }
            ?: return null
        val label = clean(row.substring(0, bar), MAX_LABEL_CHARS)
        val value = row.substring(bar + 1).trim().removeSuffix("%").toDoubleOrNull()
        if (label.isEmpty() || value == null || !value.isFinite()) return null
        return RichSpec.Chart.Point(label, value)
    }

    /**
     * Accepts only an absolute `https` URL with a real host. Credentials, control
     * characters, non-http schemes (`javascript:`, `intent:`, `data:`, `file:`)
     * and over-long input are refused, because the URL is handed to a WebView.
     */
    fun safeHttpsUrl(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty() || url.length > MAX_URL_CHARS) return null
        if (url.any { it.isWhitespace() || it.isISOControl() }) return null
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null || uri.rawAuthority.isNullOrBlank()) return null
        val host = uri.host?.lowercase() ?: return null
        if (host.isEmpty() || '.' !in host) return null
        if (host.startsWith('.') || host.endsWith('.') || host.contains("..")) return null
        if (host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) return null
        if (host.endsWith(".localhost") || host.endsWith(".home.arpa")) return null
        if (isPrivateOrLocalAddress(host)) return null
        return uri.toASCIIString()
    }

    /** Link-local, loopback and RFC1918 destinations are not previews. */
    private fun isPrivateOrLocalAddress(host: String): Boolean {
        // Only literal IPv6 addresses are prefix-checked; a domain such as
        // fcbarcelona.com must not be mistaken for a unique-local address.
        if (':' in host) {
            return host == "::1" || host == "0:0:0:0:0:0:0:1" ||
                host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")
        }
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val (a, b) = octets
        return a == 0 || a == 10 || a == 127 || a == 169 && b == 254 ||
            a == 192 && b == 168 || a == 172 && b in 16..31
    }


    fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host }.getOrNull().orEmpty().lowercase().removePrefix("www.")

    private fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace(Regex("\\s+"), " ").trim().take(max)
}
