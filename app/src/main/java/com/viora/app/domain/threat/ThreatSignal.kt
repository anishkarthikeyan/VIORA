package com.viora.app.domain.threat

/**
 * One reason Viora is worried, e.g. AMOUNT_MISMATCH.
 *
 * @property id stable machine name; tests, history and the UI match on it.
 * @property score points this signal adds to the total (see [RiskScoring]).
 * @property severity how serious this signal is on its own.
 * @property description the plain-language sentence shown to the user.
 */
data class ThreatSignal(
    val id: String,
    val score: Int,
    val severity: RiskLevel,
    val description: String
)
