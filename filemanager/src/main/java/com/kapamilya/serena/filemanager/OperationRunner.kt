package com.kapamilya.serena.filemanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.kapamilya.serena.filemanager.core.Control
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.Failure
import com.kapamilya.serena.filemanager.core.FileBackend
import com.kapamilya.serena.filemanager.core.FileNames
import com.kapamilya.serena.filemanager.core.FileWork
import com.kapamilya.serena.filemanager.core.Journal
import com.kapamilya.serena.filemanager.core.Progress
import com.kapamilya.serena.filemanager.core.Reason
import com.kapamilya.serena.filemanager.core.WorkResult
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executors

enum class WorkKind { COPY, MOVE, TRASH, RESTORE, PURGE }

/** One piece of work on files. It lives outside the screen, so it goes on when the screen is left. */
class Job(val kind: WorkKind, val names: List<String>, val dest: Entry?, val focusAfter: String?) {
    @Volatile var progress = Progress()
    val control = object : Control() { override fun onProgress(p: Progress) { progress = p } }
    val startedAt: Long = SystemClock.elapsedRealtime()
    var result: WorkResult? = null
}

/** Runs one job at a time and keeps its result until a screen has told it. All fields are for the main thread. */
object OperationRunner {
    private const val TAG = "KapamilyaFiles"
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    var job: Job? = null
        private set
    /** Finished, but not told yet. */
    var untold: Job? = null
    /** Set while a screen is in front. */
    var onFinished: ((Job) -> Unit)? = null

    /** What was picked up with Copy or Move and waits for a target folder. */
    class Carried(val move: Boolean, val items: List<Entry>)
    var carried: Carried? = null

    fun start(context: Context, next: Job, work: (FileWork) -> WorkResult): Boolean {
        if (job != null) return false
        val app = context.applicationContext
        job = next
        val lock = (app.getSystemService(PowerManager::class.java))
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kapamilya:files").apply { setReferenceCounted(false) }
        // Short jobs are over before a notification would make sense.
        main.postDelayed({ if (job === next && onFinished != null) OperationService.start(app) }, 800)
        worker.execute {
            lock.acquire(60 * 60 * 1000L)
            val result = try {
                work(FileWork(next.control, Leftovers(app)))
            } catch (e: Throwable) {
                Log.e(TAG, "work failed: ${e.javaClass.simpleName}")
                WorkResult().apply { failures.add(Failure(next.names.firstOrNull().orEmpty(),
                    Reason.OTHER)) }
            }
            try { tellMediaStore(app, result) } catch (e: Exception) { Log.w(TAG, "media scan: ${e.javaClass.simpleName}") }
            if (lock.isHeld) lock.release()
            main.post {
                next.result = result
                job = null
                OperationService.stop()
                val tell = onFinished
                if (tell != null) tell(next) else {
                    untold = next
                    android.widget.Toast.makeText(app, Texts(app).result(next).first, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        return true
    }

    /** Lets the gallery and music apps see new files at once. */
    private fun tellMediaStore(app: Context, result: WorkResult) {
        val paths = ArrayList<String>()
        for (e in result.made) {
            val b = e.backend as? FileBackend ?: continue
            if (FileWork.isTrash(e)) continue
            b.file(e).walkTopDown().filter { it.isFile }.take(2000 - paths.size.coerceAtMost(2000)).forEach { paths.add(it.path) }
        }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(app, paths.toTypedArray(), null, null)
    }

    /** Removes half-made copies that an earlier run could not clean up because the app was killed. */
    fun cleanLeftovers(context: Context) {
        val app = context.applicationContext
        if (job == null) worker.execute { Leftovers(app).clean() }
    }

    private class Leftovers(app: Context) : Journal {
        private val prefs = app.getSharedPreferences("leftovers", Context.MODE_PRIVATE)
        private fun paths() = prefs.getStringSet("paths", emptySet()).orEmpty()
        override fun started(temp: Entry) { if (temp.backend is FileBackend) prefs.edit().putStringSet("paths", paths() + temp.id).commit() }
        override fun finished(temp: Entry) { if (temp.id in paths()) prefs.edit().putStringSet("paths", paths() - temp.id).commit() }

        fun clean() {
            for (p in paths()) {
                val f = File(p)
                try {
                    if (FileNames.isTemp(f.name) && f.exists()) Files.walkFileTree(f.toPath(), object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
                        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { Files.delete(dir); return FileVisitResult.CONTINUE }
                    })
                    // A storage that is not there right now (SD card taken out) is tried again next time.
                    if (f.parentFile?.exists() == true) prefs.edit().putStringSet("paths", paths() - p).commit()
                } catch (e: IOException) { Log.w(TAG, "leftover stays: ${e.javaClass.simpleName}") }
            }
        }
    }
}

/** Keeps long work alive while another app is in front, and shows how far it is. */
class OperationService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val job = OperationRunner.job ?: return
            getSystemService(NotificationManager::class.java).notify(ID, notification(job))
            main.postDelayed(this, 2000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_work), NotificationManager.IMPORTANCE_LOW))
        val n = notification(OperationRunner.job)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, n)
        } catch (e: Exception) { Log.w("KapamilyaFiles", "no foreground: ${e.javaClass.simpleName}") }
        running = this
        if (OperationRunner.job == null) finish() else main.postDelayed(tick, 1000)
        return START_NOT_STICKY
    }

    private fun notification(job: Job?): Notification {
        val texts = Texts(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_folder)
            .setContentTitle(if (job == null) getString(R.string.app_name) else texts.working(job))
            .setProgress(100, job?.progress?.percent ?: 0, false)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }

    /** Android 15 and later give this kind of service six hours; then it must end. The copying itself goes on. */
    override fun onTimeout(startId: Int, fgsType: Int) = finish()

    private fun finish() {
        main.removeCallbacks(tick)
        running = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { main.removeCallbacks(tick); if (running === this) running = null; super.onDestroy() }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "work"
        private var running: OperationService? = null

        fun start(c: Context) = try { c.startForegroundService(Intent(c, OperationService::class.java)) } catch (e: Exception) {
            Log.w("KapamilyaFiles", "service not started: ${e.javaClass.simpleName}")
        }
        /** When the service was asked for but has not begun, it sees by itself that there is no job left. */
        fun stop() { running?.finish() }
    }
}
