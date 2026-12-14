package app.sleepcal

import org.junit.Assert.assertEquals
import org.junit.Test

class LockGuardTest {
    private val s = 1_800_000_000_000L
    private val e = s + 9 * HOUR

    @Test
    fun scrollingAfterGoToSleepIsSkipped() {
        // appui sur Dormir puis 1 h de scroll, puis tel posé toute la nuit
        val uses = listOf(s - 10 * MIN to s + 60 * MIN)
        assertEquals(s + 60 * MIN, LockGuard.settledAt(s, e, uses))
    }

    @Test
    fun shortChecksAreSkippedUntilFirstQuietHalfHour() {
        // posé 10 min, repris 20 min, posé 5 min, repris 5 min, puis calme
        val uses = listOf(
            s to s + 2 * MIN,
            s + 12 * MIN to s + 32 * MIN,
            s + 37 * MIN to s + 42 * MIN,
        )
        assertEquals(s + 42 * MIN, LockGuard.settledAt(s, e, uses))
    }

    @Test
    fun nightTimeUnlockAfterSleepIsIgnored() {
        // posé tout de suite, réveil à 4 h avec 20 min de tel : on garde le premier calme
        val uses = listOf(s to s + 1 * MIN, s + 4 * HOUR to s + 4 * HOUR + 20 * MIN)
        assertEquals(s + 1 * MIN, LockGuard.settledAt(s, e, uses))
    }

    @Test
    fun shortNapUsesLongestQuietPeriod() {
        val end = s + 40 * MIN
        val uses = listOf(s to s + 5 * MIN, s + 8 * MIN to s + 12 * MIN)
        assertEquals(s + 12 * MIN, LockGuard.settledAt(s, end, uses))
    }

    @Test
    fun noUsageDataKeepsButtonTime() {
        assertEquals(s, LockGuard.settledAt(s, e, emptyList()))
    }
}
