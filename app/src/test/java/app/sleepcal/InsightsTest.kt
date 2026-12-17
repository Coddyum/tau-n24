package app.sleepcal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsTest {
    private val t0 = 1_800_000_000_000L

    private fun night(i: Int, delayMin: Int): NightFit {
        val onset = t0 + (i * 24.8 * HOUR).toLong() + delayMin * MIN
        return NightFit(onset, onset + 8 * HOUR, delayMin * MIN.toDouble())
    }

    @Test
    fun caffeineEffectIsMeasuredOnlyWithEnoughNights() {
        // nuits paires : café 3 h avant, endormissement +45 min ; impaires : rien
        val fits = (0 until 10).map { night(it, if (it % 2 == 0) 45 else 0) }
        val cafe = fits.filterIndexed { i, _ -> i % 2 == 0 }
            .mapIndexed { j, f -> Event(j.toLong(), EventType.CAFFEINE, f.onset - 3 * HOUR) }
        val e = Insights.caffeine(fits, cafe)
        assertEquals(5, e.withN)
        assertEquals(45.0, e.delta!! / MIN, 0.01)

        val few = Insights.caffeine(fits.take(4), cafe.take(2))
        assertNull(few.delta)
        assertTrue(few.missing > 0)
    }

    @Test
    fun eveningLightShiftsNextNightLater() {
        // lumière le soir avant les nuits 2, 4, 6, 8 : chacune +40 min par rapport à la précédente
        var delay = 0
        val fits = (0 until 10).map { i -> if (i % 2 == 0 && i > 0) delay += 40; night(i, delay) }
        val light = (2..8 step 2).mapIndexed { j, i -> Event(j.toLong(), EventType.LIGHT, fits[i].onset - 2 * HOUR) }
        val e = Insights.light(fits, light, evening = true)
        assertEquals(40.0, e.delta!! / MIN, 0.01)
    }

    @Test
    fun forgottenNightsAreLongLockedGapsWithoutSession() {
        val now = t0 + 3 * DAY
        val unlocked = listOf(
            t0 to t0 + HOUR,                       // usage
            t0 + 9 * HOUR to t0 + 20 * HOUR,       // verrouillé 1 h → 9 h : 8 h (nuit oubliée)
            t0 + 22 * HOUR to t0 + 30 * HOUR,      // 20 h → 22 h : 2 h, trop court
            t0 + 40 * HOUR to now,                 // 30 h → 40 h : couvert par une session
        )
        val locked = Forgotten.lockedFrom(unlocked, t0, now)
        val sessions = listOf(Session(1, Kind.SLEEP, t0 + 30 * HOUR, t0 + 40 * HOUR))
        val c = Forgotten.candidates(locked, sessions, emptySet(), now)
        assertEquals(listOf((t0 + HOUR) to (t0 + 9 * HOUR)), c)
        // ignorée une fois = plus proposée
        assertTrue(Forgotten.candidates(locked, sessions, setOf((t0 + HOUR) / MIN), now).isEmpty())
    }
}

class CaffeineTest {
    private val t0 = 1_800_000_000_000L

    @Test
    fun immediateCaffeineHalvesInAboutFiveHours() {
        val e = listOf(Event(1, EventType.CAFFEINE, t0, mg = 100))
        val at5h = Caffeine.active(e, t0 + 5 * HOUR)
        assertEquals(52.6, at5h, 1.0)
    }

    @Test
    fun slowReleasePeaksLaterAndLastsLonger() {
        val fast = listOf(Event(1, EventType.CAFFEINE, t0, mg = 155, slowMg = 0))
        val slow = listOf(Event(1, EventType.CAFFEINE, t0, mg = 155, slowMg = 135))
        // 1 h après : la version lente est encore en train d'arriver
        assertTrue(Caffeine.active(slow, t0 + HOUR) < Caffeine.active(fast, t0 + HOUR))
        // 8 h après : il en reste plus avec la libération lente (~67 mg contre ~54 mg)
        assertTrue(Caffeine.active(slow, t0 + 8 * HOUR) > Caffeine.active(fast, t0 + 8 * HOUR) * 1.2)
        // pic : ~1 h en immédiat, ~4 h en lente
        fun peak(e: List<Event>) = (0..600 step 5).maxByOrNull { Caffeine.active(e, t0 + it * MIN) }!!
        assertTrue(peak(fast) <= 90)
        assertTrue(peak(slow) >= 180)
    }
}
