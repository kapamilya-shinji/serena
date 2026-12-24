package com.kapamilya.serena.launcher.home

import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kapamilya.serena.launcher.BuildConfig
import com.kapamilya.serena.launcher.HomeSwitcher
import com.kapamilya.serena.launcher.NotificationCounts
import com.kapamilya.serena.launcher.Prefs
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.quietly

/**
 * What opens from the app's own icon. The first button is always the way in or the way back:
 * "make this the home screen", or "back to the original home".
 */
class SettingsActivity : Activity() {
    companion object {
        private const val ASK_HOME = 1
        private const val STATE_CHOOSING = "choosing"
    }

    private lateinit var prefs: Prefs
    private lateinit var state: TextView
    private lateinit var homeButton: Button
    private lateinit var tryButton: Button
    private lateinit var notificationsButton: Button
    private var dialog: AlertDialog? = null

    /** True while the user is in Android's own list of home apps. */
    private var choosingInSettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        choosingInSettings = savedInstanceState?.getBoolean(STATE_CHOOSING) ?: false
        title = getString(R.string.launcher_settings)
        prefs = Prefs(this)

        val root = ScrollView(this)
        Screens.keepClearOfBars(root)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(
            box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        box.addView(Screens.text(this, getString(R.string.settings_heading_home), heading = true))
        state = Screens.text(this, "")
        box.addView(state)
        homeButton = Screens.button(this, R.id.button_original_home, "") { homePressed() }
        box.addView(homeButton)
        tryButton = Screens.button(this, R.id.button_try, getString(R.string.try_it)) {
            startActivity(Intent(this, HomePreviewActivity::class.java))
        }
        box.addView(tryButton)
        box.addView(Screens.button(this, R.id.button_choose, getString(R.string.choose_home_in_settings)) {
            openHomeList()
        })

        box.addView(Screens.text(this, getString(R.string.settings_heading_contents), heading = true))
        box.addView(Screens.button(this, R.id.button_favorites, getString(R.string.edit_favorites)) {
            startActivity(Intent(this, FavoritesActivity::class.java))
        })
        notificationsButton = Screens.button(this, R.id.button_notifications, "") { notificationsPressed() }
        box.addView(notificationsButton)

        box.addView(Screens.text(this, getString(R.string.settings_heading_help), heading = true))
        for (line in getString(R.string.help_text).split("\n")) {
            if (line.isNotBlank()) box.addView(Screens.text(this, line))
        }
        box.addView(Screens.text(this, getString(R.string.version, BuildConfig.VERSION_NAME)))
        box.addView(Screens.button(this, R.id.button_close, getString(R.string.close)) { finish() })
        setContentView(root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CHOOSING, choosingInSettings)
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's list without choosing this app: switch its home part off again.
        if (choosingInSettings) {
            choosingInSettings = false
            quietly { if (!HomeSwitcher.isDefault(this)) HomeSwitcher.setEnabled(this, false) }
        }
        refresh()
        if (prefs.gaveBack) {
            prefs.gaveBack = false
            show(
                AlertDialog.Builder(this).setTitle(R.string.gave_back_title).setMessage(R.string.gave_back_explain)
                    .setPositiveButton(R.string.close, null)
            )
        }
    }

    private fun refresh() {
        val ours = HomeSwitcher.isDefault(this)
        state.text = if (ours) {
            getString(R.string.home_is_this)
        } else {
            val name = HomeSwitcher.currentHomeName(this)
            if (name != null) getString(R.string.home_is_other, name) else getString(R.string.home_not_chosen)
        }
        homeButton.text = getString(if (ours) R.string.back_to_original_home else R.string.make_home)
        tryButton.visibility = if (ours) android.view.View.GONE else android.view.View.VISIBLE
        notificationsButton.text = getString(
            when {
                !NotificationCounts.isAllowed(this) -> R.string.notifications_allow
                prefs.showNotifications -> R.string.notifications_hide
                else -> R.string.notifications_show
            }
        )
    }

    private fun homePressed() {
        if (HomeSwitcher.isDefault(this)) askToGoBack() else askToBecomeHome()
    }

    // ---- Becoming the home screen ----

    private fun askToBecomeHome() {
        if (HomeSwitcher.otherHomes(this).isEmpty()) {
            // Without another home there would be no way back, so do not start.
            Screens.sayRes(this, R.string.no_other_home)
            return
        }
        HomeSwitcher.rememberOriginal(this)
        val original = HomeSwitcher.returnTarget(this)?.let { HomeSwitcher.nameOf(this, it) }.orEmpty()
        show(
            AlertDialog.Builder(this)
                .setTitle(R.string.make_home)
                .setMessage(getString(R.string.make_home_explain, original))
                .setPositiveButton(R.string.go_on) { _, _ -> quietly { becomeHome() } }
                .setNegativeButton(R.string.cancel, null)
        )
    }

    @Suppress("DEPRECATION")
    private fun becomeHome() {
        HomeSwitcher.setEnabled(this, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val asked = quietly {
                val roles = getSystemService(RoleManager::class.java)
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), ASK_HOME)
                true
            }
            if (asked == true) return
        }
        openHomeList()
    }

    @Deprecated("Platform callback")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != ASK_HOME) return
        quietly {
            if (HomeSwitcher.isDefault(this)) {
                Screens.sayRes(this, R.string.now_home)
                startActivity(HomeSwitcher.homeIntent())
                return@quietly
            }
            HomeSwitcher.setEnabled(this, false)
            show(
                AlertDialog.Builder(this).setTitle(R.string.not_home_title).setMessage(R.string.not_home_explain)
                    .setPositiveButton(R.string.choose_home_in_settings) { _, _ -> openHomeList() }
                    .setNegativeButton(R.string.close, null)
            )
        }
    }

    /** Android's own list of home apps: another way in, and another way back. */
    private fun openHomeList() {
        if (HomeSwitcher.otherHomes(this).isEmpty()) {
            Screens.sayRes(this, R.string.no_other_home)
            return
        }
        if (!HomeSwitcher.isEnabled(this)) {
            HomeSwitcher.rememberOriginal(this)
            HomeSwitcher.setEnabled(this, true)
        }
        choosingInSettings = true
        quietly { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)); true }
            ?: Screens.sayRes(this, R.string.nothing_to_open)
    }

    // ---- Going back ----

    private fun askToGoBack() {
        val target = HomeSwitcher.returnTarget(this)
        if (target == null) {
            Screens.sayRes(this, R.string.no_other_home)
            return
        }
        show(
            AlertDialog.Builder(this)
                .setTitle(R.string.back_to_original_home)
                .setMessage(getString(R.string.go_back_explain, HomeSwitcher.nameOf(this, target)))
                .setPositiveButton(R.string.go_back) { _, _ -> quietly { goBack() } }
                .setNegativeButton(R.string.cancel, null)
        )
    }

    private fun goBack() {
        val result = HomeSwitcher.giveBack(this)
        if (result == null) {
            Screens.sayRes(this, R.string.no_other_home)
            return
        }
        Screens.sayRes(this, if (result.androidMayAsk) R.string.went_back_may_ask else R.string.went_back, result.homeName)
        finishAndRemoveTask()
    }

    // ---- Notifications ----

    private fun notificationsPressed() {
        if (!NotificationCounts.isAllowed(this)) {
            prefs.showNotifications = true
            show(NotificationAccess.explain(this) { refresh() })
            return
        }
        prefs.showNotifications = !prefs.showNotifications
        refresh()
    }

    private fun show(builder: AlertDialog.Builder) {
        quietly {
            dialog?.dismiss()
            if (!isFinishing && !isDestroyed) dialog = builder.show()
        }
    }

    override fun onDestroy() {
        quietly { dialog?.dismiss() }
        super.onDestroy()
    }
}
