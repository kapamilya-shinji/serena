package com.kapamilya.serena.maps

import android.content.Context
import com.kapamilya.serena.maps.core.LatLng
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.RouteOptions
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Settings and saved places. They stay on the phone and are left out of backups. */
object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("maps", Context.MODE_PRIVATE)
    private fun put(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean(key, v).apply()

    fun feet(c: Context) = p(c).getBoolean("feet", Locale.getDefault().country in setOf("US", "LR", "MM"))
    fun setFeet(c: Context, v: Boolean) = put(c, "feet", v)

    /** "" follows the phone; otherwise ja, en, tl, ceb or es. */
    fun language(c: Context): String = p(c).getString("language", "") ?: ""
    fun setLanguage(c: Context, v: String) = p(c).edit().putString("language", v).apply()

    fun avoidStairs(c: Context) = p(c).getBoolean("avoid_stairs", false)
    fun setAvoidStairs(c: Context, v: Boolean) = put(c, "avoid_stairs", v)
    fun avoidTolls(c: Context) = p(c).getBoolean("avoid_tolls", false)
    fun setAvoidTolls(c: Context, v: Boolean) = put(c, "avoid_tolls", v)
    fun avoidHighways(c: Context) = p(c).getBoolean("avoid_highways", false)
    fun setAvoidHighways(c: Context, v: Boolean) = put(c, "avoid_highways", v)
    fun avoidFerries(c: Context) = p(c).getBoolean("avoid_ferries", false)
    fun setAvoidFerries(c: Context, v: Boolean) = put(c, "avoid_ferries", v)
    fun options(c: Context) = RouteOptions(avoidStairs(c), avoidTolls(c), avoidHighways(c), avoidFerries(c))

    fun crossings(c: Context) = p(c).getBoolean("say_crossings", true)
    fun setCrossings(c: Context, v: Boolean) = put(c, "say_crossings", v)
    fun signals(c: Context) = p(c).getBoolean("say_signals", true)
    fun setSignals(c: Context, v: Boolean) = put(c, "say_signals", v)
    fun reassure(c: Context) = p(c).getBoolean("reassure", true)
    fun setReassure(c: Context, v: Boolean) = put(c, "reassure", v)
    fun vibrate(c: Context) = p(c).getBoolean("vibrate", true)
    fun setVibrate(c: Context, v: Boolean) = put(c, "vibrate", v)

    /** Whether the phone's own address search (on most phones by Google) may be asked too. */
    fun phoneGeocoder(c: Context) = p(c).getBoolean("phone_geocoder", true)
    fun setPhoneGeocoder(c: Context, v: Boolean) = put(c, "phone_geocoder", v)

    fun eyeNoteHeard(c: Context) = p(c).getBoolean("eye_note", false)
    fun setEyeNoteHeard(c: Context) = put(c, "eye_note", true)

    fun noticeSeen(c: Context) = p(c).getInt("notice", 0) >= NOTICE_VERSION
    fun setNoticeSeen(c: Context) = p(c).edit().putInt("notice", NOTICE_VERSION).apply()
    private const val NOTICE_VERSION = 1

    // ------------------------------------------------------------ places

    fun saved(c: Context): List<Place> = list(c, "saved")
    fun recent(c: Context): List<Place> = list(c, "recent")

    fun isSaved(c: Context, place: Place) = saved(c).any { same(it, place) }
    fun save(c: Context, place: Place) = write(c, "saved", listOf(place) + saved(c).filterNot { same(it, place) })
    fun unsave(c: Context, place: Place) = write(c, "saved", saved(c).filterNot { same(it, place) })
    fun addRecent(c: Context, place: Place) =
        write(c, "recent", (listOf(place) + recent(c).filterNot { same(it, place) }).take(15))
    fun clearRecent(c: Context) = p(c).edit().remove("recent").apply()

    private fun same(a: Place, b: Place) = a.position == b.position && a.name == b.name

    private fun list(c: Context, key: String): List<Place> = try {
        val a = JSONArray(p(c).getString(key, "[]"))
        (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
    } catch (_: Exception) {
        emptyList()
    }

    private fun write(c: Context, key: String, places: List<Place>) =
        p(c).edit().putString(key, JSONArray().also { a -> places.forEach { a.put(toJson(it)) } }.toString()).apply()

    fun toJson(x: Place): JSONObject = JSONObject().put("name", x.name).put("lat", x.position.lat).put("lon", x.position.lon)
        .put("address", x.address).put("kind", x.kind).put("phone", x.phone).put("hours", x.openingHours)

    fun fromJson(o: JSONObject) = Place(
        o.optString("name"), LatLng(o.getDouble("lat"), o.getDouble("lon")), o.optString("address"),
        o.optString("kind"), o.optString("phone"), o.optString("hours")
    )
}
