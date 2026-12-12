package com.viora.app.core.overlay

import com.viora.app.domain.threat.RiskLevel

/**
 * What the system overlay draws: a short title, the plain-language explanation
 * from the ThreatAssessment, and the risk level that picks the accent colour.
 * Reuses the domain [RiskLevel] so there is one risk scale in the whole app.
 */
data class VioraWarning(
    val title: String,
    val explanation: String,
    val riskLevel: RiskLevel
)