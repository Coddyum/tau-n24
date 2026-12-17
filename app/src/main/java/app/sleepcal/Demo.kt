package app.sleepcal

import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Données fictives réalistes (rythme de 24 h 48) pour voir l'interface remplie.
 * Le café tardif retarde l'endormissement, la lumière du soir décale la nuit suivante :
 * la carte « Ce que tes données montrent » a donc quelque chose à mesurer.
 */
object Demo {
    private class Data(val sessions: List<Session>, val events: List<Event>, val forgotten: Pair<Long, Long>)

    fun sessions(now: Long) = build(now).sessions
    fun events(now: Long) = build(now).events
    fun forgotten(now: Long) = build(now).forgotten

    private fun build(now: Long): Data {
        val rnd = Random(14)
        fun gauss() = sqrt(-2 * ln(rnd.nextDouble(1e-9, 1.0))) * cos(2 * Math.PI * rnd.nextDouble())

        val nights = 28
        val period = 24.8 * HOUR
        var walk = 0.0
        val lateCafe = mutableSetOf<Int>()
        val eveningLight = mutableSetOf<Int>()
        val morningLight = mutableSetOf<Int>()
        val raw = (0 until nights).map { i ->
            walk += gauss() * 0.25 * HOUR
            if (i > 0 && rnd.nextInt(3) == 0) { eveningLight += i; walk += 0.5 * HOUR }
            if (i > 0 && rnd.nextInt(3) == 0) { morningLight += i; walk -= 0.3 * HOUR }
            var onset = i * period + walk + gauss() * 0.4 * HOUR
            if (rnd.nextBoolean()) { lateCafe += i; onset += 0.7 * HOUR }
            onset to (7.8 + gauss() * 0.5) * HOUR
        }
        // le dernier réveil a eu lieu il y a 5 h 20
        val shift = now - 5 * HOUR - 20 * MIN - (raw.last().first + raw.last().second)
        val out = mutableListOf<Session>()
        val events = mutableListOf<Event>()
        var id = 1L
        raw.forEachIndexed { i, (onset, sleep) ->
            val o = (onset + shift).toLong()
            val restStart = o - 15 * MIN
            val scroll = if (rnd.nextInt(3) == 0) (20 + rnd.nextInt(60)) * MIN else 0L
            out += Session(id++, Kind.SLEEP, restStart - scroll, (o + sleep).toLong(), settled = if (scroll > 0) restStart else null)
            if (i in lateCafe) {
                val p = if (rnd.nextBoolean()) Caffeine.DEFAULT_PRESETS[0] else Caffeine.DEFAULT_PRESETS[1]
                events += Event(id++, EventType.CAFFEINE, o - (2 + rnd.nextInt(3)) * HOUR, p.mg, p.slowMg, p.name)
            }
            if (i in eveningLight) events += Event(id++, EventType.LIGHT, o - (1 + rnd.nextInt(2)) * HOUR - 20 * MIN)
            if (i in morningLight && i > 0) {
                val prevWake = (raw[i - 1].first + raw[i - 1].second + shift).toLong()
                events += Event(id++, EventType.LIGHT, prevWake + 40 * MIN)
            }
            // café du « matin » (juste après le réveil) presque tous les jours
            Caffeine.DEFAULT_PRESETS[1].let { p ->
                events += Event(id++, EventType.CAFFEINE, (o + sleep).toLong() + 30 * MIN, p.mg, p.slowMg, p.name)
            }
        }
        // insomnie : « pas encore endormi » sur quelques nuits
        listOf(5, 12, 19).forEach { i ->
            val x = out[i]
            out[i] = x.copy(stillAwake = listOf(x.restStart + 25 * MIN, x.restStart + 55 * MIN))
        }
        // rendormi après un réveil validé
        listOf(8, 20).forEach { i ->
            val x = out[i]
            out[i] = x.copy(falseWakes = listOf(x.end!! - 70 * MIN))
        }
        // tentatives : couché trop tôt, pas sommeil
        listOf(6, 17, 22).forEachIndexed { j, i ->
            val start = out[i].start - (2 + j) * HOUR
            out += Session(200L + j, Kind.SLEEP, start, start + (25 + 15 * j) * MIN, aborted = true)
        }
        // quelques siestes
        listOf(3, 9, 16, 21).forEachIndexed { j, i ->
            val wake = out[i].end!!
            val start = wake + (8 + rnd.nextInt(4)) * HOUR
            out += Session(100L + j, Kind.NAP, start, start + (25 + rnd.nextInt(50)) * MIN)
        }
        // une nuit oubliée il y a 3 nuits : retirée, proposée comme « nuit oubliée ? »
        val missing = out[nights - 4]
        out.removeAt(nights - 4)
        return Data(out, events, missing.restStart to missing.end!!)
    }
}
