package com.kapamilya.serena.maps.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.kapamilya.serena.maps.Lang
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.LatLng
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.nav.NavSession
import com.kapamilya.serena.maps.net.MapServices

class HomeActivity : LocatingActivity() {
    private lateinit var box: EditText
    private lateinit var status: TextView
    private lateinit var resume: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        heading(getString(R.string.app_name))

        resume = button(getString(R.string.home_back_to_nav), primary = true) {
            startActivity(Intent(this, NavigationActivity::class.java))
        }

        val label = text(getString(R.string.search_label))
        box = EditText(this).apply {
            id = View.generateViewId()
            hint = getString(R.string.search_hint)
            textSize = 20f
            setTextColor(android.graphics.Color.WHITE)
            setHintTextColor(0xFFCBD5E1.toInt())
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setSingleLine()
            // After setSingleLine, which would undo it.
            minHeight = dp(60)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) {
                    search()
                    true
                } else false
            }
        }
        label.labelFor = box.id
        column.addView(box, params())
        button(getString(R.string.search_button)) { search() }
        button(getString(R.string.search_voice)) { listen() }

        button(getString(R.string.home_where)) { whereAmI() }
        status = text("").apply { visibility = View.GONE }
        button(getString(R.string.home_around)) { startActivity(Intent(this, AroundActivity::class.java)) }
        button(getString(R.string.eye_title)) { startActivity(Intent(this, SignalCameraActivity::class.java)) }
        button(getString(R.string.home_saved)) { PlaceListActivity.open(this, PlaceListActivity.MODE_SAVED) }
        button(getString(R.string.home_recent)) { PlaceListActivity.open(this, PlaceListActivity.MODE_RECENT) }
        button(getString(R.string.home_settings)) { startActivity(Intent(this, SettingsActivity::class.java)) }
        button(getString(R.string.home_about)) { startActivity(Intent(this, AboutActivity::class.java)) }
        // The licence of the map data asks for this line.
        text(getString(R.string.osm_credit), 15f, 0xFFCBD5E1.toInt())

        if (!Prefs.noticeSeen(this)) startActivity(Intent(this, AboutActivity::class.java).putExtra(AboutActivity.EXTRA_FIRST, true))
        else if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        resume.visibility = if (NavSession.running) View.VISIBLE else View.GONE
    }

    private fun search() {
        val q = box.text.toString().trim()
        if (q.isEmpty()) {
            focusOn(box)
            return
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(box.windowToken, 0)
        PlaceListActivity.open(this, PlaceListActivity.MODE_SEARCH, q)
    }

    @Suppress("DEPRECATION")
    private fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Lang.locale(this).toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.search_hint))
        try {
            startActivityForResult(i, REQ_VOICE)
        } catch (_: ActivityNotFoundException) {
            tell(status, getString(R.string.err_no_voice_input))
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE || resultCode != Activity.RESULT_OK) return
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (said.isEmpty()) return
        box.setText(said)
        search()
    }

    private fun whereAmI() = locate(status) { fix ->
        val heading = compass.heading
        background({ MapServices(this).address(fix.position, Lang.locale(this)) }) { r ->
            val gap = getString(R.string.sentence_gap)
            val parts = ArrayList<String>()
            val address = r.getOrDefault("")
            parts.add(if (address.isNotBlank()) getString(R.string.here_address, address) else getString(R.string.err_no_address))
            parts.add(getString(R.string.accuracy_line, phrases.distance(fix.accuracy)))
            if (heading != null) parts.add(getString(R.string.facing_line, phrases.cardinal(heading)))
            if (fix.accuracy > 50) parts.add(getString(R.string.accuracy_poor))
            tell(status, parts.joinToString(gap))
        }
    }

    /** Other apps, Kapamilya Serena's assistant too, can hand over a place: geo:35.1,136.8?q=name */
    private fun handle(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW || data.scheme != "geo") return
        val geo = parseGeo(data.toString()) ?: return
        val p = geo.first
        if (p != null) PlaceActivity.open(this, Place(geo.second, p))
        else if (geo.second.isNotBlank()) PlaceListActivity.open(this, PlaceListActivity.MODE_SEARCH, geo.second)
    }

    companion object {
        private const val REQ_VOICE = 21

        /** Position (when given) and name from a geo: address. */
        fun parseGeo(uri: String): Pair<LatLng?, String>? {
            if (!uri.startsWith("geo:")) return null
            val body = uri.removePrefix("geo:")
            fun point(s: String): LatLng? {
                val n = s.substringBefore(";").split(",").mapNotNull { it.trim().toDoubleOrNull() }
                return if (n.size >= 2 && n[0] in -90.0..90.0 && n[1] in -180.0..180.0 && (n[0] != 0.0 || n[1] != 0.0)) LatLng(n[0], n[1]) else null
            }
            val q = body.substringAfter("?", "").split("&").firstOrNull { it.startsWith("q=") }?.removePrefix("q=")
                ?.let { java.net.URLDecoder.decode(it, "UTF-8") }.orEmpty()
            // q=35.1,136.8(name) carries a position of its own.
            val inQ = point(q.substringBefore("("))
            val label = if (inQ != null) q.substringAfter("(", "").removeSuffix(")") else q
            return (inQ ?: point(body.substringBefore("?"))) to label
        }
    }
}
