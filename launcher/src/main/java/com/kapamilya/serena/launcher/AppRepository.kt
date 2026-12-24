package com.kapamilya.serena.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.LruCache
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.core.AppListCache
import com.kapamilya.serena.launcher.core.Sections
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * The list of apps. Three sources, tried in order, so there is always a list:
 * Android's launcher service, a plain package query, and the last good list saved on the phone.
 */
class AppRepository private constructor(private val context: Context) {

    companion object {
        @Volatile private var instance: AppRepository? = null

        fun get(context: Context): AppRepository = instance ?: synchronized(this) {
            instance ?: AppRepository(context.applicationContext).also { instance = it }
        }

        fun kanaFirst(): Boolean = Locale.getDefault().language == "ja"
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ quietly { r.run() } }, "serena-launcher-apps").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val launcherApps: LauncherApps? = quietly { context.getSystemService(LauncherApps::class.java) }
    private val userManager: UserManager? = quietly { context.getSystemService(UserManager::class.java) }
    private val cacheFile = File(context.filesDir, "apps.txt")
    private val icons = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Read and written on the main thread only. */
    var sections: List<Sections.Section> = emptyList()
        private set
    var loaded = false
        private set

    val apps: List<AppEntry> get() = sections.flatMap { it.apps }

    private var watching = false
    private val refreshLater = Runnable { refresh() }

    fun find(key: String): AppEntry? = apps.firstOrNull { it.key == key }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** Shows the saved list right away, then brings it up to date in the background. */
    fun start() {
        if (!loaded) {
            val saved = quietly { AppListCache.decode(cacheFile.readText()) }.orEmpty()
            if (saved.isNotEmpty()) publish(Sections.build(saved, kanaFirst()))
        }
        watchChanges()
        refresh()
    }

    fun refresh() {
        main.removeCallbacks(refreshLater)
        val kanaFirst = kanaFirst()
        quietly {
            worker.execute {
                val found = loadAll()
                if (found.isEmpty()) return@execute
                val built = Sections.build(found, kanaFirst)
                main.post { quietly { publish(built) } }
                quietly { save(found) }
            }
        }
    }

    /** For the simple screen: no threads, no saved list first. */
    fun loadNow(): List<AppEntry> {
        val found = quietly { loadAll() }.orEmpty()
            .ifEmpty { quietly { AppListCache.decode(cacheFile.readText()) }.orEmpty() }
        return quietly { Sections.build(found, kanaFirst()).flatMap { it.apps } } ?: found
    }

    private fun publish(new: List<Sections.Section>) {
        val changed = !loaded || new != sections
        sections = new
        loaded = true
        if (changed) for (l in listeners) quietly { l() }
    }

    private fun save(found: List<AppEntry>) {
        val text = AppListCache.encode(found)
        if (quietly { cacheFile.takeIf { it.exists() }?.readText() } == text) return
        val tmp = File(cacheFile.path + ".new")
        tmp.writeText(text)
        tmp.renameTo(cacheFile)
    }

    private fun loadAll(): List<AppEntry> =
        (quietly { fromLauncherApps() }.orEmpty().ifEmpty { quietly { fromPackageManager() }.orEmpty() })
            .distinctBy { it.key }

    private fun fromLauncherApps(): List<AppEntry> {
        val service = launcherApps ?: return emptyList()
        val me = Process.myUserHandle()
        val users = (quietly { service.profiles }.orEmpty() + me).distinct()
        return users.flatMap { user ->
            quietly { service.getActivityList(null, user) }.orEmpty().mapNotNull { info ->
                quietly { entry(info, user, user == me) }
            }
        }
    }

    private fun entry(info: LauncherActivityInfo, user: UserHandle, main: Boolean): AppEntry {
        val label = quietly { info.label?.toString()?.trim() }.orEmpty()
        return AppEntry(
            component = info.componentName.flattenToString(),
            userSerial = serial(user),
            label = label.ifEmpty { info.componentName.packageName },
            isMainUser = main
        )
    }

    private fun fromPackageManager(): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val mine = serial(Process.myUserHandle())
        return pm.queryIntentActivities(intent, 0).mapNotNull { info ->
            quietly {
                val a = info.activityInfo
                val label = quietly { info.loadLabel(pm).toString().trim() }.orEmpty()
                AppEntry(ComponentName(a.packageName, a.name).flattenToString(), mine, label.ifEmpty { a.packageName })
            }
        }
    }

    private fun serial(user: UserHandle): Long =
        if (user == Process.myUserHandle()) 0L
        else quietly { userManager?.getSerialNumberForUser(user) } ?: -1L

    private fun userOf(app: AppEntry): UserHandle =
        if (app.isMainUser) Process.myUserHandle()
        else quietly { userManager?.getUserForSerialNumber(app.userSerial) } ?: Process.myUserHandle()

    /** Opens the app; false when Android refused, so the caller can say so. */
    fun open(app: AppEntry): Boolean {
        val component = ComponentName.unflattenFromString(app.component) ?: return false
        val ok = quietly {
            val service = launcherApps ?: return@quietly false
            service.startMainActivity(component, userOf(app), null, null)
            true
        }
        if (ok == true) return true
        if (!app.isMainUser) return false
        return quietly {
            val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
                ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } ?: false
    }

    fun openInfo(app: AppEntry): Boolean = quietly {
        val component = ComponentName.unflattenFromString(app.component) ?: return@quietly false
        val service = launcherApps ?: return@quietly false
        service.startAppDetailsActivity(component, userOf(app), null, null)
        true
    } ?: false

    /** [done] gets the icon on the main thread, or nothing at all if it cannot be drawn. */
    fun icon(app: AppEntry, sizePx: Int, done: (Bitmap) -> Unit) {
        icons.get(app.key)?.let { done(it); return }
        quietly {
            worker.execute {
                val bitmap = quietly { draw(loadIcon(app) ?: return@quietly null, sizePx) } ?: return@execute
                icons.put(app.key, bitmap)
                main.post { quietly { done(bitmap) } }
            }
        }
    }

    fun cachedIcon(app: AppEntry): Bitmap? = icons.get(app.key)

    fun dropIcons() = icons.evictAll()

    private fun loadIcon(app: AppEntry): Drawable? {
        val component = ComponentName.unflattenFromString(app.component) ?: return null
        if (app.isMainUser) return context.packageManager.getActivityIcon(component)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
        return launcherApps?.resolveActivity(intent, userOf(app))?.getBadgedIcon(0)
    }

    private fun draw(d: Drawable, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return b
    }

    private fun watchChanges() {
        if (watching) return
        val service = launcherApps ?: return
        quietly {
            service.registerCallback(object : LauncherApps.Callback() {
                override fun onPackageRemoved(p: String?, u: UserHandle?) = changed(p)
                override fun onPackageAdded(p: String?, u: UserHandle?) = changed(p)
                override fun onPackageChanged(p: String?, u: UserHandle?) = changed(p)
                override fun onPackagesAvailable(p: Array<out String>?, u: UserHandle?, r: Boolean) = changed(null)
                override fun onPackagesUnavailable(p: Array<out String>?, u: UserHandle?, r: Boolean) = changed(null)
            }, main)
            watching = true
        }
    }

    private fun changed(packageName: String?) {
        quietly {
            if (packageName != null) {
                icons.snapshot().keys.filter { it.startsWith("$packageName/") }.forEach { icons.remove(it) }
            }
            main.removeCallbacks(refreshLater)
            main.postDelayed(refreshLater, 500)
        }
    }
}
