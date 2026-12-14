package app.sleepcal

import kotlin.math.max

/** Une plage de sommeil principal, réelle ou prévue. sd = incertitude de chaque bord (0 = connu). */
data class Span(
    val from: Long,
    val to: Long,
    val predicted: Boolean,
    val sdFrom: Double = 0.0,
    val sdTo: Double = 0.0,
) {
    /** Probabilité d'être endormi à t selon cette plage. */
    fun p(t: Long): Double {
        val a = if (sdFrom <= 0) (if (t >= from) 1.0 else 0.0) else phi((t - from) / sdFrom)
        val b = if (sdTo <= 0) (if (t < to) 1.0 else 0.0) else 1 - phi((t - to) / sdTo)
        return a * b
    }
}

/** Une plage éveillée, avec l'incertitude de ses bords. */
data class Window(val from: Long, val to: Long, val sdFrom: Double, val sdTo: Double) {
    /** Partie où l'on est réveillé avec ~80 % de chances (bords resserrés de 1,3 écart-type). */
    fun safe(): Pair<Long, Long>? {
        val a = from + (1.3 * sdFrom).toLong()
        val b = to - (1.3 * sdTo).toLong()
        return if (b - a >= 30 * MIN) a to b else null
    }
}

/** Kotlin pur : enchaîne réel et prévu en une seule frise veille / sommeil. */
object Timeline {

    fun sleeps(sessions: List<Session>, m: Model, now: Long): List<Span> {
        val out = mutableListOf<Span>()
        val current = m.forecasts.firstOrNull { it.current }
        for (s in sessions) {
            if (s.kind != Kind.SLEEP || s.aborted) continue
            val end = s.end
            out += if (end != null) Span(s.restStart, end, predicted = false)
            else Span(s.restStart, max(now, current?.wake ?: now), current != null, 0.0, current?.sdWake ?: 0.0)
        }
        m.forecasts.filter { !it.current }.forEach {
            out += Span(it.onset, it.wake, predicted = true, sdFrom = it.sdOnset, sdTo = it.sdWake)
        }
        return out.sortedBy { it.from }
    }

    /** Plages éveillées dans [from, to) : ce qui n'est pas du sommeil. Plages de moins de 30 min ignorées. */
    fun awake(sleeps: List<Span>, from: Long, to: Long): List<Window> {
        val res = mutableListOf<Window>()
        var cursor = from
        var sdCursor = 0.0
        for (s in sleeps) {
            if (s.to <= cursor) continue
            if (s.from >= to) break
            if (s.from > cursor) res += Window(cursor, s.from, sdCursor, s.sdFrom)
            if (s.to > cursor) {
                cursor = s.to
                sdCursor = s.sdTo
            }
        }
        if (cursor < to) res += Window(cursor, to, sdCursor, 0.0)
        return res.filter { it.to - it.from >= 30 * MIN }
    }

    /** Bords du réel adoucis : l'endormissement est estimé (tel posé + ~15 min), le réveil est un appui. */
    private const val SOFT_ONSET = 20.0 * MIN
    private const val SOFT_WAKE = 8.0 * MIN

    /** Probabilité d'être endormi à t : le réel avant [now] (bords adoucis), la prévision après. */
    fun pAsleep(sleeps: List<Span>, t: Long, now: Long): Double {
        if (t >= now) return sleeps.sumOf { it.p(t) }.coerceAtMost(1.0)
        var best = 0.0
        for (s in sleeps) {
            val inProgress = s.predicted && s.sdFrom == 0.0 // session en cours : début réel, fin pas encore
            if (s.predicted && !inProgress) continue
            if (t < s.from - 3 * SOFT_ONSET || (!inProgress && t > s.to + 3 * SOFT_WAKE)) continue
            val p = phi((t - s.from) / SOFT_ONSET) * (if (inProgress) 1.0 else 1 - phi((t - s.to) / SOFT_WAKE))
            if (p > best) best = p
        }
        return best
    }
}
