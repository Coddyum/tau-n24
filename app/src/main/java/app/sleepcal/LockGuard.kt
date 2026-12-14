package app.sleepcal

/**
 * Garde « tel posé » (Kotlin pur).
 *
 * Après l'appui sur Dormir, on scrolle souvent encore un moment. Le vrai début du
 * repos = début de la première période où le tel reste verrouillé au moins [QUIET].
 * Les déverrouillages plus tard dans la nuit (réveil bref) ne comptent pas :
 * seule la première période calme est prise.
 */
object LockGuard {
    const val QUIET = 30 * MIN

    /**
     * @param uses intervalles [début, fin] où le tel était déverrouillé.
     * @return l'heure où le tel a été posé pour de bon (>= start).
     */
    fun settledAt(start: Long, end: Long, uses: List<Pair<Long, Long>>): Long {
        var cursor = start
        var bestStart = start
        var bestLen = -1L
        for ((a, b) in uses.sortedBy { it.first }) {
            if (b <= cursor) continue
            if (a >= end) break
            val gap = a - cursor
            if (gap >= QUIET) return cursor
            if (gap > bestLen) { bestLen = gap; bestStart = cursor }
            cursor = maxOf(cursor, b)
        }
        val gap = end - cursor
        if (gap >= QUIET || gap > bestLen) return cursor.coerceAtMost(end)
        // aucune période de 30 min (sieste courte) : la plus longue période calme
        return bestStart
    }
}
