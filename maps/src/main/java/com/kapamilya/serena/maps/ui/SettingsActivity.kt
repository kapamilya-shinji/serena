package com.kapamilya.serena.maps.ui

import android.app.AlertDialog
import android.os.Bundle
import com.kapamilya.serena.maps.Lang
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R

class SettingsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        heading(getString(R.string.home_settings))

        val chosen = Prefs.language(this)
        val names = listOf(getString(R.string.lang_auto), "日本語", "English", "Tagalog", "Cebuano (Bisaya)", "Español")
        val codes = listOf("") + Lang.SUPPORTED
        button(getString(R.string.set_language, names[codes.indexOf(chosen).coerceAtLeast(0)])) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.set_language_title))
                .setSingleChoiceItems(names.toTypedArray(), codes.indexOf(chosen).coerceAtLeast(0)) { d, i ->
                    Prefs.setLanguage(this, codes[i])
                    d.dismiss()
                    recreate()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        switch(getString(R.string.set_feet), Prefs.feet(this)) { Prefs.setFeet(this, it) }

        heading(getString(R.string.set_guidance), false)
        switch(getString(R.string.set_signals), Prefs.signals(this)) { Prefs.setSignals(this, it) }
        switch(getString(R.string.set_crossings), Prefs.crossings(this)) { Prefs.setCrossings(this, it) }
        switch(getString(R.string.set_reassure), Prefs.reassure(this)) { Prefs.setReassure(this, it) }
        switch(getString(R.string.set_vibrate), Prefs.vibrate(this)) { Prefs.setVibrate(this, it) }

        heading(getString(R.string.set_routes), false)
        switch(getString(R.string.set_avoid_stairs), Prefs.avoidStairs(this)) { Prefs.setAvoidStairs(this, it) }
        switch(getString(R.string.set_avoid_tolls), Prefs.avoidTolls(this)) { Prefs.setAvoidTolls(this, it) }
        switch(getString(R.string.set_avoid_highways), Prefs.avoidHighways(this)) { Prefs.setAvoidHighways(this, it) }
        switch(getString(R.string.set_avoid_ferries), Prefs.avoidFerries(this)) { Prefs.setAvoidFerries(this, it) }

        heading(getString(R.string.set_privacy), false)
        switch(getString(R.string.set_phone_geocoder), Prefs.phoneGeocoder(this)) { Prefs.setPhoneGeocoder(this, it) }
        text(getString(R.string.set_phone_geocoder_help))
    }
}
