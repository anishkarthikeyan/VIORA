package com.viora.app.ai

import com.viora.app.domain.model.InputType
import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.threat.RiskLevel
import com.viora.app.domain.threat.RiskScoring
import com.viora.app.domain.threat.ThreatAssessment
import com.viora.app.domain.threat.ThreatSignal

/**
 * Deterministic threat engine, v1.
 *
 * Implements exactly four explainable signals derived from the fused
 * [VioraContext]:
 *
 *  1. AMOUNT_MISMATCH        — the amount shown on screen differs from the payment payload.
 *  2. MERCHANT_MISMATCH      — the visible merchant name does not match the payload's pn.
 *  3. RECIPIENT_ID_MISMATCH  — the visible UPI ID does not match the payload's pa
 *     (filled from OCR scene text or from a message's text — see ContextFusionEngine).
 *  4. UNKNOWN_RECIPIENT — a payment is requested but the recipient identity cannot
 *     be verified. IMPORTANT: an unknown UPI ID is NOT fraud by itself; this signal
 *     only asks the user to verify, it never claims a scam.
 *
 * Conservative by design: every signal carries its own reason string so the UI can
 * show WHY each point was added. No AI, no network, fully reproducible.
 *
 * Functional shape: each rule is a pure function `(VioraContext) -> ThreatSignal?`
 * that returns a signal or null. [analyze] maps the context over [rules] and keeps
 * the non-null results; adding a rule means writing one function and listing it.
 * Rules never see each other's output, so their order never changes the result.
 */
class ThreatEngine : GuardianAI {

    override suspend fun analyze(
        context: VioraContext,
        assessment: ThreatAssessment
    ): ThreatAssessment {
        val signals = rules.mapNotNull { rule -> rule(context) }
        val totalScore = RiskScoring.totalScore(signals)
        val level = RiskScoring.levelFor(totalScore)

        return ThreatAssessment(
            // A small non-zero base so a clean result still reads as "checked", not "unknown".
            score = if (signals.isEmpty()) SAFE_BASE_SCORE else totalScore,
            riskLevel = level,
            signals = signals,
            explanation = RiskScoring.explanation(signals, level, whenEmpty = ALL_CHECKS_PASSED),
            recommendedAction = recommendedAction(level)
        )
    }

    /** Every rule this engine applies, in display order. */
    private val rules: List<(VioraContext) -> ThreatSignal?> = listOf(
        ::amountMismatch,
        ::merchantMismatch,
        ::recipientIdMismatch,
        ::unknownRecipient
    )

    // ------------------------------------------------------------- Signals

    /**
     * Screen shows one amount, payload requests another (e.g. menu ₹850 vs
     * upi://pay?...&am=5000). Strong tampering indicator.
     */
    private fun amountMismatch(context: VioraContext): ThreatSignal? {
        val displayed = context.displayedAmount?.let(::parseAmount) ?: return null
        val requested = context.amount?.let(::parseAmount) ?: return null
        if (displayed == requested) return null

        return ThreatSignal(
            id = "AMOUNT_MISMATCH",
            score = 35,
            severity = RiskLevel.SUSPICIOUS,
            description =
                "Amount mismatch: ${shownBy(context, "screen shows")} ${context.displayedAmount} but the " +
                "payment payload requests ${context.amount}."
        )
    }

    /**
     * Visible business name does not correspond to the name embedded in the UPI
     * handle. Compared conservatively: only flagged when the two names share no
     * significant word at all.
     */
    private fun merchantMismatch(context: VioraContext): ThreatSignal? {
        val visible = context.visibleMerchant ?: return null
        val claimed = context.merchantName ?: return null
        if (namesRelate(visible, claimed)) return null

        return ThreatSignal(
            id = "MERCHANT_MISMATCH",
            score = 25,
            severity = RiskLevel.SUSPICIOUS,
            description =
                "Merchant name mismatch: ${shownBy(context, "scene shows")} \"$visible\" but the payment " +
                "payload claims \"$claimed\"."
        )
    }

    /**
     * Visible UPI ID (payment address) does not match the QR/payload's `pa`.
     * Unlike a merchant NAME (fuzzy/organizational, compared via [namesRelate]),
     * a UPI ID is an exact routing identifier — money literally goes wherever it
     * points — so an exact-string mismatch here is meaningful on its own,
     * independent of whether the merchant name also matches. [VioraContext.visibleUpiId]
     * comes from OCR (camera/screenshot) or from a message's text (see
     * ContextFusionEngine); inputs that never show a UPI ID cannot trigger this.
     */
    private fun recipientIdMismatch(context: VioraContext): ThreatSignal? {
        val visible = context.visibleUpiId ?: return null
        val claimed = context.upiId ?: return null
        if (visible.equals(claimed, ignoreCase = true)) return null

        return ThreatSignal(
            id = "RECIPIENT_ID_MISMATCH",
            score = 25,
            severity = RiskLevel.SUSPICIOUS,
            description =
                "Recipient identifier mismatch: ${shownBy(context, "scene shows")} UPI ID \"$visible\" but the " +
                "payment payload uses \"$claimed\"."
        )
    }

    /**
     * Money is being requested but we cannot tell WHO receives it. Deliberately
     * low-scored: an unknown recipient is common in legitimate person-to-person
     * payments and must not be treated as fraud on its own.
     */
    private fun unknownRecipient(context: VioraContext): ThreatSignal? {
        val paymentRequested = context.amount != null || context.upiId != null
        val merchantKnown = !context.merchantName.isNullOrBlank()
        if (!paymentRequested || merchantKnown) return null

        return ThreatSignal(
            id = "UNKNOWN_RECIPIENT",
            // Exactly one step above SAFE: enough to ask for verification,
            // never enough alone to reach SUSPICIOUS.
            score = 20,
            severity = RiskLevel.VERIFY,
            description =
                "Recipient identity could not be verified${describeHandle(context)}. " +
                "This alone does not indicate fraud — verify before paying."
        )
    }

    // -------------------------------------------------------------- Helpers

    /**
     * Names where the "visible" side came from, so the explanation reads
     * correctly: for a shared message the claim is what the MESSAGE says,
     * not what a screen shows.
     */
    private fun shownBy(context: VioraContext, default: String): String =
        if (context.inputType == InputType.MESSAGE) "the message says" else default

    private fun describeHandle(context: VioraContext): String {
        val upiId = context.upiId ?: return "."
        return if (isOpaqueNumericHandle(upiId)) {
            " The UPI handle \"$upiId\" is numeric and gives no name to check."
        } else {
            " The UPI handle is \"$upiId\" but no merchant name accompanies it."
        }
    }

    private fun isOpaqueNumericHandle(upiId: String): Boolean {
        val handle = upiId.substringBefore('@')
        return handle.length >= MIN_OPAQUE_HANDLE_LENGTH && handle.all { it.isDigit() }
    }

    /** Parses "₹850", "1,250.50", "Rs 99" style values into a comparable number. */
    private fun parseAmount(raw: String): Double? =
        raw.replace(AMOUNT_NOISE_REGEX, "").toDoubleOrNull()

    /**
     * True when the two names plausibly refer to the same business:
     * containment either way or any shared significant word.
     */
    private fun namesRelate(visible: String, claimed: String): Boolean {
        val a = tokenize(visible)
        val b = tokenize(claimed)
        if (a.isEmpty() || b.isEmpty()) return true // nothing to compare -> be conservative

        return a.any { it in b } ||
            a.joinToString(" ").contains(b.joinToString(" ")) ||
            b.joinToString(" ").contains(a.joinToString(" "))
    }

    private fun tokenize(name: String): List<String> =
        name.lowercase()
            .split(NON_LETTER_REGEX)
            .filter { it.length >= MIN_TOKEN_LENGTH && it !in NOISE_WORDS }

    private fun recommendedAction(level: RiskLevel): String = when (level) {
        RiskLevel.SAFE -> "No issues detected. Proceed as usual."
        RiskLevel.VERIFY -> "Verify the recipient and amount with the payee before authorizing."
        RiskLevel.SUSPICIOUS -> "Details do not add up. Do not authorize payment yet."
        RiskLevel.DANGEROUS -> "Stop immediately. Do not pay, click, or share anything."
    }

    companion object {
        private const val SAFE_BASE_SCORE = 5
        private const val ALL_CHECKS_PASSED =
            "All deterministic checks passed: amounts match, merchant identity is consistent."

        private const val MIN_OPAQUE_HANDLE_LENGTH = 8
        private const val MIN_TOKEN_LENGTH = 3

        private val AMOUNT_NOISE_REGEX = Regex("[^\\d.]")
        private val NON_LETTER_REGEX = Regex("[^a-z]+")

        /** Generic words that carry no identifying power in a business name. */
        private val NOISE_WORDS = setOf("the", "and", "store", "shop", "pay", "ltd", "pvt")
    }
}
