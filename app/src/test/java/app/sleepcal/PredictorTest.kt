package app.sleepcal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class PredictorTest {

    /** Simule un rythme de [tau] h : endormissement qui dérive + bruit + marche aléatoire. */
    private fun simulate(nights: Int, tau: Double, seed: Int): List<Session> {
        val rnd = Random(seed)
        var walk = 0.0
        val t0 = 1_800_000_000_000L
        return (0 until nights).map { i ->
            walk += rnd.nextGaussian() * 0.4 * HOUR
            val noise = rnd.nextGaussian() * 0.7 * HOUR
            val onset = t0 + (i * tau * HOUR + walk + noise).toLong()
            val latency = listOf(10, 30, 75).random(rnd)
            val sleep = ((8 + rnd.nextGaussian() * 0.75) * HOUR).toLong()
            Session(i.toLong(), Kind.SLEEP, onset - latency * MIN, onset + sleep, latency)
        }
    }

    private fun Random.nextGaussian(): Double {
        // Box-Muller
        val u = nextDouble(1e-12, 1.0)
        val v = nextDouble()
        return kotlin.math.sqrt(-2 * kotlin.math.ln(u)) * kotlin.math.cos(2 * Math.PI * v)
    }

    @Test
    fun calibrationNeedsFourNights() {
        val s = simulate(3, 24.8, 1)
        val m = Predictor.build(s, s.last().end!! + HOUR, s.last().end!! + 14 * DAY)
        assertEquals(3, m.nights)
        assertTrue(m.forecasts.isEmpty())
    }

    @Test
    fun learnsPeriodAndForecastsFiveDays() {
        val errs = MutableList(5) { mutableListOf<Double>() }
        val periods = mutableListOf<Double>()
        repeat(40) { seed ->
            val all = simulate(35, 24.8, seed)
            val past = all.take(30)
            val now = past.last().end!! + 2 * HOUR
            val m = Predictor.build(past, now, now + 10 * DAY)
            periods += m.period!! / HOUR.toDouble()
            for (h in 0 until 5) {
                val truth = all[30 + h].start + all[30 + h].latencyMin!! * MIN
                val f = m.forecasts[h]
                errs[h] += abs(f.onset - truth) / HOUR.toDouble()
            }
        }
        val meanPeriod = periods.average()
        println("période moyenne estimée : %.2f h (vraie : 24.80)".format(meanPeriod))
        errs.forEachIndexed { h, e -> println("J+%d : erreur moyenne %.2f h".format(h + 1, e.average())) }
        assertEquals(24.8, meanPeriod, 0.15)
        assertTrue(errs[0].average() < 1.5)
        assertTrue(errs[4].average() < 3.0)
        assertTrue(errs[4].average() >= errs[0].average())
    }

    /**
     * Nuit coupée en deux : 7 h, puis 2 h 30 le soir, 9 h avant la nuit suivante.
     * Même cycle : l'horaire suit la nuit principale, mais les 2 h 30 comptent dans le sommeil.
     */
    @Test
    fun splitNightCountsAsOneCycle() {
        val t0 = 1_800_000_000_000L
        val main = (0 until 6).map { i ->
            val start = t0 + (i * 24.5 * HOUR).toLong()
            Session(i.toLong(), Kind.SLEEP, start, start + 7 * HOUR)
        }
        val extraStart = main[3].start - 9 * HOUR
        val extra = Session(99, Kind.SLEEP, extraStart, extraStart + (2.5 * HOUR).toLong())
        val now = main.last().end!! + 2 * HOUR
        val clean = Predictor.build(main, now, now + 7 * DAY)
        val noisy = Predictor.build((main + extra).sortedBy { it.start }, now, now + 7 * DAY)
        println("marge J+1 sans : %.1f h, avec : %.1f h".format(clean.forecasts[0].sdOnset / HOUR, noisy.forecasts[0].sdOnset / HOUR))
        assertEquals(clean.nights, noisy.nights)
        assertTrue(abs(noisy.forecasts[0].onset - clean.forecasts[0].onset) < 30 * MIN)
        assertTrue(noisy.forecasts[0].sdOnset < 2 * HOUR)
        assertTrue("le sommeil du soir compte", noisy.sleep!! > clean.sleep!!)
    }

    /**
     * Caféine : une nuit plus chargée que d'habitude s'endort plus tard.
     * Le modèle doit retrouver cette sensibilité, s'en servir pour la nuit qui vient, et resserrer sa marge.
     */
    @Test
    fun caffeineShiftIsLearnedAndNarrowsTheMargin() {
        val t0 = 1_800_000_000_000L
        val tau = 24.7 * HOUR
        val sessions = mutableListOf<Session>()
        val events = mutableListOf<Event>()
        for (i in 0 until 14) {
            val dosed = i % 2 == 0
            val onset = t0 + (i * tau).toLong() + if (dosed) 30 * MIN else 0L
            sessions += Session(i.toLong(), Kind.SLEEP, onset, onset + 7 * HOUR)
            // prise 3 h avant l'endormissement : même reste de caféine à chaque nuit dosée
            if (dosed) events += Event(100L + i, EventType.CAFFEINE, onset - 3 * HOUR, mg = 160, slowMg = 80)
        }
        // on ouvre l'app en soirée, 2 h avant le coucher prévu, une prise dans le corps depuis 1 h
        val bedtime = Predictor.build(sessions, sessions.last().end!! + 2 * HOUR, sessions.last().end!! + 7 * DAY)
            .forecasts.first { !it.current }.onset
        val now = bedtime - 2 * HOUR
        val tonight = events + Event(999, EventType.CAFFEINE, now - HOUR, mg = 160, slowMg = 80)
        val blind = Predictor.build(sessions, now, now + 7 * DAY)
        val aware = Predictor.build(sessions, now, now + 7 * DAY, tonight)
        val perMg = aware.caffeinePerMg
        println("sensibilité : %.1f min / 100 mg · marge J+1 %.1f h → %.1f h".format(
            perMg * 100 / MIN, blind.forecasts[0].sdOnset / HOUR, aware.forecasts[0].sdOnset / HOUR))
        assertTrue("sensibilité positive : $perMg", perMg > 0)
        // prudent : jamais plus que l'effet réel (~0,33 min/mg), la régression est bridée
        assertTrue("sensibilité bornée : $perMg", perMg < 0.33 * MIN)
        assertTrue("la caféine repousse le coucher", aware.forecasts[0].caffeineShift > 5 * MIN)
        assertTrue("marge resserrée", aware.forecasts[0].sdOnset < blind.forecasts[0].sdOnset)
    }

    /** Sans journal, ou avec trop peu de nuits, rien ne change : la caféine ne déplace aucune prévision. */
    @Test
    fun caffeineIsIgnoredWithoutEnoughData() {
        val past = simulate(10, 24.8, 3)
        val now = past.last().end!! + 2 * HOUR
        val m = Predictor.build(past, now, now + 7 * DAY, listOf(Event(1, EventType.CAFFEINE, now, mg = 160)))
        assertEquals(0.0, m.caffeinePerMg, 0.0)
        assertEquals(0L, m.forecasts[0].caffeineShift)
    }

    @Test
    fun activeSleepPredictsWake() {
        val past = simulate(10, 24.8, 7)
        val start = past.last().start + (24.8 * HOUR).toLong()
        val withActive = past + Session(99, Kind.SLEEP, start)
        val m = Predictor.build(withActive, start + HOUR, start + 7 * DAY)
        val cur = m.forecasts.first()
        assertTrue(cur.current)
        val hours = (cur.wake - cur.onset) / HOUR.toDouble()
        assertTrue("durée prévue $hours", hours in 6.5..9.5)
        // le cycle suivant commence bien après ce réveil
        assertTrue(m.forecasts[1].onset - cur.wake > 10 * HOUR)
    }

    @Test
    fun splitSleepIsMerged() {
        val base = simulate(6, 24.8, 3)
        val last = base.last()
        // réveil 1 h au milieu de la dernière nuit, enregistré comme deux sommeils
        val split = base.dropLast(1) + listOf(
            last.copy(end = last.start + 3 * HOUR),
            Session(100, Kind.SLEEP, last.start + 4 * HOUR, last.end, 10),
        )
        val m = Predictor.build(split, last.end!! + HOUR, last.end!! + 7 * DAY)
        assertEquals(6, m.nights)
    }
}

class EventsTest {
    private val t0 = 1_800_000_000_000L

    @Test
    fun abortedAttemptsAreNotSleep() {
        val nights = (0 until 6).map { i ->
            val s = t0 + (i * 24.8 * HOUR).toLong()
            Session(i.toLong(), Kind.SLEEP, s, s + 8 * HOUR)
        }
        val attempt = Session(50, Kind.SLEEP, t0 + 3 * DAY, t0 + 3 * DAY + 3 * HOUR, aborted = true)
        val now = nights.last().end!! + HOUR
        assertEquals(6, Predictor.build(nights + attempt, now, now + 5 * DAY).nights)
    }

    @Test
    fun stillAwakeMovesRestStart() {
        val s = Session(1, Kind.SLEEP, t0, t0 + 9 * HOUR, stillAwake = listOf(t0 + 40 * MIN, t0 + 90 * MIN))
        assertEquals(t0 + 90 * MIN, s.restStart)
        // jamais après le réveil
        val odd = s.copy(stillAwake = listOf(t0 + 10 * HOUR))
        assertEquals(t0 + 9 * HOUR, odd.restStart)
    }

    @Test
    fun awakeWindowsAreTheGapsBetweenSleeps() {
        val day = t0
        val sleeps = listOf(
            Span(day - 4 * HOUR, day + 7 * HOUR, predicted = false),
            Span(day + 23 * HOUR, day + 31 * HOUR, predicted = true, sdFrom = 0.5 * HOUR, sdTo = 0.5 * HOUR),
        )
        val w = Timeline.awake(sleeps, day, day + DAY)
        assertEquals(1, w.size)
        assertEquals(day + 7 * HOUR, w[0].from)
        assertEquals(day + 23 * HOUR, w[0].to)
        // créneau sûr : resserré côté prévu seulement
        val (a, b) = w[0].safe()!!
        assertEquals(day + 7 * HOUR, a)
        assertEquals(day + 23 * HOUR - (1.3 * 0.5 * HOUR).toLong(), b)
    }
}
