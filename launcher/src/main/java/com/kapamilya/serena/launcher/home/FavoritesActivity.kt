package com.kapamilya.serena.launcher.home

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ListView
import com.kapamilya.serena.launcher.AppRepository
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.quietly

/** Add, remove and reorder favorites with plain buttons and menus. No dragging. */
class FavoritesActivity : Activity() {
    private lateinit var repo: AppRepository
    private lateinit var favorites: Favorites
    private lateinit var actions: AppActions
    private lateinit var adapter: RowAdapter
    private lateinit var list: ListView
    private val changed = { show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.edit_favorites)
        repo = AppRepository.get(this)
        favorites = Favorites(this, repo)
        actions = AppActions(this, repo, favorites) { app ->
            show()
            Screens.focusRow(list, adapter, rowKey(app), 500)
        }
        val root = Screens.column(this)
        Screens.keepClearOfBars(root)
        list = Screens.list(this)
        list.id = R.id.app_list
        adapter = RowAdapter(this, repo)
        list.adapter = adapter
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Screens.button(this, R.id.button_close, getString(R.string.close)) { finish() })
        setContentView(root)
        repo.addListener(changed)
        repo.start()
    }

    override fun onStart() {
        super.onStart()
        show()
    }

    private fun rowKey(app: AppEntry) = "favorite:" + app.key

    private fun show() {
        quietly { favorites.fillFirstTime() }
        val apps = favorites.visible()
        val rows = ArrayList<Row>()
        rows += Row.Heading("heading", getString(R.string.heading_favorites, apps.size))
        rows += Row.Command("add", getString(R.string.add_favorite)) {
            startActivity(
                Intent(this, SearchActivity::class.java).putExtra(SearchActivity.EXTRA_CHOOSE_FAVORITE, true)
            )
        }
        if (apps.isNotEmpty()) rows += Row.Note("help", getString(R.string.edit_favorites_help))
        apps.forEachIndexed { i, app ->
            rows += Row.App(
                key = rowKey(app),
                text = getString(R.string.favorite_position, i + 1, app.label),
                app = app,
                open = { menu(app) },
                menu = { menu(app) },
                actions = { edits(app) }
            )
        }
        adapter.setRows(rows)
    }

    /** Only the changes to the list itself; opening and uninstalling belong on the home screen. */
    private fun edits(app: AppEntry): List<RowAction> = actions.list(app, inFavorites = true)
        .filter { it.id != R.id.action_app_info && it.id != R.id.action_uninstall }

    private fun menu(app: AppEntry) {
        val edits = edits(app)
        actions.show(
            AlertDialog.Builder(this)
                .setTitle(app.label)
                .setItems(edits.map { it.label }.toTypedArray()) { _, which -> quietly { edits[which].run() } }
                .setNegativeButton(R.string.close, null)
        )
    }

    override fun onDestroy() {
        if (::repo.isInitialized) repo.removeListener(changed)
        if (::actions.isInitialized) actions.dismiss()
        super.onDestroy()
    }
}
