package tv.pcv2.launcher

import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import tv.pcv2.launcher.core.AppEntry
import tv.pcv2.launcher.core.Link
import tv.pcv2.launcher.core.Pin
import tv.pcv2.launcher.core.Rules
import tv.pcv2.launcher.core.User
import tv.pcv2.launcher.core.Verdict
import tv.pcv2.launcher.core.Who
import tv.pcv2.launcher.ui.Admin
import tv.pcv2.launcher.ui.ACCENT
import tv.pcv2.launcher.ui.HomeScreen
import tv.pcv2.launcher.ui.Look
import tv.pcv2.launcher.ui.PhoneScreen
import tv.pcv2.launcher.ui.ListScreen
import tv.pcv2.launcher.ui.PinScreen
import tv.pcv2.launcher.ui.choose
import tv.pcv2.launcher.ui.describe
import tv.pcv2.launcher.ui.digitOf
import tv.pcv2.launcher.ui.findShortcut
import tv.pcv2.launcher.ui.lockedScreen
import tv.pcv2.launcher.ui.pickerScreen

/** The only activity. Shows exactly one screen, chosen by who is signed in. */
class MainActivity : Activity() {
    private val session get() = app.session
    private val store get() = app.store

    private var shown: Any? = null // identifies the screen on display
    private var home: HomeScreen? = null
    private var allApps: List<AppEntry>? = null
    private var lastOpened: String? = null
    private var admin: Admin? = null
    private var onBack: (() -> Unit)? = null
    private var dialog: Dialog? = null
    private var showHidden = false
    private var localized: Resources? = null

    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            i.data?.schemeSpecificPart?.let { app.apps.forget(it) }
            loadApps()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(null)
        registerReceiver(packages, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        session.onChange = ::render
        render()
        loadApps()
    }

    override fun onDestroy() {
        unregisterReceiver(packages)
        if (session.onChange == ::render) session.onChange = null
        dialog?.dismiss()
        admin?.close()
        app.main.removeCallbacks(leaving)
        session.atHome = false
        super.onDestroy()
    }

    /** Texts in the language of whoever is signed in, not necessarily the TV's. */
    override fun getResources(): Resources = localized ?: super.getResources()

    /** The language and sounds of [user], or the TV's when nobody has been chosen. */
    private fun personalize(user: User?) {
        app.sounds.enabled = user?.sounds ?: (store.users.isEmpty() || store.users.any { it.sounds })
        val tag = user?.language.orEmpty()
        if (tag == Lang.tag) return
        Lang.tag = tag
        localized = null // so the next line starts from the TV's own language
        localized = if (tag.isEmpty()) null else Lang.of(this).resources
    }

    override fun onPause() {
        super.onPause()
        // The screensaver also pauses this screen, and its announcement may come a little later
        app.main.postDelayed(leaving, 1500)
    }

    private val leaving = Runnable { if (!session.dreaming) session.atHome = false }

    override fun onResume() {
        super.onResume()
        app.main.removeCallbacks(leaving)
        if (!session.atHome) app.updater.lastKey = SystemClock.elapsedRealtime() // back from an app
        session.atHome = true
        session.foreground = null
        render()
        window.decorView.postDelayed({ GuardService.instance?.uncover() }, 450)
    }

    override fun onStop() {
        super.onStop()
        // Always start again at the user selection, not at a half-entered PIN
        if (session.who is Who.Nobody) shown = null
    }

    override fun onUserInteraction() {
        app.updater.lastKey = SystemClock.elapsedRealtime()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if ((content as? PinScreen)?.back() == true) return
        onBack?.invoke() // this is the home screen: never leave it
    }

    private var content: View? = null
    private var pickerUpdate: String? = null // the waiting version the user selection knows about
    private var pickerGuard = false // whether the guard was running when it was drawn
    private var tint = 0
    private var shortcutsFrom = 0L

    fun show(view: View, back: (() -> Unit)? = null) {
        // One digit too many after a PIN must not press something on the next screen
        if (content is PinScreen && view !is PinScreen) shortcutsFrom = SystemClock.uptimeMillis() + 500
        onBack = back
        content = view
        val color = (session.who as? Who.Member)?.user?.color ?: ACCENT
        if (color != tint) {
            tint = color
            window.setBackgroundDrawable(Look.background(color))
        }
        setContentView(view)
        Look.enter(view)
    }

    /** Redraws everything after switching between Modern and Classic. */
    fun lookChanged() {
        Look.modern = store.modernLook
        tint = 0
    }

    /** 1-9 press the item with that number, 0 is back / switch user / admin. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val digit = digitOf(e)
        val screen = content
        if (digit == null || screen == null || screen is PinScreen) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && SystemClock.uptimeMillis() >= shortcutsFrom) {
            val target = screen.findShortcut(digit)
            if (target != null) {
                target.requestFocus()
                target.performClick()
            } else if (digit == 0) onBack?.invoke()
        }
        return true
    }

    /** Dialogs go through here so that turning the TV off always closes them. */
    fun open(d: Dialog) {
        dialog?.dismiss()
        dialog = d
        d.show()
    }

    // ---- choosing the screen

    private fun render() {
        if (isDestroyed) return
        val who = session.who
        val verdict = session.verdict()
        val key: Any = when {
            store.adminPin.isEmpty() -> "setup"
            who is Who.Nobody -> "picker"
            who is Who.Admin -> "admin"
            verdict?.allowed == false -> listOf("locked", verdict.reason, verdict.message)
            else -> "home:" + (who as Who.Member).user.id
        }
        if (key != shown) {
            shown = key
            home = null
            admin?.close()
            admin = null
            dialog?.dismiss()
            personalize((who as? Who.Member)?.let { store.user(it.user.id) })
            when {
                key == "setup" -> choosePin(getString(R.string.welcome), getString(R.string.choose_admin_pin), Pin.ADMIN_LENGTH, null) {
                    store.adminPin = it
                    session.loginAdmin()
                }
                key == "picker" -> showPicker()
                key == "admin" -> admin = Admin(this).also { it.main() }
                verdict?.allowed == false -> showLocked(verdict)
                else -> showHome((who as Who.Member).user)
            }
        } else if (key == "picker" && (pickerUpdate != app.updater.waiting || pickerGuard != (GuardService.instance != null)) && content !is PinScreen && content !is PhoneScreen) {
            showPicker() // an update has arrived, or the guard has started, meanwhile
        }
        home?.let { updateStatus(it, verdict) }
    }

    private fun showPicker() {
        silence()
        personalize(null)
        pickerGuard = GuardService.instance != null
        val warning = if (!pickerGuard && store.users.any { it.kid }) getString(R.string.guard_off_picker) else null
        // Where Android won't update silently, an admin has to do it
        pickerUpdate = app.updater.waiting
        val update = pickerUpdate?.takeIf { !app.updater.silent }
        val admin = getString(R.string.admin) + if (update == null) "" else " · " + getString(R.string.update_waiting, update)
        show(pickerScreen(this, store.users, warning, admin, ::askPin, ::askPhone) {
            enterPin(getString(R.string.admin), "admin", Pin.ADMIN_LENGTH, { store.adminPin }) { session.loginAdmin() }
        })
    }

    private fun askPin(user: User) {
        personalize(user)
        app.sounds.click()
        if (user.pinHash.isEmpty()) signIn(user)
        else enterPin(user.name, user.id, Pin.USER_LENGTH, { user.pinHash }, user) { signIn(user) }
    }

    private fun askPhone() = show(PhoneScreen(this, getString(R.string.phone_login), null, ::showPicker, ::describe) { id ->
        val user = store.user(id)?.takeIf { it.phone }
        if (user == null) getString(R.string.phone_unknown) else { signIn(user); null }
    }, ::showPicker)

    private fun signIn(user: User) {
        // Without the guard nothing could stop an app when time is up
        if (user.kid && GuardService.instance == null && !GuardService.tryEnable(this)) {
            Toast.makeText(this, R.string.guard_off_kid, Toast.LENGTH_LONG).show()
            showPicker()
        } else session.login(user)
    }

    private fun showLocked(v: Verdict) {
        silence()
        val (title, text) = when (v.reason) {
            "lockdown" -> R.string.lockdown_title to R.string.lockdown_text
            "disabled" -> R.string.disabled_title to R.string.disabled_text
            else -> R.string.time_up_title to R.string.time_up_text
        }
        val icon = if (v.reason == "lockdown") "🌙" else if (v.reason == "disabled") "⏸️" else "⏰"
        show(lockedScreen(this, icon, getString(title), v.message.ifEmpty { getString(text) }, { session.syncNow() }, { session.logout() }))
    }

    // ---- PINs

    fun enterPin(title: String, id: String, length: Int, hash: () -> String, user: User? = null, onOk: () -> Unit) {
        lateinit var screen: PinScreen
        fun waitText(): String? {
            val ms = store.lockedUntil(id) - System.currentTimeMillis()
            return if (ms > 0) getString(R.string.pin_locked, (ms / 1000 + 1).toInt()) else null
        }
        screen = PinScreen(this, title, getString(R.string.enter_pin), length, user) { pin ->
            val wait = waitText()
            if (wait != null) screen.retry(wait) else app.io.execute {
                val ok = Pin.matches(pin, hash())
                runOnUiThread {
                    if (!screen.isAttachedToWindow) return@runOnUiThread // TV was turned off meanwhile
                    if (ok) {
                        store.clearFailures(id)
                        onOk()
                    } else {
                        store.recordFailure(id)
                        screen.retry(waitText() ?: getString(R.string.pin_wrong))
                    }
                }
            }
        }
        show(screen, ::showPicker)
        waitText()?.let { screen.retry(it) }
    }

    /** Asks for a new PIN twice and returns its hash. */
    fun choosePin(title: String, prompt: String, length: Int, back: (() -> Unit)?, onHash: (String) -> Unit) {
        fun first(message: String) {
            show(PinScreen(this, title, message, length) { one ->
                lateinit var again: PinScreen
                again = PinScreen(this, title, getString(R.string.repeat_pin), length) { two ->
                    if (one != two) first(getString(R.string.pins_differ)) else app.io.execute {
                        val hash = Pin.hash(one)
                        runOnUiThread { if (again.isAttachedToWindow) onHash(hash) }
                    }
                }
                show(again, back)
            }, back)
        }
        first(prompt)
    }

    // ---- home

    private fun showHome(user: User) {
        val h = HomeScreen(this, user, { showOptions(user.id) }) { session.logout() }
        home = h
        lastOpened = null
        showHidden = false
        show(h)
        fillApps()
    }

    /** What users set for themselves. */
    private fun showOptions(id: String, focus: Int = 0) {
        val user = store.user(id) ?: return
        home = null
        fun language(tag: String) = if (tag.isEmpty()) getString(R.string.language_tv) else if (tag == "tr") "Türkçe" else "English"
        fun update(row: Int, new: User) {
            store.save(new)
            personalize(new)
            showOptions(id, row)
        }
        val page = ListScreen(this, getString(R.string.options), user.name)
        page.item(getString(R.string.sounds), getString(if (user.sounds) R.string.on else R.string.off)) {
            update(0, user.copy(sounds = !user.sounds))
            app.sounds.click() // heard when they have just been turned on
        }
        page.item(getString(R.string.language), language(user.language)) {
            choose(getString(R.string.language), Lang.CHOICES.map(::language)) { i -> update(1, user.copy(language = Lang.CHOICES[i])) }
        }
        show(page) { showHome(user) }
        page.post { page.focusRow(focus) }
    }

    /** OK was held on an app. */
    private fun appMenu(a: AppEntry, neighbour: String?) {
        val user = (session.who as? Who.Member)?.let { store.user(it.user.id) } ?: return
        val pinned = a.pkg in user.pinned
        val hidden = a.pkg in user.hidden
        val pin = getString(if (pinned) R.string.app_unpin else R.string.app_pin)
        val hide = getString(if (hidden) R.string.app_unhide else R.string.app_hide)
        choose(a.label, if (hidden) listOf(hide) else listOf(pin, hide)) { i ->
            if (hidden || i == 1) {
                store.save(user.copy(hidden = if (hidden) user.hidden - a.pkg else user.hidden + a.pkg, pinned = user.pinned - a.pkg))
                lastOpened = if (hidden) a.pkg else neighbour
                if (!hidden) Toast.makeText(this, getString(R.string.app_hidden, a.label), Toast.LENGTH_SHORT).show()
            } else {
                store.save(user.copy(pinned = if (pinned) user.pinned - a.pkg else user.pinned + a.pkg))
                lastOpened = a.pkg
            }
            fillApps()
        }
    }

    fun loadApps(then: (() -> Unit)? = null) {
        app.io.execute {
            val list = app.apps.load()
            runOnUiThread {
                allApps = list
                GuardService.instance?.refreshPackages()
                fillApps()
                then?.invoke()
            }
        }
    }

    fun installedApps(): List<AppEntry> = allApps.orEmpty()

    private fun fillApps() {
        val h = home ?: return
        val list = allApps ?: return
        val id = (session.who as? Who.Member)?.user?.id ?: return
        val user = store.user(id) ?: return
        val visible = list.filter { if (user.kid) it.pkg in user.allowedApps && it.pkg !in Rules.SETTINGS else true }
        val shownApps = if (user.kid || visible.any { it.pkg in Rules.SETTINGS }) visible else visible + settingsEntry()
        h.apps(
            shownApps, user.pinned, user.hidden, showHidden, app.apps,
            getString(if (user.kid) R.string.no_apps_kid else R.string.no_apps),
            onOpen = ::openApp,
            onMenu = { a ->
                // Once hidden, the remote moves to the app next to it
                val row = shownApps.filter { it.pkg !in user.hidden }.sortedBy { it.pkg !in user.pinned }
                val i = row.indexOf(a)
                appMenu(a, (row.getOrNull(i + 1) ?: row.getOrNull(i - 1))?.pkg)
            },
            onToggleHidden = {
                showHidden = !showHidden
                lastOpened = HomeScreen.HIDDEN
                fillApps()
            },
            focusPkg = lastOpened,
            needArt = { a, done -> app.io.execute { val art = app.apps.loadArt(a); runOnUiThread { done(art) } } },
        )
    }

    /** Android TV hides Settings from launchers, so add it by hand. */
    private fun settingsEntry(): List<AppEntry> {
        val c = Intent(Settings.ACTION_SETTINGS).resolveActivity(packageManager) ?: return emptyList()
        return listOf(AppEntry(c.packageName, getString(R.string.tv_settings), c))
    }

    private fun openApp(a: AppEntry) {
        if (session.appRemaining(a.pkg) == 0L) {
            Toast.makeText(this, R.string.app_time_up, Toast.LENGTH_SHORT).show()
            return
        }
        lastOpened = a.pkg
        app.sounds.open()
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setComponent(a.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.cannot_open, a.label), Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateStatus(h: HomeScreen, v: Verdict?) {
        if (v == null) return h.status(null, null, false, null)
        val left = v.remaining
        val time = if (left == null) getString(R.string.no_limit_today) else getString(R.string.time_left, duration(left))
        val note = when {
            session.link == Link.OK -> null
            v.fromServer -> getString(R.string.offline_counting)
            else -> getString(R.string.offline_limit)
        }
        val total = (left ?: 0) + (session.kid()?.let { store.used(it.id, store.today()) } ?: 0)
        h.status(time, if (left == null) null else left / maxOf(1f, total.toFloat()), left != null && left <= 300, note)
    }

    private fun duration(sec: Long): String {
        val m = (sec + 59) / 60
        return if (m >= 60) getString(R.string.hours_minutes, m / 60, m % 60) else getString(R.string.minutes, m)
    }

    /** Pauses music or video still playing in the background. */
    private fun silence() {
        val am = getSystemService(AudioManager::class.java)
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener { }
            .build()
        am.requestAudioFocus(req)
        am.abandonAudioFocusRequest(req)
    }
}
