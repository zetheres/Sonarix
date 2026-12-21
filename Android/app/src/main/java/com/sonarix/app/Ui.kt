package com.sonarix.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

object C {
    val BG = Color.parseColor("#0B0F17")
    val BG2 = Color.parseColor("#0F1522")
    val CARD = Color.parseColor("#131A26")
    val STROKE = Color.parseColor("#1F2A3C")
    val TXT = Color.parseColor("#E6EBF5")
    val MUTED = Color.parseColor("#7D8AA5")
    val ACC = Color.parseColor("#22D3EE")
    val ACC2 = Color.parseColor("#8B5CF6")
    val GOOD = Color.parseColor("#34D399")
    val WARN = Color.parseColor("#FBBF24")
    val BAD = Color.parseColor("#F87171")
    val DARK_ON_ACC = Color.parseColor("#04141A")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun rounded(fill: Int, radius: Float, stroke: Int = 0, strokeW: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius
        if (strokeW > 0) setStroke(strokeW, stroke)
    }

fun accentGradient(radius: Float): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(C.ACC, C.ACC2)).apply { cornerRadius = radius }

fun Context.label(text: String, sp: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.card(title: String?): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(C.CARD, dp(18).toFloat(), C.STROKE, dp(1))
        setPadding(dp(16), dp(14), dp(16), dp(16))
        if (title != null) {
            addView(label(title.uppercase(), 11f, C.MUTED, true).apply {
                letterSpacing = 0.12f
                setPadding(0, 0, 0, dp(10))
            })
        }
    }

/** Pill-style selector, e.g. [Wi-Fi | USB]. */
class Segmented(
    ctx: Context,
    items: List<Pair<String, String>>,
    selected: String,
    private val onChange: (String) -> Unit
) : LinearLayout(ctx) {
    private val views = ArrayList<TextView>()
    var value: String = selected
        private set

    init {
        orientation = HORIZONTAL
        background = rounded(C.BG2, ctx.dp(12).toFloat(), C.STROKE, ctx.dp(1))
        setPadding(ctx.dp(3), ctx.dp(3), ctx.dp(3), ctx.dp(3))
        for ((key, text) in items) {
            val tv = TextView(ctx)
            tv.text = text
            tv.gravity = Gravity.CENTER
            tv.textSize = 13f
            tv.typeface = Typeface.DEFAULT_BOLD
            tv.setPadding(0, ctx.dp(10), 0, ctx.dp(10))
            tv.tag = key
            tv.setOnClickListener { select(key, true) }
            addView(tv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            views.add(tv)
        }
        refresh()
    }

    fun select(key: String, fire: Boolean) {
        value = key
        refresh()
        if (fire) onChange(key)
    }

    private fun refresh() {
        for (v in views) {
            val on = v.tag == value
            v.setTextColor(if (on) C.DARK_ON_ACC else C.MUTED)
            v.background = if (on) accentGradient(context.dp(10).toFloat()) else null
        }
    }
}

/** Title + live value + SeekBar. */
class SliderRow(
    ctx: Context,
    title: String,
    private val minV: Int,
    private val maxV: Int,
    startV: Int,
    private val unit: String,
    private val onChange: (Int) -> Unit
) : LinearLayout(ctx) {
    private val valueTv: TextView = ctx.label("$startV $unit", 13f, C.ACC, true)
    private val seek: SeekBar = SeekBar(ctx)

    fun applyValue(v: Int) {
        val c = v.coerceIn(minV, maxV)
        seek.progress = c - minV
        valueTv.text = "$c $unit"
    }

    init {
        orientation = VERTICAL
        val head = LinearLayout(ctx)
        head.addView(ctx.label(title, 13f, C.TXT), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(valueTv)
        addView(head)
        seek.max = maxV - minV
        seek.progress = startV - minV
        seek.progressTintList = ColorStateList.valueOf(C.ACC)
        seek.thumbTintList = ColorStateList.valueOf(C.ACC)
        seek.progressBackgroundTintList = ColorStateList.valueOf(C.STROKE)
        addView(seek, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                valueTv.text = "${p + minV} $unit"
                if (fromUser) onChange(p + minV)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }
}

/** Set the slider from code (does not call onChange). */
fun SliderRow.setValue(v: Int) = applyValue(v)

/** Small stat box (label on top, big value below). */
class Tile(ctx: Context, title: String) : LinearLayout(ctx) {
    private val valueTv = ctx.label("-", 17f, C.TXT, true)

    init {
        orientation = VERTICAL
        background = rounded(C.BG2, ctx.dp(12).toFloat(), C.STROKE, ctx.dp(1))
        setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(9))
        addView(ctx.label(title, 11f, C.MUTED))
        addView(valueTv)
    }

    fun set(text: String, color: Int = C.TXT) {
        valueTv.text = text
        valueTv.setTextColor(color)
    }
}

/** Live line graph: latency (cyan, filled) and ping (violet). */
class GraphView(ctx: Context) : View(ctx) {
    private var lat = FloatArray(0)
    private var rtt = FloatArray(0)
    private val grid = Paint().apply { color = C.STROKE; strokeWidth = 2f }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.MUTED; textSize = ctx.dp(10).toFloat() }
    private val line1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C.ACC; style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat(); strokeJoin = Paint.Join.ROUND
    }
    private val line2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C.ACC2; style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat(); strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun setData(l: FloatArray, r: FloatArray) {
        lat = l; rtt = r
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.argb(90, 34, 211, 238), Color.argb(0, 34, 211, 238), Shader.TileMode.CLAMP)
    }

    private fun path(d: FloatArray, top: Float, closed: Boolean): Path {
        val w = width.toFloat()
        val h = height.toFloat()
        val step = w / 119f
        val p = Path()
        for (i in d.indices) {
            val x = w - (d.size - 1 - i) * step
            val y = h - 6f - (h - 12f) * min(d[i] / top, 1f)
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        if (closed && d.size > 1) {
            p.lineTo(w, h); p.lineTo(w - (d.size - 1) * step, h); p.close()
        }
        return p
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        var top = 50f
        for (v in lat) top = max(top, v * 1.25f)
        for (v in rtt) top = max(top, v * 1.25f)
        for (i in 1..3) c.drawLine(0f, h * i / 4f, w, h * i / 4f, grid)
        c.drawText("${top.toInt()} ms", 8f, txt.textSize + 4f, txt)
        if (rtt.size > 1) c.drawPath(path(rtt, top, false), line2)
        if (lat.size > 1) {
            c.drawPath(path(lat, top, true), fill)
            c.drawPath(path(lat, top, false), line1)
        }
    }
}

/** Horizontal level meter with green/amber/red zones. */
class MeterView(ctx: Context) : View(ctx) {
    var level = 0f
        set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.STROKE }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fillP.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(C.GOOD, C.GOOD, C.WARN, C.BAD), floatArrayOf(0f, 0.6f, 0.85f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(c: Canvas) {
        val r = height / 2f
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, track)
        val l = level.coerceIn(0f, 1f)
        if (l > 0.005f) {
            c.save()
            c.clipRect(0f, 0f, width * l, height.toFloat())
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, fillP)
            c.restore()
        }
    }
}

/** "Find PC" button with a search icon. */
class FindButton(ctx: Context, onClick: () -> Unit) : LinearLayout(ctx) {
    private val caption: TextView = ctx.label("Find PC", 15f, C.ACC, true)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        background = rounded(Color.argb(28, 34, 211, 238), ctx.dp(14).toFloat(), C.ACC, ctx.dp(1))
        setPadding(0, ctx.dp(13), 0, ctx.dp(13))
        val icon = ImageView(ctx)
        icon.setImageResource(R.drawable.ic_search)
        icon.setColorFilter(C.ACC)
        addView(icon, LayoutParams(ctx.dp(20), ctx.dp(20)))
        caption.setPadding(ctx.dp(8), 0, 0, 0)
        addView(caption)
        setOnClickListener { onClick() }
    }

    fun setBusy(busy: Boolean) {
        caption.text = if (busy) "Searching..." else "Find PC"
        isEnabled = !busy
        alpha = if (busy) 0.6f else 1f
    }
}

/** One PC found on the network / over USB: icon + name + address, tap to select. */
class PcItem(ctx: Context, name: String, sub: String, selected: Boolean, onClick: () -> Unit) : LinearLayout(ctx) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(
            if (selected) Color.argb(34, 34, 211, 238) else C.BG2,
            ctx.dp(14).toFloat(),
            if (selected) C.ACC else C.STROKE,
            ctx.dp(1)
        )
        setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
        val icon = ImageView(ctx)
        icon.setImageResource(R.drawable.ic_pc)
        icon.setColorFilter(C.DARK_ON_ACC)
        icon.background = accentGradient(ctx.dp(12).toFloat())
        icon.setPadding(ctx.dp(9), ctx.dp(9), ctx.dp(9), ctx.dp(9))
        addView(icon, LayoutParams(ctx.dp(44), ctx.dp(44)))
        val texts = LinearLayout(ctx)
        texts.orientation = VERTICAL
        texts.setPadding(ctx.dp(12), 0, ctx.dp(8), 0)
        texts.addView(ctx.label(name, 15f, C.TXT, true))
        texts.addView(ctx.label(sub, 12f, C.MUTED))
        addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (selected) {
            val ck = ImageView(ctx)
            ck.setImageResource(R.drawable.ic_check)
            ck.setColorFilter(C.ACC)
            addView(ck, LayoutParams(ctx.dp(24), ctx.dp(24)))
        }
        setOnClickListener { onClick() }
    }
}

/** Numbered step line for the How-to section. */
fun Context.stepRow(n: Int, text: String): LinearLayout {
    val row = LinearLayout(this)
    row.gravity = Gravity.TOP
    row.setPadding(0, dp(4), 0, dp(4))
    val badge = label(n.toString(), 11f, C.DARK_ON_ACC, true)
    badge.gravity = Gravity.CENTER
    badge.background = rounded(C.ACC, dp(11).toFloat())
    row.addView(badge, LinearLayout.LayoutParams(dp(22), dp(22)))
    val tv = label(text, 13f, C.TXT)
    tv.setPadding(dp(10), 0, 0, 0)
    row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    return row
}

/** Card whose body can be folded away (tap the header). */
fun Context.collapsibleCard(title: String, open: Boolean, body: LinearLayout): LinearLayout {
    val c = card(null)
    val head = LinearLayout(this)
    head.gravity = Gravity.CENTER_VERTICAL
    val t = label(title.uppercase(), 11f, C.MUTED, true)
    t.letterSpacing = 0.12f
    val arrow = label(if (open) "Hide" else "Show", 12f, C.ACC, true)
    head.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    head.addView(arrow)
    c.addView(head)
    body.visibility = if (open) View.VISIBLE else View.GONE
    body.setPadding(0, dp(10), 0, 0)
    c.addView(body)
    head.setOnClickListener {
        val show = body.visibility != View.VISIBLE
        body.visibility = if (show) View.VISIBLE else View.GONE
        arrow.text = if (show) "Hide" else "Show"
    }
    return c
}

/** Dark popup in the app's style (title, text, optional extra view, one or two buttons). */
fun Activity.darkDialog(
    title: String,
    message: String?,
    extra: View?,
    positive: String,
    negative: String?,
    onNegative: (() -> Unit)? = null,
    onPositive: () -> Unit
): Dialog {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.background = rounded(C.CARD, dp(20).toFloat(), C.STROKE, dp(1))
    box.setPadding(dp(20), dp(20), dp(20), dp(16))
    box.addView(label(title, 18f, C.TXT, true))
    if (message != null) {
        box.addView(label(message, 13f, C.MUTED), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }
    if (extra != null) {
        box.addView(extra, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    }
    val row = LinearLayout(this)
    row.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    if (negative != null) {
        val n = label(negative, 14f, C.MUTED, true)
        n.setPadding(dp(16), dp(10), dp(16), dp(10))
        n.setOnClickListener { d.dismiss(); onNegative?.invoke() }
        row.addView(n)
    }
    val p = label(positive, 14f, C.DARK_ON_ACC, true)
    p.setPadding(dp(20), dp(10), dp(20), dp(10))
    p.background = accentGradient(dp(12).toFloat())
    p.setOnClickListener { d.dismiss(); onPositive() }
    row.addView(p, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
    box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
    d.setContentView(box)
    d.setCancelable(negative != null)
    d.setOnCancelListener { onNegative?.invoke() }
    d.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
    d.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    d.show()
    return d
}
