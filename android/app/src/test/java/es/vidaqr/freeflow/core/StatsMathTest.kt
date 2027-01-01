package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class StatsMathTest {
    private val today = LocalDate.of(2027, 1, 1)
    private fun daysAgo(vararg n: Long) = n.map { today.minusDays(it) }.toSet()

    @Test fun daysInARow() {
        assertEquals(0, StatsMath.streak(emptySet(), today))
        assertEquals(1, StatsMath.streak(daysAgo(0), today))
        assertEquals(3, StatsMath.streak(daysAgo(0, 1, 2, 4), today))
        assertEquals("nothing today yet", 2, StatsMath.streak(daysAgo(1, 2), today))
        assertEquals(0, StatsMath.streak(daysAgo(2, 3), today))
        assertEquals(400, StatsMath.streak((0L until 400).map { today.minusDays(it) }.toSet(), today))
    }

    @Test fun paceAndTimeSaved() {
        assertEquals(120, StatsMath.wordsPerMinute(120, 60_000))
        assertEquals("too short to tell", 0, StatsMath.wordsPerMinute(10, 500))
        assertEquals(2.0, StatsMath.minutesSaved(120, 60_000), 1e-9) // three minutes typing, one speaking
        assertEquals(0.0, StatsMath.minutesSaved(1, 60_000), 1e-9)
    }
}
