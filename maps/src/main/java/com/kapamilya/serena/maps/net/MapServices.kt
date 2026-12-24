package com.kapamilya.serena.maps.net

import android.content.Context
import android.location.Geocoder
import android.util.LruCache
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.Hazard
import com.kapamilya.serena.maps.core.HazardMatcher
import com.kapamilya.serena.maps.core.LatLng
import com.kapamilya.serena.maps.core.NoRouteException
import com.kapamilya.serena.maps.core.OsmElement
import com.kapamilya.serena.maps.core.Osrm
import com.kapamilya.serena.maps.core.Overpass
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.PlaceCategory
import com.kapamilya.serena.maps.core.Route
import com.kapamilya.serena.maps.core.RouteOptions
import com.kapamilya.serena.maps.core.TravelMode
import com.kapamilya.serena.maps.core.Valhalla
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/** All map services in one place. Every function blocks; call from a background thread. */
class MapServices(context: Context) {
    private val app = context.applicationContext
    private val config = ServiceConfigStore(app)
    private val cacheDir = File(app.cacheDir, "geo").apply { mkdirs() }

    // ---------------------------------------------------------------- search

    /** Finds places by name or address. [near] only sorts and prefers; results elsewhere are kept. */
    fun search(query: String, near: LatLng?, locale: Locale): List<Place> {
        val found = ArrayList<Place>()
        var failure: Exception? = null
        try {
            found.addAll(searchNominatim(query, near, locale))
        } catch (e: Exception) {
            failure = e
        }
        // OpenStreetMap knows few Japanese house numbers; the phone's own address search fills that gap.
        if (Prefs.phoneGeocoder(app) && (found.isEmpty() || query.any { it.isDigit() })) {
            try {
                found.addAll(searchPhone(query, near, locale))
            } catch (e: Exception) {
                if (failure == null) failure = e
            }
        }
        if (found.isEmpty() && failure != null) throw failure
        val unique = ArrayList<Place>()
        for (p in found) if (unique.none { it.name == p.name && Geo.distance(it.position, p.position) < 60 }) unique.add(p)
        // Close results first, but only when they are really close; otherwise the server's own order is better.
        return if (near == null) unique else unique.sortedBy { p ->
            val d = Geo.distance(near, p.position)
            if (d < 30_000) d else 30_000.0
        }
    }

    private fun searchNominatim(query: String, near: LatLng?, locale: Locale): List<Place> {
        val s = config.current().nominatim
        if (!s.enabled) return emptyList()
        val url = StringBuilder(s.url.trimEnd('/')).append("/search?format=jsonv2&addressdetails=0&namedetails=0&limit=15")
            .append("&accept-language=").append(enc(languageHeader(locale)))
            .append("&q=").append(enc(query.trim()))
        if (near != null) {
            // About 25 km around, rounded so the exact position is not sent.
            val la = Math.round(near.lat * 10) / 10.0
            val lo = Math.round(near.lon * 10) / 10.0
            url.append(String.format(Locale.ROOT, "&viewbox=%.1f,%.1f,%.1f,%.1f", lo - 0.3, la + 0.25, lo + 0.3, la - 0.25))
        }
        val arr = JSONArray(cached(url.toString()) { Http.request(url.toString(), s.minIntervalMs) })
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { o ->
            val display = o.optString("display_name")
            Place(
                name = o.optString("name").ifBlank { display.substringBefore(",") },
                position = LatLng(o.getDouble("lat"), o.getDouble("lon")),
                address = readable(display.substringAfter(",", "").trim(), locale),
                kind = o.optString("category") + "=" + o.optString("type")
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun searchPhone(query: String, near: LatLng?, locale: Locale): List<Place> {
        if (!Geocoder.isPresent()) return emptyList()
        val g = Geocoder(app, locale)
        val list = (if (near != null) g.getFromLocationName(query, 5, near.lat - 0.3, near.lon - 0.3, near.lat + 0.3, near.lon + 0.3) else null)
            ?.takeIf { it.isNotEmpty() } ?: g.getFromLocationName(query, 5) ?: return emptyList()
        return list.filter { it.hasLatitude() }.map { a ->
            val line = cleanAddress(a.getAddressLine(0) ?: "")
            val feature = a.featureName ?: ""
            // The feature is often only a house number; then the address itself is the name.
            val named = feature.isNotBlank() && feature.any { it.isLetter() }
            Place(name = if (named) feature else line.ifBlank { query }, position = LatLng(a.latitude, a.longitude), address = if (named) line else "")
        }
    }

    /** Address of a position. */
    @Suppress("DEPRECATION")
    fun address(at: LatLng, locale: Locale): String {
        if (Prefs.phoneGeocoder(app) && Geocoder.isPresent()) {
            try {
                val a = Geocoder(app, locale).getFromLocation(at.lat, at.lon, 1)?.firstOrNull()
                val line = cleanAddress(a?.getAddressLine(0) ?: "")
                if (line.isNotBlank()) return line
            } catch (_: IOException) {
            } catch (_: IllegalArgumentException) {
            }
        }
        val s = config.current().nominatim
        if (!s.enabled) return ""
        val url = s.url.trimEnd('/') + String.format(Locale.ROOT, "/reverse?format=jsonv2&zoom=18&lat=%.5f&lon=%.5f", at.lat, at.lon) +
            "&accept-language=" + enc(languageHeader(locale))
        val text = cached(url) { Http.request(url, s.minIntervalMs) }
        return readable(JSONObject(text).optString("display_name"), locale)
    }

    // ---------------------------------------------------------------- around

    private val nearby = LruCache<String, Pair<Long, List<OsmElement>>>(20)

    fun around(at: LatLng, category: PlaceCategory, radius: Int, language: String): List<Place> {
        val s = config.current().overpass
        if (!s.enabled) throw IOException("switched off")
        // Rounded to about 50 m, so asking twice on the same spot does not ask the server twice.
        val key = String.format(Locale.ROOT, "%.4f,%.4f,%s,%d", Math.round(at.lat * 2000) / 2000.0, Math.round(at.lon * 2000) / 2000.0, category, radius)
        val old = nearby.get(key)
        val elements = if (old != null && System.currentTimeMillis() - old.first < 15 * 60_000) old.second else {
            overpass(s, Overpass.placesQuery(at, category, radius)).also { nearby.put(key, System.currentTimeMillis() to it) }
        }
        return Overpass.places(elements, at, language)
    }

    private fun overpass(s: ServiceEndpoint, query: String): List<OsmElement> =
        Overpass.parse(
            Http.request(s.url, s.minIntervalMs, "data=" + enc(query), "application/x-www-form-urlencoded; charset=utf-8", 25_000)
        )

    // ---------------------------------------------------------------- routes

    fun route(from: LatLng, to: LatLng, mode: TravelMode, options: RouteOptions, heading: Double?): Route {
        val c = config.current()
        var failure: Exception? = null
        if (c.valhalla.enabled) {
            try {
                val body = Valhalla.request(from, to, mode, options, heading).toString()
                return Valhalla.parse(Http.request(c.valhalla.url, c.valhalla.minIntervalMs, body), mode, to)
            } catch (e: Exception) {
                // 400 means the server understood and found no way. The second server may still know one.
                failure = if (e is HttpStatusException && e.code == 400) NoRouteException("400") else e
            }
        }
        if (c.osrm.enabled) {
            try {
                return Osrm.parse(Http.request(c.osrm.url.trimEnd('/') + "/" + Osrm.path(from, to, mode), c.osrm.minIntervalMs), mode, to)
            } catch (e: Exception) {
                if (failure == null) failure = if (e is HttpStatusException && e.code == 400) NoRouteException("400") else e
            }
        }
        throw failure ?: IOException("switched off")
    }

    /** Crosswalks, stairs and level crossings on the route. null when the data could not be had. */
    fun hazards(route: Route): List<Hazard>? {
        val s = config.current().overpass
        if (!s.enabled) return null
        val query = Overpass.hazardQuery(route) ?: return null
        return try {
            HazardMatcher.match(route, overpass(s, query))
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Answers of the place search are kept for a week, as the usage policy asks. */
    private fun cached(key: String, load: () -> String): String {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        val f = File(cacheDir, name)
        val now = System.currentTimeMillis()
        if (f.exists() && now - f.lastModified() < WEEK_MS) {
            try {
                return f.readText()
            } catch (_: IOException) {
            }
        }
        val text = load()
        try {
            cacheDir.mkdirs()
            cacheDir.listFiles()?.filter { now - it.lastModified() >= WEEK_MS }?.forEach { it.delete() }
            f.writeText(text)
        } catch (_: IOException) {
        }
        return text
    }

    fun clearCache() {
        cacheDir.listFiles()?.forEach { it.delete() }
        nearby.evictAll()
    }

    private fun languageHeader(locale: Locale): String {
        val l = when (locale.language) {
            "tl" -> "fil"
            else -> locale.language
        }
        return if (l == "en") "en" else "$l,en"
    }

    /** The server writes the smallest part first; a Japanese address is read the other way round. No postcode, no country. */
    private fun readable(display: String, locale: Locale): String {
        val parts = display.split(",").map { it.trim() }.filter { it.isNotEmpty() && !it.matches(Regex("[0-9]{3}-?[0-9]{4}")) }
        val japanese = locale.language == "ja" && parts.lastOrNull() == "日本"
        return if (japanese) parts.dropLast(1).reversed().joinToString("") else parts.joinToString(", ")
    }

    /** "日本、〒123-4567 " in front of every Japanese address only takes time to listen to. */
    private fun cleanAddress(line: String): String =
        line.replace(Regex("^日本、?\\s*"), "").replace(Regex("〒\\s?[0-9]{3}-?[0-9]{4}\\s*"), "").trim()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
