package com.kapamilya.serena.filemanager

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.kapamilya.serena.filemanager.core.FileWork
import com.kapamilya.serena.filemanager.ui.HeadingView
import com.kapamilya.serena.filemanager.ui.RowView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File
import java.time.Duration

@Implements(Environment::class)
class AccessShadow : ShadowEnvironment() {
    companion object {
        var allowed = true
        @JvmStatic @Implementation fun isExternalStorageManager(): Boolean = allowed
    }
}

/** Drives the real screen the way a screen reader does: by names, actions and focus, never by position. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w400dp-h900dp", shadows = [AccessShadow::class])
class ScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var top: File
    private lateinit var control: ActivityController<MainActivity>
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val screen: MainActivity get() = control.get()

    @Before fun setUp() {
        AccessShadow.allowed = true
        top = tmp.newFolder("phone").canonicalFile
        val volume = StorageVolumeBuilder("primary", top, "Internal", Process.myUserHandle(), Environment.MEDIA_MOUNTED).setIsPrimary(true).build()
        shadowOf(app.getSystemService(StorageManager::class.java)).apply { resetStorageVolumeList(); addStorageVolume(volume) }
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).apply { setEnabled(true); setTouchExplorationEnabled(true) }
        write("Download/りんご.txt", "ringo"); write("Download/写真.jpg", "jpg"); write("Download/旅行/海.jpg", "umi")
        write("DCIM/a.jpg", "a"); write("Download/.secret", "x")
        control = Robolectric.buildActivity(MainActivity::class.java)
    }

    @After fun tearDown() {
        // The runner outlives the screen, so let it finish before the next test.
        val end = System.nanoTime() + 5_000_000_000L
        while (OperationRunner.job != null && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        control.pause()
        OperationRunner.carried = null; OperationRunner.untold = null
    }

    // ---- Tools -------------------------------------------------------------------------------------------

    private fun write(path: String, text: String) = File(top, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun until(what: String, test: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60))
            if (test()) break
            if (System.nanoTime() > end) fail("Waited in vain for: $what. Heading: ${heading()}, status: ${status()}, rows: ${rows()}, dialog: ${dialogOrNull()?.let { shadowOf(it).title }}")
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900))
    }

    private fun start() { control.setup().windowFocusChanged(true); until("home") { rows().isNotEmpty() } }

    private fun <T : View> all(type: Class<T>, v: View = screen.window.decorView): List<T> {
        val out = ArrayList<T>()
        if (v.visibility != View.VISIBLE) return out
        if (type.isInstance(v)) out.add(type.cast(v)!!)
        if (v is ViewGroup) for (i in 0 until v.childCount) out.addAll(all(type, v.getChildAt(i)))
        return out
    }

    private fun heading() = all(HeadingView::class.java).firstOrNull()?.text?.toString()
    private fun status() = all(TextView::class.java).filter { it.javaClass == TextView::class.java }.map { it.text.toString() }
    private fun rowViews() = all(RowView::class.java)
    private fun rows() = rowViews().map { it.contentDescription.toString() }
    private fun rowView(name: String) = rowViews().firstOrNull { it.contentDescription.toString().substringBefore("、") == name }
        ?: throw AssertionError("no row $name in ${rows()}")
    private fun node(v: View): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain(v).also { v.onInitializeAccessibilityNodeInfo(it) }
    private fun button(label: String) = all(Button::class.java).firstOrNull { it.text.toString() == label }
        ?: throw AssertionError("no button $label in ${all(Button::class.java).map { it.text }}")
    private fun press(label: String) { assertTrue(button(label).performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)) }
    private fun tap(row: String) { assertTrue(rowView(row).performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)) }
    private fun act(row: String, label: String) {
        val v = rowView(row)
        val a = node(v).actionList.firstOrNull { it.label == label } ?: throw AssertionError("no action $label on $row: ${node(v).actionList.map { it.label }}")
        assertTrue(v.performAccessibilityAction(a.id, null))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    }
    private fun dialogOrNull(): AlertDialog? = ShadowAlertDialog.getLatestAlertDialog()?.takeIf { it.isShowing }
    private fun dialog(): AlertDialog { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); return dialogOrNull() ?: throw AssertionError("no dialog") }
    private fun choose(item: String) {
        val s = shadowOf(dialog())
        val i = s.items.map { it.toString() }.indexOf(item)
        assertTrue("no $item in ${s.items.toList()}", i >= 0)
        s.clickOnItem(i)
    }
    private fun yes() { dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
    private fun open(vararg names: String) = names.forEach { n -> tap(n); until("folder $n") { rowOpened(n) } }
    private fun rowOpened(n: String) = heading()?.startsWith(if (n == "ダウンロード") "Download" else n) == true
    private fun focused(): View? = (all(RowView::class.java) + all(HeadingView::class.java)).firstOrNull { it.isAccessibilityFocused }
    private fun announced(): List<String> = shadowOf(app.getSystemService(AccessibilityManager::class.java)).sentAccessibilityEvents
        .filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString("") }
    /** Everything that can be pressed must have a name. */
    private fun assertAllNamed(root: View = screen.window.decorView) = all(View::class.java, root).filter { it.isClickable || it is RowView }.forEach {
        val name = it.contentDescription ?: (it as? TextView)?.let { t -> t.text?.ifEmpty { t.hint } ?: t.hint }
        if (it !is ListView) assertFalse("unnamed ${it.javaClass.simpleName}", name.isNullOrBlank())
    }

    // ---- Tests -------------------------------------------------------------------------------------------

    @Test fun debugFocus() {
        start(); open("ダウンロード", "旅行"); press("上のフォルダへ")
        val log = StringBuilder()
        val am = shadowOf(app.getSystemService(AccessibilityManager::class.java))
        var seen = am.sentAccessibilityEvents.size
        for (i in 0 until 60) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5)
            val ev = am.sentAccessibilityEvents
            for (e in ev.drop(seen)) if (e.eventType in listOf(32768, 65536, 1)) log.append(" [$i ${e.eventType} ${e.className} ${e.contentDescription}]")
            seen = ev.size
            log.append(focused()?.javaClass?.simpleName?.first() ?: '-')
        }
        val v = rowView("旅行")
        val ok = v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        log.append(" manual=$ok now=${v.isAccessibilityFocused} attached=${v.isAttachedToWindow}")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); log.append(" later=${v.isAccessibilityFocused} focused=${focused()}")
        fail(log.toString() + com.kapamilya.serena.filemanager.ui.RowView.trace)
    }

    @Test fun homeListsThePlacesByNameAndEverythingHasOne() {
        start()
        assertEquals("場所の一覧", heading())
        val names = rows().map { it.substringBefore("、") }
        assertEquals(listOf("スマホの中", "ダウンロード", "カメラの写真と動画", "ゴミ箱", "フォルダやUSBメモリを追加する"), names)
        assertAllNamed()
        assertTrue(node(all(HeadingView::class.java).first()).isHeading)
        assertTrue("focus on ${focused()}", focused() is HeadingView)
    }

    @Test fun openingAFolderSaysWhereYouAreAndHowMuchIsInIt() {
        start(); open("ダウンロード")
        assertEquals("Download、フォルダ1個、ファイル2個", heading())
        assertEquals("旅行、フォルダ", rows()[0])
        assertTrue(rows().any { it.startsWith("写真.jpg、画像、") } && rows().any { it.startsWith("りんご.txt、テキスト、") })
        assertFalse(rows().any { ".secret" in it })
        assertTrue(focused() is HeadingView)
        assertAllNamed()
        val n = node(rowView("写真.jpg"))
        assertTrue(n.isClickable)
        assertEquals("開く", n.actionList.first { it.id == AccessibilityNodeInfo.ACTION_CLICK }.label)
        val labels = n.actionList.mapNotNull { it.label?.toString() }
        assertTrue(labels.toString(), labels.containsAll(listOf("別のアプリで開く", "共有", "コピー", "移動", "名前を変える", "ゴミ箱に入れる", "詳しい情報", "これを選んで、ほかも選ぶ")))
        assertFalse(node(rowView("旅行")).actionList.any { it.label == "共有" })
    }

    @Test fun goingBackLandsOnTheFolderYouCameFrom() {
        start(); open("ダウンロード", "旅行")
        assertEquals(listOf("海.jpg"), rows().map { it.substringBefore("、") })
        press("上のフォルダへ"); until("Download") { heading()?.startsWith("Download") == true }
        assertEquals("旅行、フォルダ", (focused() as RowView).contentDescription)
        // The next one up was never opened on the way, so it is opened now.
        press("上のフォルダへ"); until("storage") { heading()?.startsWith("スマホの中") == true }
        assertEquals("Download、フォルダ", (focused() as RowView).contentDescription)
        press("上のフォルダへ"); until("home") { heading() == "場所の一覧" }
        assertTrue((focused() as RowView).contentDescription.startsWith("スマホの中"))
    }

    @Test fun copyToAnotherFolder() {
        start(); open("ダウンロード"); act("りんご.txt", "コピー")
        assertTrue(status().any { it.startsWith("「りんご.txt」をコピーします") })
        open("旅行"); press("ここにコピー: 「りんご.txt」")
        until("copy") { File(top, "Download/旅行/りんご.txt").exists() && rows().size == 2 }
        assertEquals("ringo", File(top, "Download/旅行/りんご.txt").readText())
        assertTrue(File(top, "Download/りんご.txt").exists())
        assertTrue(status().toString(), "「りんご.txt」を旅行にコピーしました。" in status())
        assertEquals("りんご.txt", (focused() as RowView).contentDescription.toString().substringBefore("、"))
        assertFalse(all(Button::class.java).any { it.text.startsWith("ここに") })
    }

    @Test fun theResultAndTheRowAreSaidTogether() {
        start(); open("ダウンロード"); act("りんご.txt", "移動"); open("旅行"); press("ここに移動: 「りんご.txt」")
        val end = System.nanoTime() + 15_000_000_000L
        while (focused()?.let { it is RowView } != true) {
            assertTrue("never focused", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5)
        }
        val spoken = node(focused()!!).contentDescription.toString()
        assertTrue(spoken, spoken.startsWith("「りんご.txt」を旅行に移動しました。 りんご.txt、テキスト"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3000))
        assertTrue(node(focused()!!).contentDescription.startsWith("りんご.txt"))
        assertFalse(File(top, "Download/りんご.txt").exists())
    }

    @Test fun aClashIsAskedAndReplacingKeepsTheOldOneInTheTrash() {
        write("Download/旅行/りんご.txt", "old")
        start(); open("ダウンロード"); act("りんご.txt", "コピー"); open("旅行"); press("ここにコピー: 「りんご.txt」")
        until("question") { dialogOrNull() != null }
        assertEquals("同じ名前がもうここにあります: 「りんご.txt」", shadowOf(dialog()).title.toString())
        assertEquals("old", File(top, "Download/旅行/りんご.txt").readText())
        choose("置き換える。前からある物はゴミ箱へ入れる")
        until("replaced") { OperationRunner.job == null && "「りんご.txt」を旅行にコピーしました。" in status() }
        assertEquals("ringo", File(top, "Download/旅行/りんご.txt").readText())
        assertEquals("old", File(top, FileWork.TRASH).walkTopDown().first { it.name == "りんご.txt" }.readText())
    }

    @Test fun trashAsksByNameMovesTheFocusOnAndCanBeUndone() {
        start(); open("ダウンロード"); act("りんご.txt", "ゴミ箱に入れる")
        assertEquals("「りんご.txt」をゴミ箱に入れますか？", shadowOf(dialog()).title.toString())
        assertTrue(File(top, "Download/りんご.txt").exists())
        dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue(File(top, "Download/りんご.txt").exists())

        act("りんご.txt", "ゴミ箱に入れる"); yes()
        until("trashed") { rows().size == 2 }
        assertFalse(File(top, "Download/りんご.txt").exists())
        assertTrue("「りんご.txt」をゴミ箱に入れました。" in status())
        assertTrue("focus ${focused()}", focused() is RowView)

        press("メニュー"); choose("ゴミ箱を開く"); until("trash") { heading() == "ゴミ箱、1個" }
        assertTrue(rows()[0], rows()[0].startsWith("りんご.txt、ファイル、元の場所 Download、捨てた日時 "))
        assertAllNamed()
        tap("りんご.txt"); choose("元に戻す")
        until("restored") { File(top, "Download/りんご.txt").exists() && heading() == "ゴミ箱、空です" }
        assertTrue(status().toString(), "「りんご.txt」をDownloadに戻しました。" in status())
    }

    @Test fun deletingForGoodNamesWhatGoes() {
        start(); open("ダウンロード"); press("選ぶ"); tap("りんご.txt"); tap("写真.jpg")
        assertEquals("2個を選択中", heading())
        press("選んだ物をどうするか"); choose("ゴミ箱に入れる")
        assertEquals("2個をゴミ箱に入れますか？", shadowOf(dialog()).title.toString())
        assertTrue(shadowOf(dialog()).message.toString().let { "りんご.txt" in it && "写真.jpg" in it })
        yes(); until("trashed") { rows().size == 1 }
        press("メニュー"); choose("ゴミ箱を開く"); until("trash") { heading() == "ゴミ箱、2個" }
        act("りんご.txt", "完全に削除する")
        assertEquals("「りんご.txt」を完全に削除しますか？", shadowOf(dialog()).title.toString())
        assertTrue("元に戻せません" in shadowOf(dialog()).message)
        yes(); until("purged") { heading() == "ゴミ箱、1個" }
        press("メニュー"); choose("ゴミ箱を空にする")
        assertEquals("ゴミ箱を空にして、1個を完全に削除しますか？", shadowOf(dialog()).title.toString())
        yes(); until("emptied") { heading() == "ゴミ箱、空です" }
        assertEquals(listOf(".nomedia"), File(top, FileWork.TRASH).list()!!.toList())
    }

    @Test fun choosingLooksLikeCheckBoxes() {
        start(); open("ダウンロード"); press("選ぶ")
        until("choosing") { heading() == "0個を選択中" }
        val before = node(rowView("写真.jpg"))
        assertEquals(CheckBox::class.java.name, before.className); assertTrue(before.isCheckable)
        @Suppress("DEPRECATION") assertFalse(before.isChecked)
        tap("写真.jpg")
        @Suppress("DEPRECATION") assertTrue(node(rowView("写真.jpg")).isChecked)
        assertTrue(announced().toString(), "選びました。合計1個。" in announced())
        press("すべて選ぶ"); assertEquals("3個を選択中", heading())
        press("選ぶのをやめる"); until("done") { heading()!!.startsWith("Download") }
        assertFalse(node(rowView("写真.jpg")).isCheckable)
    }

    @Test fun renamingChecksTheName() {
        start(); open("ダウンロード"); act("りんご.txt", "名前を変える")
        val field = all(EditText::class.java, dialog().window!!.decorView).single()
        assertEquals("りんご.txt", field.text.toString()); assertEquals(3, field.selectionEnd)
        field.setText("り/んご.txt"); yes()
        assertTrue(dialog().isShowing); assertEquals("名前に使えない文字があります: スラッシュ。", field.error.toString())
        field.setText("みかん.md"); yes()
        assertEquals("名前の終わりの拡張子が変わります", shadowOf(dialog()).title.toString())
        yes(); until("renamed") { File(top, "Download/みかん.md").exists() && rows().any { it.startsWith("みかん.md") } }
        assertEquals("みかん.md", (focused() as RowView).contentDescription.toString().substringBefore("、"))
        act("みかん.md", "名前を変える")
        all(EditText::class.java, dialog().window!!.decorView).single().setText("写真.jpg"); yes(); yes()
        until("refused") { dialogOrNull()?.let { shadowOf(it).message?.contains("同じ名前がもうあります") } == true }
        assertEquals("jpg", File(top, "Download/写真.jpg").readText())
    }

    @Test fun newFolder() {
        start(); open("ダウンロード"); press("メニュー"); choose("新しいフォルダ")
        all(EditText::class.java, dialog().window!!.decorView).single().setText(" 会議 "); yes()
        until("made") { File(top, "Download/会議").isDirectory && rows().size == 4 }
        assertEquals("会議、フォルダ", (focused() as RowView).contentDescription)
    }

    @Test fun searching() {
        start(); press("検索")
        all(EditText::class.java, dialog().window!!.decorView).single().setText("ウミ"); yes()
        until("nothing") { heading() == "「ウミ」の検索、見つかりませんでした" }
        press("検索"); all(EditText::class.java, dialog().window!!.decorView).single().setText(".JPG"); yes()
        until("three") { heading() == "「.JPG」の検索、3個" }
        assertTrue(rows().toString(), rows().any { it.startsWith("海.jpg、画像、") && it.endsWith("場所 スマホの中、Download、旅行") })
        assertAllNamed()
        act("海.jpg", "入っているフォルダを開く"); until("folder") { heading() == "旅行、ファイル1個" }
        press("上のフォルダへ"); until("up") { heading()!!.startsWith("Download") }
    }

    @Test fun withoutPermissionTheReasonComesFirstAndHomeStillWorks() {
        AccessShadow.allowed = false
        start()
        assertEquals("スマホの中、開くには先に許可が必要です", rows()[0])
        tap("スマホの中")
        assertEquals("ファイルを見るための許可", shadowOf(dialog()).title.toString())
        assertTrue("すべてのファイルの管理を許可" in shadowOf(dialog()).message)
        yes()
        val i = shadowOf(screen).nextStartedActivity
        assertEquals("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION", i.action)
        control.pause(); control.resume(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertTrue(status().toString(), status().any { it.startsWith("許可はまだオンになっていません") })
        tap("スマホの中"); yes(); control.pause(); AccessShadow.allowed = true; control.resume()
        until("opened by itself") { heading()?.startsWith("スマホの中、") == true }
    }

    @Test fun withoutPermissionOneFolderCanBePicked() {
        AccessShadow.allowed = false
        start(); tap("フォルダやUSBメモリを追加する")
        val i = shadowOf(screen).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, i.action)
        assertTrue(i.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
    }

    @Test fun openingAndSharingHandOutReadOnlyAddresses() {
        start(); open("ダウンロード"); tap("写真.jpg")
        val view = shadowOf(screen).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, view.action); assertEquals("image/jpeg", view.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, view.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        val uri = view.data!!
        assertEquals("content", uri.scheme)
        val r = app.contentResolver
        assertEquals("jpg", r.openInputStream(uri)!!.use { it.reader().readText() })
        r.query(uri, null, null, null, null)!!.use { c -> c.moveToFirst(); assertEquals("写真.jpg", c.getString(0)); assertEquals(3, c.getLong(1)) }
        try { r.openOutputStream(uri); fail("writable") } catch (_: Exception) {}
        val outside = tmp.newFile("outside.txt")
        for (p in listOf(outside.path, "$top/Download/../../outside.txt", "$top/${FileWork.TRASH}/x"))
            try { r.openInputStream(Uri.Builder().scheme("content").authority(uri.authority).path(p).build()); fail("leaks $p") } catch (_: java.io.FileNotFoundException) {}

        press("選ぶ"); tap("写真.jpg"); tap("りんご.txt"); press("選んだ物をどうするか"); choose("共有")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        @Suppress("DEPRECATION") val send = shadowOf(screen).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action); assertEquals("*/*", send.type); assertEquals(2, send.clipData!!.itemCount)
    }

    @Test fun theAndroidFolderCannotBeMovedOrDeleted() {
        File(top, "Android/data").mkdirs()
        start(); open("スマホの中")
        val labels = node(rowView("Android")).actionList.mapNotNull { it.label?.toString() }
        assertFalse(labels.any { it == "移動" || it == "ゴミ箱に入れる" || it == "名前を変える" })
        act("Download", "ゴミ箱に入れる")
        assertTrue("標準のフォルダ" in shadowOf(dialog()).message)
    }

    @Test fun jumpingInALongList() {
        for (i in 1..120) write("DCIM/IMG_$i.jpg", "x"); write("DCIM/動画.mp4", "x")
        start(); open2("カメラの写真と動画", "DCIM"); press("メニュー"); choose("一覧の中を飛ぶ")
        assertEquals(listOf("一番上へ", "A、ファイル", "I、ファイル", "漢字、ファイル", "一番下へ"), shadowOf(dialog()).items.map { it.toString() })
        choose("一番下へ"); until("end") { focused() is RowView }
        assertTrue((focused() as RowView).contentDescription.startsWith("動画.mp4"))
    }
    private fun open2(row: String, name: String) { tap(row); until(name) { heading()?.startsWith(name) == true } }

    @Test fun detailsOfAFolder() {
        start(); act2(); until("details") { dialogOrNull() != null }
        val m = shadowOf(dialog()).message.toString()
        assertTrue(m, "中身: フォルダ1個、ファイル4個" in m && "場所: スマホの中" in m)
    }
    private fun act2() { open("ダウンロード"); press("メニュー"); choose("このフォルダの詳しい情報") }

    @Test fun backLeavesOneStepAtATime() {
        start(); open("ダウンロード"); press("選ぶ")
        screen.onBackPressedDispatch(); until("no choosing") { heading()!!.startsWith("Download") }
        screen.onBackPressedDispatch(); until("home") { heading() == "場所の一覧" }
        assertTrue((focused() as RowView).contentDescription.startsWith("ダウンロード"))
    }
    @Suppress("DEPRECATION") private fun MainActivity.onBackPressedDispatch() = onBackPressed()

    @Test @Config(qualifiers = "en") fun english() = languageWorks("Places", "Downloads")
    @Test @Config(qualifiers = "tl") fun tagalog() = languageWorks("Mga lugar", "Mga na-download")
    @Test @Config(qualifiers = "b+ceb") fun cebuano() = languageWorks("Mga dapit", "Mga na-download nga file")
    @Test @Config(qualifiers = "es") fun spanish() = languageWorks("Lugares", "Descargas")
    @Test @Config(qualifiers = "fr") fun otherLanguagesGetEnglish() = languageWorks("Places", "Downloads")

    private fun languageWorks(home: String, downloads: String) {
        start()
        assertEquals(home, heading()); assertEquals(downloads, rows()[1].substringBefore(","))
        for (f in R.string::class.java.fields) assertTrue(f.name, format(f.getInt(null)).isNotBlank())
    }

    private fun format(id: Int): String {
        val raw = app.getString(id)
        return if ("\$d" in raw) app.getString(id, 1, 2) else if ("\$s" in raw) app.getString(id, "x", "y") else raw
    }

    @Test @Config(sdk = [26], shadows = []) fun oldestAndroidStarts() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        ShadowEnvironment.setExternalStorageDirectory(top.toPath())
        start()
        assertTrue(rows().toString(), rows()[0].startsWith("スマホの中"))
        open("ダウンロード"); act("りんご.txt", "ゴミ箱に入れる"); yes(); until("trashed") { rows().size == 2 }
    }
}
