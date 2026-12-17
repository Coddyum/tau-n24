package app.sleepcal

import android.content.Context
import kotlin.math.roundToInt

/** Ce qu'on dit d'un jour : sa ligne de calendrier et sa fiche. Partagé par l'accueil et le calendrier. */
object Days {

    /** Il faut un sommeil connu de chaque côté du jour (au plus 18 h avant / après), sinon on ne sait rien. */
    fun hasData(day: Long, end: Long, sleeps: List<Span>) =
        sleeps.any { it.from < end && it.to > day - 18 * HOUR } &&
            sleeps.any { it.to > day && it.from < end + 18 * HOUR }

    /** « aujourd'hui 13:18 », « demain 06:23 », « ven. 19 06:23 ». */
    fun moment(t: Long, now: Long) = "${Ui.relDay(t, now).lowercase()} ${Ui.clock(t)}"

    /** « ven. » ajouté quand l'heure tombe un autre jour que [from] : sinon on ne sait pas où ça s'arrête. */
    private fun suffix(t: Long, from: Long) =
        if (Ui.dayStart(t) == Ui.dayStart(from)) "" else " " + Ui.day(t).substringBefore(" ").lowercase()

    /**
     * Les plages d'éveil entières qui touchent ce jour. Un rythme N24 traverse minuit sans arrêt :
     * couper à minuit donnait deux bouts (« jusqu'à 05:42 · dès 13:18 ») au lieu d'une plage continue.
     */
    fun awakeAround(sleeps: List<Span>, day: Long, end: Long): List<Window> =
        Timeline.awake(sleeps, day - DAY, end + DAY).filter { it.to > day && it.from < end }

    /** Ligne de calendrier : la plage d'éveil qui commence ce jour-là, sinon celle qui s'y termine. */
    fun awakeLine(sleeps: List<Span>, day: Long, end: Long): String {
        val wins = awakeAround(sleeps, day, end)
        if (wins.isEmpty()) return "endormi"
        val w = wins.firstOrNull { it.from in day until end } ?: wins.first()
        return if (w.from < day) "jusqu'à ${Ui.clock(w.to)}${suffix(w.to, day)}"
        else "${Ui.clock(w.from)} → ${Ui.clock(w.to)}${suffix(w.to, w.from)}"
    }

    /** La fiabilité en mots : un pourcentage seul ne dit pas de quoi il parle. */
    fun confidenceWord(c: Double, feminine: Boolean = false) = when {
        c >= 0.65 -> "fiable"
        c >= 0.35 -> if (feminine) "approximative" else "approximatif"
        else -> if (feminine) "incertaine" else "incertain"
    }

    /** Au-delà de 4 h de marge, les heures restent affichées mais grisées : ordre de grandeur seulement. */
    const val VAGUE_SD = 4.0 * HOUR

    fun vague(m: Model, day: Long, end: Long, now: Long) =
        end > now && m.forecasts.any { !it.current && it.wake > maxOf(day, now) && it.onset < end && it.sdOnset > VAGUE_SD }

    private fun forecastOf(m: Model, day: Long, end: Long) =
        m.forecasts.firstOrNull { !it.current && it.onset in day until end }

    /** [past] : on montre quand tu as dormi ; sinon la plage d'éveil, ce qui sert à planifier. */
    fun row(
        day: Long, now: Long, sessions: List<Session>, sleeps: List<Span>, m: Model, events: List<Event>,
        past: Boolean, hint: Boolean = false,
    ): DaysView.Row {
        val end = Ui.addDays(day, 1)
        val data = hasData(day, end, sleeps)
        val blur = !past && data && vague(m, day, end, now)
        val detail = when {
            !data -> ""
            // passé : seulement le réel (et la nuit en cours), jamais une prévision
            past -> sleeps.filter { it.from in day until end && (!it.predicted || it.sdFrom == 0.0) }.joinToString(" · ") {
                if (it.to > now) "dès ${Ui.clock(it.from)}" else "${Ui.clock(it.from)} → ${Ui.clock(it.to)}${suffix(it.to, it.from)}"
            }
            else -> awakeLine(sleeps, day, end)
        }
        val f = forecastOf(m, day, end)
        return DaysView.Row(
            start = day, end = end,
            title = Ui.relDay(day, now),
            detail = detail,
            detailIcon = if (detail.isEmpty()) 0 else if (past) R.drawable.ic_moon else R.drawable.ic_sun,
            muted = blur,
            hint = if (hint && !past && data && f != null) confidenceWord(f.confidence) else "",
            hasData = data,
            today = day == Ui.dayStart(now),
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

    /** Fiche d'un jour, en phrases : éveil (et créneau sûr), sommeil, journal. */
    fun show(ctx: Context, day: Long, m: Model, sleeps: List<Span>) {
        val now = System.currentTimeMillis()
        val end = Ui.addDays(day, 1)
        val sheet = Sheet(ctx)
        val f = forecastOf(m, day, end)
        val blur = day > now && vague(m, day, end, now)
        val sub = when {
            f == null || !hasData(day, end, sleeps) -> null
            blur -> "Prévision très incertaine : à ${Ui.margin(f.sdOnset)} près. Elle se resserre à chaque nuit enregistrée."
            else -> "Prévision ${confidenceWord(f.confidence, feminine = true)}, ${(f.confidence * 100).roundToInt()} % de chances à 1 h près"
        }
        sheet.title(Ui.dateLong(day), sub)
        if (!hasData(day, end, sleeps)) {
            sheet.note("Pas de données pour ce jour.", top = 18).show()
            return
        }

        fun line(sentence: String, detail: String) {
            sheet.note(sentence, Ui.TEXT, top = 16, sp = 16f)
            sheet.note(detail, Ui.DIM, top = 4, sp = 13f)
        }
        // à l'intérieur du jour : l'heure seule ; en dehors : l'heure avec son jour
        fun at(t: Long) = if (Ui.dayStart(t) == day) Ui.clock(t) else moment(t, now)
        fun verb(from: Long, to: Long, past: String, present: String, future: String) =
            if (to <= now) past else if (from <= now) present else future

        // Un jour N24 est traversé par deux plages d'éveil séparées par un sommeil : on raconte la journée
        // dans l'ordre plutôt que de lister deux fois « tu seras réveillé ».
        val items = mutableListOf<Pair<Long, () -> Unit>>()
        awakeAround(sleeps, day, end).forEach { w ->
            items += w.from to {
                val v = verb(w.from, w.to, "Tu étais réveillé", "Tu es réveillé", "Tu seras réveillé")
                if (w.from < day) line("$v jusqu'à ${at(w.to)}", "depuis ${moment(w.from, now)} · ${Ui.dur(w.to - w.from)} en tout")
                else line("$v de ${Ui.clock(w.from)} jusqu'à ${at(w.to)}", Ui.dur(w.to - w.from))
                if (w.to > now && (w.sdFrom > 0 || w.sdTo > 0)) w.safe()?.let { (sa, sb) ->
                    if (sb - sa >= 30 * MIN)
                        sheet.note("Créneau sûr pour tes rendez-vous : ${at(sa)} → ${at(sb)}", Ui.WAKE, 6, 13f)
                }
            }
        }
        sleeps.filter { it.from < end && it.to > day }.forEach { sp ->
            items += sp.from to {
                val v = verb(sp.from, sp.to, "Tu as dormi", "Tu dors", "Tu vas dormir")
                val detail = Ui.dur(sp.to - sp.from) +
                    if (sp.predicted && sp.sdFrom > 0) " · à ${Ui.margin(sp.sdFrom)} près" else ""
                if (sp.from <= now && sp.to > now) line("$v depuis ${at(sp.from)}, réveil vers ${at(sp.to)}", detail)
                else line("$v de ${at(sp.from)} à ${at(sp.to)}", detail)
            }
        }
        if (items.isEmpty()) sheet.note("Tu dors toute la journée.", Ui.TEXT, 16, 16f)
        items.sortedBy { it.first }.forEach { it.second() }

        val sessions = Store.all(ctx)
        val notes = mutableListOf<Pair<String, String>>()
        Store.events(ctx).filter { it.at in day until end }.forEach {
            notes += Ui.clock(it.at) to if (it.type == EventType.CAFFEINE)
                "${it.label ?: "Caféine"} · ${it.mg ?: Caffeine.DEFAULT_MG} mg"
            else "Lumière forte"
        }
        sessions.filter { it.aborted && it.start in day until end }.forEach {
            notes += Ui.clock(it.start) to "Au lit sans dormir · ${Ui.dur((it.end ?: now) - it.start)}"
        }
        sessions.flatMap { it.stillAwake }.filter { it in day until end }.forEach { notes += Ui.clock(it) to "Pas encore endormi" }
        sessions.filter { it.settled != null && it.start in day until end }.forEach {
            notes += Ui.clock(it.start) to "Tel en main au lit · ${Ui.dur(it.settled!! - it.start)}"
        }
        sessions.flatMap { it.falseWakes }.filter { it in day until end }.forEach { notes += Ui.clock(it) to "Rendormi après un réveil" }
        if (notes.isNotEmpty()) {
            sheet.section("Journal")
            notes.sortedBy { it.first }.forEach { (t, what) -> sheet.pair(what, t, Ui.DIM) }
        }
        sheet.show()
    }
}
