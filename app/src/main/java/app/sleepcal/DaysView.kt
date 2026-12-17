package app.sleepcal

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Une ligne par jour, façon actogramme :
 *   jour ··········· ☀ plages éveillées (à venir)  /  🌙 heures de sommeil (passé)
 *   bande 0 h → 24 h : lavande = sommeil, voile sable = éveillé, fondu = incertain.
 * Le détail (heures exactes, marge, journal) est dans la fiche du jour.
 */
class DaysView(ctx: Context) : View(ctx) {

    class Row(
        val start: Long,
        val end: Long,
        val title: String,
        val detail: String,
        val detailIcon: Int = 0,
        val muted: Boolean = false, // heures grisées : prévision très incertaine
        val hint: String = "",
        val hasData: Boolean = true,
        val today: Boolean = false,
        val naps: List<Pair<Long, Long>> = emptyList(),
        val beds: List<Pair<Long, Long>> = emptyList(),
        val marks: List<Long> = emptyList(),
        val events: List<Event> = emptyList(),
    )

    var rows: List<Row> = emptyList()
    var sleeps: List<Span> = emptyList()
    var now = 0L
    var showAxis = false
    /** Fond discret derrière la ligne d'aujourd'hui (calendrier). */
    var highlightToday = false
    var onDayTap: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val axisH get() = if (showAxis) 22 * d else 0f
    val rowH = 66 * d
    private val pad get() = if (highlightToday) 14 * d else 0f
    private val line1 = 20 * d
    private val stripTop = 32 * d
    private val stripH = 10 * d

    private fun p(color: Int, sp: Float = 0f, w: Ui.W = Ui.W.REGULAR, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = sp * d
            typeface = Ui.font(w)
            textAlign = align
            fontFeatureSettings = "tnum"
        }

    private val axis = p(Ui.FAINT, 11f)
    private val title = p(Ui.TEXT, 15f)
    private val titleToday = p(Ui.TEXT, 15f, Ui.W.MEDIUM)
    private val titleDim = p(Ui.FAINT, 15f)
    private val hintP = p(Ui.FAINT, 13f)
    private val detailP = p(Ui.DIM, 14f, align = Paint.Align.RIGHT)
    private val detailMuted = p(Ui.FAINT, 14f, align = Paint.Align.RIGHT)
    private val todayBg = p(Ui.SURFACE)
    private val bed = p(Ui.TEXT).apply {
        alpha = 140
        strokeWidth = 3 * d
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(0.1f, 6 * d), 0f)
    }
    private val mark = p(Ui.BG).apply { strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND }
    private val nowP = p(Ui.NOW_LINE).apply { strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND }

    private val icons = HashMap<Int, Drawable>()
    private fun drawable(id: Int) = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }

    fun update() {
        requestLayout()
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (axisH + rows.size * rowH).roundToInt())
    }

    private fun icon(c: Canvas, id: Int, color: Int, right: Float, baseline: Float, sizeDp: Float) {
        val dr = drawable(id)
        val s = (sizeDp * d).roundToInt()
        val top = (baseline - s + 1.5f * d).roundToInt()
        dr.setTint(color)
        dr.setBounds((right - s).roundToInt(), top, right.roundToInt(), top + s)
        dr.draw(c)
    }

    override fun onDraw(c: Canvas) {
        val x0 = pad
        val x1 = width - pad
        val bw = x1 - x0

        if (showAxis) for (h in 0..24 step 6) {
            axis.textAlign = when (h) { 0 -> Paint.Align.LEFT; 24 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText("%02d h".format(h), x0 + bw * h / 24, axisH - 8 * d, axis)
        }

        val visible = c.clipBounds
        rows.forEachIndexed { i, row ->
            val y = axisH + i * rowH
            if (y > visible.bottom || y + rowH < visible.top) return@forEachIndexed
            val len = (row.end - row.start).toFloat()
            fun x(t: Long) = x0 + bw * ((t - row.start) / len).coerceIn(0f, 1f)

            if (highlightToday && row.today) {
                c.drawRoundRect(0f, y + 2 * d, width.toFloat(), y + rowH - 2 * d, 20 * d, 20 * d, todayBg)
            }

            // ---- jour · indice ············ ☀ détail
            val tp = when {
                !row.hasData -> titleDim
                row.today -> titleToday
                else -> title
            }
            c.drawText(row.title, x0, y + line1, tp)
            if (row.hint.isNotEmpty()) c.drawText(row.hint, x0 + tp.measureText(row.title) + 10 * d, y + line1, hintP)
            if (row.detail.isNotEmpty()) {
                c.drawText(row.detail, x1, y + line1, if (row.muted) detailMuted else detailP)
                if (row.detailIcon != 0) {
                    val tint = if (row.muted) Ui.FAINT else if (row.detailIcon == R.drawable.ic_moon) Ui.SLEEP else Ui.WAKE
                    icon(c, row.detailIcon, tint, x1 - detailP.measureText(row.detail) - 7 * d, y + line1, 13f)
                }
            }

            // ---- bande
            val top = y + stripTop
            val bot = top + stripH
            Strip.draw(c, x0, top, x1, bot, row.start, row.end, sleeps, now, row.hasData, row.naps)

            // au lit sans dormir : pointillés
            for ((a, b) in row.beds) {
                if (b <= row.start || a >= row.end || b - a < 5 * MIN) continue
                val cy = (top + bot) / 2
                c.drawLine(x(max(a, row.start)) + 2 * d, cy, x(min(b, row.end)) - 2 * d, cy, bed)
            }
            // faux réveils : petite entaille dans la bande
            for (t in row.marks) if (t in row.start until row.end) c.drawLine(x(t), top + 2 * d, x(t), bot - 2 * d, mark)

            // journal : petites icônes sous la bande
            for (e in row.events) {
                if (e.at !in row.start until row.end) continue
                val cafe = e.type == EventType.CAFFEINE
                icon(c, if (cafe) R.drawable.ic_coffee else R.drawable.ic_sun, if (cafe) Ui.CAFE else Ui.WAKE,
                    x(e.at) + 5 * d, bot + 14 * d, 10f)
            }

            if (now in row.start until row.end) {
                val nx = x(now)
                c.drawLine(nx, top - 4 * d, nx, bot + 4 * d, nowP)
            }
        }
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

/** La bande d'un jour, partagée par l'app, l'écran verrouillé et le widget. */
object Strip {
    fun draw(
        c: Canvas, x0: Float, top: Float, x1: Float, bot: Float,
        start: Long, end: Long, sleeps: List<Span>, now: Long,
        hasData: Boolean = true, naps: List<Pair<Long, Long>> = emptyList(),
    ) {
        val r = RectF(x0, top, x1, bot)
        val rad = (bot - top) / 2
        c.save()
        c.clipPath(Path().apply { addRoundRect(r, rad, rad, Path.Direction.CW) })
        c.drawRect(r, Paint().apply { color = Ui.TRACK })
        if (hasData) {
            val bw = x1 - x0
            val len = (end - start).toFloat()
            val near = sleeps.filter { it.to + 8 * HOUR > start && it.from - 8 * HOUR < end }
            val col = Paint() // colonnes jointives, sans anticrénelage (pas de stries)
            val step = 3f
            var px = 0f
            while (px < bw) {
                val t = start + ((px + step / 2) / bw * len).toLong()
                val pa = Timeline.pAsleep(near, t, now)
                val certainty = abs(2 * pa - 1)
                if (certainty > 0.04) {
                    val asleep = pa >= 0.5
                    col.color = if (asleep) Ui.SLEEP else Ui.WAKE
                    col.alpha = (certainty * if (asleep) 240 else Ui.WAKE_ALPHA).roundToInt()
                    c.drawRect(x0 + px, top, min(x0 + px + step, x1), bot, col)
                }
                px += step
            }
            val nap = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.SLEEP; alpha = 160 }
            val len2 = end - start
            for ((a, b) in naps) {
                if (b <= start || a >= end) continue
                val l = x0 + bw * (max(a, start) - start) / len2
                val rr = x0 + bw * (min(b, end) - start) / len2
                c.drawRect(l, top, max(rr, l + 3 * (bot - top) / 10), bot, nap)
            }
        }
        c.restore()
    }
}
