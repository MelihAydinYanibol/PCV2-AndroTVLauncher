package tv.pcv2.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import org.json.JSONObject
import tv.pcv2.launcher.core.Release
import tv.pcv2.launcher.core.Who
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Keeps the launcher up to date from its GitHub releases. Android itself refuses an
 * update that isn't signed with the same key. Main thread only, except where noted.
 *
 * Updating restarts the app, so by itself it only happens while nobody is signed in
 * and the remote hasn't been used for a minute. Android 12 and newer install without
 * asking; older versions need an admin to confirm.
 */
class Updater(private val app: App) {
    private class Ready(val version: String, val file: File)

    val installed: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
    var lastKey = SystemClock.elapsedRealtime()
    private var ready: Ready? = null
    private var busy = false
    private var nextCheck = 0L
    private var report: ((String) -> Unit)? = null

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            app.main.postDelayed(this, MINUTE)
        }
    }

    init {
        app.main.postDelayed(ticker, MINUTE)
        val results = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = installResult(i)
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(results, IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(results, IntentFilter(ACTION), PERMISSION, null)
    }

    private fun tick() {
        if (!app.store.autoUpdate || busy) return
        val now = SystemClock.elapsedRealtime()
        val update = ready
        if (now >= nextCheck) {
            find { }
        } else if (update != null && app.session.who is Who.Nobody && now - lastKey >= MINUTE &&
            silent
        ) {
            install(update)
        }
    }

    /** Android 12 and newer let an app update itself without asking. */
    val silent get() = Build.VERSION.SDK_INT >= 31 && app.packageManager.canRequestPackageInstalls()

    /** The version that is waiting to be installed. */
    val waiting: String? get() = ready?.version

    /** "Check now" in Admin: looks for an update and installs it. [report] may be called several times. */
    fun checkNow(report: (String) -> Unit) {
        this.report = report
        if (busy) return
        report(app.getString(R.string.update_checking))
        find { error ->
            val update = ready
            when {
                error != null -> report(app.getString(R.string.update_failed_check, (error.message ?: error.javaClass.simpleName).take(80)))
                update == null -> report(app.getString(R.string.update_none))
                !app.packageManager.canRequestPackageInstalls() -> {
                    report(app.getString(R.string.update_allow))
                    allowInstalling()
                }
                else -> {
                    report(app.getString(R.string.update_installing, update.version))
                    install(update)
                }
            }
        }
    }

    private fun allowInstalling() {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName))
        runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { app.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    /** Looks for a newer release and downloads it. */
    private fun find(done: (error: Throwable?) -> Unit) {
        busy = true
        app.io.execute {
            val result = runCatching { download() }.onFailure { Log.w("PCV2", "Update check failed", it) }
            app.main.post {
                busy = false
                ready = result.getOrNull()
                nextCheck = SystemClock.elapsedRealtime() + (if (result.isSuccess) 12 * 60 else 60) * MINUTE
                done(result.exceptionOrNull())
            }
        }
    }

    // ---- worker thread

    private fun download(): Ready? {
        val file = File(app.cacheDir, "update.apk")
        val json = open(LATEST).run { inputStream.use { it.readBytes() } }.decodeToString()
        val release = Release.parse(JSONObject(json))?.takeIf { Release.isNewer(it.version, installed) }
        if (release == null) {
            file.delete()
            return null
        }
        if (!file.exists() || sha256(file) != release.sha256) {
            open(release.apkUrl).inputStream.use { from ->
                file.outputStream().use { to ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("Update is too large")
                        to.write(buffer, 0, n)
                    }
                }
            }
            if (sha256(file) != release.sha256) {
                file.delete()
                throw IOException("Checksum doesn't match")
            }
        }
        val info = app.packageManager.getPackageArchiveInfo(file.path, 0)
        if (info?.packageName != app.packageName) throw IOException("Not this app")
        return Ready(release.version, file)
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", "PCV2-TV")
        if (responseCode != 200) throw IOException("HTTP $responseCode")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // ---- installing

    private fun install(update: Ready) {
        busy = true
        app.io.execute {
            val result = runCatching {
                val installer = app.packageManager.packageInstaller
                // Leftovers of earlier tries
                installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("app", 0, update.file.length()).use { out ->
                        update.file.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    s.commit(PendingIntent.getBroadcast(app, id, Intent(ACTION).setPackage(app.packageName), flags).intentSender)
                }
            }
            app.main.post { if (result.isFailure) failed(result.exceptionOrNull()?.message) }
        }
    }

    private fun installResult(i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> busy = false // normally the app has been restarted by now
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                busy = false
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                // Only an admin may see Android's install question
                if (ask != null && app.session.who is Who.Admin) runCatching { app.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                else ready = null
            }
            else -> failed(i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    /** Tries again after the next check. */
    private fun failed(message: String?) {
        busy = false
        ready = null
        report?.invoke(app.getString(R.string.update_failed, message.orEmpty().take(80)))
    }

    private companion object {
        const val LATEST = "https://api.github.com/repos/MelihAydinYanibol/PCV2-AndroTVLauncher/releases/latest"
        const val ACTION = "tv.pcv2.launcher.INSTALL_RESULT"
        const val PERMISSION = "tv.pcv2.launcher.INTERNAL"
        const val MINUTE = 60_000L
        const val MAX_BYTES = 30 * 1024 * 1024
    }
}

/** Brings the launcher and its guard back right after an update. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) c.app.session.showLauncher()
    }
}
