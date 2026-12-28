package tv.pcv2.launcher

import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import tv.pcv2.launcher.core.Budget
import tv.pcv2.launcher.core.Link
import tv.pcv2.launcher.core.Pcv2Client
import tv.pcv2.launcher.core.Rules
import tv.pcv2.launcher.core.ServerState
import tv.pcv2.launcher.core.User
import tv.pcv2.launcher.core.Verdict
import tv.pcv2.launcher.core.Who
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Who is watching, and how much time they have left. Kept in memory only: if the
 * app is ever restarted, the TV asks again instead of guessing. Main thread only.
 */
class Session(private val app: App) {
    var who: Who = Who.Nobody
        private set
    var link: Link = if (app.store.serverUrl.isEmpty()) Link.NOT_SET else Link.OFFLINE
        private set
    /** The other app in front, or null while this launcher is. Set by [GuardService]. */
    var foreground: String? = null
    var dreaming = false
    /** This launcher is on screen (or was, when the screensaver started). */
    var atHome = false
    /** Called when who / time / connection may have changed, about once a second. */
    var onChange: (() -> Unit)? = null

    private val store get() = app.store
    private val net = Executors.newSingleThreadExecutor()
    private var screenOn = app.getSystemService(PowerManager::class.java).isInteractive
    private var lastTick = SystemClock.elapsedRealtime()
    private var carryMs = 0L
    private var ticks = 0
    private var syncing = false
    private var syncAgain = false
    private var warnedAt = Long.MAX_VALUE
    // This sign-in, as told to PCV2
    private var sitting = ""
    private var signedInAt = 0L
    private var watchedMs = 0L
    private var toldWatching = false

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            app.main.postDelayed(this, 1000)
        }
    }

    init {
        if (screenOn) app.main.post(ticker)
    }

    fun login(user: User) {
        begin(Who.Member(user))
        carryMs = 0
        warnedAt = Long.MAX_VALUE
        if (user.kid) sync(user, true)
        changed()
    }

    fun loginAdmin() {
        begin(Who.Admin)
        store.trustClock()
        changed()
    }

    fun logout() {
        val kid = kid()
        who = Who.Nobody
        store.persistUsage()
        if (kid != null) sync(kid, false)
        tellPresence()
        changed()
    }

    private fun begin(new: Who) {
        who = new
        sitting = UUID.randomUUID().toString()
        signedInAt = SystemClock.elapsedRealtime()
        watchedMs = 0
        app.updater.lastKey = signedInAt
        tellPresence()
    }

    private fun watching() = who !is Who.Nobody && !dreaming && foreground != null

    /** Tells PCV2 who is signed in, for its Home Assistant sensors. */
    private fun tellPresence() {
        if (store.serverUrl.isEmpty()) return
        val user = (who as? Who.Member)?.user
        toldWatching = watching()
        val body = JSONObject().put("device", store.deviceName)
        if (who !is Who.Nobody) body.put("session", sitting)
            .put("user", user?.name ?: "Admin")
            .put("pcv2_user", if (user?.kid == true) user.pcv2User else JSONObject.NULL)
            .put("seconds", (SystemClock.elapsedRealtime() - signedInAt) / 1000)
            .put("watched", watchedMs / 1000)
            .put("watching", toldWatching)
        val client = Pcv2Client(store.serverUrl, store.token)
        net.execute { client.presence(body) }
    }

    fun kid(): User? = (who as? Who.Member)?.user?.takeIf { it.kid }

    /** Null when no kid is signed in. */
    fun verdict(): Verdict? {
        val kid = kid() ?: return null
        val day = store.today()
        return Budget.verdict(day, System.currentTimeMillis() / 1000, store.used(kid.id, day), store.serverState(kid.id), kid.offlineMinutes)
    }

    fun appRemaining(pkg: String): Long? {
        val kid = kid() ?: return null
        val day = store.today()
        return Budget.appRemaining(day, pkg, store.used(kid.id, day, pkg), store.serverState(kid.id))
    }

    /** The launcher shows the user selection again as soon as the TV is turned off. */
    fun onScreenOff() {
        screenOn = false
        dreaming = false
        app.main.removeCallbacks(ticker)
        logout()
        showLauncher()
    }

    fun onScreenOn() {
        if (screenOn) return
        screenOn = true
        lastTick = SystemClock.elapsedRealtime()
        app.main.removeCallbacks(ticker)
        app.main.post(ticker)
        showLauncher()
    }

    fun showLauncher() {
        val from = GuardService.instance ?: app
        runCatching {
            from.startActivity(
                Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
        }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val dt = (now - lastTick).coerceIn(0, 5000)
        lastTick = now
        ticks++
        GuardService.instance?.check()

        // Someone switched the guard off: put it back (needs the adb permission)
        if (ticks % 10 == 0 && GuardService.instance == null) GuardService.tryEnable(app)

        if (watching()) watchedMs += dt
        if (who !is Who.Nobody) {
            if (toldWatching != watching() || ticks % PRESENCE_SECONDS == 0) tellPresence()
            val idle = store.idleMinutes * 60_000L
            if (idle > 0 && atHome && now - app.updater.lastKey >= idle) return logout()
        }

        val kid = kid()
        if (kid != null) {
            if (!dreaming && verdict()!!.allowed) {
                // Only an open app uses up time, not this home screen. If the guard
                // can't tell which one it is, count to be safe.
                val open = foreground?.takeIf { it != Rules.SELF }
                if (open != null || GuardService.instance == null) carryMs += dt
                if (carryMs >= 1000) {
                    store.addUsage(kid.id, store.today(), open, carryMs / 1000)
                    carryMs %= 1000
                }
                warn(verdict()!!)
            }
            if (ticks % 15 == 0) store.persistUsage()
            if (ticks % SYNC_SECONDS == 0) sync(kid, true)
        } else if (ticks % 300 == 0) {
            // Deliver what could not be sent while the server was away
            store.users.filter { it.kid && store.hasUnsent(it.id) }.forEach { sync(it, false) }
        }
        onChange?.invoke()
    }

    private fun warn(v: Verdict) {
        val left = v.remaining ?: return
        for (t in WARNINGS) {
            if (left <= t && warnedAt > t && left > 0) {
                warnedAt = t
                val minutes = ((left + 59) / 60).toInt()
                GuardService.instance?.banner(Lang.of(app).resources.getQuantityString(R.plurals.minutes_left_warning, minutes, minutes))
                return
            }
        }
        // Extra time was granted: warn again next time
        if (left > WARNINGS.last()) warnedAt = Long.MAX_VALUE
    }

    fun syncNow() {
        kid()?.let { sync(it, true) }
    }

    private fun sync(user: User, active: Boolean) {
        if (store.serverUrl.isEmpty()) {
            link = Link.NOT_SET
            return
        }
        if (syncing && active) { // one at a time; the newest numbers go next
            syncAgain = true
            return
        }
        syncing = true
        val day = store.today()
        val days = store.unsent(user.id, day)
        val body = JSONObject()
            .put("device", store.deviceName)
            .put("user", user.pcv2User)
            .put("date", day)
            .put("time", OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString())
            .put("active", active)
            .put("app", if (active) foreground ?: JSONObject.NULL else JSONObject.NULL)
            .put("usage", JSONObject(days))
        val client = Pcv2Client(store.serverUrl, store.token)
        net.execute {
            val reply = client.sync(body)
            val state = reply.data?.let { runCatching { ServerState.fromReply(it, day, days.getValue(day)) }.getOrNull() }
            app.main.post {
                syncing = false
                link = if (reply.link == Link.OK && state == null) Link.ERROR else reply.link
                // The user may have been deleted while the request was on its way
                if (state != null && store.user(user.id) != null) {
                    store.markSent(user.id, days, state)
                    if (reply.data.optString("server_date") == java.time.LocalDate.now().toString()) store.trustClock()
                }
                changed()
                if (syncAgain) {
                    syncAgain = false
                    syncNow()
                }
            }
        }
    }

    private fun changed() {
        GuardService.instance?.check()
        onChange?.invoke()
    }

    private companion object {
        const val SYNC_SECONDS = 30
        const val PRESENCE_SECONDS = 60
        val WARNINGS = longArrayOf(60, 300)
    }
}
