package app.sleepcal

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Le % affiché = chance que l'endormissement tombe à ±1 h de la prévision.
 * On vérifie qu'il est honnête : sur beaucoup de simulations, la part de prévisions
 * vraiment à ±1 h doit être proche du % moyen annoncé, à chaque horizon.
 */
class CalibrationTest {
    private fun Random.gauss() = sqrt(-2 * ln(nextDouble(1e-12, 1.0))) * cos(2 * Math.PI * nextDouble())

    private fun simulate(n: Int, tau: Double, noiseH: Double, walkH: Double, seed: Int): List<Session> {
        val rnd = Random(seed)
        var walk = 0.0
        return (0 until n).map { i ->
            walk += rnd.gauss() * walkH * HOUR
            val onset = 1_800_000_000_000L + (i * tau * HOUR + walk + rnd.gauss() * noiseH * HOUR).toLong()
            Session(i.toLong(), Kind.SLEEP, onset - 15 * MIN, onset + ((8 + rnd.gauss() * 0.7) * HOUR).toLong())
        }
    }

    @Test
    fun confidenceMatchesReality() {
        val horizons = listOf(1, 3, 5, 10, 20, 30, 45, 60)
        for ((noise, walk) in listOf(0.7 to 0.4, 0.4 to 0.2, 1.0 to 0.6)) {
            val said = horizons.associateWith { mutableListOf<Double>() }
            val hit = horizons.associateWith { mutableListOf<Double>() }
            repeat(60) { seed ->
                val all = simulate(30 + 61, 24.8, noise, walk, seed)
                val past = all.take(30)
                val now = past.last().end!! + 2 * HOUR
                val m = Predictor.build(past, now, now + 62 * DAY)
                for (h in horizons) {
                    val f = m.forecasts.getOrNull(h - 1) ?: continue
                    val truth = all[29 + h].start + 15 * MIN
                    said[h]!! += f.confidence
                    hit[h]!! += if (abs(f.onset - truth) <= HOUR) 1.0 else 0.0
                }
            }
            println("bruit %.1f h, marche %.1f h/j".format(noise, walk))
            for (h in horizons) {
                val s = said[h]!!.average() * 100
                val r = hit[h]!!.average() * 100
                println("  J+%-2d annoncé %3.0f %%  réel %3.0f %%".format(h, s, r))
                assertTrue("J+$h annoncé ${s.toInt()} % vs réel ${r.toInt()} %", abs(s - r) <= 15)
            }
        }
    }
}
