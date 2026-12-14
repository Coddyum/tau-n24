package app.sleepcal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Calendrier façon météo, une ligne par jour :
 *   ☀ plages éveillées (ce qui sert à planifier)
 *   🌙 sommeil du jour + précision
 *   bande 0 h → 24 h : ambre = éveillé, lavande = sommeil, sombre = incertain.
 */
class DaysView(ctx: Context) : View(ctx) {

    class Row(
        val start: Long,
        val end: Long,
        val title: String,
        val awake: String,
        val confidence: Double? = null, // chance que l'horaire prévu soit juste à ±1 h
        val sleep: String,
        val sleepNote: String = "",
        val strong: Boolean = false,
        val hasData: Boolean = true,
        val naps: List<Pair<Long, Long>> = emptyList(),
        val beds: List<Pair<Long, Long>> = emptyList(),
        val marks: List<Long> = emptyList(),
        val events: List<Event> = emptyList(),
    )

    var rows: List<Row> = emptyList()
    var sleeps: List<Span> = emptyList()
    var now = 0L
    var legend = false
    var showAxis = true
    var onDayTap: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val axisH get() = if (showAxis) 26 * d else 0f
    private val rowH = 82 * d
    private val line1 = 18 * d
    private val line2 = 40 * d
    private val stripTop = 54 * d
    private val stripH = 12 * d
    private val legendH = 98 * d

    private fun p(color: Int, sp: Float = 0f, w: Ui.W = Ui.W.REGULAR, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = sp * d
            typeface = Ui.font(w)
            textAlign = align
            fontFeatureSettings = "tnum"
        }

    private val axis = p(Ui.FAINT, 11f)
    private val title = p(Ui.TEXT, 15f, Ui.W.MEDIUM)
    private val titleDim = p(Ui.DIM, 15f)
    private val awakeP = p(Ui.TEXT, 15f, align = Paint.Align.RIGHT)
    private val awakeDim = p(Ui.DIM, 15f, align = Paint.Align.RIGHT)
    private val sleepP = p(Ui.DIM, 13f)
    private val noteP = p(Ui.FAINT, 12f, align = Paint.Align.RIGHT)
    private val legendText = p(Ui.DIM, 12f)
    private val track = p(Ui.TRACK)
    private val grid = p(Ui.GRID).apply { strokeWidth = d }
    private val col = Paint().apply { isAntiAlias = false } // colonnes jointives, sans stries
    private val fill = p(Ui.SLEEP)
    private val bed = p(Ui.TEXT).apply {
        alpha = 150
        strokeWidth = 3 * d
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(0.1f, 6 * d), 0f)
    }
    private val mark = p(Ui.TEXT).apply { strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND }
    private val chipBg = p(Ui.SURFACE_2)
    private val chipText = p(Ui.TEXT, 11f, Ui.W.MEDIUM, Paint.Align.CENTER)
    private val nowP = p(Ui.NOW_LINE).apply { strokeWidth = 2.5f * d; strokeCap = Paint.Cap.ROUND }

    private val sun: Drawable = ctx.getDrawable(R.drawable.ic_sun)!!.mutate()
    private val moon: Drawable = ctx.getDrawable(R.drawable.ic_moon)!!.mutate()
    private val cafe: Drawable = ctx.getDrawable(R.drawable.ic_coffee)!!.mutate()
    private val sunSmall: Drawable = ctx.getDrawable(R.drawable.ic_sun)!!.mutate()

    private val clip = Path()
    private val r = RectF()

    fun update() {
        requestLayout()
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val height = axisH + rows.size * rowH + if (legend) legendH else 0f
        setMeasuredDimension(MeasureSpec.getSize(w), height.roundToInt())
    }

    private fun icon(c: Canvas, dr: Drawable, color: Int, right: Float, baseline: Float, sizeDp: Float) {
        val s = (sizeDp * d).roundToInt()
        val top = (baseline - s + 2 * d).roundToInt()
        dr.setTint(color)
        dr.setBounds((right - s).roundToInt(), top, right.roundToInt(), top + s)
        dr.draw(c)
    }

    override fun onDraw(c: Canvas) {
        val x0 = 0f
        val x1 = width.toFloat()
        val bw = x1 - x0

        if (showAxis) for (h in 0..24 step 6) {
            axis.textAlign = when (h) { 0 -> Paint.Align.LEFT; 24 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText("%02d h".format(h), x0 + bw * h / 24, axisH - 10 * d, axis)
        }

        val visible = c.clipBounds
        rows.forEachIndexed { i, row ->
            val y = axisH + i * rowH
            if (y > visible.bottom || y + rowH < visible.top) return@forEachIndexed
            val len = (row.end - row.start).toFloat()
            fun x(t: Long) = x0 + bw * ((t - row.start) / len).coerceIn(0f, 1f)

            // ---- ligne 1 : jour · ☀ éveillé
            val tp = if (row.strong) title else titleDim
            c.drawText(row.title, x0, y + line1, tp)
            row.confidence?.let { conf ->
                val pct = "${(conf * 100).roundToInt()} %"
                val cx = x0 + tp.measureText(row.title) + 10 * d
                val w = chipText.measureText(pct) + 14 * d
                val top = y + line1 - 13 * d
                chipText.color = when {
                    conf >= 0.7 -> Ui.SLEEP
                    conf >= 0.4 -> Ui.TEXT
                    else -> Ui.DIM
                }
                chipBg.alpha = 255
                c.drawRoundRect(cx, top, cx + w, top + 18 * d, 9 * d, 9 * d, chipBg)
                c.drawText(pct, cx + w / 2, top + 13 * d, chipText)
            }
            val ap = if (row.strong) awakeP else awakeDim
            c.drawText(row.awake, x1, y + line1, ap)
            if (row.hasData) {
                icon(c, sun, Ui.WAKE, x1 - ap.measureText(row.awake) - 6 * d, y + line1, 14f)
            }

            // ---- ligne 2 : 🌙 sommeil · précision
            if (row.sleep.isNotEmpty()) {
                icon(c, moon, Ui.SLEEP, x0 + 13 * d, y + line2, 13f)
                c.drawText(row.sleep, x0 + 19 * d, y + line2, sleepP)
            }
            c.drawText(row.sleepNote, x1, y + line2, noteP)

            // ---- bande
            val top = y + stripTop
            val bot = top + stripH
            r.set(x0, top, x1, bot)
            clip.reset()
            clip.addRoundRect(r, stripH / 2, stripH / 2, Path.Direction.CW)
            c.save()
            c.clipPath(clip)
            c.drawRect(r, track)

            if (row.hasData) {
                val near = sleeps.filter { it.to + 8 * HOUR > row.start && it.from - 8 * HOUR < row.end }
                val step = 3f
                var px = 0f
                while (px < bw) {
                    val t = row.start + ((px + step / 2) / bw * len).toLong()
                    val pa = Timeline.pAsleep(near, t, now)
                    val certainty = abs(2 * pa - 1)
                    if (certainty > 0.04) {
                        // sommeil = bloc lavande plein ; éveil = trait doré fin
                        val asleep = pa >= 0.5
                        col.color = if (asleep) Ui.SLEEP else Ui.WAKE
                        col.alpha = (certainty * if (asleep) 255 else 235).roundToInt()
                        val inset = if (asleep) 0f else (stripH - 4 * d) / 2
                        c.drawRect(x0 + px, top + inset, min(x0 + px + step, x1), bot - inset, col)
                    }
                    px += step
                }
            }
            for (h in 6..18 step 6) c.drawLine(x0 + bw * h / 24, top, x0 + bw * h / 24, bot, grid)

            fill.color = Ui.SLEEP
            fill.alpha = 170
            for ((a, b) in row.naps) {
                if (b <= row.start || a >= row.end) continue
                val l = x(max(a, row.start))
                c.drawRoundRect(l, top + 2 * d, max(x(min(b, row.end)), l + 8 * d), bot - 2 * d, 4 * d, 4 * d, fill)
            }
            fill.alpha = 255
            c.restore()

            // au lit sans dormir : pointillés
            for ((a, b) in row.beds) {
                if (b <= row.start || a >= row.end || b - a < 5 * MIN) continue
                val cy = (top + bot) / 2
                c.drawLine(x(max(a, row.start)) + 2 * d, cy, x(min(b, row.end)) - 2 * d, cy, bed)
            }
            // faux réveils : petit trait blanc dans la bande
            for (t in row.marks) if (t in row.start until row.end) c.drawLine(x(t), top + 2 * d, x(t), bot - 2 * d, mark)

            // journal : petites icônes sous la bande
            for (e in row.events) {
                if (e.at !in row.start until row.end) continue
                val dr = if (e.type == EventType.CAFFEINE) cafe else sunSmall
                val col = if (e.type == EventType.CAFFEINE) Ui.CAFE else Ui.WAKE
                icon(c, dr, col, x(e.at) + 5 * d, bot + 13 * d, 10f)
            }

            if (now in row.start until row.end) {
                val nx = x(now)
                c.drawLine(nx, top - 5 * d, nx, bot + 5 * d, nowP)
            }
        }

        if (legend) drawLegend(c, axisH + rows.size * rowH + 10 * d)
    }

    private fun drawLegend(c: Canvas, top: Float) {
        val h = 8 * d
        var x = 0f
        var cy = top + 8 * d
        fun label(s: String) {
            c.drawText(s, x, cy + 4 * d, legendText)
            x += legendText.measureText(s) + 18 * d
        }
        fun swatch(shader: Shader?, color: Int, alpha: Int) {
            fill.shader = shader
            fill.color = color
            fill.alpha = alpha
            c.drawRoundRect(x, cy - h / 2, x + 22 * d, cy + h / 2, h / 2, h / 2, fill)
            fill.shader = null
            fill.alpha = 255
            x += 28 * d
        }
        fill.color = Ui.WAKE
        c.drawRoundRect(x, cy - 2 * d, x + 22 * d, cy + 2 * d, 2 * d, 2 * d, fill)
        x += 28 * d
        label("éveillé")
        swatch(null, Ui.SLEEP, 255); label("sommeil")
        swatch(
            LinearGradient(x, 0f, x + 22 * d, 0f,
                intArrayOf(Color.argb(0, 0, 0, 0), Ui.SLEEP), null, Shader.TileMode.CLAMP),
            Ui.TEXT, 255,
        )
        label("incertain")

        x = 0f
        cy += 26 * d
        c.drawLine(x + 2 * d, cy, x + 22 * d, cy, bed)
        x += 28 * d
        label("au lit sans dormir")
        c.drawLine(x + 2 * d, cy - 7 * d, x + 2 * d, cy + 7 * d, nowP)
        x += 12 * d
        label("maintenant")
        icon(c, cafe, Ui.CAFE, x + 12 * d, cy + 5 * d, 12f)
        x += 18 * d
        label("café")
        icon(c, sunSmall, Ui.WAKE, x + 12 * d, cy + 5 * d, 12f)
        x += 18 * d
        label("lumière")

        x = 0f
        cy += 28 * d
        val w = chipText.measureText("82 %") + 14 * d
        chipText.color = Ui.SLEEP
        c.drawRoundRect(x, cy - 9 * d, x + w, cy + 9 * d, 9 * d, 9 * d, chipBg)
        c.drawText("82 %", x + w / 2, cy + 4 * d, chipText)
        x += w + 8 * d
        label("chance que l'horaire soit juste à ±1 h")
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            val i = ((e.y - axisH) / rowH).toInt()
            if (e.y >= axisH && i in rows.indices) onDayTap?.invoke(i)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
