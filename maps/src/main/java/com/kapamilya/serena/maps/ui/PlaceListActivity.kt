package com.kapamilya.serena.maps.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import com.kapamilya.serena.maps.Lang
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.PlaceCategory

/** Search results, things around, saved and recent places. */
class PlaceListActivity : LocatingActivity() {
    private lateinit var status: TextView
    private val mode by lazy { intent.getStringExtra(EXTRA_MODE) ?: MODE_SAVED }
    private val query by lazy { intent.getStringExtra(EXTRA_QUERY) ?: "" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (mode) {
            MODE_SEARCH -> {
                heading(getString(R.string.results_title, query))
                status = text("")
                locate(status) { fix -> search(fix) }
            }
            MODE_AROUND -> {
                val c = PlaceCategory.valueOf(query)
                heading(getString(AroundActivity.label(c)))
                status = text("")
                locate(status) { fix -> around(fix, c) }
            }
            else -> Unit
        }
    }

    override fun onStart() {
        super.onStart()
        if (mode == MODE_SAVED || mode == MODE_RECENT) showStored()
    }

    private fun showStored() {
        column.removeAllViews()
        heading(getString(if (mode == MODE_SAVED) R.string.home_saved else R.string.home_recent))
        val list = if (mode == MODE_SAVED) Prefs.saved(this) else Prefs.recent(this)
        status = text(getString(if (list.isEmpty()) R.string.list_empty else R.string.list_count, list.size))
        for (p in list) button(phrases.placeLine(p, null, null, null)) { PlaceActivity.open(this, p) }
        if (mode == MODE_RECENT && list.isNotEmpty()) button(getString(R.string.recent_clear)) {
            Prefs.clearRecent(this)
            services.clearCache()
            showStored()
            tell(status, getString(R.string.recent_cleared))
        }
    }

    private fun search(fix: Fix) {
        tell(status, getString(R.string.searching))
        background({ services.search(query, fix.position, Lang.locale(this)) }) { r ->
            r.onSuccess { show(it, fix, false) }.onFailure { tell(status, getString(R.string.err_search)) }
        }
    }

    private fun around(fix: Fix, c: PlaceCategory) {
        tell(status, getString(R.string.searching))
        val radius = AroundActivity.radius(c)
        background({ services.around(fix.position, c, radius, Lang.osmCode(this)) }) { r ->
            r.onSuccess {
                if (it.isEmpty()) tell(status, getString(R.string.around_none, phrases.distance(radius.toDouble())))
                else show(it.take(40), fix, true)
            }.onFailure { tell(status, getString(R.string.err_search)) }
        }
    }

    private fun show(list: List<Place>, fix: Fix, directions: Boolean) {
        if (list.isEmpty()) {
            tell(status, getString(R.string.search_none))
            return
        }
        val heading = compass.heading
        val head = StringBuilder(getString(R.string.list_count, list.size))
        if (directions) {
            head.append(getString(R.string.sentence_gap))
                .append(if (heading != null) getString(R.string.around_facing, phrases.cardinal(heading)) else getString(R.string.around_no_compass))
        }
        for (p in list) {
            val line = phrases.placeLine(p, Geo.distance(fix.position, p.position), Geo.bearing(fix.position, p.position), heading)
            button(line) { PlaceActivity.open(this, p) }
        }
        text(getString(R.string.osm_credit), 15f, 0xFFCBD5E1.toInt())
        tell(status, head.toString())
        status.visibility = View.VISIBLE
    }

    companion object {
        const val MODE_SEARCH = "search"
        const val MODE_AROUND = "around"
        const val MODE_SAVED = "saved"
        const val MODE_RECENT = "recent"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_QUERY = "query"

        fun open(c: Context, mode: String, query: String = "") =
            c.startActivity(Intent(c, PlaceListActivity::class.java).putExtra(EXTRA_MODE, mode).putExtra(EXTRA_QUERY, query))
    }
}
