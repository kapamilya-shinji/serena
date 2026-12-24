package com.kapamilya.serena.launcher.home

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.kapamilya.serena.launcher.AppRepository
import com.kapamilya.serena.launcher.CrashGuard
import com.kapamilya.serena.launcher.HomeSwitcher
import com.kapamilya.serena.launcher.NotificationCounts
import com.kapamilya.serena.launcher.Prefs
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.core.CrashPolicy
import com.kapamilya.serena.launcher.core.Sections
import com.kapamilya.serena.launcher.quietly

/**
 * The home screen. From top to bottom, always in this order:
 * time, battery, notifications; favorites; all apps by first letter; Search and Launcher settings.
 */
open class HomeActivity : Activity() {
    /** True when the user is only trying it out from the settings screen. */
    protected open val isPreview = false

    private val main = Handler(Looper.getMainLooper())
    private lateinit var repo: AppRepository
    private lateinit var favorites: Favorites
    private lateinit var actions: AppActions
    private lateinit var prefs: Prefs
    private var ready = false
    private var list: ListView? = null
    private var adapter: RowAdapter? = null
    private var timeLine: TextView? = null
    private var batteryLine: TextView? = null
    private var notificationLine: TextView? = null
    private var receiver: BroadcastReceiver? = null
    private var backCallback: Any? = null

    private val appsChanged = { render() }
    private val countsChanged = { showNotificationCount(); render() }
    private val startedWell = Runnable { CrashGuard.startWentWell(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (sentHome()) return
        val mode = if (isPreview) CrashPolicy.Mode.NORMAL else CrashGuard.modeForThisStart(this)
        if (mode == CrashPolicy.Mode.GIVE_BACK && giveBackByItself()) return
        if (mode != CrashPolicy.Mode.NORMAL) {
            showSimple()
            return
        }
        try {
            if (!isPreview) CrashGuard.startBegan(this)
            buildNormal()
            ready = true
        } catch (e: Throwable) {
            quietly { CrashGuard.record(applicationContext) }
            CrashGuard.startWentWell(this)
            showSimple()
        }
    }

    /** The user went back to the original home, but this old screen was still around. */
    private fun sentHome(): Boolean {
        if (isPreview || HomeSwitcher.isEnabled(this)) return false
        finishAndRemoveTask()
        return true
    }

    private fun giveBackByItself(): Boolean {
        val result = quietly { HomeSwitcher.giveBack(this) } ?: return false
        Prefs(this).gaveBack = true
        CrashGuard.forget(this)
        Screens.sayRes(this, R.string.gave_back_by_itself, result.homeName)
        finishAndRemoveTask()
        return true
    }

    // ---- The normal screen ----

    private fun buildNormal() {
        repo = AppRepository.get(this)
        prefs = Prefs(this)
        favorites = Favorites(this, repo)
        actions = AppActions(this, repo, favorites) { app ->
            render()
            val l = list
            val a = adapter
            if (l != null && a != null) {
                val key = "favorite:" + app.key
                Screens.focusRow(l, a, if (a.positionOf(key) >= 0) key else "app:" + app.key, 500)
            }
        }

        val root = Screens.column(this)
        Screens.keepClearOfBars(root)

        val time = Screens.statusLine(this, R.id.status_time, R.string.action_open_clock) { openClock() }
        val battery = Screens.statusLine(this, R.id.status_battery, R.string.action_open_battery) { openBattery() }
        val notes = Screens.statusLine(this, R.id.status_notifications, R.string.action_open_notifications) {
            notificationsPressed()
        }
        timeLine = time
        batteryLine = battery
        notificationLine = notes
        root.addView(time)
        root.addView(battery)
        root.addView(notes)

        val rows = RowAdapter(this, repo)
        val l = Screens.list(this)
        l.id = R.id.app_list
        l.adapter = rows
        adapter = rows
        list = l
        root.addView(l, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val half = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f) }
        bar.addView(Screens.button(this, R.id.button_search, getString(R.string.search_apps)) {
            startActivity(Intent(this, SearchActivity::class.java))
        }, half())
        bar.addView(Screens.button(this, R.id.button_settings, getString(R.string.launcher_settings)) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }, half())
        root.addView(bar)
        setContentView(root)

        repo.addListener(appsChanged)
        NotificationCounts.addListener(countsChanged)
        repo.start()
        render()
        showTime()
        showBattery(null)
        showNotificationCount()
    }

    private fun render() {
        val a = adapter ?: return
        val l = list ?: return
        quietly { favorites.fillFirstTime() }
        val focused = Screens.focusedRowKey(l)
        val before = focused?.let { a.positionOf(it) }
        a.setRows(quietly { rows() } ?: plainRows())
        if (focused != null && a.positionOf(focused).let { it >= 0 && it != before }) Screens.focusRow(l, a, focused, 100)
    }

    private fun rows(): List<Row> {
        val out = ArrayList<Row>()
        val shown = favorites.visible()
        out += Row.Heading("heading:favorites", getString(R.string.heading_favorites, shown.size))
        if (shown.isEmpty()) {
            out += Row.Command("command:choose", getString(R.string.choose_favorites)) {
                startActivity(Intent(this, FavoritesActivity::class.java))
            }
        }
        for (app in shown) out += actions.row(app, inFavorites = true)

        val count = repo.sections.sumOf { it.apps.size }
        out += Row.Heading("heading:all", getString(R.string.heading_all_apps, count))
        if (count == 0) {
            out += Row.Note("note:loading", getString(if (repo.loaded) R.string.no_apps else R.string.loading_apps))
            out += Row.Command("command:again", getString(R.string.load_again)) { repo.refresh() }
            out += Row.Command("command:phone_settings", getString(R.string.phone_settings)) {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            }
            return out
        }
        if (repo.sections.size > 1) out += Row.Command("command:jump", getString(R.string.jump_to_letter)) { jump() }
        for (section in repo.sections) {
            out += Row.Heading(sectionKey(section), sectionTitle(section))
            for (app in section.apps) out += actions.row(app, inFavorites = false)
        }
        return out
    }

    /** If anything above goes wrong, the apps are still listed and still open. */
    private fun plainRows(): List<Row> = repo.apps.map { app ->
        Row.App("app:" + app.key, app.label, app, { repo.open(app) }, {}, { emptyList() })
    }

    private fun sectionKey(s: Sections.Section): String = "section:" + when (val id = s.id) {
        is Sections.Id.Kana -> id.row.toString()
        is Sections.Id.Latin -> id.letter.toString()
        Sections.Id.Digits -> "digits"
        Sections.Id.Kanji -> "kanji"
        Sections.Id.Other -> "other"
    }

    private fun sectionTitle(s: Sections.Section): String {
        val name = when (val id = s.id) {
            is Sections.Id.Kana -> getString(R.string.section_kana, id.row.toString())
            is Sections.Id.Latin -> id.letter.toString()
            Sections.Id.Digits -> getString(R.string.section_digits)
            Sections.Id.Kanji -> getString(R.string.section_kanji)
            Sections.Id.Other -> getString(R.string.section_other)
        }
        return getString(R.string.section_title, name, s.apps.size)
    }

    private fun jump() {
        val sections = repo.sections
        actions.show(
            AlertDialog.Builder(this)
                .setTitle(R.string.jump_to_letter)
                .setItems(sections.map { sectionTitle(it) }.toTypedArray()) { _, which ->
                    val l = list
                    val a = adapter
                    if (l != null && a != null) Screens.focusRow(l, a, sectionKey(sections[which]), 500)
                }
                .setNegativeButton(R.string.close, null)
        )
    }

    // ---- Time, battery, notifications ----

    /** Leaves an unchanged line alone, so screen readers are not told about changes that are none. */
    private fun TextView.showIfNew(new: String) {
        if (text?.toString() != new) text = new
    }

    private fun showTime() {
        quietly {
            timeLine?.showIfNew(DateUtils.formatDateTime(
                this, System.currentTimeMillis(),
                DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY
            ))
        }
    }

    private fun showBattery(given: Intent?) {
        quietly {
            val i = given ?: registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val line = batteryLine ?: return@quietly
            if (level < 0 || scale <= 0) {
                line.showIfNew(getString(R.string.battery_unknown))
                return@quietly
            }
            val percent = level * 100 / scale
            line.showIfNew(when (status) {
                BatteryManager.BATTERY_STATUS_FULL -> getString(R.string.battery_full, percent)
                BatteryManager.BATTERY_STATUS_CHARGING -> getString(R.string.battery_charging, percent)
                else -> getString(R.string.battery, percent)
            })
        }
    }

    private fun showNotificationCount() {
        quietly {
            val line = notificationLine ?: return@quietly
            line.visibility = if (prefs.showNotifications) View.VISIBLE else View.GONE
            line.showIfNew(when {
                !NotificationCounts.isAllowed(this) -> getString(R.string.notifications_not_allowed)
                NotificationCounts.perApp == null -> getString(R.string.notifications_unknown)
                NotificationCounts.total == 0 -> getString(R.string.notifications_none)
                else -> getString(R.string.notifications_count, NotificationCounts.total)
            })
        }
    }

    private fun notificationsPressed() {
        if (!NotificationCounts.isAllowed(this)) {
            actions.show(NotificationAccess.explain(this) { showNotificationCount() })
            return
        }
        val apps = repo.apps.filter { it.isMainUser && NotificationCounts.of(it.packageName) > 0 }
            .distinctBy { it.packageName }
        if (apps.isEmpty()) {
            Screens.say(this, notificationLine?.text?.toString().orEmpty())
            return
        }
        actions.show(
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.notifications_count, NotificationCounts.total))
                .setItems(apps.map {
                    getString(R.string.app_with_notifications, it.label, NotificationCounts.of(it.packageName))
                }.toTypedArray()) { _, which -> actions.open(apps[which]) }
                .setNegativeButton(R.string.close, null)
        )
    }

    private fun openClock() {
        quietly { startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS)); true }
            ?: Screens.sayRes(this, R.string.nothing_to_open)
    }

    private fun openBattery() {
        quietly { startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); true }
            ?: Screens.sayRes(this, R.string.nothing_to_open)
    }

    // ---- Life of the screen ----

    override fun onStart() {
        super.onStart()
        if (!ready) return
        showTime()
        showBattery(null)
        showNotificationCount()
        render()
        quietly {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    if (i?.action == Intent.ACTION_BATTERY_CHANGED) showBattery(i) else showTime()
                }
            }
            // System broadcasts only.
            registerReceiver(r, IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            })
            receiver = r
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || sentHome()) return
        if (ready && !isPreview) main.postDelayed(startedWell, 5000)
        watchBack()
    }

    override fun onStop() {
        super.onStop()
        receiver?.let { quietly { unregisterReceiver(it) } }
        receiver = null
        // Leaving in good order is a good start too.
        if (ready && !isPreview) {
            main.removeCallbacks(startedWell)
            CrashGuard.startWentWell(this)
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (::repo.isInitialized) repo.removeListener(appsChanged)
        NotificationCounts.removeListener(countsChanged)
        if (::actions.isInitialized) actions.dismiss()
        super.onDestroy()
    }

    /** Home was pressed while already here: close any dialog and go to the top. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (isPreview || !ready) return
        quietly {
            actions.dismiss()
            list?.setSelection(0)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ready) showTime()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (ready && level >= TRIM_MEMORY_MODERATE) repo.dropIcons()
    }

    /** Back has nowhere to go from a home screen, so it only returns to the top of the list. */
    private fun watchBack() {
        if (isPreview || backCallback != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        quietly {
            val c = OnBackInvokedCallback { quietly { list?.setSelection(0) } }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, c)
            backCallback = c
        }
    }

    /** Android 12 and older; from 13 on, watchBack() does this. */
    @SuppressLint("GestureBackNavigation")
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (isPreview) super.onBackPressed() else quietly { list?.setSelection(0) }
    }

    // ---- The simple screen ----

    /** Names only: no pictures, no status, no favorites, no background work. */
    private fun showSimple() {
        try {
            val root = Screens.column(this)
            Screens.keepClearOfBars(root)
            root.addView(Screens.text(this, getString(R.string.simple_explain)))
            root.addView(Screens.button(this, R.id.button_original_home, getString(R.string.back_to_original_home)) {
                val result = HomeSwitcher.giveBack(this)
                if (result == null) Screens.sayRes(this, R.string.no_other_home) else finishAndRemoveTask()
            })
            root.addView(Screens.button(this, R.id.button_normal, getString(R.string.simple_try_normal)) {
                CrashGuard.forget(this)
                recreate()
            })
            root.addView(Screens.text(this, getString(R.string.simple_apps), heading = true))
            val repository = AppRepository.get(this)
            val apps: List<AppEntry> = repository.loadNow()
            val l = ListView(this)
            l.id = R.id.app_list
            l.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, apps.map { it.label })
            l.setOnItemClickListener { _, _, position, _ ->
                quietly { if (!repository.open(apps[position])) Screens.sayRes(this, R.string.could_not_open, apps[position].label) }
            }
            root.addView(l, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            setContentView(root)
        } catch (e: Throwable) {
            // Not even the simple screen works, so this app must not stay the home screen.
            if (isPreview) finish() else giveBackByItself()
        }
    }
}

/** The same screen, opened from the settings to try it out. It never becomes the phone's home. */
class HomePreviewActivity : HomeActivity() {
    override val isPreview = true
}
