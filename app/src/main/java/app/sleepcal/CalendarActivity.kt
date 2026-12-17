package app.sleepcal

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.sleepcal.Ui.dp

/**
 * Calendrier : 30 jours passés puis 60 jours prévus, dans l'ordre chronologique.
 * Lu de haut en bas, la dérive N24 se voit comme une diagonale. On ouvre sur aujourd'hui.
 */
class CalendarActivity : Activity() {

    private companion object {
        const val PAST_DAYS = 30
        const val FUTURE_DAYS = 59
    }

    private lateinit var days: DaysView
    private lateinit var scroll: ScrollView
    private lateinit var empty: android.widget.TextView
    private lateinit var footer: android.widget.TextView
    private var model: Model? = null
    private var sleeps: List<Span> = emptyList()
    private var scrolled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)

        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        top.addView(Ui.header(this, "Calendrier"))
        top.addView(legend(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
        // même retrait que les lignes du calendrier (qui laissent la place au fond d'aujourd'hui)
        top.addView(DaysView(this).apply { showAxis = true; highlightToday = true },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20); marginStart = -dp(14); marginEnd = -dp(14) })
        column.addView(top)

        days = DaysView(this).apply {
            highlightToday = true
            onDayTap = { i -> model?.let { m -> Days.show(this@CalendarActivity, rows[i].start, m, sleeps) } }
        }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(28))
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(days)
                footer = Ui.text(context, 13f, Ui.FAINT).apply {
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setPadding(dp(14), dp(12), dp(14), 0)
                }
                addView(footer)
            })
        }
        column.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        empty = Ui.text(this, 15f, Ui.DIM).apply {
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(24), 0, 0)
        }
        top.addView(empty)

        root.setOnApplyWindowInsetsListener { _, ins ->
            val s = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val h = dp(22)
            top.setPadding(s.left + h, s.top + dp(8), s.right + h, 0)
            scroll.setPadding(s.left + h - dp(14), dp(4), s.right + h - dp(14), s.bottom + dp(24))
            WindowInsets.CONSUMED
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun legend() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        fun swatch(bg: android.graphics.drawable.Drawable, label: String) {
            addView(View(context).apply { background = bg }, LinearLayout.LayoutParams(dp(18), dp(8)).apply { marginEnd = dp(8) })
            addView(Ui.text(context, 13f, Ui.DIM).apply { text = label }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(18) })
        }
        swatch(Ui.rounded(context, Ui.SLEEP, 4), "sommeil")
        swatch(Ui.rounded(context, Ui.mix(Ui.TRACK, Ui.WAKE, Ui.WAKE_ALPHA / 255f), 4), "éveillé")
        swatch(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Ui.SLEEP, Ui.TRACK)).apply {
            cornerRadius = dp(4).toFloat()
        }, "incertain")
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val today = Ui.dayStart(now)
        val sessions = Store.all(this)
        val events = Store.events(this)
        val m = Predictor.build(sessions, now, Ui.addDays(today, FUTURE_DAYS + 1), events)
        val sl = Timeline.sleeps(sessions, m, now)
        model = m
        sleeps = sl

        val future = if (m.ready) FUTURE_DAYS else 0
        // pas de lignes vides avant la première nuit enregistrée
        val rows = (-PAST_DAYS..future).map { off ->
            Days.row(Ui.addDays(today, off), now, sessions, sl, m, events, past = off < 0, hint = true)
        }
        val first = rows.indexOfFirst { it.hasData || it.today }.coerceAtLeast(0)
        days.rows = rows.drop(first)
        val todayIndex = days.rows.indexOfFirst { it.today }
        footer.text = if (days.rows.any { it.muted }) "Heures en gris : encore très incertaines, à plus de 4 h près. " +
            "La marge se resserre à chaque nuit enregistrée." else ""
        days.sleeps = sl
        days.now = now
        days.update()

        empty.visibility = if (m.ready) View.GONE else View.VISIBLE
        empty.text =
            "Les prévisions apparaissent après ${Predictor.MIN_NIGHTS} nuits (${m.nights} / ${Predictor.MIN_NIGHTS})."

        if (!scrolled) {
            scrolled = true
            // aujourd'hui en haut de l'écran, avec la veille juste au-dessus
            days.post { scroll.scrollTo(0, ((todayIndex - 1).coerceAtLeast(0) * days.rowH).toInt()) }
        }
    }
}
