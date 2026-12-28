package tv.pcv2.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import tv.pcv2.launcher.R
import tv.pcv2.launcher.app
import tv.pcv2.launcher.core.Link
import tv.pcv2.launcher.core.User

const val WHITE = Color.WHITE
const val DIM = 0xFF9AA7B8.toInt()
const val CARD = 0xFF1B2430.toInt()
const val ACCENT = 0xFF6EA8FE.toInt()
const val WARN = 0xFFFFB454.toInt()
const val DARK = 0xFF0E1116.toInt()
const val GLASS = 0x14FFFFFF
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

val USER_COLORS = intArrayOf(
    0xFF4C8DFF.toInt(), 0xFFE5637C.toInt(), 0xFF3FB68B.toInt(),
    0xFFE09A3E.toInt(), 0xFF9B7BEA.toInt(), 0xFF35A8C4.toInt(),
)

/** Modern or Classic, chosen in Admin. Classic has flat colours and fewer animations. */
object Look {
    var modern = true

    /** Used as the window background, so it adds no extra drawing layer. */
    fun background(tint: Int): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (modern) intArrayOf(mix(tint, DARK, 0.30f), mix(tint, DARK, 0.08f), 0xFF090B0F.toInt()) else intArrayOf(DARK, DARK),
    ).apply { setDither(true) }

    fun mix(a: Int, b: Int, part: Float): Int {
        fun ch(f: (Int) -> Int) = (f(a) * part + f(b) * (1 - part)).toInt()
        return Color.rgb(ch(Color::red), ch(Color::green), ch(Color::blue))
    }

    fun enter(v: View) {
        if (!modern) return
        v.alpha = 0f
        v.translationY = v.context.dp(14).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.text(s: CharSequence, sp: Float, color: Int = WHITE, bold: Boolean = false) = TextView(this).apply {
    text = s
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

fun Context.column(gravity: Int = Gravity.START) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    this.gravity = gravity
    clipChildren = false
    clipToPadding = false
}

fun Context.row(gravity: Int = Gravity.CENTER_VERTICAL) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    this.gravity = gravity
    clipChildren = false
    clipToPadding = false
}

fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

fun shape(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun focusable(normal: Drawable, focused: Drawable) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), focused)
    addState(intArrayOf(), normal)
}

fun View.roundCorners(radius: Float) {
    clipToOutline = true
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, radius)
    }
}

/** Slightly enlarges a view while the remote is on it. */
fun View.growOnFocus(scale: Float = 1.07f, also: ((Boolean) -> Unit)? = null) {
    isFocusable = true
    isClickable = true
    val modern = Look.modern
    setOnFocusChangeListener { v, has ->
        val s = if (has) scale else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(if (modern) 180 else 90)
            .setInterpolator(if (modern && has) OvershootInterpolator(2f) else DecelerateInterpolator()).start()
        v.translationZ = if (has) 8f else 0f
        also?.invoke(has)
    }
}

/** What the OK key does here, with the launcher's click instead of the TV's. */
fun View.onTap(sound: Boolean = true, action: () -> Unit) {
    isSoundEffectsEnabled = false
    setOnClickListener {
        if (sound) context.app.sounds.click()
        action()
    }
}

/** What a connection result means, in words. */
fun Context.describe(l: Link): String = getString(when (l) {
    Link.OK -> R.string.link_ok
    Link.NOT_SET -> R.string.not_set
    Link.OFFLINE -> R.string.link_offline
    Link.BAD_TOKEN -> R.string.link_bad_token
    Link.NO_TV_API -> R.string.link_no_api
    Link.NO_PASSKEYS -> R.string.link_no_passkeys
    Link.ERROR -> R.string.link_error
})

// ---- number shortcuts

/** The digit on a remote key, or null. */
fun digitOf(e: KeyEvent): Int? = when (e.keyCode) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> e.keyCode - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> e.keyCode - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

/** Lets a number key press this view. */
fun <T : View> T.shortcut(n: Int): T = apply { if (n in 0..9) setTag(R.id.shortcut, n) }

fun View.findShortcut(n: Int): View? {
    if (visibility != View.VISIBLE) return null
    if (getTag(R.id.shortcut) == n) return this
    if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).findShortcut(n)?.let { return it }
    return null
}

/** "3  Label" with a small, faded number. Only 0-9 are shown. */
fun numbered(n: Int, label: CharSequence): CharSequence {
    if (n !in 0..9) return label
    return SpannableString("$n  $label").apply {
        setSpan(RelativeSizeSpan(0.75f), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(ACCENT), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

fun Context.button(label: String, number: Int = -1, onClick: () -> Unit): TextView =
    text(numbered(number, label), 16f, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(10), dp(20), dp(10))
        background = focusable(shape(if (Look.modern) GLASS else CARD, dp(30).toFloat()), shape(WHITE, dp(30).toFloat()))
        growOnFocus(1.05f) { setTextColor(if (it) DARK else WHITE) }
        contentDescription = label
        shortcut(number)
        onTap { onClick() }
    }

// ---- profile pictures

/** Photo, emoji or first letter. Follows its parent's focus with a white ring if [ring]. */
fun avatarView(c: Context, user: User, size: Int, ring: Boolean): View {
    val modern = Look.modern
    val r = if (modern) size / 2f else size * 0.21f
    val photo = c.app.avatars.photo(user)
    val pic: View = if (photo != null) ImageView(c).apply {
        setImageBitmap(photo)
        scaleType = ImageView.ScaleType.CENTER_CROP
        roundCorners(r)
    } else {
        val emoji = user.avatar.startsWith("e:")
        c.text(if (emoji) user.avatar.drop(2) else user.name.take(1).uppercase(), 1f, bold = true).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, size * if (emoji) 0.5f else 0.42f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            background = if (modern) GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Look.mix(user.color, WHITE, 0.82f), Look.mix(user.color, DARK, 0.75f)),
            ).apply { cornerRadius = r } else shape(user.color, r)
        }
    }
    if (!ring) return pic.apply { layoutParams = ViewGroup.LayoutParams(size, size) }
    // Modern: a ring with a small gap around the picture. Classic: a border right on it.
    val gap = if (modern) c.dp(6) else 0
    return FrameLayout(c).apply {
        isDuplicateParentStateEnabled = true
        addView(pic, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        val border = focusable(shape(0, r + gap), shape(0, r + gap, c.dp(if (modern) 3 else 4), WHITE))
        if (modern) background = border else foreground = border
        layoutParams = ViewGroup.LayoutParams(size + 2 * gap, size + 2 * gap)
    }
}

/** A small ring that empties as the time runs out. */
class TimeRing(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = c.dp(3).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private var part = 1f
    private var color = ACCENT

    fun set(part: Float, color: Int) {
        if (this.part == part && this.color == color) return
        this.part = part
        this.color = color
        invalidate()
    }

    override fun onDraw(g: Canvas) {
        val i = p.strokeWidth
        p.color = 0x33FFFFFF
        g.drawArc(i, i, width - i, height - i, 0f, 360f, false, p)
        p.color = color
        g.drawArc(i, i, width - i, height - i, -90f, 360f * part, false, p)
    }
}

fun bannerView(context: Context, message: String): View = context.text(message, 18f, bold = true).apply {
    setPadding(context.dp(28), context.dp(14), context.dp(28), context.dp(14))
    background = shape(0xF01B2430.toInt(), context.dp(28).toFloat(), context.dp(2), WARN)
}
