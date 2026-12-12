package com.viora.app.domain.perception

/**
 * The visible text of another app's screen at one moment, as read by
 * VioraAccessibilityService. Only text is captured (no images; password
 * fields are skipped) and the raw text is analyzed in memory, never stored.
 *
 * @property packageName app the text came from (e.g. a UPI or SMS app).
 * @property timestamp when it was captured (epoch millis).
 * @property visibleText the on-screen text, joined.
 */
data class AccessibilitySnapshot(
    val packageName: String,
    val timestamp: Long,
    val visibleText: String
)