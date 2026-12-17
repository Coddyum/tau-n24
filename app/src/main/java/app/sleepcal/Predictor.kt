package app.sleepcal

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Kotlin pur, sans Android : testable sur JVM.

const val MIN = 60_000L
const val HOUR = 60 * MIN
const val DAY = 24 * HOUR

enum class Kind { SLEEP, NAP }

data class Session(
    val id: Long,
    val kind: Kind,
    val start: Long,          // appui sur Dormir / Sieste
    val end: Long? = null,    // appui sur Je suis réveillé ; null = en cours
    val latencyMin: Int? = null,
    val settled: Long? = null,                // tel posé pour de bon (garde verrouillage)
    val aborted: Boolean = false,             // « je me relève » : tentative, pas un sommeil
    val stillAwake: List<Long> = emptyList(), // « pas encore endormi » à ces instants
    val falseWakes: List<Long> = emptyList(), // réveils validés puis rendormi
) {
    /** Début du repos réel : dernier signe d'éveil connu (tel posé, « pas encore endormi »). */
    val restStart: Long
        get() {
            var r = settled ?: start
            stillAwake.maxOrNull()?.let { if (it > r) r = it }
            return if (end != null) min(r, end) else r
        }
}

/** Un sommeil principal prévu. Temps en ms epoch, écarts-types en ms. */
data class Forecast(
    val onset: Long,
    val wake: Long,
    val sdOnset: Double,
    val sdWake: Double,
    val bedtime: Long,
    val current: Boolean,
    /** Part de ce coucher due à ta caféine, par rapport à une soirée ordinaire (0 si inconnue). */
    val caffeineShift: Long = 0,
) {
    /** Probabilité d'être endormi à l'instant t. */
    fun pAsleep(t: Long): Double =
        phi((t - onset) / sdOnset) * (1 - phi((t - wake) / sdWake))

    /** Probabilité que l'endormissement réel tombe à ±1 h de la prévision. */
    val confidence: Double get() = erf(HOUR / (sdOnset * SQRT2))
}

/** Une nuit passée vue par le modèle : de combien elle s'est endormie après (+) ou avant (−) la tendance. */
data class NightFit(val onset: Long, val wake: Long, val delay: Double)

data class Model(
    val nights: Int,
    val period: Long?,
    val sleep: Long?,
    val latency: Long,
    val forecasts: List<Forecast>,
    val fits: List<NightFit> = emptyList(),
    /** Retard d'endormissement par mg de caféine encore active, mesuré sur tes nuits. 0 = pas mesurable. */
    val caffeinePerMg: Double = 0.0,
) {
    val drift: Long? get() = period?.minus(DAY)
    val awake: Long? get() = if (period != null && sleep != null) period - sleep else null
    val ready: Boolean get() = period != null
}

/**
 * Modèle :
 * 1. Les sommeils principaux deviennent des blocs (morceaux séparés de < 3 h fusionnés).
 * 2. Le milieu de chaque bloc suit une droite : milieu = a + période × n° de cycle.
 *    Régression pondérée (demi-vie 21 j : le récent compte plus), tirée vers 24 h 42
 *    tant qu'il y a peu de données.
 * 3. L'écart du dernier sommeil à la droite persiste quelques cycles (autocorrélation
 *    mesurée sur tes données), puis s'efface : le court terme suit ton état récent,
 *    le long terme suit la tendance.
 * 4. L'incertitude grandit avec l'horizon, comme une météo.
 */
object Predictor {
    const val MIN_NIGHTS = 4
    const val CALIBRATED_NIGHTS = 14

    private const val HALF_LIFE = 21.0 * DAY
    private const val PRIOR_PERIOD = 24.7 * HOUR
    private const val PRIOR_WEIGHT = 2.0
    private const val MERGE_GAP = 3 * HOUR
    private const val MIN_BLOCK = 2 * HOUR
    private const val SAME_CYCLE = 12.0 * HOUR // moins d'un demi-cycle d'écart = même cycle
    private const val DEFAULT_LATENCY = 15 * MIN // après le tel posé

    // --- caféine : combien une nuit plus chargée que d'habitude décale ton endormissement
    private const val CAFFEINE_MIN_NIGHTS = 8
    private const val CAFFEINE_MIN_SPREAD = 25.0            // mg d'écart-type : sans variation, rien à mesurer
    private const val CAFFEINE_RIDGE = 40.0 * 40.0          // tire vers 0 tant que tes nuits se ressemblent
    private const val CAFFEINE_MAX_PER_MG = 0.5 * MIN       // 50 min / 100 mg : garde-fou, jamais atteint en pratique
    private const val CAFFEINE_MAX_SHIFT = 90.0 * MIN       // la caféine ne pilote pas la prévision à elle seule

    private class Block(val onset: Long, val end: Long, val asleep: Long) {
        val mid: Double get() = (onset + end) / 2.0
        val span: Long get() = end - onset
    }

    fun build(sessions: List<Session>, now: Long, horizonEnd: Long, events: List<Event> = emptyList()): Model {
        val known = sessions.mapNotNull { it.latencyMin?.toDouble() }
        val latency = if (known.isEmpty()) DEFAULT_LATENCY else (median(known) * MIN).toLong()

        val blocks = mutableListOf<Block>()
        sessions.filter { it.kind == Kind.SLEEP && it.end != null && !it.aborted }
            .sortedBy { it.start }
            .forEach { s ->
                val end = s.end!!
                val onset = min(s.restStart + (s.latencyMin?.times(MIN) ?: latency), end)
                val last = blocks.lastOrNull()
                if (last != null && s.restStart - last.end < MERGE_GAP) {
                    blocks[blocks.lastIndex] =
                        Block(last.onset, max(last.end, end), last.asleep + (end - onset))
                } else {
                    blocks += Block(onset, end, end - onset)
                }
            }
        // Nuit coupée en deux (ex. 5 h le matin, puis 2 h le soir) : deux blocs à moins d'un demi-cycle
        // appartiennent au même cycle. Le plus long donne l'horaire (sinon le cycle compterait double et la
        // marge d'erreur exploserait), les heures de l'autre s'ajoutent au sommeil de ce cycle.
        val usable = mutableListOf<Block>()
        for (b in blocks.filter { it.asleep >= MIN_BLOCK }) {
            val last = usable.lastOrNull()
            if (last != null && b.mid - last.mid < SAME_CYCLE) {
                val main = if (b.asleep > last.asleep) b else last
                usable[usable.lastIndex] = Block(main.onset, main.end, last.asleep + b.asleep)
            } else usable += b
        }
        while (usable.size > 90) usable.removeAt(0)
        val n = usable.size
        if (n < MIN_NIGHTS) return Model(n, null, null, latency, emptyList())

        val t = DoubleArray(n) { usable[it].mid }
        val w = DoubleArray(n) { 0.5.pow(max(0.0, now - t[it]) / HALF_LIFE) }
        val sw = w.sum()
        val diffs = DoubleArray(n - 1) { t[it + 1] - t[it] }

        // --- période : régression pondérée milieu ~ n° de cycle
        val plausible = diffs.filter { it in 18.0 * HOUR..34.0 * HOUR }
        var period = if (plausible.size >= 2) median(plausible) else PRIOR_PERIOD
        val k = DoubleArray(n)
        var a = 0.0
        var kb = 0.0
        var sxx = 0.0
        repeat(3) {
            for (i in 1 until n) k[i] = k[i - 1] + (diffs[i - 1] / period).roundToInt()
            kb = wsum(w) { k[it] } / sw
            val tb = wsum(w) { t[it] } / sw
            sxx = wsum(w) { (k[it] - kb).pow(2) }
            val sxy = wsum(w) { (k[it] - kb) * (t[it] - tb) }
            period = ((sxy + PRIOR_WEIGHT * PRIOR_PERIOD) / (sxx + PRIOR_WEIGHT))
                .coerceIn(20.0 * HOUR, 30.0 * HOUR)
            a = tb - period * kb
        }

        // --- dispersion autour de la droite
        val raw = DoubleArray(n) { t[it] - (a + period * k[it]) }

        // --- ce que la caféine explique dans cette dispersion
        // Ta dérive moyenne contient déjà ta consommation habituelle : elle est mesurée sur des nuits où tu
        // en prends. Ce qui reste à mesurer, c'est l'écart — une nuit plus chargée que d'habitude s'endort-elle
        // plus tard ? Régression ridge bornée : sans assez de nuits ni de variation, beta vaut 0 et rien ne bouge.
        val cafe = DoubleArray(n) { Caffeine.active(events, usable[it].onset) }
        val cafeMean = wsum(w) { cafe[it] } / sw
        val dev = DoubleArray(n) { cafe[it] - cafeMean }
        val devVar = wsum(w) { dev[it] * dev[it] }
        val beta = if (n >= CAFFEINE_MIN_NIGHTS && sqrt(devVar / sw) >= CAFFEINE_MIN_SPREAD)
            (wsum(w) { dev[it] * raw[it] } / (devVar + CAFFEINE_RIDGE * sw))
                .coerceIn(-CAFFEINE_MAX_PER_MG, CAFFEINE_MAX_PER_MG)
        else 0.0
        // le reste, une fois la caféine retirée : c'est lui qui donne la marge d'erreur
        val r = DoubleArray(n) { raw[it] - beta * dev[it] }
        val s2 = wsum(w) { r[it] * r[it] } / sw * n / (n - 2.0)
        // Deux sources d'erreur, mesurées sur tes données :
        //  - e2 : le bruit d'une nuit à l'autre (ne s'accumule pas)
        //  - q2 : la dérive au hasard qui s'additionne chaque cycle (fait grandir la marge avec l'horizon)
        // var(r[i+1]-r[i]) = q2 + 2·e2 et var(r[i+2]-r[i]) = 2·q2 + 2·e2.
        val tail = r.takeLast(40)
        var q2: Double
        var e2: Double
        if (tail.size >= 8) {
            val v1 = (0 until tail.size - 1).map { (tail[it + 1] - tail[it]).pow(2) }.average()
            val v2 = (0 until tail.size - 2).map { (tail[it + 2] - tail[it]).pow(2) }.average()
            q2 = max((v2 - v1) * 1.6, (10.0 * MIN).pow(2))
            e2 = max((v1 - q2) / 2, (15.0 * MIN).pow(2))
        } else {
            q2 = max(0.15 * s2, (10.0 * MIN).pow(2))
            e2 = max(s2, (30.0 * MIN).pow(2))
        }
        val small = 1 + 3.0 / n // peu de nuits : marge élargie
        val rho = if (n >= 6) {
            val tail = r.takeLast(30)
            val den = tail.sumOf { it * it }
            if (den == 0.0) 0.0
            else (tail.zipWithNext { x, y -> x * y }.sum() / den).coerceIn(0.0, 0.9)
        } else 0.5
        val nEff = sw * sw / wsum(w) { w[it] }

        // --- durées
        val span = wsum(w) { usable[it].span.toDouble() } / sw
        val sdSpan = max(sqrt(wsum(w) { (usable[it].span - span).pow(2) } / sw), 30.0 * MIN)
        val asleep = wsum(w) { usable[it].asleep.toDouble() } / sw

        // --- prévisions
        val kLast = k[n - 1]
        val rLast = r[n - 1]
        fun mid(kk: Double) = a + period * kk + rLast * rho.pow(kk - kLast)
        // Ta caféine n'est connue que pour la nuit qui vient ; au-delà, on suppose une soirée ordinaire.
        fun shiftAt(onset: Long): Long =
            if (beta == 0.0 || onset - now > DAY) 0L
            else (beta * (Caffeine.active(events, onset) - cafeMean))
                .coerceIn(-CAFFEINE_MAX_SHIFT, CAFFEINE_MAX_SHIFT).toLong()
        // Erreur sur la dérive moyenne elle-même : sur une marche aléatoire, elle vaut ~q2 / nb de cycles,
        // et elle se multiplie par l'horizon (c'est elle qui domine au-delà de 2 semaines).
        val slopeVar = q2 / max(nEff, 1.0) + s2 / (sxx + PRIOR_WEIGHT)
        fun sdMid(kk: Double): Double {
            val c = kk - kLast
            return sqrt((e2 * (1 + 1 / nEff) + c * q2 + c * c * slopeVar) * small)
        }
        // le bruit des durées est déjà dans les résidus du milieu de sommeil : pas de double compte
        fun sdEdge(kk: Double) = sdMid(kk)

        val out = mutableListOf<Forecast>()
        val active = sessions.firstOrNull { it.end == null }
        var kk = kLast + 1
        var notBefore = Long.MIN_VALUE

        if (active?.kind == Kind.SLEEP) {
            val onset = active.restStart + latency
            val wake = (onset + span).toLong()
            out += Forecast(onset, wake, 15.0 * MIN, sdSpan, active.start, current = true)
            kk = max(kk, ((onset + span / 2 - a) / period).roundToInt() + 1.0)
            notBefore = wake + 4 * HOUR
        }

        var guard = 0
        while (guard++ < 400) {
            val base = mid(kk)
            // la caféine se lit à l'heure du coucher, qu'elle décale elle-même : une passe suffit
            var shift = shiftAt((base - span / 2).toLong())
            var onset = (base - span / 2).toLong() + shift
            var wake = (base + span / 2).toLong() + shift
            if (onset > horizonEnd) break
            if (wake < now || onset < notBefore) { kk++; continue }
            if (onset < now && active == null) {
                // en retard sur la prévision : pas encore endormi
                onset = now + 15 * MIN
                wake = (onset + span).toLong()
                shift = 0
            }
            out += Forecast(onset, wake, sdEdge(kk), sdEdge(kk), onset - latency, current = false, caffeineShift = shift)
            kk++
        }

        // retard d'endormissement de chaque nuit par rapport à la tendance (sert aux effets caféine / lumière)
        // les écarts bruts (caféine comprise) : c'est sur eux que portent les comparaisons caféine / lumière
        val fits = usable.indices.map { i ->
            NightFit(usable[i].onset, usable[i].end, raw[i] - (usable[i].span - span) / 2)
        }
        return Model(n, period.toLong(), asleep.toLong(), latency, out, fits, beta)
    }

    private inline fun wsum(w: DoubleArray, f: (Int) -> Double): Double {
        var acc = 0.0
        for (i in w.indices) acc += w[i] * f(i)
        return acc
    }
}

private const val SQRT2 = 1.4142135623730951

fun median(xs: List<Double>): Double {
    val s = xs.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

/** Abramowitz & Stegun 7.1.26, erreur < 1,5e-7. */
fun erf(x: Double): Double {
    val sign = if (x < 0) -1 else 1
    val ax = abs(x)
    val tt = 1 / (1 + 0.3275911 * ax)
    val y = 1 - ((((1.061405429 * tt - 1.453152027) * tt + 1.421413741) * tt - 0.284496736) * tt +
        0.254829592) * tt * exp(-ax * ax)
    return sign * y
}

fun phi(x: Double): Double = 0.5 * (1 + erf(x / SQRT2))
