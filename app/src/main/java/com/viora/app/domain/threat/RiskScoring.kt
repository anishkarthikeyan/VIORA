package com.viora.app.domain.threat

/**
 * The single risk scale shared by every detection engine.
 *
 * Every engine (ThreatEngine, AccessibilityThreatAnalyzer, MLGuardianAI) and the
 * CompositeGuardianAI that pools them turn a list of [ThreatSignal]s into a
 * score and a [RiskLevel] the same way, so a verdict means the same thing no
 * matter which engine produced it. Before this object existed, each engine
 * carried its own copy of these thresholds; keeping them here means they can
 * never drift apart.
 *
 * All functions are pure: same input, same output, no side effects.
 *
 *   score  0–19  → SAFE
 *   score 20–49  → VERIFY       (ask the user to double-check)
 *   score 50–74  → SUSPICIOUS   (details do not add up)
 *   score 75–100 → DANGEROUS    (stop)
 */
object RiskScoring {

    const val VERIFY_THRESHOLD = 20
    const val SUSPICIOUS_THRESHOLD = 50
    const val DANGEROUS_THRESHOLD = 75
    const val MAX_SCORE = 100

    /** Sum of signal points, capped to 0..[MAX_SCORE]. */
    fun totalScore(signals: List<ThreatSignal>): Int =
        signals.sumOf { it.score }.coerceIn(0, MAX_SCORE)

    /** Maps a score onto the shared four-step [RiskLevel] scale. */
    fun levelFor(score: Int): RiskLevel = when {
        score >= DANGEROUS_THRESHOLD -> RiskLevel.DANGEROUS
        score >= SUSPICIOUS_THRESHOLD -> RiskLevel.SUSPICIOUS
        score >= VERIFY_THRESHOLD -> RiskLevel.VERIFY
        else -> RiskLevel.SAFE
    }

    /**
     * "LEVEL: reason one. reason two." — every signal's own plain-language
     * description, so the user sees WHY each point was added. [whenEmpty] is the
     * engine-specific sentence used when nothing fired.
     */
    fun explanation(signals: List<ThreatSignal>, level: RiskLevel, whenEmpty: String): String =
        if (signals.isEmpty()) whenEmpty
        else "${level.name}: " + signals.joinToString(" ") { it.description }
}
