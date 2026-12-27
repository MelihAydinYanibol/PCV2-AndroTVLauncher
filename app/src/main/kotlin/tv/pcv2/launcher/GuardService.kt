package tv.pcv2.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import tv.pcv2.launcher.core.Decision
import tv.pcv2.launcher.core.Rules
import tv.pcv2.launcher.core.Who
import tv.pcv2.launcher.ui.bannerView

/**
 * Watches which app is in front and brings the launcher back when that app isn't
 * allowed. An accessibility service is the only way a normal app can do this on a
 * TV; it reads the package name of the front window and nothing else.
 */
class GuardService : AccessibilityService() {
    private var lastEventPkg: String? = null
    private var lastBounce = 0L
    private var keyboards = emptySet<String>()
    private var stockHomes = emptySet<String>()
    private var banner: View? = null
    private val delayedCheck = Runnable { check() }

    override fun onServiceConnected() {
        instance = this
        refreshPackages()
        app.session.onChange?.invoke()
        // Right after boot nobody is signed in yet: cover whatever is on screen
        if (app.session.who is Who.Nobody) app.session.showLauncher()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            e.packageName?.let { lastEventPkg = it.toString() }
        }
        if (front() in Rules.SETTINGS) {
            check()
        } else {
            // A short wait lets the "screensaver started" broadcast arrive first
            app.main.removeCallbacks(delayedCheck)
            app.main.postDelayed(delayedCheck, 250)
        }
    }

    private fun front(): String? = rootInActiveWindow?.packageName?.toString() ?: lastEventPkg

    fun refreshPackages() {
        keyboards = getSystemService(InputMethodManager::class.java).inputMethodList.mapTo(HashSet()) { it.packageName }
        stockHomes = app.apps.stockHomes()
    }

    fun check() {
        val pkg = front() ?: return
        val session = app.session
        if (pkg !in keyboards) session.foreground = pkg.takeIf { it != packageName }
        if (session.dreaming || app.store.adminPin.isEmpty()) return // screensaver, or not set up yet
        val decision = Rules.decide(
            who = session.who,
            pkg = pkg,
            keyboards = keyboards,
            stockHomes = if (app.store.replaceHome) stockHomes else emptySet(),
            timeAllowed = session.verdict()?.allowed ?: true,
            appRemaining = session.appRemaining(pkg),
        )
        if (decision == Decision.ALLOW) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBounce < 700) return
        lastBounce = now
        session.showLauncher()
        when (decision) {
            Decision.APP_NOT_ALLOWED -> banner(getString(R.string.app_not_allowed))
            Decision.APP_TIME_UP -> banner(getString(R.string.app_time_up))
            else -> Unit
        }
    }

    /** A short message on top of any app. */
    fun banner(text: String) {
        val wm = getSystemService(WindowManager::class.java)
        hideBanner()
        val v = bannerView(this, text)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 48 }
        runCatching { wm.addView(v, lp); banner = v }
        app.main.postDelayed({ if (banner === v) hideBanner() }, 6000)
    }

    private fun hideBanner() {
        banner?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        banner = null
    }

    companion object {
        /** Non-null while the guard is switched on and running. */
        var instance: GuardService? = null
            private set

        /**
         * Switches the guard on by itself. Works only after
         * `adb shell pm grant tv.pcv2.launcher android.permission.WRITE_SECURE_SETTINGS`.
         */
        fun tryEnable(context: Context): Boolean = runCatching {
            val me = ComponentName(context, GuardService::class.java)
            val cr = context.contentResolver
            val now = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val list = now.split(':').filter { it.isNotEmpty() }
            if (list.none { ComponentName.unflattenFromString(it) == me }) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + me.flattenToString()).joinToString(":"))
            }
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }.isSuccess
    }
}
