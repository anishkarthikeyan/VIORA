package com.viora.app.ai

import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.threat.ThreatAssessment

/**
 * The one contract every detection engine implements, and the only thing the
 * UI layer knows about detection.
 *
 * An engine receives the fused [VioraContext] (everything Viora extracted from a
 * QR, screen, screenshot or message) and returns a [ThreatAssessment]: score,
 * risk level, the signals that fired and a plain-language explanation.
 *
 * Implementations: ThreatEngine (payee/amount mismatch rules),
 * AccessibilityThreatAnalyzer (scam-language rules), MLGuardianAI (on-device
 * classifier) and CompositeGuardianAI, which runs all three and pools their
 * signals. `suspend` lets an engine do slow work off the main thread.
 *
 * [assessment] is the assessment so far (usually [ThreatAssessment.neutral]);
 * current engines start from scratch and ignore it.
 */
interface GuardianAI {
    suspend fun analyze(
        context: VioraContext,
        assessment: ThreatAssessment
    ): ThreatAssessment
}
