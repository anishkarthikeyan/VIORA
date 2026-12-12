package com.viora.app.domain.threat

/**
 * The output of a [com.viora.app.ai.GuardianAI] engine and what the Result
 * screen, the overlay and history all display.
 *
 * @property score 0–100, the capped sum of signal points.
 * @property riskLevel the verdict for [score] (see [RiskScoring]).
 * @property signals every reason that fired, in engine order.
 * @property explanation "LEVEL: reason. reason." for the user.
 * @property recommendedAction what the user should do next.
 */
data class ThreatAssessment(
    val score: Int,
    val riskLevel: RiskLevel,
    val signals: List<ThreatSignal> = emptyList(),
    val explanation: String,
    val recommendedAction: String
) {
    companion object {
        /** Empty starting point handed to GuardianAI before analysis. */
        fun neutral(): ThreatAssessment = ThreatAssessment(
            score = 0,
            riskLevel = RiskLevel.SAFE,
            signals = emptyList(),
            explanation = "Awaiting analysis",
            recommendedAction = ""
        )
    }
}
