package com.kapamilya.serena.launcher.home

import android.app.Activity
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.kapamilya.serena.launcher.AppRepository
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.core.AppSearch
import com.kapamilya.serena.launcher.quietly

/** Type part of a name, then pick from the list. Also used to choose a new favorite. */
class SearchActivity : Activity() {
    companion object {
        const val EXTRA_CHOOSE_FAVORITE = "choose_favorite"
    }

    private lateinit var repo: AppRepository
    private lateinit var favorites: Favorites
    private lateinit var actions: AppActions
    private lateinit var adapter: RowAdapter
    private lateinit var list: ListView
    private lateinit var field: EditText
    private lateinit var count: TextView
    private var results: List<AppEntry> = emptyList()
    private val choosing get() = intent?.getBooleanExtra(EXTRA_CHOOSE_FAVORITE, false) == true
    private val changed = { show() }
    private val tellCount = Runnable {
        quietly { count.text = if (results.isEmpty()) getString(R.string.search_none) else getString(R.string.search_count, results.size) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(if (choosing) R.string.choose_favorite_title else R.string.search_apps)
        repo = AppRepository.get(this)
        favorites = Favorites(this, repo)
        actions = AppActions(this, repo, favorites) { show() }

        val root = Screens.column(this)
        Screens.keepClearOfBars(root)
        field = EditText(this).apply {
            id = R.id.search_field
            hint = getString(R.string.search_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            minHeight = dp(64)
            textSize = 20f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) { quietly { show() } }
            })
            setOnEditorActionListener { _, _, _ -> quietly { goToFirstResult() }; true }
        }
        root.addView(field)
        // Speaks the number of results once typing pauses.
        count = Screens.text(this, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        root.addView(count)
        list = Screens.list(this)
        list.id = R.id.app_list
        adapter = RowAdapter(this, repo)
        list.adapter = adapter
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Screens.button(this, R.id.button_close, getString(R.string.close)) { finish() })
        setContentView(root)

        repo.addListener(changed)
        repo.start()
        show()
        field.requestFocus()
        @Suppress("DEPRECATION")
        window.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
    }

    private fun show() {
        results = AppSearch.search(repo.apps, field.text?.toString().orEmpty())
        adapter.setRows(results.map { app ->
            if (choosing) chooseRow(app) else {
                val row = actions.row(app, inFavorites = false)
                Row.App(row.key, row.text, app, { actions.open(app); finish() }, row.menu, row.actions)
            }
        })
        field.removeCallbacks(tellCount)
        field.postDelayed(tellCount, 700)
    }

    private fun chooseRow(app: AppEntry): Row {
        val already = favorites.contains(app)
        val text = if (already) getString(R.string.already_favorite, app.label) else app.label
        return Row.Command("app:" + app.key, text) {
            if (already) {
                Screens.sayRes(this, R.string.already_favorite, app.label)
            } else {
                favorites.add(app)
                finish()
            }
        }
    }

    private fun goToFirstResult() {
        val first = adapter.rows.firstOrNull() ?: return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
        list.setSelection(0)
        Screens.focusRow(list, adapter, first.key, 300)
    }

    override fun onDestroy() {
        if (::repo.isInitialized) repo.removeListener(changed)
        if (::field.isInitialized) field.removeCallbacks(tellCount)
        if (::actions.isInitialized) actions.dismiss()
        super.onDestroy()
    }
}
