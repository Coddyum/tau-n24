package app.sleepcal

import android.app.Activity
import android.app.Dialog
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
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Soft Minimalism, version nuit : gris-bleu profond plutôt que noir pur, pastels désaturés,
 * coins très arrondis, peu de texte et beaucoup d'air. L'app sert surtout au coucher :
 * pas d'écran clair, pas de blanc pur.
 */
object Ui {
    const val BG = 0xFF111116.toInt()
    const val SURFACE = 0xFF1A1A21.toInt()
    const val SURFACE_2 = 0xFF25252E.toInt()
    const val TRACK = 0xFF25252E.toInt()
    const val GRID = 0xFF33333D.toInt()
    const val TEXT = 0xFFECEAF2.toInt()
    const val DIM = 0xFF9A98A8.toInt()
    const val FAINT = 0xFF6A6876.toInt()
    const val SLEEP = 0xFFB3B7EE.toInt()
    const val ON_SLEEP = 0xFF16172B.toInt()
    const val WAKE = 0xFFEBC9A0.toInt()
    const val ON_WAKE = 0xFF2A1F12.toInt()
    const val NOW_LINE = TEXT
    const val CAFE = 0xFFCBA88C.toInt()

    /** Opacité de l'éveil dans les bandes : un voile sable, le sommeil reste ce qu'on voit d'abord. */
    const val WAKE_ALPHA = 80

    /** La même couleur, transparente (pour les fondus : un fondu vers du noir transparent salit le gris). */
    fun clear(color: Int) = color and 0x00FFFFFF

    /** Mélange [a] → [b] à [t] (0..1). */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) + (((b shr s) and 0xFF) - ((a shr s) and 0xFF)) * t).roundToInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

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

    /**
     * Une durée, jamais confondable avec une heure : « 45 min », « 8 h », « 15 h 49 min ».
     * (« 15 h 49 » se lisait comme 15h49 à l'horloge.)
     */
    fun dur(ms: Long): String {
        val m = (abs(ms) / MIN.toDouble()).roundToInt()
        return when {
            m < 60 -> "$m min"
            m % 60 == 0 -> "${m / 60} h"
            else -> "${m / 60} h ${m % 60} min"
        }
    }

    /** Une marge d'erreur, arrondie aux 5 min : personne n'a besoin de « ± 37 min ». */
    fun margin(sd: Double): String = dur(((sd / (5 * MIN)).roundToInt().coerceAtLeast(1) * 5 * MIN))

    fun signed(ms: Long) = (if (ms < 0) "−" else "+") + dur(ms)

    fun clock(t: Long): String {
        val c = cal(t)
        return "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    /** « à 13:05 », « hier à 13:05 », « demain à 03:25 » ou « mer. 16 à 03:25 ». */
    fun at(t: Long, now: Long): String =
        if (dayStart(t) == dayStart(now)) "à ${clock(t)}" else "${relDay(t, now).lowercase()} à ${clock(t)}"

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

    /** Petit intitulé de section, en minuscules : on chuchote, on ne crie pas. */
    fun eyebrow(ctx: Context, s: String, color: Int = DIM) = text(ctx, 14f, color).apply { text = s }

    fun rounded(ctx: Context, color: Int, radiusDp: Number, strokeColor: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = ctx.dp(radiusDp).toFloat()
        strokeColor?.let { setStroke(ctx.dp(1), it) }
    }

    fun ripple(content: Drawable, mask: Drawable? = content) =
        RippleDrawable(ColorStateList.valueOf(0x18FFFFFF), content, mask)

    /** Carte douce : surface à peine plus claire que le fond, pas de bordure. */
    fun card(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(ctx, SURFACE, 26)
        setPadding(ctx.dp(20), ctx.dp(18), ctx.dp(20), ctx.dp(18))
    }

    /** Bouton pilule, icône à côté du texte. */
    fun pill(ctx: Context, label: String, icon: Int?, bg: Int, fg: Int, heightDp: Int = 58, sp: Float = 16f) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER
        background = ripple(rounded(ctx, bg, heightDp / 2))
        isClickable = true
        isFocusable = true
        minimumHeight = ctx.dp(heightDp)
        if (icon != null) addView(ImageView(ctx).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(fg)
        }, LinearLayout.LayoutParams(ctx.dp(20), ctx.dp(20)).apply { marginEnd = ctx.dp(10) })
        addView(text(ctx, sp, fg, W.MEDIUM).apply { text = label })
    }

    /** Pastille secondaire : fond de carte, icône colorée, texte normal. */
    fun chip(ctx: Context, label: String, icon: Int, tint: Int) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER
        background = ripple(rounded(ctx, SURFACE, 26))
        isClickable = true
        isFocusable = true
        minimumHeight = ctx.dp(52)
        addView(ImageView(ctx).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(tint)
        }, LinearLayout.LayoutParams(ctx.dp(18), ctx.dp(18)).apply { marginEnd = ctx.dp(10) })
        addView(text(ctx, 15f, TEXT).apply { text = label })
    }

    /** Lien discret, centré. */
    fun link(ctx: Context, label: String, onClick: () -> Unit) = text(ctx, 14f, DIM).apply {
        text = label
        gravity = Gravity.CENTER
        setPadding(0, ctx.dp(14), 0, ctx.dp(4))
        setOnClickListener { onClick() }
    }

    /** Ligne « libellé ………… valeur ». */
    fun pair(ctx: Context, left: CharSequence, right: CharSequence, leftColor: Int = TEXT, rightColor: Int = DIM) =
        LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(ctx, 16f, leftColor).apply { text = left }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(text(ctx, 15f, rightColor).apply { text = right; gravity = Gravity.END })
        }

    fun hairline(ctx: Context) = View(ctx).apply { setBackgroundColor(0xFF24242C.toInt()) }

    fun iconButton(ctx: Context, icon: Int, tint: Int = DIM) = ImageView(ctx).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER
        background = ripple(rounded(ctx, 0, 24), rounded(ctx, BG, 24))
        isClickable = true
    }

    /** En-tête des écrans secondaires : flèche retour, puis un grand titre léger. */
    fun header(act: Activity, title: String, sub: String? = null) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        addView(iconButton(act, R.drawable.ic_back, TEXT).apply { setOnClickListener { act.finish() } },
            LinearLayout.LayoutParams(act.dp(44), act.dp(44)).apply { marginStart = -act.dp(12) })
        addView(text(act, 32f, TEXT, W.LIGHT).apply { text = title },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = act.dp(18) })
        if (sub != null) addView(text(act, 15f, DIM).apply {
            text = sub
            setLineSpacing(act.dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = act.dp(8) })
    }

    class Shell(val root: FrameLayout, val scroll: ScrollView)

    /**
     * Squelette d'écran : contenu qui défile, voile sous la barre d'état,
     * et une zone d'actions optionnelle collée en bas sur un fondu.
     */
    fun scaffold(act: Activity, content: LinearLayout, bottom: View? = null): Shell {
        val root = FrameLayout(act).apply { setBackgroundColor(BG) }
        val scroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (bottom != null) {
            bottom.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(clear(BG), BG, BG))
            root.addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
        val scrim = View(act).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(BG, BG, clear(BG)))
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, 0, Gravity.TOP))

        var sys = android.graphics.Insets.NONE
        val h = act.dp(22)
        fun pad() = content.setPadding(
            sys.left + h, sys.top + act.dp(8), sys.right + h,
            maxOf(sys.bottom + act.dp(32), (bottom?.height ?: 0) + act.dp(8)),
        )
        bottom?.addOnLayoutChangeListener { _, _, top, _, bot, _, oldTop, _, oldBot ->
            if (bot - top != oldBot - oldTop) content.post { pad() }
        }
        root.setOnApplyWindowInsetsListener { _, ins ->
            sys = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            scrim.layoutParams.height = sys.top + act.dp(12)
            scrim.requestLayout()
            bottom?.setPadding(sys.left + h, act.dp(44), sys.right + h, sys.bottom + act.dp(16))
            pad()
            WindowInsets.CONSUMED
        }
        return Shell(root, scroll)
    }
}

/**
 * Fiche qui monte du bas de l'écran. Remplace le menu et les boîtes de dialogue en liste :
 * on la ferme en touchant à côté ou avec retour.
 */
class Sheet(private val ctx: Context) {
    private val dialog = Dialog(ctx, R.style.Sheet)
    private val dp = ctx.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).roundToInt()
    val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    private fun add(v: View, top: Int) =
        body.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) })

    fun title(s: CharSequence, sub: CharSequence? = null) = apply {
        add(Ui.text(ctx, 22f, Ui.TEXT).apply { text = s }, 4)
        if (!sub.isNullOrEmpty()) note(sub, top = 8)
    }

    fun section(s: String) = apply { add(Ui.eyebrow(ctx, s), 26) }

    fun note(s: CharSequence, color: Int = Ui.DIM, top: Int = 8, sp: Float = 14f) = apply {
        add(Ui.text(ctx, sp, color).apply { text = s; setLineSpacing(px(3).toFloat(), 1f) }, top)
    }

    fun pair(left: CharSequence, right: CharSequence = "", leftColor: Int = Ui.TEXT) = apply {
        add(Ui.pair(ctx, left, right, leftColor), 12)
    }

    fun view(v: View, top: Int = 12) = apply { add(v, top) }

    /** Une ligne qu'on touche : ferme la fiche puis agit. */
    fun item(title: String, sub: String? = null, color: Int = Ui.TEXT, onClick: () -> Unit) = apply {
        val v = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(56)
            setPadding(px(14), px(12), px(14), px(12))
            background = Ui.ripple(Ui.rounded(ctx, 0, 18), Ui.rounded(ctx, Ui.BG, 18))
            isClickable = true
            addView(Ui.text(ctx, 16f, color).apply { text = title })
            if (sub != null) addView(Ui.text(ctx, 13f, Ui.DIM).apply {
                text = sub
                setPadding(0, px(4), 0, 0)
            })
            setOnClickListener { dialog.dismiss(); onClick() }
        }
        body.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = -px(14)
            marginEnd = -px(14)
        })
    }

    fun gap(h: Int = 10) = apply { add(View(ctx), h) }

    fun dismiss() = dialog.dismiss()

    fun show(): Sheet {
        val sheet = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Ui.SURFACE)
                val r = px(30).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            isClickable = true
            addView(View(ctx).apply { background = Ui.rounded(ctx, Ui.GRID, 2) },
                LinearLayout.LayoutParams(px(36), px(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = px(12)
                })
            addView(ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(body)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val root = FrameLayout(ctx).apply {
            setBackgroundColor(0x99060609.toInt())
            setOnClickListener { dialog.dismiss() }
            addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
        root.setOnApplyWindowInsetsListener { _, ins ->
            val s = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            (sheet.layoutParams as FrameLayout.LayoutParams).topMargin = s.top + px(56)
            body.setPadding(s.left + px(24), px(14), s.right + px(24), s.bottom + px(20))
            WindowInsets.CONSUMED
        }
        // la fiche glisse depuis le bas pendant que le voile apparaît en fondu
        sheet.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                sheet.viewTreeObserver.removeOnPreDrawListener(this)
                sheet.translationY = sheet.height.toFloat()
                sheet.animate().translationY(0f).setDuration(300).setInterpolator(DecelerateInterpolator(2.4f)).start()
                return false
            }
        })
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(MATCH_PARENT, MATCH_PARENT)
            setDecorFitsSystemWindows(false)
        }
        dialog.show()
        return this
    }
}

/** Progression fine et douce, avec un point lumineux au bout. */
class ProgressLine(ctx: Context) : View(ctx) {
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var color = Ui.SLEEP
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (22 * d).toInt())

    override fun onDraw(c: Canvas) {
        val halo = 11 * d
        val y = height / 2f
        val x0 = halo
        val x1 = width - halo
        val x = x0 + (x1 - x0) * fraction
        p.style = Paint.Style.STROKE
        p.strokeWidth = 6 * d
        p.color = Ui.TRACK
        c.drawLine(x0, y, x1, y, p)
        p.color = color
        c.drawLine(x0, y, x, y, p)
        p.style = Paint.Style.FILL
        p.color = color
        p.alpha = 45
        c.drawCircle(x, y, halo, p)
        p.alpha = 255
        c.drawCircle(x, y, 6 * d, p)
    }
}
