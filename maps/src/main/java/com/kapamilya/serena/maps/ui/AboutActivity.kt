package com.kapamilya.serena.maps.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import com.kapamilya.serena.maps.BuildConfig
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.net.Http

/** How to use the app, what the map cannot know, and where data goes. Shown once before first use. */
class AboutActivity : BaseActivity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val first = intent.getBooleanExtra(EXTRA_FIRST, false)
        heading(getString(R.string.home_about))
        section(R.string.about_safety_title, R.string.about_safety)
        section(R.string.about_data_title, R.string.about_data)
        if (first) {
            button(getString(R.string.about_understood), primary = true) {
                Prefs.setNoticeSeen(this)
                finish()
            }
        }
        section(R.string.about_use_title, R.string.about_use)
        section(R.string.about_sources_title, R.string.about_sources)
        button(getString(R.string.about_fix_map)) { open("https://www.openstreetmap.org/fixthemap") }
        button(getString(R.string.about_osm)) { open("https://www.openstreetmap.org/copyright") }
        button(getString(R.string.about_newer)) { open(Http.PROJECT_URL + "/releases") }
        status = text(getString(R.string.about_version, BuildConfig.VERSION_NAME))
    }

    private fun section(title: Int, body: Int) {
        heading(getString(title), false)
        // One paragraph per stop, so a long text can be read piece by piece.
        getString(body).split("\n").filter { it.isNotBlank() }.forEach { text(it.trim()) }
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            tell(status, getString(R.string.err_no_app))
        }
    }

    companion object {
        const val EXTRA_FIRST = "first"
    }
}
