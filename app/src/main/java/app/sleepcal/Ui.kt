package app.sleepcal

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt

/** Palette de nuit, typo et petits composants partagés. */
object Ui {
    const val BG = 0xFF000000.toInt()
    const val SURFACE = 0xFF101015.toInt()
    const val SURFACE_2 = 0xFF1B1B23.toInt()
    const val TRACK = 0xFF15151C.toInt()
    const val GRID = 0xFF23232C.toInt()
    const val TEXT = 0xFFECECF1.toInt()
    const val DIM = 0xFF8D8D9A.toInt()
    const val FAINT = 0xFF5A5A66.toInt()
    const val SLEEP = 0xFFA5B4FC.toInt()
    const val ON_SLEEP = 0xFF0C0D1A.toInt()
    const val WAKE = 0xFFF5C17B.toInt()
    const val ON_WAKE = 0xFF1C1405.toInt()
    const val NOW_LINE = 0xFFFFFFFF.toInt()
    const val CAFE = 0xFFD6A77A.toInt()

    // ------------------------------------------------------------ formats

    private val DAYS = arrayOf("Dim.", "Lun.", "Mar.", "Mer.", "Jeu.", "Ven.", "Sam.")
    private val DAYS_LONG = arrayOf("Dimanche", "Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi")
    private val MONTHS = arrayOf(
        "janvier", "février", "mars", "avril", "mai", "juin",
        "juillet", "août", "septembre", "octobre", "novembre", "décembre",
    )
    private val MONTHS_SHORT = arrayOf(
        "janv.", "févr.", "mars", "avr.", "mai", "juin",
        "juil.", "août", "sept.", "oct.", "nov.", "déc.",
    )

    fun dur(ms: Long): String {
        val m = (abs(ms) / MIN.toDouble()).roundToInt()
        return if (m < 60) "$m min" else "${m / 60} h %02d".format(m % 60)
    }

    fun signed(ms: Long) = (if (ms < 0) "−" else "+") + dur(ms)

    fun clock(t: Long): String {
        val c = cal(t)
        return "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    fun day(t: Long): String {
        val c = cal(t)
        return "${DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]} ${c.get(Calendar.DAY_OF_MONTH)}"
    }

    fun dayShort(t: Long): String {
        val c = cal(t)
        return "${day(t)} ${MONTHS_SHORT[c.get(Calendar.MONTH)]}"
    }

    fun dateLong(t: Long): String {
        val c = cal(t)
        return "${DAYS_LONG[c.get(Calendar.DAY_OF_WEEK) - 1]} ${c.get(Calendar.DAY_OF_MONTH)} ${MONTHS[c.get(Calendar.MONTH)]}"
    }

    /** « Aujourd'hui », « Demain », « Hier » ou « Mer. 16 ». */
    fun relDay(t: Long, now: Long): String = when (Math.round((dayStart(t) - dayStart(now)) / DAY.toDouble()).toInt()) {
        0 -> "Aujourd'hui"
        1 -> "Demain"
        -1 -> "Hier"
        else -> day(t)
    }

    private fun cal(t: Long) = Calendar.getInstance().apply { timeInMillis = t }

    fun dayStart(t: Long): Long = cal(t).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun addDays(t: Long, n: Int): Long = cal(t).apply { add(Calendar.DAY_OF_MONTH, n) }.timeInMillis

    // ------------------------------------------------------------ vues

    fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density).roundToInt()

    enum class W(val family: String) { LIGHT("sans-serif-light"), REGULAR("sans-serif"), MEDIUM("sans-serif-medium") }

    fun font(w: W): Typeface = Typeface.create(w.family, Typeface.NORMAL)

    fun text(ctx: Context, sp: Float, color: Int, w: W = W.REGULAR) = TextView(ctx).apply {
        textSize = sp
        setTextColor(color)
        typeface = font(w)
        fontFeatureSettings = "tnum"
        includeFontPadding = false
    }

    /** Petit titre en capitales espacées. */
    fun eyebrow(ctx: Context, s: String, color: Int = DIM) = text(ctx, 11f, color, W.MEDIUM).apply {
        text = s.uppercase()
        letterSpacing = 0.12f
    }

    fun rounded(ctx: Context, color: Int, radiusDp: Number, strokeColor: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = ctx.dp(radiusDp).toFloat()
        strokeColor?.let { setStroke(ctx.dp(1), it) }
    }

    fun ripple(content: Drawable, mask: Drawable? = content) =
        RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), content, mask)

    /** Gros bouton arrondi avec icône centrée à côté du texte. */
    fun pill(ctx: Context, label: String, icon: Int?, bg: Int, fg: Int, heightDp: Int = 60, sp: Float = 16f) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER
        background = ripple(rounded(ctx, bg, 18))
        isClickable = true
        isFocusable = true
        minimumHeight = ctx.dp(heightDp)
        if (icon != null) addView(ImageView(ctx).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(fg)
        }, LinearLayout.LayoutParams(ctx.dp(20), ctx.dp(20)).apply { marginEnd = ctx.dp(10) })
        addView(text(ctx, sp, fg, W.MEDIUM).apply { text = label })
    }

    fun iconButton(ctx: Context, icon: Int, tint: Int = DIM) = ImageView(ctx).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER
        background = ripple(rounded(ctx, 0, 24), rounded(ctx, BG, 24))
        isClickable = true
    }
}

/** Barre de progression fine avec un point au bout. */
class ProgressLine(ctx: Context) : View(ctx) {
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var color = Ui.SLEEP
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (14 * d).toInt())

    override fun onDraw(c: Canvas) {
        val r = 7 * d
        val y = height / 2f
        val x0 = r
        val x1 = width - r
        val x = x0 + (x1 - x0) * fraction
        p.strokeWidth = 4 * d
        p.color = Ui.SURFACE_2
        c.drawLine(x0, y, x1, y, p)
        p.color = color
        c.drawLine(x0, y, x, y, p)
        p.style = Paint.Style.FILL
        c.drawCircle(x, y, r, p)
        p.color = Ui.BG
        c.drawCircle(x, y, 3 * d, p)
    }
}
