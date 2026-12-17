package app.sleepcal

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.sleepcal.Ui.dp
import kotlin.math.roundToInt

/**
 * Accueil : une seule question à la fois.
 *  1. Quand je dors (ou me réveille) ?  2. Les 7 prochains jours.  3. Noter caféine / lumière.
 * Le reste (calendrier complet, statistiques, effets) vit dans ses propres écrans.
 */
class MainActivity : Activity() {

    private companion object {
        const val WEEK = 7
    }

    private lateinit var date: TextView
    private lateinit var demoChip: TextView
    private lateinit var heroLabel: TextView
    private lateinit var heroBig: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroBar: ProgressLine
    private lateinit var heroCaption: TextView
    private lateinit var heroNote: TextView
    private lateinit var suggestBox: LinearLayout
    private lateinit var usageCard: View
    private lateinit var weekTitle: TextView
    private lateinit var week: DaysView
    private lateinit var weekNote: TextView
    private lateinit var rhythmCard: View
    private lateinit var rhythmValue: TextView
    private lateinit var cafeLine: TextView
    private lateinit var logBox: LinearLayout
    private var logPresets: List<Caffeine.Preset>? = null
    private lateinit var ctas: LinearLayout

    private var lastSleeps: List<Span> = emptyList()
    private var lastModel: Model? = null
    private var suggestions: List<Pair<Long, Long>> = emptyList()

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

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun buildUi(): View {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ctas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val shell = Ui.scaffold(this, content, ctas)

        // ---- en haut : la date, et c'est tout
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        date = Ui.text(this, 15f, Ui.DIM)
        top.addView(date, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        demoChip = Ui.text(this, 13f, Ui.WAKE).apply {
            text = "Démo"
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE, 16))
            setOnClickListener { askQuitDemo() }
        }
        top.addView(demoChip)
        top.addView(Ui.iconButton(this, R.drawable.ic_more).apply { setOnClickListener { showMenu() } },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(6); marginEnd = -dp(12) })
        content.addView(top)

        // ---- la réponse à « quand je dors ? »
        heroLabel = Ui.text(this, 16f, Ui.DIM)
        heroBig = Ui.text(this, 84f, Ui.TEXT, Ui.W.LIGHT).apply { letterSpacing = -0.02f }
        heroSub = Ui.text(this, 17f, Ui.DIM)
        heroBar = ProgressLine(this)
        heroCaption = Ui.text(this, 14f, Ui.FAINT)
        heroNote = Ui.text(this, 14f, Ui.DIM).apply { setLineSpacing(dp(4).toFloat(), 1f) }
        content.addView(heroLabel, lp(52))
        content.addView(heroBig, lp(10))
        content.addView(heroSub, lp(10))
        content.addView(heroBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(30); marginStart = -dp(11); marginEnd = -dp(11)
        })
        content.addView(heroCaption, lp(6))
        content.addView(heroNote, lp(18))

        // ---- nuit oubliée ? (seulement quand il y a quelque chose à confirmer)
        suggestBox = Ui.card(this).apply { visibility = View.GONE }
        content.addView(suggestBox, lp(40))

        // ---- accès utilisation : proposé pendant le calibrage, ensuite seulement dans le menu
        usageCard = Ui.card(this).apply {
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE, 26))
            addView(Ui.text(context, 16f, Ui.TEXT).apply { text = "Ignorer le scroll au lit" })
            addView(Ui.text(context, 14f, Ui.DIM).apply {
                text = "Autorise l'accès aux données d'utilisation : l'app saura quand ton tel est vraiment posé."
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(8), 0, dp(12))
            })
            addView(Ui.text(context, 15f, Ui.SLEEP).apply { text = "Autoriser" })
            setOnClickListener { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        content.addView(usageCard, lp(12))

        // ---- les 7 prochains jours
        val weekCard = Ui.card(this).apply { setPadding(dp(20), dp(20), dp(20), dp(8)) }
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { open(CalendarActivity::class.java) }
        }
        weekTitle = Ui.text(this, 17f, Ui.TEXT)
        head.addView(weekTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(Ui.text(this, 14f, Ui.DIM).apply { text = "Tout voir" })
        weekCard.addView(head)
        week = DaysView(this).apply { onDayTap = { i -> lastModel?.let { m -> Days.show(this@MainActivity, rows[i].start, m, lastSleeps) } } }
        weekCard.addView(week, lp(14))
        weekNote = Ui.text(this, 13f, Ui.FAINT).apply { setLineSpacing(dp(3).toFloat(), 1f) }
        weekCard.addView(weekNote, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })
        content.addView(weekCard, lp(12))

        // ---- ton rythme, en une ligne
        rhythmCard = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE, 26))
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(Ui.text(context, 16f, Ui.TEXT).apply { text = "Ton rythme" }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            rhythmValue = Ui.text(context, 15f, Ui.DIM)
            addView(rhythmValue)
            setOnClickListener { open(RhythmActivity::class.java) }
        }
        content.addView(rhythmCard, lp(12))

        // ---- noter : un bouton par produit habituel, plus lumière et « autre »
        logBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(logBox, lp(36))
        cafeLine = Ui.text(this, 13f, Ui.FAINT).apply { gravity = Gravity.CENTER }
        content.addView(cafeLine, lp(12))

        return shell.root
    }

    private fun open(c: Class<*>) = startActivity(Intent(this, c))

    // ================================================================ rendu

    private fun refresh() {
        val now = System.currentTimeMillis()
        val sessions = Store.all(this)
        val active = sessions.firstOrNull { it.end == null }
        val today = Ui.dayStart(now)
        val events = Store.events(this)
        val m = Predictor.build(sessions, now, Ui.addDays(today, WEEK + 1), events)
        val sleeps = Timeline.sleeps(sessions, m, now)
        lastSleeps = sleeps
        lastModel = m

        date.text = Ui.dateLong(now)
        demoChip.visibility = if (Store.isDemo(this)) View.VISIBLE else View.GONE
        usageCard.visibility = if (!m.ready && !Usage.granted(this)) View.VISIBLE else View.GONE

        renderHero(m, sessions, active, now)
        renderSuggestion()

        // prêt : aujourd'hui → J+6, toujours ; en calibrage : les 7 derniers jours (pour voir que ça enregistre)
        if (m.ready) {
            weekTitle.text = "Prochains jours"
            week.rows = (0 until WEEK).map { Days.row(Ui.addDays(today, it), now, sessions, sleeps, m, events, past = false) }
            weekNote.text = if (week.rows.any { it.muted }) "Heures en gris : encore très incertaines, à plus de 4 h près." else ""
        } else {
            weekTitle.text = "Tes dernières nuits"
            week.rows = (WEEK - 1 downTo 0).map { Days.row(Ui.addDays(today, -it), now, sessions, sleeps, m, events, past = true) }
            weekNote.text = ""
        }
        weekNote.visibility = if (weekNote.text.isEmpty()) View.GONE else View.VISIBLE
        week.sleeps = sleeps
        week.now = now
        week.update()

        rhythmCard.visibility = if (m.ready) View.VISIBLE else View.GONE
        m.drift?.let { rhythmValue.text = "${Ui.signed(it)} / jour" }

        renderLogButtons()
        renderCafe(events, sessions, m, active, now)
        renderCtas(active)
        Glance.refresh(this)
    }

    private fun renderHero(m: Model, sessions: List<Session>, active: Session?, now: Long) {
        val lastWake = sessions.filter { !it.aborted && it.kind == Kind.SLEEP }.mapNotNull { it.end }.maxOrNull()
        val next = m.forecasts.firstOrNull { !it.current }
        val current = m.forecasts.firstOrNull { it.current }
        var bar: Float? = null
        var barColor = Ui.SLEEP
        var caption = ""
        var note = ""
        var big: CharSequence = "—"
        var sub = ""

        when {
            active != null && active.kind == Kind.SLEEP && current != null -> {
                heroLabel.text = "Réveil prévu"
                big = bigTime(current.wake, now)
                sub = "dans ${Ui.dur(current.wake - now)}, à ${Ui.margin(current.sdWake)} près"
                bar = (now - active.start).toFloat() / (current.wake - active.start)
                caption = active.stillAwake.maxOrNull()?.let { "Pas encore endormi à ${Ui.clock(it)}" }
                    ?: "Couché ${Ui.at(active.start, now)}"
            }
            active != null -> {
                heroLabel.text = if (active.kind == Kind.SLEEP) "Au lit depuis" else "Sieste depuis"
                big = bigTime(active.start, now)
                sub = Ui.dur(now - active.start)
                if (!m.ready) note = "Calibrage : ${m.nights} / ${Predictor.MIN_NIGHTS} nuits"
            }
            !m.ready -> {
                heroLabel.text = "Calibrage"
                big = "${m.nights} / ${Predictor.MIN_NIGHTS}"
                sub = "nuits enregistrées"
                bar = m.nights / Predictor.MIN_NIGHTS.toFloat()
                note = "Touche « Dormir » en te couchant et « Je suis réveillé » au lever. " +
                    "Les prévisions arrivent après ${Predictor.MIN_NIGHTS} nuits."
            }
            next != null -> {
                val late = next.onset - now < 20 * MIN
                val vague = next.sdOnset > Days.VAGUE_SD
                heroLabel.text = "Prochain sommeil"
                big = if (late) "Maintenant" else bigTime(next.onset, now)
                sub = when {
                    late && vague -> "selon ta tendance, encore très incertaine"
                    late -> "c'est l'heure prévue de ton sommeil"
                    vague -> "dans ${Ui.dur(next.onset - now)}, estimation encore très incertaine"
                    else -> "dans ${Ui.dur(next.onset - now)}, à ${Ui.margin(next.sdOnset)} près"
                }
                // depuis le dernier vrai réveil (pas une sieste), et seulement s'il est récent
                if (lastWake != null && next.onset > lastWake && now - lastWake < 30 * HOUR) {
                    bar = (now - lastWake).toFloat() / (next.onset - lastWake)
                    barColor = Ui.WAKE
                    caption = "Réveillé ${Ui.at(lastWake, now)}"
                }
            }
            else -> heroLabel.text = "Prochain sommeil"
        }
        if (m.ready && m.nights < Predictor.CALIBRATED_NIGHTS && note.isEmpty()) {
            val left = Predictor.CALIBRATED_NIGHTS - m.nights
            note = "Encore $left nuit${if (left > 1) "s" else ""} pour des prévisions bien calées."
        }

        heroBig.text = big
        heroBig.textSize = if (big.length > 7) 56f else 84f
        heroSub.text = sub
        heroSub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
        heroBar.visibility = if (bar == null) View.GONE else View.VISIBLE
        bar?.let { heroBar.fraction = it; heroBar.color = barColor }
        heroCaption.text = caption
        heroCaption.visibility = if (caption.isEmpty()) View.GONE else View.VISIBLE
        heroNote.text = note
        heroNote.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
    }

    /** « 03:25 » avec « demain » en petit s'il ne s'agit pas d'aujourd'hui. */
    private fun bigTime(t: Long, now: Long): CharSequence {
        val sb = SpannableStringBuilder(Ui.clock(t))
        if (Ui.dayStart(t) != Ui.dayStart(now)) {
            val start = sb.length
            sb.append("  ").append(Ui.relDay(t, now).lowercase())
            sb.setSpan(AbsoluteSizeSpan(22, true), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(Ui.DIM), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    /** Une seule ligne, et seulement si de la caféine a été notée depuis le réveil. */
    private fun renderCafe(events: List<Event>, sessions: List<Session>, m: Model, active: Session?, now: Long) {
        val since = sessions.filter { !it.aborted && it.kind == Kind.SLEEP }.mapNotNull { it.end }.maxOrNull() ?: (now - DAY)
        val cafe = events.filter { it.type == EventType.CAFFEINE && it.at >= since }
        var text = ""
        if (cafe.isNotEmpty()) {
            text = "${cafe.sumOf { it.mg ?: Caffeine.DEFAULT_MG }} mg de caféine depuis ton réveil"
            val next = m.forecasts.firstOrNull { !it.current }
            if (next != null && active == null) {
                val left = Caffeine.active(events, next.onset).roundToInt()
                if (left >= 10) text += "\n≈ $left mg encore actifs au coucher"
                val shift = next.caffeineShift
                if (shift > 10 * MIN) text += "\nelle repousse ton coucher d'environ ${Ui.dur(shift)}"
                else if (shift < -10 * MIN) text += "\nmoins que d'habitude : coucher avancé d'environ ${Ui.dur(shift)}"
            }
        }
        cafeLine.text = text
        cafeLine.setLineSpacing(dp(4).toFloat(), 1f)
        cafeLine.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    // ================================================================ journal

    /** Reconstruit les boutons seulement si les produits ont changé. */
    private fun renderLogButtons() {
        val presets = Store.presets(this)
        if (presets == logPresets) return
        logPresets = presets
        logBox.removeAllViews()
        fun later(title: String, done: (Long) -> Unit) =
            Pickers.dateTime(this, System.currentTimeMillis(), title) { t ->
                if (t > System.currentTimeMillis()) toast("Heure dans le futur") else done(t)
            }
        val buttons = presets.take(2).map { p ->
            Ui.chip(this, Caffeine.short(p), R.drawable.ic_coffee, Ui.CAFE).apply {
                setOnClickListener { logEvent(EventType.CAFFEINE, System.currentTimeMillis(), p) }
                setOnLongClickListener { later("${Caffeine.short(p)} pris à…") { logEvent(EventType.CAFFEINE, it, p) }; true }
            }
        } + Ui.chip(this, "Lumière forte", R.drawable.ic_sun, Ui.WAKE).apply {
            setOnClickListener { logEvent(EventType.LIGHT, System.currentTimeMillis()) }
            setOnLongClickListener { later("Lumière forte à…") { logEvent(EventType.LIGHT, it) }; true }
        } + Ui.chip(this, "Autre", R.drawable.ic_add, Ui.DIM).apply {
            setOnClickListener { chooseCaffeine(System.currentTimeMillis()) }
            setOnLongClickListener { later("Caféine prise à…") { chooseCaffeine(it) }; true }
        }
        buttons.chunked(2).forEachIndexed { i, pair ->
            val row = LinearLayout(this)
            pair.forEachIndexed { j, b ->
                row.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (j == 0) marginEnd = dp(12) })
            }
            logBox.addView(row, lp(if (i == 0) 0 else 12))
        }
    }

    private fun logEvent(type: EventType, at: Long, preset: Caffeine.Preset? = null) {
        Store.addEvent(this, type, at, preset)
        val what = if (type == EventType.CAFFEINE) preset?.let { "${Caffeine.short(it)} (${it.mg} mg)" } ?: "Caféine" else "Lumière forte"
        toast("$what · noté à ${Ui.clock(at)}")
        refresh()
    }

    private fun presetSub(p: Caffeine.Preset) =
        "${p.mg} mg" + if (p.slowMg > 0) " · dont ${p.slowMg} mg à libération lente" else ""

    /** Quel produit ? La dose et la part lente changent beaucoup ce qui reste au coucher. */
    private fun chooseCaffeine(at: Long) {
        val sheet = Sheet(this).title("Quelle caféine ?", if (System.currentTimeMillis() - at > 5 * MIN) "Prise à ${Ui.clock(at)}" else null)
            .gap(6)
        Store.presets(this).forEach { p -> sheet.item(p.name, presetSub(p)) { logEvent(EventType.CAFFEINE, at, p) } }
        sheet.gap(6).item("Modifier les doses", color = Ui.DIM) { editPresets() }.show()
    }

    private fun editPresets() {
        val presets = Store.presets(this)
        val sheet = Sheet(this).title("Doses par prise", "Les chiffres sont sur le paquet.").gap(6)
        presets.forEachIndexed { i, p -> sheet.item(p.name, presetSub(p)) { editPreset(presets, i) } }
        sheet.gap(6).item("Ajouter un produit", color = Ui.SLEEP) { editPreset(presets, presets.size) }.show()
    }

    private fun editPreset(presets: List<Caffeine.Preset>, index: Int) {
        val p = presets.getOrNull(index) ?: Caffeine.Preset("", 100, 0)
        fun field(hint: String, value: String, number: Boolean) = android.widget.EditText(this).apply {
            this.hint = hint
            setText(value)
            if (number) inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val name = field("Nom (ex. Holy Energy · 1 dose)", p.name, false)
        val mg = field("Caféine totale par prise (mg)", if (p.name.isEmpty()) "" else p.mg.toString(), true)
        val slow = field("dont libération lente (mg)", if (p.name.isEmpty()) "" else p.slowMg.toString(), true)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            listOf(name, mg, slow).forEach { addView(it) }
            addView(Ui.text(context, 13f, Ui.DIM).apply {
                text = "« Libération prolongée / ciblée / microencapsulée » = part lente."
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(10), 0, 0)
            })
        }
        val b = AlertDialog.Builder(this)
            .setTitle(if (index < presets.size) "Modifier" else "Nouveau produit")
            .setView(box)
            .setPositiveButton("Enregistrer") { _, _ ->
                val total = mg.text.toString().toIntOrNull()
                if (name.text.isBlank() || total == null || total <= 0) { toast("Nom et dose obligatoires"); return@setPositiveButton }
                val n = Caffeine.Preset(name.text.toString().trim(), total, (slow.text.toString().toIntOrNull() ?: 0).coerceIn(0, total))
                Store.savePresets(this, if (index < presets.size) presets.toMutableList().also { it[index] = n } else presets + n)
                refresh()
            }
            .setNegativeButton("Annuler", null)
        if (index < presets.size && presets.size > 1) b.setNeutralButton("Supprimer") { _, _ ->
            Store.savePresets(this, presets.filterIndexed { i, _ -> i != index })
        }
        b.show()
    }

    // ================================================================ nuit oubliée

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
        suggestBox.addView(Ui.text(this, 16f, Ui.TEXT).apply { text = "Nuit oubliée ?" })
        suggestBox.addView(Ui.text(this, 14f, Ui.DIM).apply {
            text = "Ton tel n'a pas bougé ${Ui.relDay(a, now).lowercase()} de ${Ui.clock(a)} à ${Ui.clock(b)}, et rien n'est noté."
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(8), 0, dp(16))
        })
        val row = LinearLayout(this)
        fun choice(label: String, bg: Int, fg: Int, last: Boolean = false, onClick: () -> Unit) =
            row.addView(Ui.pill(this, label, null, bg, fg, 44, 14f).apply { setOnClickListener { onClick(); refresh() } },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (!last) marginEnd = dp(8) })
        choice("Sommeil", Ui.SLEEP, Ui.ON_SLEEP) { Store.put(this, Session(-1, Kind.SLEEP, a, b)) }
        choice("Sieste", Ui.SURFACE_2, Ui.TEXT) { Store.put(this, Session(-1, Kind.NAP, a, b)) }
        choice("Non", Ui.SURFACE_2, Ui.DIM, last = true) { Store.dismiss(this, a) }
        suggestBox.addView(row)
    }

    // ================================================================ boutons

    private fun renderCtas(active: Session?) {
        ctas.removeAllViews()
        if (active == null) {
            val row = LinearLayout(this)
            row.addView(Ui.pill(this, "Dormir", R.drawable.ic_moon, Ui.SLEEP, Ui.ON_SLEEP).apply {
                setOnClickListener { Actions.start(this@MainActivity, Kind.SLEEP) }
                setOnLongClickListener { pickStart(Kind.SLEEP); true }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.6f).apply { marginEnd = dp(10) })
            row.addView(Ui.pill(this, "Sieste", R.drawable.ic_sofa, Ui.SURFACE_2, Ui.TEXT).apply {
                setOnClickListener { Actions.start(this@MainActivity, Kind.NAP) }
                setOnLongClickListener { pickStart(Kind.NAP); true }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            ctas.addView(row)
            Actions.resumable(this)?.let { r ->
                ctas.addView(Ui.link(this, "Rendormi après ton réveil de ${Ui.clock(r.end!!)} ?") { askResumed(r) })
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
            row.addView(Ui.pill(this, "Pas encore endormi", null, Ui.SURFACE, Ui.TEXT, 48, 14f).apply {
                setOnClickListener {
                    Actions.stillAwake(this@MainActivity)
                    toast("Noté : ton endormissement est décalé")
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            row.addView(Ui.pill(this, "Je me relève", null, Ui.SURFACE, Ui.TEXT, 48, 14f).apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Pas sommeil ?")
                        .setMessage("La session est gardée comme tentative : elle ne compte pas comme sommeil.")
                        .setPositiveButton("Je me relève") { _, _ -> Actions.abort(this@MainActivity, fromNotif = false) }
                        .setNegativeButton("Je reste au lit", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            ctas.addView(row, lp(10))
            ctas.addView(Ui.link(this, "Annuler (erreur de clic)") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Supprimer cette session ?")
                    .setMessage("Rien ne sera enregistré.")
                    .setPositiveButton("Supprimer") { _, _ -> Actions.cancelActive(this@MainActivity) }
                    .setNegativeButton("Garder", null)
                    .show()
            })
        }
    }

    private fun askResumed(r: Session) {
        Sheet(this).title("Rendormi après ${Ui.clock(r.end!!)} ?").gap(6)
            .item("Oui, et je viens de me réveiller") { Actions.extend(this) }
            .item("Je me rendors maintenant") { Actions.resume(this) }
            .item("Non", color = Ui.DIM) { }
            .show()
    }

    private fun pickStart(kind: Kind) {
        Pickers.dateTime(this, System.currentTimeMillis(), if (kind == Kind.SLEEP) "Couché à…" else "Sieste depuis…") { t ->
            if (t > System.currentTimeMillis()) toast("Heure dans le futur") else Actions.start(this, kind, t)
        }
    }

    // ================================================================ menu

    private fun showMenu() {
        val demo = Store.isDemo(this)
        val lock = Glance.lockEnabled(this)
        val sheet = Sheet(this)
            .item("Calendrier", "60 jours de prévisions, 30 jours passés") { open(CalendarActivity::class.java) }
            .item("Ton rythme", "Décalage, durées, effets caféine et lumière") { open(RhythmActivity::class.java) }
            .item("Historique", "Corriger ou ajouter une session") { open(HistoryActivity::class.java) }
            .gap(8)
        if (!Usage.granted(this)) sheet.item("Ignorer le scroll au lit", "Accès aux données d'utilisation") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        sheet.item("Écran verrouillé", if (lock) "Carte affichée · toucher pour masquer" else "Carte masquée · toucher pour afficher") {
            Glance.setLockEnabled(this, !lock); refresh()
        }
        if (Build.VERSION.SDK_INT >= 33) sheet.item("Ajouter la tuile rapide") { addTile() }
        sheet.item("Ajouter le widget d'accueil") {
            android.appwidget.AppWidgetManager.getInstance(this).requestPinAppWidget(
                android.content.ComponentName(this, GlanceWidget::class.java), null, null,
            )
        }
        sheet.item(if (demo) "Quitter le mode démo" else "Mode démo", if (demo) null else "Données fictives, tes vraies données restent à part") {
            Actions.setDemo(this, !demo); refresh()
        }
        sheet.show()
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
