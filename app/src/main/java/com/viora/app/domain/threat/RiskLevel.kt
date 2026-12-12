package com.viora.app.domain.threat

/**
 * Viora's four-step verdict, in increasing severity. The order matters:
 * `ordinal` comparisons ("at least SUSPICIOUS") rely on it, and the score
 * thresholds that pick a level live in [RiskScoring].
 *
 *  SAFE       – nothing suspicious found
 *  VERIFY     – something to double-check (e.g. no payee name)
 *  SUSPICIOUS – details do not add up (e.g. amount mismatch)
 *  DANGEROUS  – stop: several strong signals together
 */
enum class RiskLevel {
    SAFE,
    VERIFY,
    SUSPICIOUS,
    DANGEROUS
}
