package tv.pcv2.launcher.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.CycleInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import tv.pcv2.launcher.R
import tv.pcv2.launcher.app
import tv.pcv2.launcher.core.AppEntry
import tv.pcv2.launcher.core.Apps
import tv.pcv2.launcher.core.User

private fun clock(c: Context, sp: Float) = TextClock(c).apply {
    textSize = sp
    setTextColor(WHITE)
}

/** "Who's watching?" Number keys pick a user, 0 opens Admin. */
fun pickerScreen(c: Context, users: List<User>, warning: String?, admin: String, onUser: (User) -> Unit, onPhone: () -> Unit, onAdmin: () -> Unit): View {
    val root = FrameLayout(c)
    val center = c.column(Gravity.CENTER_HORIZONTAL)
    center.addView(c.text(c.getString(R.string.who_is_watching), 34f, bold = true), lp(WRAP, WRAP, b = c.dp(36)))
    if (users.isEmpty()) center.addView(c.text(c.getString(R.string.no_users), 18f, DIM), lp(WRAP, WRAP))
    users.chunked(5).forEachIndexed { r, line ->
        val row = c.row(Gravity.CENTER)
        line.forEachIndexed { i, u ->
            val n = r * 5 + i + 1
            val tile = c.column(Gravity.CENTER_HORIZONTAL)
            val name = c.text(numbered(n, u.name), 18f, DIM).apply { maxLines = 1; gravity = Gravity.CENTER; ellipsize = TextUtils.TruncateAt.END }
            val pic = avatarView(c, u, c.dp(112), ring = true)
            tile.addView(pic, lp(pic.layoutParams.width, pic.layoutParams.height))
            tile.addView(name, lp(c.dp(130), WRAP, t = c.dp(10)))
            tile.growOnFocus(1.1f) { name.setTextColor(if (it) WHITE else DIM) }
            tile.contentDescription = u.name
            tile.shortcut(n)
            tile.onTap(sound = false) { onUser(u) } // whether it clicks is up to that user
            if (n == 1) tile.post { tile.requestFocus() }
            row.addView(tile, lp(WRAP, WRAP, l = c.dp(10), r = c.dp(10), b = c.dp(18)))
        }
        center.addView(row)
    }
    if (users.any { it.phone }) {
        val n = users.size + 1
        center.addView(c.button(c.getString(R.string.phone_login), if (n <= 9) n else -1, onPhone), lp(WRAP, WRAP, t = c.dp(6)))
    }
    if (warning != null) center.addView(c.text(warning, 15f, WARN).apply { gravity = Gravity.CENTER }, lp(c.dp(620), WRAP, t = c.dp(12)))
    root.addView(ScrollView(c).apply {
        isFillViewport = true
        clipChildren = false
        isFocusable = false
        addView(center.apply { gravity = Gravity.CENTER; setPadding(0, c.dp(56), 0, c.dp(72)) }, FrameLayout.LayoutParams(MATCH, WRAP))
    }, FrameLayout.LayoutParams(MATCH, MATCH))
    if (Look.modern) root.addView(clock(c, 22f),
        FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, c.dp(27), c.dp(48), 0) })
    root.addView(c.button(admin, 0, onAdmin),
        FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, c.dp(48), c.dp(27)) })
    return root
}

/** Digits by remote keypad or the on-screen one. Calls [onPin] once [length] digits are in. */
class PinScreen(
    c: Context, title: String, subtitle: String, private val length: Int, user: User? = null, private val onPin: (String) -> Unit,
) : LinearLayout(c) {
    private val entered = StringBuilder()
    private val dots = c.text("", 40f, bold = true)
    private val info = c.text(subtitle, 17f, DIM).apply { gravity = Gravity.CENTER }
    private var busy = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        if (user != null && Look.modern) {
            val pic = avatarView(c, user, c.dp(64), ring = false)
            addView(pic, lp(c.dp(64), c.dp(64), b = c.dp(8)))
        }
        addView(c.text(title, if (user != null) 24f else 30f, bold = true), lp(WRAP, WRAP))
        addView(info, lp(WRAP, WRAP, t = c.dp(6)))
        addView(dots.apply { letterSpacing = 0.3f }, lp(WRAP, WRAP, t = c.dp(4), b = c.dp(8)))
        for (line in listOf("123", "456", "789", " 0<")) {
            val row = c.row(Gravity.CENTER)
            for (ch in line) {
                val key: View = if (ch == ' ') View(c) else c.button(if (ch == '<') "⌫" else ch.toString()) { if (ch == '<') erase() else digit(ch) }
                if (ch == '<') key.contentDescription = c.getString(R.string.erase)
                row.addView(key, lp(c.dp(72), c.dp(50), l = c.dp(5), r = c.dp(5), t = c.dp(5), b = c.dp(5)))
                if (ch == '5') key.post { key.requestFocus() }
            }
            addView(row)
        }
        draw()
    }

    private fun digit(d: Char) {
        if (busy || entered.length >= length) return
        entered.append(d)
        draw()
        if (entered.length == length) {
            busy = true
            onPin(entered.toString())
        }
    }

    private fun erase() {
        if (!busy && entered.isNotEmpty()) entered.setLength(entered.length - 1)
        draw()
    }

    /** The Back key deletes the last digit. False if there is none, so Back leaves. */
    fun back(): Boolean {
        if (entered.isEmpty()) return false
        erase()
        return true
    }

    /** Clears the digits and lets the user try again. */
    fun retry(message: String) {
        entered.setLength(0)
        busy = false
        info.text = message
        info.setTextColor(WARN)
        draw()
        if (Look.modern) dots.animate().translationX(context.dp(10).toFloat()).setInterpolator(CycleInterpolator(3f)).setDuration(350).start()
    }

    private fun draw() {
        dots.text = "●".repeat(entered.length) + "○".repeat(length - entered.length)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val d = digitOf(e)
        if (d == null && e.keyCode != KeyEvent.KEYCODE_DEL) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            context.app.sounds.click()
            if (d == null) erase() else digit('0' + d)
        }
        return true
    }
}

/** The app grid. Number keys open the first nine apps, 0 switches the user. */
class HomeScreen(c: Context, user: User, onOptions: () -> Unit, onSwitch: () -> Unit) : LinearLayout(c) {
    private val timeLeft = c.text("", 18f, bold = true)
    private val note = c.text("", 14f, DIM)
    private val ring = TimeRing(c)
    private val grid = c.column()
    private val empty = c.text("", 18f, DIM).apply { gravity = Gravity.CENTER }

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(c.dp(48), c.dp(27), c.dp(48), 0)
        val header = c.row()
        header.addView(avatarView(c, user, c.dp(40), ring = false), lp(c.dp(40), c.dp(40), r = c.dp(12)))
        header.addView(c.text(user.name, 20f, bold = true), lp(WRAP, WRAP, r = c.dp(24)))
        ring.visibility = GONE
        header.addView(ring, lp(c.dp(26), c.dp(26), r = c.dp(10)))
        val status = c.column()
        status.addView(timeLeft)
        status.addView(note)
        header.addView(status, lp(0, WRAP, 1f))
        header.addView(clock(c, 20f), lp(WRAP, WRAP, r = c.dp(24)))
        header.addView(c.button(c.getString(R.string.options), onClick = onOptions), lp(WRAP, WRAP, r = c.dp(10)))
        header.addView(c.button(c.getString(R.string.switch_user), 0, onSwitch))
        addView(header, lp(MATCH, WRAP, b = c.dp(14)))
        note.visibility = GONE
        addView(ScrollView(c).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(grid.apply { setPadding(c.dp(8), c.dp(12), c.dp(8), c.dp(40)) })
        }, lp(MATCH, 0, 1f, l = -c.dp(8), r = -c.dp(8)))
    }

    /** [part]: share of today's time that is left, or null without a limit. */
    fun status(time: String?, part: Float?, low: Boolean, noteText: String?) {
        if (timeLeft.text.toString() != time.orEmpty()) timeLeft.text = time.orEmpty()
        val color = if (low) WARN else ACCENT
        timeLeft.setTextColor(color)
        ring.visibility = if (part != null && Look.modern) VISIBLE else GONE
        // Whole percents only, so it isn't redrawn every second
        if (part != null) ring.set((part * 100).toInt() / 100f, color)
        note.visibility = if (noteText == null) GONE else VISIBLE
        if (noteText != null && note.text.toString() != noteText) note.text = noteText
    }

    /** [showHidden]: whether the hidden apps are listed at the bottom. [onMenu]: OK was held on an app. */
    fun apps(
        all: List<AppEntry>, pinned: Set<String>, hidden: Set<String>, showHidden: Boolean, apps: Apps, emptyText: String,
        onOpen: (AppEntry) -> Unit, onMenu: (AppEntry) -> Unit, onToggleHidden: () -> Unit, focusPkg: String?,
        needArt: (AppEntry, (Apps.Art?) -> Unit) -> Unit,
    ) {
        grid.removeAllViews()
        val (away, list) = all.partition { it.pkg in hidden }
        if (all.isEmpty()) {
            empty.text = emptyText
            grid.addView(empty, lp(MATCH, WRAP, t = context.dp(80)))
            return
        }
        val (first, rest) = list.partition { it.pkg in pinned }
        var focus: View? = null
        var n = 0
        fun title(id: Int, top: Int) = grid.addView(
            context.text(context.getString(id), 14f, ACCENT, bold = true),
            lp(MATCH, WRAP, l = context.dp(12), t = context.dp(top), b = context.dp(12)),
        )
        // Pinned apps have their own rows; the others always start on a new one
        fun rows(group: List<AppEntry>) =
            group.chunked(COLUMNS).forEach { line ->
                val row = context.row()
                for (i in 0 until COLUMNS) {
                    val app = line.getOrNull(i)
                    if (app == null) {
                        row.addView(View(context), lp(0, 1, 1f, l = context.dp(7), r = context.dp(7)))
                        continue
                    }
                    val cell = cell(++n, app, apps, onOpen, onMenu, needArt)
                    if (focus == null || app.pkg == focusPkg) focus = cell
                    row.addView(cell, lp(0, WRAP, 1f, l = context.dp(7), r = context.dp(7), b = context.dp(12)))
                }
                grid.addView(row, lp(MATCH, WRAP))
            }
        if (first.isNotEmpty()) { title(R.string.pinned, 0); rows(first) }
        if (first.isNotEmpty() && rest.isNotEmpty()) title(R.string.all_apps, 6)
        rows(rest)
        if (first.isEmpty() && away.isEmpty()) grid.addView(context.text(context.getString(R.string.app_menu_hint), 13f, DIM), lp(MATCH, WRAP, l = context.dp(12), t = context.dp(4)))
        if (away.isNotEmpty()) {
            val toggle = hiddenToggle(away.size, showHidden, onToggleHidden)
            grid.addView(toggle, lp(WRAP, WRAP, l = context.dp(4), t = context.dp(4), b = context.dp(12)))
            if (showHidden) rows(away)
            if (focus == null || focusPkg == HIDDEN) focus = toggle
        }
        focus?.requestFocus()
    }

    /** Small and faint on purpose. */
    private fun hiddenToggle(count: Int, open: Boolean, onToggle: () -> Unit): View {
        val c = context
        val label = if (open) c.getString(R.string.hidden_close) else c.getString(R.string.hidden_apps, count)
        return c.text(label, 13f, FAINT).apply {
            setPadding(c.dp(10), c.dp(5), c.dp(10), c.dp(5))
            background = focusable(shape(0, c.dp(14).toFloat()), shape(GLASS, c.dp(14).toFloat(), c.dp(1), DIM))
            growOnFocus(1f) { setTextColor(if (it) WHITE else FAINT) }
            onTap { onToggle() }
        }
    }

    private fun cell(
        n: Int, app: AppEntry, apps: Apps, onOpen: (AppEntry) -> Unit,
        onMenu: (AppEntry) -> Unit, needArt: (AppEntry, (Apps.Art?) -> Unit) -> Unit,
    ): View {
        val c = context
        val modern = Look.modern
        val r = c.dp(if (modern) 14 else 10).toFloat()
        val img = object : ImageView(c) {
            override fun onMeasure(w: Int, h: Int) { // 16:9
                val width = MeasureSpec.getSize(w)
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY))
            }
        }.apply {
            background = shape(if (modern) 0xFF232D3A.toInt() else CARD, r)
            isDuplicateParentStateEnabled = true
            if (!modern) foreground = focusable(shape(0, r), shape(0, r, c.dp(3), WHITE))
            roundCorners(r)
        }
        val show = { art: Apps.Art? ->
            if (art != null) {
                val p = if (art.banner) 0 else c.dp(16)
                img.setPadding(p, p, p, p)
                img.scaleType = if (art.banner) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                img.setImageDrawable(art.drawable)
            }
        }
        apps.cachedArt(app.pkg)?.let(show) ?: needArt(app, show)
        val label: TextView = c.text(numbered(n, app.label), 13f, DIM).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        return c.column(Gravity.CENTER_HORIZONTAL).apply {
            if (modern) addView(FrameLayout(c).apply { // ring with a small gap
                isDuplicateParentStateEnabled = true
                setPadding(c.dp(5), c.dp(5), c.dp(5), c.dp(5))
                background = focusable(shape(0, r), shape(0, r + c.dp(5), c.dp(2), WHITE))
                addView(img, FrameLayout.LayoutParams(MATCH, WRAP))
            }, lp(MATCH, WRAP)) else addView(img, lp(MATCH, WRAP))
            addView(label, lp(MATCH, WRAP, t = c.dp(if (modern) 3 else 6)))
            contentDescription = app.label
            growOnFocus { label.setTextColor(if (it) WHITE else DIM) }
            shortcut(n)
            onTap(sound = false) { onOpen(app) } // opening has its own sound
            setOnLongClickListener { onMenu(app); true }
        }
    }

    companion object {
        private const val COLUMNS = 5
        private const val FAINT = 0xFF5F6B7A.toInt()
        /** Pass as focusPkg to put the remote on the "Hidden apps" line. */
        const val HIDDEN = "hidden"
    }
}

/** Shown to a kid whose time is up. */
fun lockedScreen(c: Context, icon: String, title: String, message: String, onRetry: () -> Unit, onSwitch: () -> Unit): View =
    c.column(Gravity.CENTER).apply {
        if (Look.modern) addView(c.text(icon, 64f), lp(WRAP, WRAP, b = c.dp(8)))
        addView(c.text(title, 38f, bold = true), lp(WRAP, WRAP))
        addView(c.text(message, 19f, DIM).apply { gravity = Gravity.CENTER }, lp(c.dp(640), WRAP, t = c.dp(12), b = c.dp(32)))
        addView(c.row(Gravity.CENTER).apply {
            addView(c.button(c.getString(R.string.check_again), 1, onRetry), lp(WRAP, WRAP, r = c.dp(16)))
            addView(c.button(c.getString(R.string.switch_user), 2, onSwitch).apply { post { requestFocus() } })
        })
    }

/** A titled list of settings; the building block of the admin pages. 1-9 press a row, 0 goes back. */
class ListScreen(c: Context, title: String, subtitle: String? = null) : LinearLayout(c) {
    private val list = c.column()
    private var rows = 0

    init {
        orientation = VERTICAL
        setPadding(c.dp(160), c.dp(32), c.dp(160), 0)
        addView(c.row().apply {
            addView(c.text(title, 28f, bold = true), lp(0, WRAP, 1f))
            addView(c.text(numbered(0, c.getString(R.string.back)), 15f, DIM), lp(WRAP, WRAP, r = c.dp(18)))
        }, lp(MATCH, WRAP))
        if (subtitle != null) addView(c.text(subtitle, 15f, DIM), lp(MATCH, WRAP, t = c.dp(4)))
        addView(ScrollView(c).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, c.dp(32))
            addView(list)
        }, lp(MATCH, 0, 1f, t = c.dp(16)))
    }

    fun section(label: String) {
        list.addView(context.text(label, 14f, ACCENT, bold = true), lp(MATCH, WRAP, t = context.dp(14), b = context.dp(4), l = context.dp(18)))
    }

    fun custom(v: View) = list.addView(v, lp(MATCH, WRAP))

    /** Runs [onClick] with the value label, so toggles can update in place. */
    fun item(label: String, value: String = "", color: Int = DIM, onClick: (TextView) -> Unit) {
        val c = context
        val n = ++rows
        val r = c.dp(if (Look.modern) 14 else 12).toFloat()
        val v = c.text(value, 15f, color).apply { gravity = Gravity.END; maxLines = 2 }
        val l = c.text(label, 17f)
        val num = c.text(if (n <= 9) n.toString() else "", 13f, ACCENT)
        list.addView(c.row().apply {
            setPadding(c.dp(18), c.dp(11), c.dp(18), c.dp(11))
            background = focusable(shape(if (Look.modern) 0x0DFFFFFF else 0, r), shape(WHITE, r))
            isFocusable = true
            isClickable = true
            contentDescription = "$label $value"
            setOnFocusChangeListener { _, has ->
                l.setTextColor(if (has) DARK else WHITE)
                v.setTextColor(if (has) 0xFF44505F.toInt() else color)
                num.setTextColor(if (has) 0xFF2F6FD6.toInt() else ACCENT)
            }
            addView(num, lp(c.dp(22), WRAP))
            addView(l, lp(0, WRAP, 1f))
            addView(v, lp(WRAP, WRAP, l = c.dp(16)))
            v.maxWidth = c.dp(360)
            shortcut(n)
            onTap { onClick(v) }
        }, lp(MATCH, WRAP, b = if (Look.modern) c.dp(4) else 0))
    }

    fun focusRow(index: Int) {
        val rows = (0 until list.childCount).map { list.getChildAt(it) }.filter { it.isFocusable }
        (rows.getOrNull(index) ?: rows.firstOrNull())?.requestFocus()
    }
}
