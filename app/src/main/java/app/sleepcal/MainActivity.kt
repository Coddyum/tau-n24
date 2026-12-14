package app.sleepcal

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.sleepcal.Ui.dp

class MainActivity : Activity() {

    private companion object {
        const val PAST_DAYS = 30
        const val FUTURE_DAYS = 59
        const val VISIBLE_DAYS = 7
    }

    private lateinit var date: TextView
    private lateinit var demoChip: TextView
    private lateinit var heroEyebrow: TextView
    private lateinit var heroBig: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroBar: ProgressLine
    private lateinit var heroCaptions: View
    private lateinit var heroLeft: TextView
    private lateinit var heroRight: TextView
    private lateinit var heroNote: TextView
    private lateinit var heroPlan: TextView
    private var lastSleeps: List<Span> = emptyList()
    private var lastModel: Model? = null
    private lateinit var statSleep: TextView
    private lateinit var statAwake: TextView
    private lateinit var statDrift: TextView
    private lateinit var usageCard: View
    private lateinit var logInfo: TextView
    private lateinit var suggestBox: LinearLayout
    private lateinit var insightsBox: LinearLayout
    private var suggestions: List<Pair<Long, Long>> = emptyList()
    private lateinit var futureEmpty: TextView
    private lateinit var future: DaysView
    private lateinit var futureScroll: ScrollView
    private lateinit var futureBox: View
    private lateinit var past: DaysView
    private lateinit var ctas: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        if (intent?.hasExtra("demo") == true) Actions.setDemo(this, intent.getBooleanExtra("demo", false))
        setContentView(buildUi())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("demo")) {
            Actions.setDemo(this, intent.getBooleanExtra("demo", false))
            refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        Store.listener = { refresh() }
        Actions.restoreNotif(this)
        handler.post(tick)
        computeSuggestions()
    }

    override fun onPause() {
        Store.listener = null
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ================================================================ construction

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(content)
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ---- barre du haut
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        date = Ui.text(this, 14f, Ui.DIM)
        top.addView(date, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        demoChip = Ui.text(this, 12f, Ui.WAKE, Ui.W.MEDIUM).apply {
            text = "Démo"
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE_2, 14))
            setOnClickListener { askQuitDemo() }
        }
        top.addView(demoChip)
        top.addView(Ui.iconButton(this, R.drawable.ic_more).apply {
            setOnClickListener { showMenu(it) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(4) })
        content.addView(top)

        // ---- hero : la réponse à « quand je dors ? »
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(28), 0, 0)
        }
        heroEyebrow = Ui.eyebrow(this, "")
        heroBig = Ui.text(this, 64f, Ui.TEXT, Ui.W.LIGHT).apply { setPadding(0, dp(10), 0, 0) }
        heroSub = Ui.text(this, 16f, Ui.SLEEP).apply { setPadding(0, dp(8), 0, 0) }
        heroBar = ProgressLine(this)
        val captions = LinearLayout(this)
        heroLeft = Ui.text(this, 13f, Ui.DIM)
        heroRight = Ui.text(this, 13f, Ui.DIM).apply { gravity = Gravity.END }
        captions.addView(heroLeft, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        captions.addView(heroRight, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        heroCaptions = captions
        heroNote = Ui.text(this, 13f, Ui.DIM).apply {
            setPadding(0, dp(16), 0, 0)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        hero.addView(heroEyebrow)
        hero.addView(heroBig)
        hero.addView(heroSub)
        hero.addView(heroBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(22) })
        hero.addView(captions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        heroPlan = Ui.text(this, 14f, Ui.WAKE).apply { setPadding(0, dp(18), 0, 0) }
        hero.addView(heroPlan)
        hero.addView(heroNote)
        content.addView(hero)

        // ---- journal rapide : caféine, lumière forte
        val log = LinearLayout(this).apply { setPadding(0, dp(26), 0, 0) }
        fun logPill(label: String, icon: Int, type: EventType) = Ui.pill(this, label, icon, Ui.SURFACE, Ui.TEXT, 46, 14f).apply {
            setOnClickListener { logEvent(type, System.currentTimeMillis()) }
            setOnLongClickListener {
                Pickers.dateTime(this@MainActivity, System.currentTimeMillis(), label) { t ->
                    if (t > System.currentTimeMillis()) toast("Heure dans le futur") else logEvent(type, t)
                }
                true
            }
        }
        log.addView(logPill("Caféine", R.drawable.ic_coffee, EventType.CAFFEINE),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
        log.addView(logPill("Lumière forte", R.drawable.ic_sun, EventType.LIGHT),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(log)
        logInfo = Ui.text(this, 12f, Ui.FAINT).apply { setPadding(dp(4), dp(8), 0, 0) }
        content.addView(logInfo)

        // ---- header stats
        val stats = LinearLayout(this).apply {
            background = Ui.rounded(context, Ui.SURFACE, 20)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        fun stat(label: String, unit: String): TextView {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(Ui.text(this, 12f, Ui.DIM).apply { text = label })
            val v = Ui.text(this, 20f, Ui.TEXT, Ui.W.MEDIUM).apply { setPadding(0, dp(8), 0, dp(4)) }
            col.addView(v)
            col.addView(Ui.text(this, 11f, Ui.FAINT).apply { text = unit })
            stats.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            return v
        }
        statSleep = stat("Sommeil", "par nuit")
        statAwake = stat("Éveil", "entre deux nuits")
        statDrift = stat("Décalage", "par jour")
        content.addView(stats, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(32) })

        // ---- carte « accès utilisation »
        usageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE, 20))
            setPadding(dp(18), dp(16), dp(18), dp(16))
            addView(Ui.text(context, 15f, Ui.TEXT, Ui.W.MEDIUM).apply { text = "Ignorer le scroll au lit" })
            addView(Ui.text(context, 13f, Ui.DIM).apply {
                text = "Autorise l'accès aux données d'utilisation : l'app saura quand ton tel est vraiment posé après « Dormir »."
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(6), 0, dp(10))
            })
            addView(Ui.text(context, 14f, Ui.SLEEP, Ui.W.MEDIUM).apply { text = "Autoriser  ›" })
            setOnClickListener { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        content.addView(usageCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        // ---- nuit oubliée ?
        suggestBox = card()
        content.addView(suggestBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        // ---- ce que tes données montrent
        insightsBox = card()
        content.addView(insightsBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        // ---- prévisions
        content.addView(section("Prévisions", "60 jours · fais défiler").apply {
            setOnClickListener { futureScroll.smoothScrollTo(0, 0) }
        })
        futureEmpty = Ui.text(this, 14f, Ui.DIM).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = Ui.rounded(context, Ui.SURFACE, 20)
        }
        content.addView(futureEmpty, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        // 60 jours dans un cadre de 7 lignes qui défile : la page reste courte
        val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        group.addView(DaysView(this), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        future = DaysView(this).apply {
            showAxis = false
            onDayTap = { i -> showDay(rows[i].start) }
        }
        futureScroll = ScrollView(this).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = true
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(40))
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(future)
        }
        group.addView(futureScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(82 * VISIBLE_DAYS)))
        group.addView(DaysView(this).apply { showAxis = false; legend = true },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        futureBox = group
        content.addView(group)

        // ---- passé
        // même cadre que les prévisions : 7 lignes visibles, 30 jours, fondu en haut et en bas
        lateinit var pastScroll: ScrollView
        content.addView(section("Derniers jours", "$PAST_DAYS jours · fais défiler").apply {
            setOnClickListener { pastScroll.smoothScrollTo(0, 0) }
        })
        content.addView(DaysView(this), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        past = DaysView(this).apply {
            showAxis = false
            onDayTap = { i -> showDay(rows[i].start) }
        }
        pastScroll = ScrollView(this).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = true
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(40))
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(past)
        }
        content.addView(pastScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(82 * VISIBLE_DAYS)))

        // ---- boutons fixés en bas, sur un fondu
        ctas = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0xF2000000.toInt(), Ui.BG, Ui.BG),
            )
        }
        root.addView(ctas, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        // fondu sous la barre d'état pour que le contenu ne passe pas sous l'heure
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Ui.BG, Ui.BG, 0x00000000),
            )
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, 0, Gravity.TOP))
        root.setOnApplyWindowInsetsListener { _, ins ->
            val s = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            scrim.layoutParams.height = s.top + dp(16)
            scrim.requestLayout()
            val h = dp(20)
            content.setPadding(s.left + h, s.top + dp(8), s.right + h, s.bottom + dp(150))
            ctas.setPadding(s.left + h, dp(36), s.right + h, s.bottom + dp(14))
            WindowInsets.CONSUMED
        }
        return root
    }

    private fun section(title: String, hint: String) = LinearLayout(this).apply {
        gravity = Gravity.BOTTOM
        setPadding(0, dp(40), 0, 0)
        addView(Ui.text(context, 19f, Ui.TEXT, Ui.W.MEDIUM).apply { text = title },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(Ui.text(context, 13f, Ui.FAINT).apply { text = hint })
    }

    // ================================================================ rendu

    private fun refresh() {
        val now = System.currentTimeMillis()
        val sessions = Store.all(this)
        val active = sessions.firstOrNull { it.end == null }
        val today = Ui.dayStart(now)
        val lastDay = Ui.addDays(today, FUTURE_DAYS + 1)
        val m = Predictor.build(sessions, now, lastDay)

        date.text = Ui.dateLong(now)
        demoChip.visibility = if (Store.isDemo(this)) View.VISIBLE else View.GONE
        usageCard.visibility = if (Usage.granted(this)) View.GONE else View.VISIBLE

        val events = Store.events(this)
        renderLog(events, sessions, now)
        renderInsights(m, events)
        renderSuggestion()
        val sleeps = Timeline.sleeps(sessions, m, now)
        lastSleeps = sleeps
        lastModel = m
        renderHero(m, sessions, sleeps, active, now)

        statSleep.text = m.sleep?.let(Ui::dur) ?: "—"
        statAwake.text = m.awake?.let(Ui::dur) ?: "—"
        statDrift.text = m.drift?.let(Ui::signed) ?: "—"

        // prévisions : aujourd'hui → J+13
        if (m.ready) {
            futureEmpty.visibility = View.GONE
            futureBox.visibility = View.VISIBLE
            future.rows = (0..FUTURE_DAYS).map { off -> dayRow(Ui.addDays(today, off), sessions, sleeps, m, now, false, events) }
            future.sleeps = sleeps
            future.now = now
            future.update()
        } else {
            futureBox.visibility = View.GONE
            futureEmpty.visibility = View.VISIBLE
            futureEmpty.text = "Disponibles après ${Predictor.MIN_NIGHTS} nuits enregistrées " +
                "(${m.nights}/${Predictor.MIN_NIGHTS}). Elles deviennent fiables vers 2 semaines."
        }

        // passé : hier → J-7 (aujourd'hui inclus tant qu'il n'y a pas de prévisions)
        val pastRange = if (m.ready) (1..PAST_DAYS) else (0 until PAST_DAYS)
        past.rows = pastRange.map { off -> dayRow(Ui.addDays(today, -off), sessions, sleeps, m, now, true, events) }
        past.sleeps = sleeps
        past.now = now
        past.update()

        renderCtas(active)
        Glance.refresh(this)
    }

    private fun renderHero(m: Model, sessions: List<Session>, sleeps: List<Span>, active: Session?, now: Long) {
        val lastEnd = sessions.filter { !it.aborted }.mapNotNull { it.end }.maxOrNull()
        var plan = ""
        val next = m.forecasts.firstOrNull { !it.current }
        val current = m.forecasts.firstOrNull { it.current }
        var bar: Float? = null
        var barColor = Ui.SLEEP
        var left = ""
        var right = ""
        var note = ""

        when {
            active != null && active.kind == Kind.SLEEP && current != null -> {
                heroEyebrow.text = "RÉVEIL PRÉVU"
                heroBig.text = bigTime(current.wake, now)
                heroSub.text = "dans ${Ui.dur(current.wake - now)}  ·  ± ${Ui.dur(current.sdWake.toLong())}"
                bar = ((now - active.start).toFloat() / (current.wake - active.start)).coerceIn(0f, 1f)
                left = "au lit depuis ${Ui.dur(now - active.start)}"
                right = active.stillAwake.maxOrNull()?.let { "pas endormi à ${Ui.clock(it)}" }
                    ?: "couché à ${Ui.clock(active.start)}"
            }
            active != null -> {
                heroEyebrow.text = if (active.kind == Kind.SLEEP) "SOMMEIL EN COURS" else "SIESTE EN COURS"
                heroBig.text = Ui.dur(now - active.start)
                heroSub.text = "depuis ${Ui.clock(active.start)}"
                if (!m.ready) note = calibrationText(m)
            }
            !m.ready -> {
                heroEyebrow.text = "CALIBRAGE"
                heroBig.text = "${m.nights} / ${Predictor.MIN_NIGHTS}"
                heroSub.text = "nuits enregistrées"
                bar = m.nights / Predictor.MIN_NIGHTS.toFloat()
                note = "Touche « Dormir » en te couchant et « Je suis réveillé » au réveil, " +
                    "même depuis l'écran verrouillé. Les prévisions arrivent après ${Predictor.MIN_NIGHTS} nuits."
            }
            next != null -> {
                val late = next.onset - now < 20 * MIN
                val sd = Ui.dur(next.sdOnset.toLong())
                heroEyebrow.text = "PROCHAIN SOMMEIL"
                heroBig.text = if (late) "Maintenant" else bigTime(next.onset, now)
                heroSub.text = if (late) "ton sommeil est prévu maintenant  ·  ± $sd"
                else "dans ${Ui.dur(next.onset - now)}  ·  ± $sd"
                if (lastEnd != null && next.onset > lastEnd) {
                    bar = ((now - lastEnd).toFloat() / (next.onset - lastEnd)).coerceIn(0f, 1f)
                    barColor = Ui.WAKE
                    left = "éveillé depuis ${Ui.dur(now - lastEnd)}"
                }
                right = "puis réveil ~${Ui.clock(next.wake)}"
                Timeline.awake(sleeps, now, next.wake).firstOrNull()?.safe()?.let { (_, b) ->
                    if (b > now) plan = "☀  Créneau sûr pour tes rdv : jusqu'à ${Ui.clock(b)}"
                }
            }
            else -> {
                heroEyebrow.text = "PROCHAIN SOMMEIL"
                heroBig.text = "—"
                heroSub.text = ""
            }
        }
        if (m.ready && m.nights < Predictor.CALIBRATED_NIGHTS && note.isEmpty()) note = calibrationText(m)

        heroBar.visibility = if (bar == null) View.GONE else View.VISIBLE
        bar?.let { heroBar.fraction = it; heroBar.color = barColor }
        heroLeft.text = left
        heroRight.text = right
        heroCaptions.visibility = if (left.isEmpty() && right.isEmpty()) View.GONE else View.VISIBLE
        heroPlan.text = plan
        heroPlan.visibility = if (plan.isEmpty()) View.GONE else View.VISIBLE
        heroNote.text = note
        heroNote.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
        heroSub.visibility = if (heroSub.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun calibrationText(m: Model) = if (m.nights < Predictor.MIN_NIGHTS)
        "Calibrage ${m.nights}/${Predictor.MIN_NIGHTS} nuits"
    else "Calibrage ${m.nights}/${Predictor.CALIBRATED_NIGHTS} nuits : la précision s'améliore chaque nuit."

    /** « 03:25 » avec le jour en petit s'il ne s'agit pas d'aujourd'hui. */
    private fun bigTime(t: Long, now: Long): CharSequence {
        val sb = SpannableStringBuilder(Ui.clock(t))
        if (Ui.dayStart(t) != Ui.dayStart(now)) {
            val start = sb.length
            sb.append("  ").append(Ui.relDay(t, now).lowercase())
            sb.setSpan(AbsoluteSizeSpan(18, true), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(Ui.DIM), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun windowText(w: Window, day: Long, end: Long) = when {
        w.from <= day && w.to >= end -> "toute la journée"
        w.from <= day -> "jusqu'à ${Ui.clock(w.to)}"
        w.to >= end -> "dès ${Ui.clock(w.from)}"
        else -> "${Ui.clock(w.from)} – ${Ui.clock(w.to)}"
    }

    /** Il faut un sommeil connu de chaque côté du jour (au plus 18 h avant / après), sinon on ne sait rien. */
    private fun hasData(day: Long, end: Long, sleeps: List<Span>) =
        sleeps.any { it.from < end && it.to > day - 18 * HOUR } &&
            sleeps.any { it.to > day && it.from < end + 18 * HOUR }

    private fun dayRow(
        day: Long, sessions: List<Session>, sleeps: List<Span>, m: Model, now: Long, isPast: Boolean, events: List<Event>,
    ): DaysView.Row {
        val end = Ui.addDays(day, 1)
        val isToday = day == Ui.dayStart(now)
        val data = hasData(day, end, sleeps)
        val wins = Timeline.awake(sleeps, day, end)
        val awake = when {
            !data -> "pas de données"
            wins.isEmpty() -> "endormi"
            else -> wins.joinToString("  ·  ") { windowText(it, day, end) }
        }
        val sp = sleeps.firstOrNull { it.from in day until end }
        val f = m.forecasts.firstOrNull { !it.current && it.onset in day until end }
            ?: m.forecasts.firstOrNull { !it.current && it.wake > day && it.onset < end }
        return DaysView.Row(
            start = day, end = end,
            title = Ui.relDay(day, now),
            awake = awake,
            confidence = if (isPast) null else f?.confidence,
            sleep = sp?.let { "${Ui.clock(it.from)} → ${Ui.clock(it.to)}" } ?: if (data) "—" else "",
            sleepNote = when {
                sp == null -> ""
                sp.predicted && sp.sdFrom > 0 -> "± ${Ui.dur(sp.sdFrom.toLong())}"
                sp.predicted -> "en cours"
                else -> Ui.dur(sp.to - sp.from)
            },
            strong = data,
            hasData = data,
            naps = sessions.filter { it.kind == Kind.NAP && !it.aborted }.map { it.restStart to (it.end ?: now) },
            beds = sessions.flatMap { s ->
                listOfNotNull(
                    if (s.aborted) s.start to (s.end ?: now) else null,
                    if (!s.aborted && s.restStart > s.start) s.start to s.restStart else null,
                )
            },
            marks = sessions.flatMap { it.falseWakes },
            events = events.filter { it.at in day until end },
        )
    }

    /** Détail d'un jour : plages éveillées, créneau sûr, sommeil, événements. */
    private fun showDay(day: Long) {
        val m = lastModel ?: return
        val now = System.currentTimeMillis()
        val end = Ui.addDays(day, 1)
        val sessions = Store.all(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(8))
        }
        fun add(v: View, top: Int = 0) = box.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })
        fun line(t: String, color: Int = Ui.TEXT, sp: Float = 17f, top: Int = 6) = add(Ui.text(this, sp, color).apply { text = t }, top)

        add(Ui.text(this, 22f, Ui.TEXT, Ui.W.MEDIUM).apply { text = Ui.dateLong(day) })
        if (!hasData(day, end, lastSleeps)) {
            line("Pas de données pour ce jour.", Ui.DIM, 15f, 16)
        } else {
            add(Ui.eyebrow(this, "☀  Éveillé", Ui.WAKE), 22)
            val wins = Timeline.awake(lastSleeps, day, end)
            if (wins.isEmpty()) line("endormi toute la journée", Ui.DIM)
            wins.forEach { w ->
                val a = maxOf(w.from, day)
                val b = minOf(w.to, end)
                line("${Ui.clock(a)} → ${if (b >= end) "24:00" else Ui.clock(b)}   ·   ${Ui.dur(b / MIN * MIN - a / MIN * MIN)}")
                if (w.to > now && (w.sdFrom > 0 || w.sdTo > 0)) {
                    w.safe()?.let { (sa, sb) ->
                        val ca = maxOf(sa, day)
                        val cb = minOf(sb, end)
                        if (cb - ca >= 30 * MIN) line("créneau sûr ${Ui.clock(ca)} → ${if (cb >= end) "24:00" else Ui.clock(cb)}", Ui.WAKE, 14f, 2)
                    }
                }
            }
            val sl = lastSleeps.filter { it.from < end && it.to > day }
            if (sl.isNotEmpty()) {
                add(Ui.eyebrow(this, "🌙  Sommeil", Ui.SLEEP), 22)
                sl.forEach { s ->
                    val tag = if (s.predicted && s.sdFrom > 0) "± ${Ui.dur(s.sdFrom.toLong())}" else Ui.dur(s.to - s.from)
                    line("${Ui.dayShort(s.from).substringBefore(" ")} ${Ui.clock(s.from)} → ${Ui.clock(s.to)}   ·   $tag")
                }
            }
            m.forecasts.firstOrNull { !it.current && it.onset in day until end }?.let {
                line("Fiabilité ${(it.confidence * 100).toInt()} % · plus c'est loin, plus la marge grandit", Ui.DIM, 13f, 14)
            }
            val events = mutableListOf<String>()
            Store.events(this).filter { it.at in day until end }.forEach {
                events += (if (it.type == EventType.CAFFEINE) "☕  Caféine à " else "☀  Lumière forte à ") + Ui.clock(it.at)
            }
            sessions.filter { it.aborted && it.start in day until end }.forEach {
                events += "Tentative à ${Ui.clock(it.start)} · ${Ui.dur((it.end ?: now) - it.start)} au lit sans dormir"
            }
            sessions.flatMap { it.stillAwake }.filter { it in day until end }.forEach { events += "Pas encore endormi à ${Ui.clock(it)}" }
            sessions.filter { it.settled != null && it.start in day until end }.forEach {
                events += "Tel en main au lit : ${Ui.dur(it.settled!! - it.start)}"
            }
            sessions.flatMap { it.falseWakes }.filter { it in day until end }.forEach { events += "Rendormi après un réveil à ${Ui.clock(it)}" }
            if (events.isNotEmpty()) {
                add(Ui.eyebrow(this, "Événements"), 22)
                events.forEach { line(it, Ui.DIM, 14f, 6) }
            }
        }
        AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(box) }).setPositiveButton("OK", null).show()
    }

    // ================================================================ journal, suggestions, effets

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(context, Ui.SURFACE, 20)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        visibility = View.GONE
    }

    private fun logEvent(type: EventType, at: Long) {
        Store.addEvent(this, type, at)
        toast((if (type == EventType.CAFFEINE) "☕ Caféine" else "☀ Lumière forte") + " notée à ${Ui.clock(at)}")
        refresh()
    }

    /** Ce qui a été noté depuis le dernier réveil (la « journée » d'un rythme qui tourne). */
    private fun renderLog(events: List<Event>, sessions: List<Session>, now: Long) {
        val since = sessions.filter { !it.aborted && it.kind == Kind.SLEEP }.mapNotNull { it.end }.maxOrNull() ?: (now - DAY)
        fun part(type: EventType, icon: String): String {
            val l = events.filter { it.type == type && it.at >= since }
            return if (l.isEmpty()) "$icon —" else "$icon ×${l.size} (dernier ${Ui.clock(l.last().at)})"
        }
        logInfo.text = "Depuis ton réveil : ${part(EventType.CAFFEINE, "☕")}   ${part(EventType.LIGHT, "☀")}"
    }

    private fun computeSuggestions() {
        val ctx = applicationContext
        Thread {
            val now = System.currentTimeMillis()
            val locked = if (Store.isDemo(ctx)) listOf(Store.demoForgotten(ctx))
            else Usage.unlocked(ctx, now - 7 * DAY, now)?.let { Forgotten.lockedFrom(it, now - 7 * DAY, now) } ?: emptyList()
            runOnUiThread {
                suggestions = locked
                renderSuggestion()
            }
        }.start()
    }

    private fun renderSuggestion() {
        val now = System.currentTimeMillis()
        val c = Forgotten.candidates(suggestions, Store.all(this), Store.dismissed(this), now)
        val first = c.firstOrNull()
        suggestBox.removeAllViews()
        if (first == null) {
            suggestBox.visibility = View.GONE
            return
        }
        val (a, b) = first
        suggestBox.visibility = View.VISIBLE
        suggestBox.addView(Ui.text(this, 15f, Ui.TEXT, Ui.W.MEDIUM).apply { text = "Nuit oubliée ?" })
        suggestBox.addView(Ui.text(this, 13f, Ui.DIM).apply {
            text = "Ton tel est resté verrouillé ${Ui.relDay(a, now).lowercase()} de ${Ui.clock(a)} à ${Ui.clock(b)} " +
                "(${Ui.dur(b - a)}) et rien n'est noté." + if (c.size > 1) " ${c.size - 1} autre(s) ensuite." else ""
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(6), 0, dp(12))
        })
        val row = LinearLayout(this)
        fun choice(label: String, bg: Int, fg: Int, last: Boolean = false, onClick: () -> Unit) =
            row.addView(Ui.pill(this, label, null, bg, fg, 42, 13f).apply { setOnClickListener { onClick(); refresh() } },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (!last) marginEnd = dp(8) })
        choice("Sommeil", Ui.SLEEP, Ui.ON_SLEEP) { Store.put(this, Session(-1, Kind.SLEEP, a, b)) }
        choice("Sieste", Ui.SURFACE_2, Ui.TEXT) { Store.put(this, Session(-1, Kind.NAP, a, b)) }
        choice("Non", Ui.SURFACE_2, Ui.DIM, last = true) { Store.dismiss(this, a) }
        suggestBox.addView(row)
    }

    private fun renderInsights(m: Model, events: List<Event>) {
        insightsBox.removeAllViews()
        if (!m.ready) {
            insightsBox.visibility = View.GONE
            return
        }
        insightsBox.visibility = View.VISIBLE
        insightsBox.addView(Ui.eyebrow(this, "Ce que tes données montrent"))
        fun item(label: String, effect: Effect, unit: String) {
            val row = LinearLayout(this).apply { setPadding(0, dp(14), 0, 0) }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(Ui.text(this, 14f, Ui.TEXT).apply { text = label })
            texts.addView(Ui.text(this, 12f, Ui.FAINT).apply {
                text = "${effect.withN} avec · ${effect.withoutN} sans"
                setPadding(0, dp(4), 0, 0)
            })
            row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val v = effect.delta
            row.addView(Ui.text(this, 14f, if (v == null) Ui.DIM else Ui.SLEEP, Ui.W.MEDIUM).apply {
                gravity = Gravity.END
                text = if (v == null) "encore ${effect.missing} nuit${if (effect.missing > 1) "s" else ""}"
                else "${Insights.describe(v)}\n$unit"
            })
            insightsBox.addView(row)
        }
        item("☕  Caféine < 6 h avant le coucher", Insights.caffeine(m.fits, events), "d'endormissement")
        item("☀  Lumière forte au réveil", Insights.light(m.fits, events, evening = false), "sur la nuit suivante")
        item("☀  Lumière forte avant le coucher", Insights.light(m.fits, events, evening = true), "sur la nuit suivante")
        insightsBox.addView(Ui.text(this, 11f, Ui.FAINT).apply {
            text = "Comparaison entre tes propres nuits, par rapport à ta tendance. Pas un avis médical."
            setPadding(0, dp(14), 0, 0)
        })
    }

    // ================================================================ boutons

    private fun renderCtas(active: Session?) {
        ctas.removeAllViews()
        if (active == null) {
            val row = LinearLayout(this)
            row.addView(Ui.pill(this, "Dormir", R.drawable.ic_moon, Ui.SLEEP, Ui.ON_SLEEP).apply {
                setOnClickListener { Actions.start(this@MainActivity, Kind.SLEEP) }
                setOnLongClickListener { pickStart(Kind.SLEEP); true }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.4f).apply { marginEnd = dp(10) })
            row.addView(Ui.pill(this, "Sieste", R.drawable.ic_sofa, Ui.SURFACE_2, Ui.TEXT).apply {
                setOnClickListener { Actions.start(this@MainActivity, Kind.NAP) }
                setOnLongClickListener { pickStart(Kind.NAP); true }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            ctas.addView(row)
            Actions.resumable(this)?.let { r ->
                ctas.addView(link("Rendormi après ton réveil de ${Ui.clock(r.end!!)} ?") { askResumed(r) })
            }
        } else {
            ctas.addView(Ui.pill(this, "Je suis réveillé", R.drawable.ic_sun, Ui.WAKE, Ui.ON_WAKE).apply {
                setOnClickListener { Actions.wake(this@MainActivity, fromNotif = false) }
                setOnLongClickListener {
                    Pickers.dateTime(this@MainActivity, System.currentTimeMillis(), "Réveillé à…") { t ->
                        if (t <= active.start || t > System.currentTimeMillis()) toast("Heure invalide")
                        else Actions.wake(this@MainActivity, fromNotif = false, at = t)
                    }
                    true
                }
            })
            val row = LinearLayout(this)
            row.addView(Ui.pill(this, "Pas encore endormi", null, Ui.SURFACE_2, Ui.TEXT, 48, 14f).apply {
                setOnClickListener {
                    Actions.stillAwake(this@MainActivity)
                    toast("Noté. Ton endormissement est décalé.")
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            row.addView(Ui.pill(this, "Je me relève", null, Ui.SURFACE_2, Ui.TEXT, 48, 14f).apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Pas sommeil ?")
                        .setMessage("La session est gardée comme tentative : elle ne compte pas comme sommeil.")
                        .setPositiveButton("Je me relève") { _, _ -> Actions.abort(this@MainActivity, fromNotif = false) }
                        .setNegativeButton("Je reste au lit", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            ctas.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            ctas.addView(link("Annuler (erreur de clic)") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Supprimer cette session ?")
                    .setMessage("Rien ne sera enregistré.")
                    .setPositiveButton("Supprimer") { _, _ -> Actions.cancelActive(this@MainActivity) }
                    .setNegativeButton("Garder", null)
                    .show()
            })
        }
    }

    private fun link(label: String, onClick: () -> Unit) = Ui.text(this, 13f, Ui.DIM).apply {
        text = label
        gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(4))
        setOnClickListener { onClick() }
    }

    private fun askResumed(r: Session) {
        AlertDialog.Builder(this)
            .setTitle("Rendormi après ${Ui.clock(r.end!!)} ?")
            .setItems(arrayOf("Oui, et je viens de me réveiller", "Je me rendors maintenant")) { _, i ->
                if (i == 0) Actions.extend(this) else Actions.resume(this)
            }
            .setNegativeButton("Non", null)
            .show()
    }

    private fun pickStart(kind: Kind) {
        Pickers.dateTime(this, System.currentTimeMillis(), if (kind == Kind.SLEEP) "Couché à…" else "Sieste depuis…") { t ->
            if (t > System.currentTimeMillis()) toast("Heure dans le futur") else Actions.start(this, kind, t)
        }
    }

    // ================================================================ menu

    private fun showMenu(anchor: View) {
        val demo = Store.isDemo(this)
        PopupMenu(this, anchor, Gravity.END).apply {
            menu.add(0, 1, 0, "Historique")
            menu.add(0, 2, 1, if (demo) "Quitter le mode démo" else "Mode démo")
            if (!Usage.granted(this@MainActivity)) menu.add(0, 3, 2, "Ignorer le scroll au lit")
            menu.add(0, 4, 3, if (Glance.lockEnabled(this@MainActivity)) "Écran verrouillé : masquer la carte" else "Écran verrouillé : afficher la carte")
            if (Build.VERSION.SDK_INT >= 33) menu.add(0, 5, 4, "Ajouter la tuile rapide")
            menu.add(0, 6, 5, "Ajouter le widget d'accueil")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> startActivity(Intent(this@MainActivity, HistoryActivity::class.java))
                    2 -> Actions.setDemo(this@MainActivity, !demo)
                    3 -> startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    4 -> Glance.setLockEnabled(this@MainActivity, !Glance.lockEnabled(this@MainActivity))
                    5 -> addTile()
                    6 -> android.appwidget.AppWidgetManager.getInstance(this@MainActivity).requestPinAppWidget(
                        android.content.ComponentName(this@MainActivity, GlanceWidget::class.java), null, null,
                    )
                }
                refresh()
                true
            }
            show()
        }
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) return
        getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
            android.content.ComponentName(this, SleepTile::class.java),
            "Dormir",
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_moon),
            mainExecutor,
        ) { }
    }

    private fun askQuitDemo() {
        AlertDialog.Builder(this)
            .setTitle("Mode démo")
            .setMessage("Ces données sont fictives. Tes vraies données sont gardées à part et reviennent en quittant la démo.")
            .setPositiveButton("Quitter la démo") { _, _ -> Actions.setDemo(this, false); refresh() }
            .setNegativeButton("Rester", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

/** Sélecteur date puis heure. */
object Pickers {
    fun dateTime(ctx: Context, initial: Long, title: String, done: (Long) -> Unit) {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = initial }
        android.app.DatePickerDialog(ctx, { _, y, mo, d ->
            android.app.TimePickerDialog(ctx, { _, h, mi ->
                c.set(y, mo, d, h, mi, 0)
                c.set(java.util.Calendar.MILLISECOND, 0)
                done(c.timeInMillis)
            }, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), true)
                .apply { setTitle(title) }.show()
        }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH))
            .apply { setTitle(title) }.show()
    }
}
