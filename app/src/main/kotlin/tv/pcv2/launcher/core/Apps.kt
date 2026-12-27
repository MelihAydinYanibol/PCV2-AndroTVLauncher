package tv.pcv2.launcher.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import java.util.concurrent.ConcurrentHashMap

class AppEntry(val pkg: String, val label: String, val component: ComponentName)

/** Installed apps that can be opened. The list and the pictures are kept in memory. */
class Apps(private val context: Context) {
    class Art(val drawable: Drawable, val banner: Boolean)

    private val art = ConcurrentHashMap<String, Art>()

    /** Slow; call off the main thread. */
    fun load(): List<AppEntry> {
        val pm = context.packageManager
        val found = LinkedHashMap<String, AppEntry>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            for (r in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                val a = r.activityInfo
                if (a.packageName == context.packageName || a.packageName in found) continue
                found[a.packageName] = AppEntry(a.packageName, r.loadLabel(pm).toString(), ComponentName(a.packageName, a.name))
            }
        }
        art.keys.retainAll(found.keys)
        return found.values.sortedBy { it.label.lowercase() }
    }

    fun cachedArt(pkg: String): Art? = art[pkg]

    /** Slow; call off the main thread. */
    fun loadArt(app: AppEntry): Art? = art[app.pkg] ?: runCatching {
        val pm = context.packageManager
        val banner = pm.getActivityBanner(app.component) ?: pm.getApplicationBanner(app.pkg)
        Art(banner ?: pm.getActivityIcon(app.component), banner != null).also { art[app.pkg] = it }
    }.getOrNull()

    fun forget(pkg: String) = art.remove(pkg)

    fun stockHomes(): Set<String> = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        .map { it.activityInfo.packageName }
        .filterTo(HashSet()) { it != context.packageName && it !in Rules.SETTINGS }
}
