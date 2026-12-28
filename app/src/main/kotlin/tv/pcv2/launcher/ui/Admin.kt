package tv.pcv2.launcher.ui

import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import tv.pcv2.launcher.GuardService
import tv.pcv2.launcher.MainActivity
import tv.pcv2.launcher.R
import tv.pcv2.launcher.app
import tv.pcv2.launcher.core.Avatars
import tv.pcv2.launcher.core.Link
import tv.pcv2.launcher.core.Pcv2Client
import tv.pcv2.launcher.core.PhotoServer
import tv.pcv2.launcher.core.Pin
import tv.pcv2.launcher.core.Rules
import tv.pcv2.launcher.core.UNLIMITED
import tv.pcv2.launcher.core.User
import java.util.UUID

private fun dialog(a: MainActivity) = AlertDialog.Builder(a, if (Look.modern) R.style.Dialog else 0)

/** A list to pick from, also with the number keys. */
fun MainActivity.choose(title: String, options: List<String>, onPick: (Int) -> Unit) {
    val pick = { i: Int -> app.sounds.click(); onPick(i) }
    val d = dialog(this).setTitle(title)
        .setItems(options.mapIndexed { i, o -> numbered(i + 1, o) }.toTypedArray()) { _, i -> pick(i) }.create()
    d.setOnKeyListener { _, _, e ->
        val i = (digitOf(e) ?: return@setOnKeyListener false) - 1
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            if (i == -1) d.dismiss() else if (i in options.indices) { d.dismiss(); pick(i) }
        }
        true
    }
    open(d)
}

/** The admin pages. Every change is saved at once. */
class Admin(private val a: MainActivity) : AutoCloseable {
    private val store = a.app.store
    private var row = 0
    private var photos: PhotoServer? = null

    /** Stops receiving photos. */
    override fun close() {
        photos?.close()
        photos = null
    }

    private fun s(id: Int, vararg args: Any) = a.getString(id, *args)

    private fun page(title: String, subtitle: String?, back: () -> Unit, focus: Int = 0, build: ListScreen.() -> Unit): Unit {
        close()
        val p = ListScreen(a, title, subtitle)
        p.build()
        a.show(p, back)
        p.post { p.focusRow(focus) }
    }

    // ---- main page
    fun main(focus: Int = 0): Unit = page(s(R.string.admin), null, { a.app.session.logout() }, focus) {
        section(s(R.string.users))
        store.users.forEachIndexed { i, u ->
            item(u.name, s(if (u.kid) R.string.kid_account else R.string.adult_account)) { row = i; user(u.id) }
        }
        val n = store.users.size
        item(s(R.string.add_user), "+") { row = n; addUser() }

        section(s(R.string.pcv2_server))
        item(s(R.string.server_url), store.serverUrl.ifEmpty { s(R.string.not_set) }) {
            input(s(R.string.server_url), store.serverUrl, "http://192.168.1.10:5035", InputType.TYPE_TEXT_VARIATION_URI) {
                store.serverUrl = Pcv2Client.normalize(it); main(n + 1)
            }
        }
        item(s(R.string.server_token), if (store.token.isEmpty()) s(R.string.not_set) else "•••• " + store.token.takeLast(4)) {
            // The stored token is never shown again
            input(s(R.string.server_token), "", s(R.string.token_hint), InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) {
                store.token = it; main(n + 2)
            }
        }
        item(s(R.string.device_name), store.deviceName) {
            input(s(R.string.device_name), store.deviceName, "living-room", 0) { if (it.isNotEmpty()) store.deviceName = it; main(n + 3) }
        }
        item(s(R.string.test_connection)) { v ->
            v.text = s(R.string.testing)
            val client = Pcv2Client(store.serverUrl, store.token)
            a.app.io.execute { val r = client.status(); a.runOnUiThread { v.text = a.describe(r.link) } }
        }

        section(s(R.string.this_tv))
        val guard = GuardService.instance != null
        item(s(R.string.guard_name), s(if (guard) R.string.on else R.string.guard_off), if (guard) DIM else WARN) { v ->
            if (GuardService.instance == null && !GuardService.tryEnable(a)) openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            else a.app.main.postDelayed({ if (GuardService.instance != null) v.text = s(R.string.on) }, 800)
        }
        item(s(R.string.replace_home), onOff(store.replaceHome)) { v ->
            store.replaceHome = !store.replaceHome; v.text = onOff(store.replaceHome)
        }
        item(s(R.string.look), s(if (store.modernLook) R.string.look_modern else R.string.look_classic)) {
            store.modernLook = !store.modernLook
            a.lookChanged()
            main(n + 7)
        }
        item(s(R.string.tv_settings)) { openSettings(Settings.ACTION_SETTINGS) }
        item(s(R.string.change_admin_pin)) {
            a.choosePin(s(R.string.change_admin_pin), s(R.string.choose_admin_pin), Pin.ADMIN_LENGTH, { main(n + 9) }) {
                store.adminPin = it; toast(R.string.saved); main(n + 9)
            }
        }
        item(s(R.string.idle_logout), idleText(store.idleMinutes)) {
            choose(s(R.string.idle_logout), IDLE.map(::idleText)) { i -> store.idleMinutes = IDLE[i]; main(n + 10) }
        }
        section(s(R.string.updates))
        item(s(R.string.auto_update), onOff(store.autoUpdate)) { v ->
            store.autoUpdate = !store.autoUpdate; v.text = onOff(store.autoUpdate)
        }
        val waiting = a.app.updater.waiting
        item(s(R.string.version, a.app.updater.installed), if (waiting == null) s(R.string.update_check) else s(R.string.update_waiting, waiting)) { v ->
            a.app.updater.checkNow { v.text = it }
        }
        item(s(R.string.exit_admin)) { a.app.session.logout() }
    }

    // ---- users
    private fun addUser(): Unit = input(s(R.string.name), "", "", InputType.TYPE_TEXT_FLAG_CAP_WORDS) { name ->
        if (name.isEmpty()) return@input
        choose(s(R.string.account_type, name), listOf(s(R.string.kid_account), s(R.string.adult_account))) { which ->
                pinOrNone(name, { main() }) { hash ->
                    val kid = which == 0
                    val u = User(
                        id = UUID.randomUUID().toString().take(8),
                        name = name,
                        color = USER_COLORS[store.users.size % USER_COLORS.size],
                        pinHash = hash,
                        kid = kid,
                        pcv2User = if (kid) name.lowercase().replace(' ', '-') else "",
                    )
                    store.save(u)
                    user(u.id)
                }
        }
    }

    private fun user(id: String, focus: Int = 0): Unit {
        val u = store.user(id) ?: return main()
        fun update(row: Int, new: User) { store.save(new); user(id, row) }
        page(u.name, s(if (u.kid) R.string.kid_account else R.string.adult_account), { main(row) }, focus) {
            item(s(R.string.name), u.name) {
                input(s(R.string.name), u.name, "", InputType.TYPE_TEXT_FLAG_CAP_WORDS) { if (it.isNotEmpty()) update(0, u.copy(name = it)) }
            }
            item(s(R.string.pin), s(if (u.pinHash.isEmpty()) R.string.pin_none else R.string.phone_on)) {
                pinOrNone(u.name, { user(id, 1) }) {
                    store.clearFailures(id); toast(R.string.saved); update(1, u.copy(pinHash = it))
                }
            }
            item(s(R.string.phone_login), s(if (u.phone) R.string.phone_on else R.string.not_set)) { v -> phone(id, v) }
            item(s(R.string.color), "●", u.color) {
                update(3, u.copy(color = USER_COLORS[(USER_COLORS.indexOf(u.color) + 1) % USER_COLORS.size]))
            }
            item(s(R.string.picture), when {
                u.avatar.startsWith("e:") -> u.avatar.drop(2)
                u.avatar.startsWith("p:") -> s(R.string.photo)
                else -> s(R.string.letter)
            }) { picture(id) }
            item(s(R.string.supervised), onOff(u.kid)) {
                val kid = !u.kid
                update(5, u.copy(kid = kid, pcv2User = if (kid && u.pcv2User.isEmpty()) u.name.lowercase().replace(' ', '-') else u.pcv2User))
            }
            if (u.kid) {
                item(s(R.string.allowed_apps), u.allowedApps.size.toString()) { apps(id) }
                item(s(R.string.pcv2_user), u.pcv2User) {
                    input(s(R.string.pcv2_user), u.pcv2User, "", 0) { if (it.isNotEmpty()) update(7, u.copy(pcv2User = it)) }
                }
                item(s(R.string.offline_minutes), limitText(u.offlineMinutes)) {
                    choose(s(R.string.offline_minutes), LIMITS.map(::limitText)) { i -> update(8, u.copy(offlineMinutes = LIMITS[i])) }
                }
            }
            item(s(R.string.delete_user), "", WARN) {
                choose(s(R.string.delete_user_confirm, u.name), listOf(s(R.string.cancel), s(R.string.delete))) { i ->
                    if (i == 1) {
                        forgetPhones(u) { }
                        store.delete(id)
                        a.app.avatars.delete(id)
                        main()
                    }
                }
            }
        }
    }

    /** Asks for a new PIN, or none; [onHash] gets "" for none. */
    private fun pinOrNone(name: String, back: () -> Unit, onHash: (String) -> Unit) =
        choose(s(R.string.pin_question, name), listOf(s(R.string.pin_four), s(R.string.pin_none_long))) { i ->
            if (i == 1) onHash("") else a.choosePin(name, s(R.string.choose_pin), Pin.USER_LENGTH, back, onHash)
        }

    // ---- phone sign-in
    private fun phone(id: String, status: TextView) {
        val u = store.user(id) ?: return main()
        if (!u.phone) return addPhone(u)
        choose(s(R.string.phone_login), listOf(s(R.string.phone_add), s(R.string.phone_remove))) { i ->
            if (i == 0) addPhone(u) else forgetPhones(u) { link ->
                if (link != Link.OK) status.text = a.describe(link)
                else {
                    store.user(id)?.let { store.save(it.copy(phone = false)) }
                    status.text = s(R.string.not_set)
                }
            }
        }
    }

    private fun addPhone(u: User) {
        val back = { user(u.id, 2) }
        a.show(PhoneScreen(a, s(R.string.phone_setup, u.name), u, back, a::describe) {
            store.user(u.id)?.let { now -> store.save(now.copy(phone = true)) }
            toast(R.string.saved)
            back()
            null
        }, back)
    }

    /** Removes the passkeys from PCV2, so those phones can't sign in any more. */
    private fun forgetPhones(u: User, done: (Link) -> Unit) {
        if (!u.phone) return
        val client = Pcv2Client(store.serverUrl, store.token)
        a.app.io.execute { val r = client.forgetPasskeys(u.id); a.runOnUiThread { done(r.link) } }
    }

    private fun picture(id: String) {
        val u = store.user(id) ?: return main()
        fun set(avatar: String) {
            store.user(id)?.let { store.save(it.copy(avatar = avatar)) }
            if (!avatar.startsWith("p:")) a.app.avatars.delete(id)
            user(id, 4)
        }
        page(s(R.string.picture), u.name, { user(id, 4) }) {
            item(s(R.string.photo_from_phone)) { phonePhoto(id) }
            item(s(R.string.use_letter)) { set("") }
            custom(a.column().apply {
                setPadding(0, a.dp(10), 0, 0)
                Avatars.EMOJI.chunked(7).forEach { line ->
                    addView(a.row(Gravity.CENTER).apply {
                        line.forEach { e ->
                            addView(a.text(e, 34f).apply {
                                gravity = Gravity.CENTER
                                background = focusable(shape(0, a.dp(36).toFloat()), shape(u.color, a.dp(36).toFloat(), a.dp(3), WHITE))
                                growOnFocus(1.12f)
                                onTap { set("e:$e") }
                            }, lp(a.dp(68), a.dp(68), l = a.dp(8), r = a.dp(8), b = a.dp(6)))
                        }
                    })
                }
            })
        }
    }

    /** Shows an address that a phone on the same network can open to send a photo. */
    private fun phonePhoto(id: String) {
        val u = store.user(id) ?: return main()
        page(s(R.string.photo_from_phone), u.name, { picture(id) }) {
            val server = runCatching {
                PhotoServer(PhotoServer.page(
                    s(R.string.photo_page_title, TextUtils.htmlEncode(u.name)), s(R.string.photo_page_choose),
                    s(R.string.photo_page_sending), s(R.string.photo_page_done), s(R.string.photo_page_failed),
                )) { bytes ->
                    val ok = a.app.avatars.save(id, bytes)
                    if (ok) a.runOnUiThread {
                        store.user(id)?.let { store.save(it.copy(avatar = "p:" + System.currentTimeMillis())) }
                        if (photos != null) user(id, 4)
                    }
                    ok
                }
            }.getOrNull()
            photos = server
            val address = server?.address
            custom(a.column(Gravity.CENTER_HORIZONTAL).apply {
                setPadding(0, a.dp(24), 0, a.dp(24))
                addView(a.text(s(if (address == null) R.string.no_network else R.string.photo_steps), 18f, DIM).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
                if (address != null) addView(a.text(address.removePrefix("http://"), 34f, WHITE, bold = true), lp(WRAP, WRAP, t = a.dp(20)))
            })
            item(s(R.string.cancel)) { picture(id) }
        }
    }

    private fun apps(id: String) {
        val u = store.user(id) ?: return main()
        page(s(R.string.allowed_apps), s(R.string.allowed_apps_hint, u.name), { user(id, 6) }) {
            for (app in a.installedApps().filter { it.pkg !in Rules.SETTINGS }) {
                item(app.label, mark(app.pkg in u.allowedApps)) { v ->
                    val now = store.user(id)!!
                    val on = app.pkg !in now.allowedApps
                    store.save(now.copy(allowedApps = if (on) now.allowedApps + app.pkg else now.allowedApps - app.pkg))
                    v.text = mark(on)
                }
            }
        }
    }

    // ---- helpers
    private fun idleText(m: Int) = if (m == 0) s(R.string.never) else s(R.string.minutes, m)
    private fun onOff(b: Boolean) = s(if (b) R.string.on else R.string.off)
    private fun mark(b: Boolean) = if (b) "✓ " + s(R.string.allowed) else s(R.string.blocked)
    private fun limitText(m: Int) = when {
        m == UNLIMITED -> s(R.string.unlimited)
        m == 0 -> s(R.string.no_tv)
        m < 60 -> s(R.string.minutes, m)
        else -> s(R.string.hours_minutes, m / 60, m % 60)
    }

    private fun toast(id: Int) = Toast.makeText(a, id, Toast.LENGTH_SHORT).show()

    private fun openSettings(action: String) {
        runCatching { a.startActivity(Intent(action)) }
            .recoverCatching { a.startActivity(Intent(Settings.ACTION_SETTINGS)) }
            .onFailure { toast(R.string.no_settings) }
    }

    private fun choose(title: String, options: List<String>, onPick: (Int) -> Unit) = a.choose(title, options, onPick)

    private fun input(title: String, value: String, hint: String, type: Int, onDone: (String) -> Unit) {
        val edit = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_TEXT or type
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            this.hint = hint
            setText(value)
            setSelection(value.length)
        }
        val box = FrameLayout(a).apply { setPadding(a.dp(24), a.dp(8), a.dp(24), 0); addView(edit) }
        val d = dialog(a).setTitle(title).setView(box)
            .setPositiveButton(R.string.save) { _, _ -> onDone(edit.text.toString().trim()) }
            .setNegativeButton(R.string.cancel, null).create()
        edit.setOnEditorActionListener { _, _, _ -> d.dismiss(); onDone(edit.text.toString().trim()); true }
        a.open(d)
        edit.requestFocus()
    }

    private companion object {
        val IDLE = listOf(0, 5, 10, 15, 30, 60)
        val LIMITS = listOf(0, 15, 30, 45, 60, 90, 120, 180, 240, UNLIMITED)
    }
}
