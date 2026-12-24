package com.kapamilya.serena.launcher.home

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import com.kapamilya.serena.launcher.AppRepository
import com.kapamilya.serena.launcher.NotificationCounts
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.quietly

/** Everything that can be done with an app in a list: open it, or one of the named actions. */
class AppActions(
    private val activity: Activity,
    private val repo: AppRepository,
    private val favorites: Favorites,
    /** Called after the favorites changed, with the row to keep focus on. */
    private val changed: (AppEntry) -> Unit
) {
    var dialog: AlertDialog? = null
        private set

    fun open(app: AppEntry) {
        if (!repo.open(app)) {
            Screens.sayRes(activity, R.string.could_not_open, app.label)
            repo.refresh()
        }
    }

    fun list(app: AppEntry, inFavorites: Boolean): List<RowAction> {
        val s: (Int) -> String = { activity.getString(it) }
        val out = ArrayList<RowAction>()
        if (favorites.contains(app)) {
            if (inFavorites) {
                val shown = favorites.visible()
                val i = shown.indexOfFirst { it.key == app.key }
                if (i > 0) out += RowAction(R.id.action_move_up, s(R.string.action_move_up)) { favorites.up(app); changed(app) }
                if (i in 0 until shown.size - 1) {
                    out += RowAction(R.id.action_move_down, s(R.string.action_move_down)) { favorites.down(app); changed(app) }
                }
                if (i > 1) out += RowAction(R.id.action_move_top, s(R.string.action_move_top)) { favorites.top(app); changed(app) }
            }
            out += RowAction(R.id.action_remove_favorite, s(R.string.action_remove_favorite)) {
                favorites.remove(app); changed(app)
            }
        } else {
            out += RowAction(R.id.action_add_favorite, s(R.string.action_add_favorite)) { favorites.add(app); changed(app) }
        }
        out += RowAction(R.id.action_app_info, s(R.string.action_app_info)) {
            if (!repo.openInfo(app)) Screens.sayRes(activity, R.string.could_not_open, app.label)
        }
        if (canUninstall(app)) out += RowAction(R.id.action_uninstall, s(R.string.action_uninstall)) { uninstall(app) }
        return out
    }

    fun menu(app: AppEntry, inFavorites: Boolean) {
        val actions = listOf(RowAction(0, activity.getString(R.string.action_open)) { open(app) }) + list(app, inFavorites)
        show(
            AlertDialog.Builder(activity)
                .setTitle(app.label)
                .setItems(actions.map { it.label }.toTypedArray()) { _, which -> quietly { actions[which].run() } }
                .setNegativeButton(R.string.close, null)
        )
    }

    fun show(builder: AlertDialog.Builder) {
        quietly {
            dismiss()
            if (!activity.isFinishing && !activity.isDestroyed) dialog = builder.show()
        }
    }

    fun dismiss() {
        quietly { dialog?.dismiss() }
        dialog = null
    }

    fun row(app: AppEntry, inFavorites: Boolean): Row.App {
        val name = if (app.isMainUser) app.label else activity.getString(R.string.work_app, app.label)
        val count = if (app.isMainUser) NotificationCounts.of(app.packageName) else 0
        return Row.App(
            key = (if (inFavorites) "favorite:" else "app:") + app.key,
            text = if (count > 0) activity.getString(R.string.app_with_notifications, name, count) else name,
            app = app,
            open = { open(app) },
            menu = { menu(app, inFavorites) },
            actions = { list(app, inFavorites) }
        )
    }

    private fun canUninstall(app: AppEntry): Boolean = app.isMainUser && quietly {
        val flags = activity.packageManager.getApplicationInfo(app.packageName, 0).flags
        flags and ApplicationInfo.FLAG_SYSTEM == 0
    } == true

    /** Android asks the user itself before anything is removed. */
    private fun uninstall(app: AppEntry) {
        quietly { activity.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))) }
            ?: Screens.sayRes(activity, R.string.could_not_open, app.label)
    }
}
