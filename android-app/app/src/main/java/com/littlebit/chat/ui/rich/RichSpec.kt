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

        val maxValue: Double get() = points.maxOfOrNull { kotlin.math.abs(it.value) } ?: 0.0
        val sum: Double get() = points.sumOf { kotlin.math.abs(it.value) }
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

    fun parse(body: String): RichSpec? {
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
                    headers[key] = line.substring(sep + 1).trim()
                    continue
                }
            }
            data += line
        }

        return when (headers["type"]?.lowercase()) {
            "link" -> parseLink(headers)
            "map" -> parseMap(headers)
            "chart" -> parseChart(headers, data)
            "math" -> parseMath(data, headers)
            else -> null
        }
    }

    private val HEADER_KEYS = setOf("type", "url", "title", "description", "lat", "lon", "lng", "longitude", "label", "zoom", "kind", "unit", "tex")

    private fun parseLink(headers: Map<String, String>): RichSpec.Link? {
        val url = safeHttpsUrl(headers["url"] ?: return null) ?: return null
        val title = clean(headers["title"], MAX_TITLE_CHARS).ifBlank { hostOf(url) }
        val description = clean(headers["description"], MAX_DESCRIPTION_CHARS)
        return RichSpec.Link(url, title, description)
    }

    private fun parseMap(headers: Map<String, String>): RichSpec.Map? {
        val lat = headers["lat"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return null
        val lon = (headers["lon"] ?: headers["lng"] ?: headers["longitude"])
            ?.toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return null
        val label = clean(headers["label"], MAX_TITLE_CHARS).ifBlank { "Location" }
        val zoom = headers["zoom"]?.toIntOrNull()?.coerceIn(1, 19) ?: 12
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
        if (!url.startsWith("https://", ignoreCase = true)) return null
        val authority = url.substringAfter("https://", "").substringBefore('/')
        if (authority.isEmpty() || '@' in authority) return null
        val host = authority.substringBefore(':')
        if (host.isEmpty() || '.' !in host || host.startsWith('.') || host.endsWith('.')) return null
        if (host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        return url
    }

    fun hostOf(url: String): String =
        url.substringAfter("https://", "").substringBefore('/').substringBefore(':').removePrefix("www.")

    private fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace(Regex("\\s+"), " ").trim().take(max)
}
