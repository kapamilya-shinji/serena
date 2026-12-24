package com.kapamilya.serena.maps

import android.app.Application
import android.content.pm.PackageManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.kapamilya.serena.maps.core.EyeSighting
import com.kapamilya.serena.maps.core.MappedLight
import com.kapamilya.serena.maps.core.RelativeDirection
import com.kapamilya.serena.maps.ui.SignalCameraActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/** The screen that looks for traffic lights with the camera, up to the point where a real camera is needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignalCameraTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val report = File("build/reports/maps").apply { mkdirs() }

    private fun all(v: View): List<TextView> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is TextView -> listOf(v)
        v is ViewGroup -> (0 until v.childCount).flatMap { all(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun SignalCameraActivity.texts() = all(window.decorView).map { it.text.toString() }.filter { it.isNotBlank() }
    private fun SignalCameraActivity.press(id: Int) {
        val b = all(window.decorView).filterIsInstance<Button>().first { it.text.toString() == getString(id) }
        b.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun theWarningComesFirstInEveryLanguage() {
        val out = StringBuilder()
        for (code in Lang.SUPPORTED) {
            Prefs.setLanguage(app, code)
            app.getSharedPreferences("maps", 0)
            Robolectric.buildActivity(SignalCameraActivity::class.java).use { a ->
                a.setup()
                val s = a.get()
                out.append("== $code\n").append(s.texts().joinToString("\n")).append('\n')
                assertEquals(code == Lang.SUPPORTED[0], !Prefs.eyeNoteHeard(app))
                if (!Prefs.eyeNoteHeard(app)) s.press(R.string.about_understood)
                assertTrue(Prefs.eyeNoteHeard(app))
                assertTrue(s.texts().contains(s.getString(R.string.eye_start)))
                assertFalse("only useful while it looks", s.texts().contains(s.getString(R.string.eye_ask)))
                // The warning stays on the page.
                assertTrue(s.texts().containsAll(s.getString(R.string.eye_note).split("\n")))
            }
        }
        File(report, "camera.txt").writeText(out.toString())
    }

    @Test fun permissionThenDataThenStart() {
        Prefs.setLanguage(app, "ja")
        Prefs.setEyeNoteHeard(app)
        Robolectric.buildActivity(SignalCameraActivity::class.java).use { a ->
            a.setup()
            val s = a.get()
            s.press(R.string.eye_start)
            val asked = shadowOf(s).lastRequestedPermission
            assertEquals(listOf(android.Manifest.permission.CAMERA), asked.requestedPermissions.toList())
            s.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
            assertTrue(s.texts().contains(s.getString(R.string.eye_no_permission)))
            shadowOf(app).grantPermissions(android.Manifest.permission.CAMERA)
            s.press(R.string.eye_start)
            // Never a download without asking.
            val d = ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(d)
            assertTrue(shadowOf(d).message.toString().contains("メガバイト"))
            d.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(s.texts().contains(s.getString(R.string.eye_start)))
        }
    }

    @Test fun whatIsSaid() {
        val out = StringBuilder()
        val sure = EyeSighting(listOf(RelativeDirection.FRONT_RIGHT), true, 32.0)
        val maybe = EyeSighting(listOf(RelativeDirection.FRONT, RelativeDirection.FRONT_LEFT), false, null)
        for (code in Lang.SUPPORTED) {
            Prefs.setLanguage(app, code)
            Prefs.setFeet(app, false)
            val p = Phrases(Lang.wrap(app))
            out.append("== $code\n")
            for (t in listOf(p.eye(sure, careful = true), p.eye(maybe), p.eye(maybe, careful = true), p.eyeNothing(null), p.eyeNothing(MappedLight(32.0, 40.0)), p.eyeNothing(MappedLight(32.0, null)))) {
                assertFalse(t, t.contains("%"))
                out.append(t).append('\n')
            }
            if (code == "ja") {
                assertEquals("右斜め前に信号機が見えます。地図では、およそ30メートル先です。ご注意ください。", p.eye(sure, careful = true))
                assertEquals("たぶん、正面、左斜め前に信号機があります。", p.eye(maybe))
                assertEquals("今カメラでは、信号機が見つかりません。ないとは限りません。", p.eyeNothing(null))
            }
        }
        File(report, "eye.txt").writeText(out.toString())
    }

    /** No colour and no "go" in any sentence that is spoken about the camera. The note may say that it does not know them. */
    @Test fun neverAColourOrGo() {
        val bad = Regex("""青|赤|緑|渡れ|渡って|安全|\b(green|red|safe|cross|pula|berde|ligtas|tumawid|luwas|tabok|motabok|verde|rojo|seguro|cruzar)\b""", RegexOption.IGNORE_CASE)
        for (code in Lang.SUPPORTED) {
            Prefs.setLanguage(app, code)
            val c = Lang.wrap(app)
            for (f in R.string::class.java.fields.filter { it.name.startsWith("eye_") && it.name != "eye_note" }) {
                val t = c.getString(f.getInt(null))
                assertFalse("$code ${f.name}: $t", bad.containsMatchIn(t))
            }
        }
    }
}
