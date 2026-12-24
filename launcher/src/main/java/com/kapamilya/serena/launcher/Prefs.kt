package com.kapamilya.serena.launcher

import android.content.Context
import android.content.SharedPreferences
import com.kapamilya.serena.launcher.core.FavoriteKeys

/** Everything the user has chosen. Stays on the phone; the app has no internet permission. */
class Prefs(context: Context) {
    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    var favorites: List<String>
        get() = FavoriteKeys.decode(quietly { p.getString("favorites", null) })
        set(v) = p.edit().putString("favorites", FavoriteKeys.encode(v)).apply()

    /** False until the first set of favorites has been filled in, so clearing them all stays cleared. */
    var favoritesStarted: Boolean
        get() = quietly { p.getBoolean("favorites_started", false) } ?: true
        set(v) = p.edit().putBoolean("favorites_started", v).apply()

    var showNotifications: Boolean
        get() = quietly { p.getBoolean("show_notifications", true) } ?: true
        set(v) = p.edit().putBoolean("show_notifications", v).apply()

    /** Package of the home app that was in use before this one. */
    var originalHome: String?
        get() = quietly { p.getString("original_home", null) }
        set(v) = p.edit().putString("original_home", v).apply()

    /** Set when the launcher handed the phone back by itself, until the user has been told. */
    var gaveBack: Boolean
        get() = quietly { p.getBoolean("gave_back", false) } ?: false
        set(v) = p.edit().putBoolean("gave_back", v).apply()
}
