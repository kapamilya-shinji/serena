package com.kapamilya.serena

import android.os.Bundle
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import org.json.JSONArray
import java.util.Locale

/**
 * 5.15.16 (Shinji: the voices' licences must be in order): the voices, dictionaries, models and engines
 * Serena uses, with their licences and the credits their terms ask for. Each entry is a heading and a
 * paragraph, so a screen reader can go through them one by one.
 */
class CreditsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.credits_title)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        // 5.15.32 (Shinji: Serena should say it is not a doctor or pharmacist): the health notice comes first.
        run {
            val t = TextView(this).apply { setText(R.string.med_notice_title); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, pad / 4); isFocusable = true }
            ViewCompat.setAccessibilityHeading(t, true)
            val b = TextView(this).apply { setText(R.string.med_notice_body); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextIsSelectable(true); isFocusable = true; setPadding(0, 0, 0, pad) }
            column.addView(t); column.addView(b)
        }
        val file = if (Locale.getDefault().language == "ja") "credits/credits_ja.json" else "credits/credits_en.json"
        val entries = try { JSONArray(assets.open(file).bufferedReader(Charsets.UTF_8).use { it.readText() }) } catch (_: Exception) { JSONArray() }
        for (i in 0 until entries.length()) {
            val e = entries.getJSONObject(i)
            val title = TextView(this).apply {
                text = e.optString("title")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, if (i == 0) 0 else pad, 0, pad / 4)
                isFocusable = true
            }
            ViewCompat.setAccessibilityHeading(title, true)
            val body = TextView(this).apply {
                text = e.optString("body")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextIsSelectable(true)
                isFocusable = true
            }
            column.addView(title)
            column.addView(body)
        }
        setContentView(ScrollView(this).apply { addView(column) })
    }
}
