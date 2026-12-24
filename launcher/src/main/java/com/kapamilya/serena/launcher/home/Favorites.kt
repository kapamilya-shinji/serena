package com.kapamilya.serena.launcher.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.kapamilya.serena.launcher.AppRepository
import com.kapamilya.serena.launcher.Prefs
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.core.FavoriteKeys
import com.kapamilya.serena.launcher.quietly

/** The user's favorites, in the user's order. */
class Favorites(private val context: Context, private val repo: AppRepository) {
    private val prefs = Prefs(context)

    fun visible(): List<AppEntry> {
        val byKey = repo.apps.associateBy { it.key }
        return prefs.favorites.mapNotNull { byKey[it] }
    }

    fun contains(app: AppEntry): Boolean = app.key in prefs.favorites

    fun add(app: AppEntry) {
        prefs.favorites = FavoriteKeys.add(prefs.favorites, app.key)
        Screens.sayRes(context, R.string.favorite_added, app.label)
    }

    fun remove(app: AppEntry) {
        prefs.favorites = FavoriteKeys.remove(prefs.favorites, app.key)
        Screens.sayRes(context, R.string.favorite_removed, app.label)
    }

    fun up(app: AppEntry) = move(app) { keys, seen -> FavoriteKeys.moveUp(keys, app.key, seen) }
    fun down(app: AppEntry) = move(app) { keys, seen -> FavoriteKeys.moveDown(keys, app.key, seen) }
    fun top(app: AppEntry) = move(app) { keys, _ -> FavoriteKeys.moveToTop(keys, app.key) }

    private fun move(app: AppEntry, how: (List<String>, Set<String>) -> List<String>) {
        prefs.favorites = how(prefs.favorites, visible().map { it.key }.toSet())
        val shown = visible()
        Screens.sayRes(context, R.string.favorite_moved, app.label, shown.indexOfFirst { it.key == app.key } + 1, shown.size)
    }

    /** First start only: phone, messages and the Serena apps that are installed. The user can change all of it. */
    fun fillFirstTime() {
        if (prefs.favoritesStarted || !repo.loaded) return
        val wanted = ArrayList<String?>()
        val pm = context.packageManager
        wanted += quietly { pm.resolveActivity(Intent(Intent.ACTION_DIAL), 0)?.activityInfo?.packageName }
        wanted += quietly {
            pm.resolveActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), 0)?.activityInfo?.packageName
        }
        wanted += "com.kapamilya.serena"
        wanted += "com.kapamilya.serena.phone"
        wanted += "com.kapamilya.serena.mail"
        val apps = repo.apps.filter { it.isMainUser }
        prefs.favorites = wanted.filterNotNull().distinct()
            .mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg }?.key }
        prefs.favoritesStarted = true
    }
}
