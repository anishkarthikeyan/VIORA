package com.viora.app.domain.threat

import org.junit.Assert.assertEquals
import org.junit.Test

/** The shared risk scale: exact threshold boundaries, capping and explanation text. */
class RiskScoringTest {

    private fun signal(id: String, score: Int) =
        ThreatSignal(id = id, score = score, severity = RiskLevel.VERIFY, description = "$id fired.")

    @Test
    fun `scores just below each threshold stay on the lower level`() {
        assertEquals(RiskLevel.SAFE, RiskScoring.levelFor(19))
        assertEquals(RiskLevel.VERIFY, RiskScoring.levelFor(49))
        assertEquals(RiskLevel.SUSPICIOUS, RiskScoring.levelFor(74))
    }

    @Test
    fun `scores exactly on each threshold move up a level`() {
        assertEquals(RiskLevel.VERIFY, RiskScoring.levelFor(20))
        assertEquals(RiskLevel.SUSPICIOUS, RiskScoring.levelFor(50))
        assertEquals(RiskLevel.DANGEROUS, RiskScoring.levelFor(75))
    }

    @Test
    fun `total score is capped at 100`() {
        val signals = listOf(signal("A", 50), signal("B", 50), signal("C", 45))
        assertEquals(100, RiskScoring.totalScore(signals))
    }

    @Test
    fun `no signals means a zero score and the engine's own empty sentence`() {
        assertEquals(0, RiskScoring.totalScore(emptyList()))
        assertEquals("nothing", RiskScoring.explanation(emptyList(), RiskLevel.SAFE, whenEmpty = "nothing"))
    }

    @Test
    fun `explanation lists every signal reason after the level`() {
        val text = RiskScoring.explanation(
            listOf(signal("A", 35), signal("B", 25)), RiskLevel.SUSPICIOUS, whenEmpty = "unused"
        )
        assertEquals("SUSPICIOUS: A fired. B fired.", text)
    }
}
