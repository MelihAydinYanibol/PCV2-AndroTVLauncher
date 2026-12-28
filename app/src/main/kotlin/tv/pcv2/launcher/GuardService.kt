package tv.pcv2.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import tv.pcv2.launcher.core.Decision
import tv.pcv2.launcher.core.Rules
import tv.pcv2.launcher.core.Who
import tv.pcv2.launcher.ui.ACCENT
import tv.pcv2.launcher.ui.Look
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
    private var cover: View? = null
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
        val pkg = front()
        if (pkg in Rules.SETTINGS || pkg in stockHomes) {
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
        if (pkg !in keyboards && !Rules.isOverlay(pkg)) session.foreground = pkg.takeIf { it != packageName }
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
        if (decision == Decision.STOCK_HOME || decision == Decision.NOBODY) cover()
        session.showLauncher()
        when (decision) {
            Decision.APP_NOT_ALLOWED -> banner(Lang.of(this).getString(R.string.app_not_allowed))
            Decision.APP_TIME_UP -> banner(Lang.of(this).getString(R.string.app_time_up))
            else -> Unit
        }
    }

    /**
     * The TV's own home screen outranks this app, so Android would always show it first.
     * Taking the Home key before Android does avoids that.
     */
    override fun onKeyEvent(e: KeyEvent): Boolean {
        val session = app.session
        if (app.store.adminPin.isEmpty() || session.dreaming) return false
        val nobody = session.who is Who.Nobody
        when (e.keyCode) {
            KeyEvent.KEYCODE_HOME -> {
                if (!nobody && !app.store.replaceHome) return false
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) session.showLauncher()
                return true
            }
            // The Assistant is for people who are signed in
            KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_SEARCH -> return nobody
        }
        return false
    }

    /** Hides the TV's own home screen until this launcher is drawn. */
    private fun cover() {
        if (cover != null) return
        val v = View(this).apply { background = Look.background(ACCENT) }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        )
        runCatching { getSystemService(WindowManager::class.java).addView(v, lp); cover = v }
        app.main.postDelayed({ if (cover === v) uncover() }, 3000)
    }

    fun uncover() {
        cover?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        cover = null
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
