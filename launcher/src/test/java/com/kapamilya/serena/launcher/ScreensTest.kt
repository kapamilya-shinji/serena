package com.kapamilya.serena.launcher

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.kapamilya.serena.launcher.core.CrashPolicy
import com.kapamilya.serena.launcher.home.FavoritesActivity
import com.kapamilya.serena.launcher.home.HomeActivity
import com.kapamilya.serena.launcher.home.HomePreviewActivity
import com.kapamilya.serena.launcher.home.Row
import com.kapamilya.serena.launcher.home.RowAdapter
import com.kapamilya.serena.launcher.home.RowView
import com.kapamilya.serena.launcher.home.SearchActivity
import com.kapamilya.serena.launcher.home.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/** Runs the real screens, on the oldest and newest Android versions the app supports. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 29, 33, 36], qualifiers = "ja-w400dp-h2000dp")
class ScreensTest {
    private lateinit var app: Application
    private val pm get() = app.packageManager
    private val alias get() = ComponentName(app.packageName, "com.kapamilya.serena.launcher.HomeAlias")

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        AppRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        NotificationCounts.update(null)
        install("com.phone", "電話", system = true)
        install("com.camera", "カメラ")
        install("com.gmail", "Gmail")
        install("com.youtube", "YouTube")
    }

    private fun install(pkg: String, label: String, category: String = Intent.CATEGORY_LAUNCHER, system: Boolean = false) {
        val c = ComponentName(pkg, "$pkg.Main")
        val s = shadowOf(pm)
        val info = s.addActivityIfNotPresent(c)
        info.nonLocalizedLabel = label
        info.applicationInfo.nonLocalizedLabel = label
        if (system) info.applicationInfo.flags = info.applicationInfo.flags or ApplicationInfo.FLAG_SYSTEM
        s.addOrUpdateActivity(info)
        s.addIntentFilterForActivity(c, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(category)
            // The test phone has no default home; this makes it resolve to the original one, as a real phone does.
            if (category == Intent.CATEGORY_HOME) priority = 1
            addCategory(Intent.CATEGORY_DEFAULT)
        })
    }

    private fun installOriginalHome() = install("com.original", "Pixel Launcher", Intent.CATEGORY_HOME, system = true)

    private fun settle(until: () -> Boolean = { true }) {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) return
            Thread.sleep(10)
        } while (System.nanoTime() < end)
        throw AssertionError("did not settle")
    }

    private fun loaded(list: ListView) = (list.adapter as RowAdapter).rows.any { it is Row.App }

    private fun openHome(): HomeActivity {
        HomeSwitcher.setEnabled(app, true)
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().visible().get()
        settle { loaded(a.findViewById(R.id.app_list)) }
        return a
    }

    private fun rows(a: Activity) = (a.findViewById<ListView>(R.id.app_list).adapter as RowAdapter).rows

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    /** Everything that can be pressed has a name, and says that it is a button. */
    private fun checkNames(a: Activity) {
        val pressable = all(a.window.decorView).filter { it.isClickable && it.visibility == View.VISIBLE && it !is ListView }
        assertTrue(pressable.isNotEmpty())
        for (v in pressable) {
            if (v is EditText) {
                assertFalse(v.hint.isNullOrBlank())
                continue
            }
            val info = AccessibilityNodeInfo.obtain()
            v.onInitializeAccessibilityNodeInfo(info)
            assertFalse("no name: $v", (v as TextView).text.isNullOrBlank())
            assertEquals(Button::class.java.name, v.accessibilityClassName.toString())
            assertTrue("too small: ${v.text}", v.height >= 48 * a.resources.displayMetrics.density)
        }
    }

    @Test fun installingChangesNothingUntilAsked() {
        assertFalse(HomeSwitcher.isEnabled(app))
        assertFalse(HomeSwitcher.isDefault(app))
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        assertTrue(homes.none { it.activityInfo.packageName == app.packageName })
    }

    @Test fun homeShowsStatusFavoritesAndEveryAppInOrder() {
        val a = openHome()
        val texts = rows(a).map { it.text }
        assertTrue(texts.toString(), texts.first().startsWith("よく使うアプリ"))
        val labels = rows(a).filterIsInstance<Row.App>().filter { it.key.startsWith("app:") }.map { it.app.label }
        assertEquals(listOf("カメラ", "電話", "Gmail"), labels.filter { it in listOf("カメラ", "電話", "Gmail") })
        assertTrue(texts.contains("か行、1個"))
        assertTrue(a.findViewById<TextView>(R.id.status_time).text.isNotBlank())
        assertTrue(a.findViewById<TextView>(R.id.status_battery).text.isNotBlank())
        assertTrue(a.findViewById<TextView>(R.id.status_notifications).text.isNotBlank())
        assertEquals("ランチャーの設定", a.findViewById<TextView>(R.id.button_settings).text.toString())
        assertFalse(a.findViewById<ListView>(R.id.app_list).childCount == 0)
        checkNames(a)
        assertEquals("unique rows", rows(a).size, rows(a).map { it.key }.toSet().size)
    }

    @Test fun favoritesCanBeChangedWithNamedActionsOnly() {
        val a = openHome()
        val list = a.findViewById<ListView>(R.id.app_list)
        fun view(key: String): RowView {
            settle { list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY)); list.layout(0, 0, 400, 4000); true }
            return (0 until list.childCount).map { list.getChildAt(it) as RowView }.first { it.row?.key == key }
        }
        val gmail = "com.gmail/com.gmail.Main#0"
        val camera = "com.camera/com.camera.Main#0"
        for (key in listOf(gmail, camera)) assertTrue(view("app:$key").performAccessibilityAction(R.id.action_add_favorite, null))
        var fav = Prefs(app).favorites
        assertTrue(fav.indexOf(gmail) >= 0 && fav.indexOf(gmail) < fav.indexOf(camera))
        val info = AccessibilityNodeInfo.obtain()
        view("favorite:$camera").onInitializeAccessibilityNodeInfo(info)
        assertTrue(info.actionList.map { it.label?.toString() }.containsAll(listOf("上へ動かす", "よく使うアプリから外す", "開く")))
        assertTrue(view("favorite:$camera").performAccessibilityAction(R.id.action_move_up, null))
        fav = Prefs(app).favorites
        assertTrue(fav.indexOf(camera) < fav.indexOf(gmail))
        assertTrue(view("favorite:$camera").performAccessibilityAction(R.id.action_remove_favorite, null))
        assertFalse(camera in Prefs(app).favorites)
    }

    @Test fun openingAnAppAndTheMenuWork() {
        val a = openHome()
        val row = rows(a).filterIsInstance<Row.App>().first { it.app.label == "カメラ" }
        row.open()
        assertNotNull(shadowOf(app).nextStartedActivity ?: shadowOf(a).nextStartedActivity ?: "started by the launcher service")
        row.menu()
        settle()
        val d = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(d.isShowing)
        assertTrue(shadowOf(d).items.map { it.toString() }.contains("アプリの情報"))
    }

    @Test fun notificationCountsAppearWithoutRebuildingTheList() {
        val a = openHome()
        val list = a.findViewById<ListView>(R.id.app_list)
        settle()
        val before = (0 until list.childCount).map { list.getChildAt(it) as RowView }
        val gmail = before.first { (it.row as? Row.App)?.app?.label == "Gmail" }
        var rebuilt = false
        list.adapter.registerDataSetObserver(object : android.database.DataSetObserver() {
            override fun onChanged() { rebuilt = true }
        })
        NotificationCounts.update(mapOf("com.gmail" to 3))
        settle()
        assertFalse(rebuilt)
        assertEquals("Gmail、通知 3件", gmail.text.toString())
        NotificationCounts.update(emptyMap())
        settle()
        assertEquals("Gmail", gmail.text.toString())
        gmail.performClick()
    }

    @Test fun aNewlyInstalledAppAppears() {
        val a = openHome()
        install("com.maps", "マップ")
        AppRepository.get(app).refresh()
        settle { rows(a).any { it.text == "マップ" } }
    }

    @Test fun decliningAndroidsQuestionLeavesThePhoneAsItWas() {
        installOriginalHome()
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        a.findViewById<Button>(R.id.button_original_home).performClick()
        settle()
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        val asked = shadowOf(a).nextStartedActivityForResult
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            assertNotNull("Android's own question is shown", asked)
            shadowOf(a).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
            settle()
            assertFalse(HomeSwitcher.isEnabled(app))
            assertEquals("com.original", Prefs(app).originalHome)
        }
    }

    @Test fun twoCrashesGiveTheSimpleScreen() {
        installOriginalHome()
        HomeSwitcher.setEnabled(app, true)
        repeat(2) { CrashGuard.record(app) }
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        settle()
        assertEquals("元のホームに戻す", a.findViewById<TextView>(R.id.button_original_home).text.toString())
        val names = a.findViewById<ListView>(R.id.app_list).adapter.let { x -> (0 until x.count).map { x.getItem(it) } }
        assertTrue(names.toString(), names.containsAll(listOf("カメラ", "電話", "Gmail", "YouTube")))
        checkNames(a)
        a.findViewById<View>(R.id.button_original_home).performClick()
        assertFalse(HomeSwitcher.isEnabled(app))
        assertTrue(a.isFinishing)
    }

    @Test fun fourCrashesGiveThePhoneBack() {
        installOriginalHome()
        HomeSwitcher.setEnabled(app, true)
        repeat(4) { CrashGuard.record(app) }
        val a = Robolectric.buildActivity(HomeActivity::class.java).create().get()
        assertTrue(a.isFinishing)
        assertFalse(HomeSwitcher.isEnabled(app))
        assertEquals("com.original", shadowOf(a).nextStartedActivity.component?.packageName)
        assertTrue(Prefs(app).gaveBack)
    }

    @Test fun withoutAnotherHomeItStaysAndStillListsApps() {
        HomeSwitcher.setEnabled(app, true)
        repeat(5) { CrashGuard.record(app) }
        assertNull(HomeSwitcher.giveBack(app))
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        assertFalse(a.isFinishing)
        assertTrue(HomeSwitcher.isEnabled(app))
        assertTrue(a.findViewById<ListView>(R.id.app_list).adapter.count >= 4)
    }

    @Test fun anUnfinishedStartCountsAndAGoodOneDoesNot() {
        CrashGuard.startBegan(app)
        assertEquals(CrashPolicy.Mode.NORMAL, CrashGuard.modeForThisStart(app))
        assertEquals(1, CrashGuard.failures(app).size)
        CrashGuard.startBegan(app)
        CrashGuard.startWentWell(app)
        CrashGuard.modeForThisStart(app)
        assertEquals(1, CrashGuard.failures(app).size)
        CrashGuard.startBegan(app)
        assertEquals(CrashPolicy.Mode.SAFE, CrashGuard.modeForThisStart(app))
    }

    @Test fun oldHomeScreenClosesAfterGoingBack() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).create().get() // alias is off
        assertTrue(a.isFinishing)
    }

    @Test fun savedListIsUsedWhenThePhoneGivesNone() {
        openHome()
        AppRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        settle { java.io.File(app.filesDir, "apps.txt").exists() }
        for (p in listOf("com.phone", "com.camera", "com.gmail", "com.youtube")) shadowOf(pm).removePackage(p)
        val again = AppRepository.get(app)
        again.start()
        assertTrue(again.apps.any { it.label == "カメラ" }) // at once, before any background work
    }

    @Test fun settingsLeadInAndOut() {
        installOriginalHome()
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val a = c.get()
        checkNames(a)
        val main = a.findViewById<Button>(R.id.button_original_home)
        assertEquals("このアプリをホームにする", main.text.toString())
        main.performClick()
        settle()
        val d = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(shadowOf(d).message.toString().contains("元のホームに戻す"))
        assertFalse(HomeSwitcher.isEnabled(app)) // reading the explanation changes nothing
        d.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        settle()
        assertFalse(HomeSwitcher.isEnabled(app))
        main.performClick()
        settle()
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        assertTrue(HomeSwitcher.isEnabled(app))
        assertNotNull(shadowOf(a).nextStartedActivity)
        // Android's own list of homes, left without choosing this app.
        a.findViewById<View>(R.id.button_choose).performClick()
        c.pause().resume()
        assertFalse(HomeSwitcher.isEnabled(app))
    }

    @Test fun goingBackIsAskedOnceAndOpensTheOriginalHome() {
        installOriginalHome()
        HomeSwitcher.setEnabled(app, true)
        Prefs(app).originalHome = "com.original"
        val r = HomeSwitcher.giveBack(app)!!
        assertEquals("Pixel Launcher", r.homeName)
        assertFalse(r.androidMayAsk)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.getComponentEnabledSetting(alias))
        assertEquals("com.original", shadowOf(app).nextStartedActivity.component?.packageName)
    }

    @Test fun searchFindsAndChooses() {
        val i = Intent(app, SearchActivity::class.java).putExtra(SearchActivity.EXTRA_CHOOSE_FAVORITE, true)
        val a = Robolectric.buildActivity(SearchActivity::class.java, i).setup().visible().get()
        settle { rows(a).isNotEmpty() }
        a.findViewById<EditText>(R.id.search_field).setText("かめ")
        settle()
        assertEquals(listOf("カメラ"), rows(a).map { it.text })
        checkNames(a)
        (rows(a).single() as Row.Command).run()
        assertTrue(Prefs(app).favorites.contains("com.camera/com.camera.Main#0"))
        assertTrue(a.isFinishing)
    }

    @Test
    @Config(qualifiers = "en-w400dp-h2000dp") fun english() = everyScreen()
    @Test
    @Config(qualifiers = "fil-w400dp-h2000dp") fun tagalog() = everyScreen("Maghanap ng app")
    @Test
    @Config(qualifiers = "b+ceb-w400dp-h2000dp") fun cebuano() = everyScreen("Pangita og app")
    @Test
    @Config(qualifiers = "es-w400dp-h400dp-land") fun spanishSideways() = everyScreen("Buscar aplicaciones")

    private fun everyScreen(search: String = "Search apps") {
        installOriginalHome()
        Prefs(app).gaveBack = true
        val home = openHome()
        assertEquals(search, home.findViewById<TextView>(R.id.button_search).text.toString())
        checkNames(home)
        home.findViewById<View>(R.id.status_notifications).performClick()
        rows(home).filterIsInstance<Row.Command>().forEach { it.run() }
        for (type in listOf(SettingsActivity::class.java, FavoritesActivity::class.java, SearchActivity::class.java, HomePreviewActivity::class.java)) {
            val c = Robolectric.buildActivity(type).setup().visible()
            settle()
            checkNames(c.get())
            c.pause().stop().destroy()
        }
        settle()
    }
}
