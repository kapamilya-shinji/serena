package com.kapamilya.serena.browser

import android.app.Application
import android.os.Build
import android.webkit.WebView
import com.kapamilya.serena.browser.core.AdBlock
import com.kapamilya.serena.browser.core.HttpsFirst
import com.kapamilya.serena.browser.core.Shelf
import java.io.File
import java.util.concurrent.Executors

/**
 * Private tabs live in a process of their own with a folder of their own, so nothing they leave (sign-ins, stored
 * data, pictures) can mix with the rest. That folder is emptied before every start and after every end.
 */
class BrowserApp : Application() {
    val isPrivate: Boolean by lazy { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && getProcessName().endsWith(PRIVATE_PROCESS) }
    private val writer by lazy { Executors.newSingleThreadExecutor() }
    val shelf: Shelf by lazy { Shelf(File(filesDir, "shelf"), later = { job -> writer.execute { job() } }) }
    val prefs: Prefs by lazy { Prefs(this) }
    val httpsFirst = HttpsFirst()
    /** Hosts with a doubtful name that the person chose to open anyway, until the app is closed. */
    val acceptedNames = HashSet<String>()
    val adBlock: AdBlock by lazy {
        try { assets.open("adhosts.list").bufferedReader().useLines { AdBlock(it) } } catch (_: Exception) { AdBlock(emptySequence()) }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isPrivate) {
            emptyPrivate()
            WebView.setDataDirectorySuffix(PRIVATE)
        }
        // The list is read before the first page asks for it.
        Thread { adBlock.size }.start()
    }

    /** Deletes what private tabs left. Only folders that the engine made for the private process are touched. */
    fun emptyPrivate() {
        val places = listOfNotNull(dataDir, cacheDir)
        for (p in places) p.listFiles()?.filter { it.isDirectory && it.name.endsWith("_$PRIVATE") && it.name.contains("webview", ignoreCase = true) }?.forEach { it.deleteRecursively() }
    }

    companion object {
        const val PRIVATE = "private"
        const val PRIVATE_PROCESS = ":private"
        val canBePrivate get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
    }
}
