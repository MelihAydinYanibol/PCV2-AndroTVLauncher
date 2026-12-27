package tv.pcv2.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.graphics.drawable.BitmapDrawable
import tv.pcv2.launcher.R
import tv.pcv2.launcher.app
import tv.pcv2.launcher.core.Link
import tv.pcv2.launcher.core.Pcv2Client
import tv.pcv2.launcher.core.Qr
import tv.pcv2.launcher.core.User

/**
 * Shows a QR code and waits until a phone has approved it with a passkey. With
 * [register] the phone is set up for that user, otherwise it signs somebody in.
 * Asks PCV2 only while it is on screen.
 */
class PhoneScreen(
    c: Context, title: String, private val register: User?, private val onBack: () -> Unit,
    private val describe: (Link) -> String,
    /** Returns a message if that user can't be accepted. */
    private val onUser: (String) -> String?,
) : LinearLayout(c) {
    private val app = c.app
    private val client = Pcv2Client(app.store.serverUrl, app.store.token)
    private val code = ImageView(c).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val box = FrameLayout(c)
    private val steps = c.text(c.getString(if (register == null) R.string.phone_steps else R.string.phone_setup_steps), 18f, DIM)
    private val note = c.text("", 18f, WARN)
    private val again = c.button(c.getString(R.string.check_again), 1) { round = 0; next() }
    private var id: String? = null
    private var round = 0
    private var active = false
    private var failures = 0
    private val poll = Runnable { ask() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        clipChildren = false
        setPadding(c.dp(48), c.dp(27), c.dp(48), c.dp(27))
        addView(box.apply {
            background = shape(WHITE, c.dp(20).toFloat())
            setPadding(c.dp(20), c.dp(20), c.dp(20), c.dp(20))
            addView(code, FrameLayout.LayoutParams(MATCH, MATCH))
        }, lp(c.dp(300), c.dp(300), r = c.dp(48)))
        addView(c.column().apply {
            addView(c.text(title, 30f, bold = true))
            addView(steps.apply { setLineSpacing(c.dp(6).toFloat(), 1f) }, lp(MATCH, WRAP, t = c.dp(14)))
            addView(note, lp(MATCH, WRAP, t = c.dp(14), b = c.dp(18)))
            addView(c.row().apply {
                addView(again, lp(WRAP, WRAP, r = c.dp(16)))
                addView(c.button(c.getString(R.string.back), 0, onBack).apply { post { requestFocus() } }, lp(WRAP, WRAP))
            })
        }, lp(c.dp(400), WRAP))
        showCode(null, null)
    }

    /** The code and its steps, or only a message when there is no code. */
    private fun showCode(qr: Array<BooleanArray>?, error: String?) {
        if (qr != null) code.setImageDrawable(picture(qr))
        box.visibility = if (qr != null) VISIBLE else GONE
        steps.visibility = box.visibility
        again.visibility = if (error != null) VISIBLE else GONE
        if (qr == null) {
            note.text = error ?: context.getString(R.string.phone_loading)
            note.setTextColor(if (error != null) WARN else DIM)
        }
    }

    private fun explain(link: Link) = if (link == Link.NOT_SET) context.getString(R.string.phone_no_server) else describe(link)

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) start() else stop()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun start() {
        if (active) return
        active = true
        round = 0
        next()
    }

    private fun stop() {
        active = false
        app.main.removeCallbacks(poll)
        id?.let { old -> app.io.execute { client.cancelPasskey(old) } }
        id = null
    }

    /** Gets a new code. The first one stays up for three minutes, like the next two. */
    private fun next() {
        id = null
        if (++round > 3) return onBack()
        app.io.execute {
            val reply = client.requestPasskey(register, app.store.deviceName)
            val newId = reply.data?.optString("id").orEmpty()
            val qr = reply.data?.optString("url")?.let { runCatching { Qr.encode(it) }.getOrNull() }
            app.main.post {
                when {
                    !active -> if (newId.isNotEmpty()) app.io.execute { client.cancelPasskey(newId) }
                    newId.isEmpty() || qr == null -> {
                        showCode(null, explain(if (reply.link == Link.OK) Link.ERROR else reply.link))
                    }
                    else -> {
                        id = newId
                        failures = 0
                        if (box.visibility != VISIBLE) note.text = ""
                        note.setTextColor(WARN)
                        showCode(qr, null)
                        app.main.postDelayed(poll, POLL_MS)
                    }
                }
            }
        }
    }

    private fun ask() {
        val now = id ?: return
        app.io.execute {
            val reply = client.pollPasskey(now)
            app.main.post {
                if (!active || id != now) return@post
                when (reply.data?.optString("state")) {
                    "done" -> {
                        id = null
                        val problem = onUser(reply.data.optString("user_id"))
                        if (problem != null && active) {
                            note.text = problem
                            round = 0
                            next()
                        }
                    }
                    "expired" -> next()
                    else -> {
                        // Short network hiccups are normal
                        failures = if (reply.link == Link.OK) 0 else failures + 1
                        if (failures == 5) note.text = explain(reply.link) else if (failures == 0 && round > 1) note.text = ""
                        app.main.postDelayed(poll, POLL_MS)
                    }
                }
            }
        }
    }

    private fun picture(qr: Array<BooleanArray>) = qr.size.let { n ->
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        for (y in 0 until n) for (x in 0 until n) b.setPixel(x, y, if (qr[y][x]) 0xFF000000.toInt() else WHITE)
        BitmapDrawable(resources, b).apply { isFilterBitmap = false; setAntiAlias(false) }
    }

    private companion object { const val POLL_MS = 1500L }
}
