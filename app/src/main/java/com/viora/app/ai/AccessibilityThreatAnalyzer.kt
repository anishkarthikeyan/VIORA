package com.viora.app.ai

import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.perception.AccessibilitySnapshot
import com.viora.app.domain.threat.RiskLevel
import com.viora.app.domain.threat.RiskScoring
import com.viora.app.domain.threat.ThreatAssessment
import com.viora.app.domain.threat.ThreatSignal

/**
 * Small, deterministic classifier for text collected by AccessibilityService.
 *
 * Implements [GuardianAI] so it shares one contract with [ThreatEngine] for future
 * composition (e.g. a CompositeGuardianAI). The [analyze] overload from that
 * interface reads its text from [VioraContext.extractedText]; the [analyze]
 * overloads taking an [AccessibilitySnapshot] or raw [String] remain for existing
 * callers (e.g. the accessibility service) and are unchanged.
 *
 * Functional shape: [RULES] is a table of (signal, predicate) pairs. Analysis
 * normalizes the text once, keeps every signal whose predicate matches, and
 * scores the result with the shared [RiskScoring] scale. Adding a rule = one
 * new row in the table.
 */
class AccessibilityThreatAnalyzer : GuardianAI {

    override suspend fun analyze(
        context: VioraContext,
        assessment: ThreatAssessment
    ): ThreatAssessment = analyze(context.extractedText.orEmpty())

    fun analyze(snapshot: AccessibilitySnapshot): ThreatAssessment =
        analyze(snapshot.visibleText)

    fun analyze(text: String): ThreatAssessment {
        val normalized = text.lowercase().replace(WHITESPACE_REGEX, " ").trim()
        val signals = RULES
            .filter { (_, matches) -> matches(normalized) }
            .map { (signal, _) -> signal }

        val score = RiskScoring.totalScore(signals)
        val level = RiskScoring.levelFor(score)

        return ThreatAssessment(
            score = score,
            riskLevel = level,
            signals = signals,
            explanation = RiskScoring.explanation(
                signals, level, whenEmpty = "No high-confidence social-engineering pattern was detected."
            ),
            recommendedAction = actionFor(level)
        )
    }

    private fun actionFor(level: RiskLevel) = when (level) {
        RiskLevel.SAFE -> "No action is required."
        RiskLevel.VERIFY -> "Verify this request through an independent channel."
        RiskLevel.SUSPICIOUS -> "Pause and verify before clicking, paying, or sharing information."
        RiskLevel.DANGEROUS -> "Stop immediately. Do not click, pay, or share credentials."
    }

    companion object {
        private val ACCOUNT_THREAT = ThreatSignal(
            id = "ACCOUNT_THREAT",
            score = 50,
            severity = RiskLevel.SUSPICIOUS,
            description = "The message threatens account access or suspension."
        )
        private val URGENT_ACTION = ThreatSignal(
            id = "URGENT_ACTION",
            score = 20,
            severity = RiskLevel.VERIFY,
            description = "The message pressures immediate action."
        )
        private val CREDENTIAL_REQUEST = ThreatSignal(
            id = "CREDENTIAL_REQUEST",
            score = 45,
            severity = RiskLevel.SUSPICIOUS,
            description = "The message requests sensitive credentials."
        )
        private val OTP_REQUEST = ThreatSignal(
            id = "OTP_REQUEST",
            score = 50,
            severity = RiskLevel.SUSPICIOUS,
            description = "The message requests a one-time password."
        )
        private val PAYMENT_REQUEST = ThreatSignal(
            id = "PAYMENT_REQUEST",
            score = 35,
            severity = RiskLevel.SUSPICIOUS,
            description = "The message requests a payment or transfer."
        )
        private val FAKE_REWARD = ThreatSignal(
            id = "FAKE_REWARD",
            score = 40,
            severity = RiskLevel.SUSPICIOUS,
            description = "The message pairs a reward with a payment or claim request."
        )
        private val SUSPICIOUS_LINK = ThreatSignal(
            id = "SUSPICIOUS_LINK",
            score = 25,
            severity = RiskLevel.SUSPICIOUS,
            description = "The message links an account action to an external link."
        )

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val ACCOUNT_THREAT_REGEX = Regex(
            "\\b(account|profile|wallet|kyc)\\b.{0,45}\\b(blocked|suspended|disabled|locked|deactivated|terminated)\\b"
        )
        private val URGENT_ACTION_REGEX = Regex(
            "\\b(verify|confirm|update|click|act|respond|pay|share)\\b.{0,35}\\b(immediately|urgent(?:ly)?|now|within)\\b"
        )
        private val URGENT_CONTEXT_REGEX = Regex(
            "\\b(account|profile|wallet|kyc|payment|password|pin|otp|code|credentials)\\b"
        )
        private val CREDENTIAL_REQUEST_REGEX = Regex(
            "\\b(share|send|provide|enter|confirm|submit)\\b.{0,25}\\b(password|passcode|pin|card details|login details|credentials)\\b"
        )
        private val OTP_REQUEST_REGEX = Regex(
            "\\b(share|send|provide|tell|enter|forward)\\b.{0,20}\\b(otp|one[- ]time password|verification code)\\b"
        )
        private val PAYMENT_REQUEST_REGEX = Regex(
            "\\b(pay|transfer|send|deposit|fee|payment)\\b.{0,35}(?:₹|rs\\.?|inr|\\b\\d{2,}\\b)"
        )
        private val REWARD_REGEX = Regex("\\b(reward|cashback|prize|bonus|refund|winner|won)\\b")
        private val PAYMENT_OR_CLAIM_REGEX = Regex(
            "\\b(pay|transfer|send|deposit|fee|payment|claim|collect|activate)\\b"
        )
        private val LINK_REGEX = Regex("(?:https?://|www\\.|\\blink\\b)")
        private val LINK_CONTEXT_REGEX = Regex(
            "\\b(verify|confirm|update|unlock|secure|account|kyc|login)\\b"
        )

        /** Builds a predicate that is true when every regex matches somewhere in the text. */
        private fun allOf(vararg patterns: Regex): (String) -> Boolean =
            { text -> patterns.all { it.containsMatchIn(text) } }

        /**
         * The rule table, in display order. Each row: the signal to raise, and
         * the predicate (over lower-cased, whitespace-collapsed text) that raises it.
         * Some rules need TWO patterns so a common word alone ("urgent", "link",
         * "reward") never fires without the scam context around it.
         */
        private val RULES: List<Pair<ThreatSignal, (String) -> Boolean>> = listOf(
            ACCOUNT_THREAT to allOf(ACCOUNT_THREAT_REGEX),
            URGENT_ACTION to allOf(URGENT_ACTION_REGEX, URGENT_CONTEXT_REGEX),
            CREDENTIAL_REQUEST to allOf(CREDENTIAL_REQUEST_REGEX),
            OTP_REQUEST to allOf(OTP_REQUEST_REGEX),
            PAYMENT_REQUEST to allOf(PAYMENT_REQUEST_REGEX),
            FAKE_REWARD to allOf(REWARD_REGEX, PAYMENT_OR_CLAIM_REGEX),
            SUSPICIOUS_LINK to allOf(LINK_REGEX, LINK_CONTEXT_REGEX)
        )
    }
}
