package com.kapamilya.serena.maps.net

import android.content.Context
import org.json.JSONObject

data class ServiceEndpoint(val enabled: Boolean, val url: String, val minIntervalMs: Long)

data class ServiceConfig(
    val valhalla: ServiceEndpoint, val osrm: ServiceEndpoint,
    val nominatim: ServiceEndpoint, val overpass: ServiceEndpoint
) {
    companion object {
        /** Same values as maps/services.json, used until that file has been read. */
        val DEFAULT = ServiceConfig(
            valhalla = ServiceEndpoint(true, "https://valhalla1.openstreetmap.de/route", 1500),
            osrm = ServiceEndpoint(true, "https://routing.openstreetmap.de/", 1500),
            nominatim = ServiceEndpoint(true, "https://nominatim.openstreetmap.org/", 1500),
            overpass = ServiceEndpoint(true, "https://overpass-api.de/api/interpreter", 5000)
        )

        fun parse(json: String): ServiceConfig {
            val o = JSONObject(json)
            fun e(key: String, d: ServiceEndpoint): ServiceEndpoint {
                val x = o.optJSONObject(key) ?: return d
                val url = x.optString("url", d.url)
                return ServiceEndpoint(
                    enabled = x.optBoolean("enabled", d.enabled) && url.startsWith("https://"),
                    url = url,
                    // Never faster than the one request per second the servers allow.
                    minIntervalMs = x.optLong("minIntervalMs", d.minIntervalMs).coerceAtLeast(1000)
                )
            }
            return ServiceConfig(
                e("valhalla", DEFAULT.valhalla), e("osrm", DEFAULT.osrm),
                e("nominatim", DEFAULT.nominatim), e("overpass", DEFAULT.overpass)
            )
        }
    }
}

/** Keeps the list of map servers up to date from the project's own repository, at most once a day. */
class ServiceConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("map_services", Context.MODE_PRIVATE)

    /** Call from a background thread. */
    fun current(): ServiceConfig {
        val now = System.currentTimeMillis()
        val tried = prefs.getLong("tried", 0L)
        if (now - tried > DAY_MS || tried > now) {
            prefs.edit().putLong("tried", now).apply()
            try {
                val text = Http.request(URL, 0, timeoutMs = 6_000)
                ServiceConfig.parse(text)
                prefs.edit().putString("json", text).apply()
            } catch (_: Exception) {
                // Not reachable: keep the last known list.
            }
        }
        val saved = prefs.getString("json", null) ?: return ServiceConfig.DEFAULT
        return try {
            ServiceConfig.parse(saved)
        } catch (_: Exception) {
            ServiceConfig.DEFAULT
        }
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val URL = "https://raw.githubusercontent.com/kapamilya-shinji/serena/main/maps/services.json"
    }
}
