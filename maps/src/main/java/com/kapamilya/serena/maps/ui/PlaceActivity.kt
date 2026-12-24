package com.kapamilya.serena.maps.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.TravelMode
import org.json.JSONObject
import java.util.Locale

/** One place: what is known about it, and how to get there. */
class PlaceActivity : LocatingActivity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val place = try {
            Prefs.fromJson(JSONObject(intent.getStringExtra(EXTRA_PLACE) ?: ""))
        } catch (_: Exception) {
            finish()
            return
        }
        heading(phrases.placeName(place))
        val kind = phrases.kind(place.kind)
        val facts = listOf(kind, place.address).filter { it.isNotBlank() }.joinToString(getString(R.string.list_comma))
        if (facts.isNotEmpty()) text(facts)
        // Opening hours are written in the map's own short form; passed on as they are.
        if (place.openingHours.isNotBlank()) text(getString(R.string.place_hours, place.openingHours))

        button(getString(R.string.go_walk), primary = true) { RouteActivity.open(this, place, TravelMode.WALK) }
        button(getString(R.string.go_bicycle)) { RouteActivity.open(this, place, TravelMode.BICYCLE) }
        button(getString(R.string.go_car)) { RouteActivity.open(this, place, TravelMode.CAR) }

        button(getString(R.string.place_distance)) {
            locate(status) { fix ->
                tell(
                    status, getString(
                        R.string.place_distance_line, phrases.distance(Geo.distance(fix.position, place.position)),
                        phrases.whereTo(Geo.bearing(fix.position, place.position), compass.heading)
                    )
                )
            }
        }
        status = text("").apply { visibility = View.GONE }

        val save = button("") {}
        fun label() = getString(if (Prefs.isSaved(this, place)) R.string.place_unsave else R.string.place_save)
        save.text = label()
        save.setOnClickListener {
            val was = Prefs.isSaved(this, place)
            if (was) Prefs.unsave(this, place) else Prefs.save(this, place)
            save.text = label()
            tell(status, getString(if (was) R.string.place_unsaved else R.string.place_saved))
        }
        if (place.phone.isNotBlank()) button(getString(R.string.place_call, place.phone)) {
            // Only opens the dialler; calling is up to the person.
            open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", place.phone, null)))
        }
        button(getString(R.string.place_share)) {
            val p = place.position
            val link = String.format(Locale.ROOT, "https://www.openstreetmap.org/?mlat=%.5f&mlon=%.5f#map=18/%.5f/%.5f", p.lat, p.lon, p.lat, p.lon)
            open(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, phrases.placeName(place) + "\n" + link),
                    getString(R.string.place_share)
                )
            )
        }
    }

    private fun open(i: Intent) {
        try {
            startActivity(i)
        } catch (_: ActivityNotFoundException) {
            tell(status, getString(R.string.err_no_app))
        }
    }

    companion object {
        private const val EXTRA_PLACE = "place"
        fun open(c: Context, p: Place) =
            c.startActivity(Intent(c, PlaceActivity::class.java).putExtra(EXTRA_PLACE, Prefs.toJson(p).toString()))
    }
}
