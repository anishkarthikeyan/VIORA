package com.viora.app.ai

import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.threat.RiskLevel
import com.viora.app.domain.threat.RiskScoring
import com.viora.app.domain.threat.ThreatAssessment
import com.viora.app.domain.threat.ThreatSignal

/**
 * Orchestrates multiple [GuardianAI] engines (e.g. [ThreatEngine],
 * [AccessibilityThreatAnalyzer], and future ML-based scorers) into one verdict.
 *
 * Runs every engine against the same [VioraContext], pools all [ThreatSignal]s
 * they produce, and recomputes score/riskLevel/explanation/recommendedAction
 * from that combined signal list with the shared [RiskScoring] scale, the same
 * one every individual engine uses. Each engine's own analysis is
 * unaffected: this class only combines their outputs, it never changes how
 * they compute signals.
 */
class CompositeGuardianAI(
    private val engines: List<GuardianAI>
) : GuardianAI {

    constructor(vararg engines: GuardianAI) : this(engines.toList())

    override suspend fun analyze(
        context: VioraContext,
        assessment: ThreatAssessment
    ): ThreatAssessment {
        val combinedSignals = engines.flatMap { it.analyze(context, assessment).signals }

        val totalScore = RiskScoring.totalScore(combinedSignals)
        val level = RiskScoring.levelFor(totalScore)

        return ThreatAssessment(
            score = totalScore,
            riskLevel = level,
            signals = combinedSignals,
            explanation = RiskScoring.explanation(
                combinedSignals, level, whenEmpty = "All engines reported no threat signals."
            ),
            recommendedAction = recommendedAction(level)
        )
    }

    private fun recommendedAction(level: RiskLevel): String = when (level) {
        RiskLevel.SAFE -> "No issues detected. Proceed as usual."
        RiskLevel.VERIFY -> "Verify the recipient and details before authorizing."
        RiskLevel.SUSPICIOUS -> "Details do not add up. Do not authorize payment yet."
        RiskLevel.DANGEROUS -> "Stop immediately. Do not pay, click, or share anything."
    }
}
