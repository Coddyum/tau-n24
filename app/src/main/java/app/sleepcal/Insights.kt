package app.sleepcal

import kotlin.math.abs

enum class EventType { CAFFEINE, LIGHT }

/** Un événement ponctuel noté dans le journal. Caféine : dose totale et part à libération lente, en mg. */
data class Event(
    val id: Long,
    val type: EventType,
    val at: Long,
    val mg: Int? = null,
    val slowMg: Int? = null,
    val label: String? = null,
)

/** Effet mesuré : moyenne avec / sans, en ms. null tant qu'il manque des nuits. */
data class Effect(val withN: Int, val withoutN: Int, val delta: Double?) {
    val missing: Int get() = maxOf(0, Insights.MIN_GROUP - withN) + maxOf(0, Insights.MIN_GROUP - withoutN)
}

/**
 * Kotlin pur. Compare tes nuits entre elles, sans conseil médical :
 *  - caféine encore active à l'endormissement (≥ 50 mg, voir [Caffeine]) → endormissement plus tard ?
 *  - lumière forte en « soir biologique » (4 h avant ton coucher) ou en « matin biologique »
 *    (3 h après ton réveil) → la nuit suivante arrive plus tard / plus tôt que prévu ?
 */
object Insights {
    const val MIN_GROUP = 3
    const val EVENING_WINDOW = 4 * HOUR
    const val MORNING_WINDOW = 3 * HOUR

    private fun compare(with: List<Double>, without: List<Double>) = Effect(
        with.size, without.size,
        if (with.size >= MIN_GROUP && without.size >= MIN_GROUP) with.average() - without.average() else null,
    )

    fun caffeine(fits: List<NightFit>, events: List<Event>): Effect {
        val (w, wo) = fits.partition { f -> Caffeine.active(events, f.onset) >= Caffeine.ACTIVE_THRESHOLD }
        return compare(w.map { it.delay }, wo.map { it.delay })
    }

    /**
     * Décalage d'une nuit à la suivante (Δ = retard(b) − retard(a)) selon la lumière reçue
     * pendant l'éveil entre les deux : juste après le réveil (matin biologique)
     * ou juste avant le coucher suivant (soir biologique).
     */
    fun light(fits: List<NightFit>, events: List<Event>, evening: Boolean): Effect {
        val light = events.filter { it.type == EventType.LIGHT }.map { it.at }
        val shifts = fits.zipWithNext().filter { (a, b) -> b.onset - a.onset < 40 * HOUR }
        val (w, wo) = shifts.partition { (a, b) ->
            light.any {
                if (evening) it in (b.onset - EVENING_WINDOW) until b.onset
                else it in a.wake until (a.wake + MORNING_WINDOW)
            }
        }
        return compare(w.map { (a, b) -> b.delay - a.delay }, wo.map { (a, b) -> b.delay - a.delay })
    }

    /** « +42 min » / « −18 min » / « aucun effet net ». */
    fun describe(delta: Double): String =
        if (abs(delta) < 10 * MIN) "pas d'effet net" else Ui.signed(delta.toLong())
}

/** Kotlin pur : périodes de tel verrouillé assez longues pour être une nuit non notée. */
object Forgotten {
    const val MIN_LOCK = 4 * HOUR
    const val MAX_LOCK = 16 * HOUR // au-delà : trou dans l'historique système, pas une nuit

    fun candidates(
        locked: List<Pair<Long, Long>>,
        sessions: List<Session>,
        dismissed: Set<Long>,
        now: Long,
    ): List<Pair<Long, Long>> = locked
        .filter { (a, b) -> b - a in MIN_LOCK..MAX_LOCK && b < now - 10 * MIN }
        .filter { (a, _) -> (a / MIN) !in dismissed }
        .filter { (a, b) ->
            sessions.none { s ->
                val e = s.end ?: now
                minOf(b, e) - maxOf(a, s.start) > 30 * MIN
            }
        }
        .sortedByDescending { it.first }

    /** Complément des plages déverrouillées dans [from, to). */
    fun lockedFrom(unlocked: List<Pair<Long, Long>>, from: Long, to: Long): List<Pair<Long, Long>> {
        val out = mutableListOf<Pair<Long, Long>>()
        var cursor = from
        for ((a, b) in unlocked.sortedBy { it.first }) {
            // la 1re plage commence au bord de la fenêtre : son vrai début est inconnu, on l'ignore
            if (a > cursor && cursor != from) out += cursor to a
            cursor = maxOf(cursor, b)
        }
        if (cursor < to) out += cursor to to
        return out
    }
}
