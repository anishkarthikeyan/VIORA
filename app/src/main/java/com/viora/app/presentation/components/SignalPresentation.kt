package com.viora.app.presentation.components

/**
 * Human-readable names for every [com.viora.app.domain.threat.ThreatSignal] id
 * (rule-based and ML). Shared by ResultScreen and HistoryScreen so a signal reads identically
 * wherever it appears — previously duplicated between the two screens.
 */
fun signalLabel(id: String): String = when (id) {
    "AMOUNT_MISMATCH" -> "Amount mismatch"
    "MERCHANT_MISMATCH" -> "Merchant mismatch"
    "RECIPIENT_ID_MISMATCH" -> "UPI ID mismatch"
    "UNKNOWN_RECIPIENT" -> "Unverified recipient"
    "ACCOUNT_THREAT" -> "Account-threat language"
    "URGENT_ACTION" -> "Urgency pressure"
    "CREDENTIAL_REQUEST" -> "Credential request"
    "OTP_REQUEST" -> "OTP request"
    "PAYMENT_REQUEST" -> "Payment request"
    "FAKE_REWARD" -> "Fake reward / prize claim"
    "SUSPICIOUS_LINK" -> "Suspicious link"
    "ML_SCAM_LANGUAGE" -> "Scam language (on-device ML)"
    // Fallback for any future signal id that has no label yet: "SOME_ID" -> "Some id".
    else -> id.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}
