package com.littlebit.chat.ui.rich

import java.net.URI
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh

/** Published HTTPS map coordinates and the canonical OpenStreetMap embed target. */
internal object RichMapTarget {
    private const val OSM = "www.openstreetmap.org"
    private const val MAX_MERCATOR_LATITUDE = 85.05112878
    private val osmPosition = Regex("""(?:^|&)map=(\d{1,2})/(-?\d+(?:\.\d+)?)/(-?\d+(?:\.\d+)?)(?:&|$)""")
    private val googlePosition = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?),(\d{1,2})(?:\.\d+)?z""")

    fun fromLink(link: RichSpec.Link): RichSpec.Map? {
        val safe = RichSpecParser.safeHttpsUrl(link.url) ?: return null
        val uri = URI(safe)
        val host = uri.host.lowercase()
        return when {
            host == OSM || host == "openstreetmap.org" -> {
                val marker = uri.rawQuery.orEmpty().split('&')
                    .mapNotNull { part -> part.substringBefore('=').takeIf { '=' in part }?.let { it to part.substringAfter('=') } }
                    .toMap()
                val position = osmPosition.find(uri.rawFragment.orEmpty())
                val lat = marker["mlat"]?.toDoubleOrNull() ?: position?.groupValues?.get(2)?.toDoubleOrNull()
                val lon = marker["mlon"]?.toDoubleOrNull() ?: position?.groupValues?.get(3)?.toDoubleOrNull()
                coordinates(lat, lon, link.title, position?.groupValues?.get(1)?.toIntOrNull() ?: 12)
            }
            host == "maps.google.com" || host == "www.google.com" && uri.path.orEmpty().startsWith("/maps/") -> {
                val position = googlePosition.find(uri.path.orEmpty()) ?: return null
                coordinates(position.groupValues[1].toDoubleOrNull(), position.groupValues[2].toDoubleOrNull(),
                    link.title, position.groupValues[3].toInt())
            }
            else -> null
        }
    }

    private fun coordinates(lat: Double?, lon: Double?, label: String, zoom: Int): RichSpec.Map? {
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return RichSpec.Map(lat, lon, label, zoom.coerceIn(1, 19))
    }

    fun embedUrl(latitude: Double, longitude: Double, zoom: Int): String? {
        if (coordinates(latitude, longitude, "", zoom) == null) return null
        val span = 180.0 / (1 shl zoom.coerceIn(1, 19))
        val lat = latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)
        val lon = longitude.coerceIn(-180.0, 180.0)
        val west = (lon - span).coerceAtLeast(-180.0)
        val east = (lon + span).coerceAtMost(180.0)
        // Work in tile-space latitude so the northern and southern halves have
        // the same visual scale and a near-pole marker still has a valid box.
        val radians = Math.toRadians(lat)
        val center = kotlin.math.asinh(kotlin.math.tan(radians)) / PI
        val halfHeight = span / 180.0
        fun latitudeAt(y: Double) = Math.toDegrees(atan(sinh(y.coerceIn(-1.0, 1.0) * PI)))
        val south = latitudeAt(center - halfHeight)
        val north = latitudeAt(center + halfHeight)
        return "https://$OSM/export/embed.html?bbox=$west,$south,$east,$north&layer=mapnik&marker=$lat,$lon"
    }

    fun isEmbed(url: String): Boolean {
        val safe = RichSpecParser.safeHttpsUrl(url) ?: return false
        val uri = URI(safe)
        return uri.host.equals(OSM, ignoreCase = true) && uri.port in listOf(-1, 443) &&
            uri.rawPath == "/export/embed.html"
    }

    fun permitsResource(url: String): Boolean {
        val safe = RichSpecParser.safeHttpsUrl(url) ?: return false
        val uri = URI(safe)
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host.lowercase()
        return when (host) {
            OSM -> uri.rawPath.startsWith("/assets/") || isEmbed(safe)
            "tile.openstreetmap.org", "a.tile.openstreetmap.org", "b.tile.openstreetmap.org",
            "c.tile.openstreetmap.org" -> true
            else -> false
        }
    }
}
