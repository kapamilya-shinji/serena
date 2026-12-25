package com.kapamilya.serena.ai.local

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kapamilya.serena.R
import java.util.Locale

/**
 * "What's new in Serena": shown once after an update (like TalkBack's update notice),
 * and reachable again from the on-device AI settings.
 * Not shown on a fresh install, not while the phone is locked, and only after a delay,
 * so it never gets in the way of setup or of permission dialogs.
 */
object WhatsNewManager {
    const val NOTICE_VERSION = "5.15.54"
    private const val PREFS = "serena_whats_new"
    private const val KEY_SEEN = "seen_notice"

    fun shouldShow(ctx: Context): Boolean {
        val prefs = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS)
        if (prefs.getString(KEY_SEEN, null) == NOTICE_VERSION) return false
        val freshInstall = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            pi.firstInstallTime == pi.lastUpdateTime
        } catch (_: Exception) { false }
        if (freshInstall) {
            markSeen(ctx)
            return false
        }
        return true
    }

    fun markSeen(ctx: Context) {
        com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).edit().putString(KEY_SEEN, NOTICE_VERSION).apply()
    }

    fun show(ctx: Context) {
        markSeen(ctx)
        ctx.startActivity(Intent(ctx, WhatsNewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun loadText(ctx: Context): String {
        val lang = when (Locale.getDefault().language.lowercase(Locale.ROOT)) {
            "ja" -> "ja"
            "tl", "fil" -> "tl"
            "ceb", "bis" -> "ceb"
            "es" -> "es"
            else -> "en"
        }
        return try {
            ctx.assets.open("whatsnew/$NOTICE_VERSION/$lang.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            try {
                ctx.assets.open("whatsnew/$NOTICE_VERSION/en.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Exception) {
                // Never crash the notice screen if the text is missing from the build.
                "## Serena $NOTICE_VERSION"
            }
        }
    }
}

class WhatsNewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WhatsNewManager.markSeen(this)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        var first = true
        for (raw in WhatsNewManager.loadText(this).lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val tv = TextView(this)
            when {
                line.startsWith("## ") -> {
                    tv.text = line.removePrefix("## ")
                    tv.textSize = 22f
                    tv.setPadding(0, dp(16), 0, dp(4))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) tv.isAccessibilityHeading = true
                    if (first) { title = tv.text; first = false }
                }
                line.startsWith("- ") -> {
                    tv.text = "・" + line.removePrefix("- ")
                    tv.textSize = 18f
                    tv.setPadding(dp(8), dp(4), 0, dp(4))
                }
                else -> {
                    tv.text = line
                    tv.textSize = 18f
                    tv.setPadding(0, dp(4), 0, dp(4))
                }
            }
            root.addView(tv)
        }
        root.addView(Button(this).apply {
            text = getString(R.string.lai_whats_new_close)
            textSize = 18f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { finish() }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
