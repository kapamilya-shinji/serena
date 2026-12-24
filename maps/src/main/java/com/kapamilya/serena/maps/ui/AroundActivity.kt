package com.kapamilya.serena.maps.ui

import android.os.Bundle
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.PlaceCategory

/** What kind of thing to look for nearby. */
class AroundActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        heading(getString(R.string.home_around))
        text(getString(R.string.around_help))
        for (c in PlaceCategory.entries) button(getString(label(c))) {
            PlaceListActivity.open(this, PlaceListActivity.MODE_AROUND, c.name)
        }
    }

    companion object {
        fun label(c: PlaceCategory): Int = when (c) {
            PlaceCategory.ALL -> R.string.cat_all
            PlaceCategory.CONVENIENCE -> R.string.kind_convenience
            PlaceCategory.STATION -> R.string.kind_station
            PlaceCategory.BUS_STOP -> R.string.kind_bus_stop
            PlaceCategory.RESTAURANT -> R.string.kind_restaurant
            PlaceCategory.CAFE -> R.string.kind_cafe
            PlaceCategory.SUPERMARKET -> R.string.kind_supermarket
            PlaceCategory.PHARMACY -> R.string.kind_pharmacy
            PlaceCategory.HOSPITAL -> R.string.kind_hospital
            PlaceCategory.BANK -> R.string.cat_bank
            PlaceCategory.TOILETS -> R.string.kind_toilets
            PlaceCategory.POST_OFFICE -> R.string.kind_post
            PlaceCategory.CROSSING -> R.string.kind_crossing
            PlaceCategory.SIGNALS -> R.string.kind_signals
        }

        /** Shops are close together, stations are not. */
        fun radius(c: PlaceCategory): Int = when (c) {
            PlaceCategory.ALL -> 150
            PlaceCategory.CROSSING -> 100
            PlaceCategory.SIGNALS -> 200
            PlaceCategory.BUS_STOP -> 500
            PlaceCategory.STATION, PlaceCategory.HOSPITAL, PlaceCategory.SUPERMARKET -> 3000
            else -> 1200
        }
    }
}
