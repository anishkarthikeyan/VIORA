package com.viora.app.ai

import com.viora.app.domain.model.InputType
import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.threat.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KYC / account-blocking / fake-fee scams, run through the production engine
 * stack with the REAL trained model. Assertions only claim what the engines
 * actually do: ML_SCAM_LANGUAGE is asserted only for phrasings the model
 * scores above its 0.75 threshold; the rule engines cover the rest.
 */
class KycScamScenarioTest {

    private fun text(t: String) = ProductionPipeline.analyze(
        VioraContext(inputType = InputType.TEXT, rawContent = t, extractedText = t)
    )

    private fun atLeastSuspicious(level: RiskLevel) = level.ordinal >= RiskLevel.SUSPICIOUS.ordinal

    @Test
    fun `expired KYC with block threat - ML and account-threat rule both fire`() {
        val a = text("Your KYC has expired. Pay Rs 999 immediately or your account will be blocked.")
        assertTrue(a.ids().toString(), MLGuardianAI.ML_SCAM_LANGUAGE_ID in a.ids())
        assertTrue(a.ids().toString(), "ACCOUNT_THREAT" in a.ids())
        assertEquals(RiskLevel.DANGEROUS, a.riskLevel)
    }

    @Test
    fun `pending KYC with suspension threat is flagged by the ML model`() {
        val a = text("Dear customer, your KYC is pending. Update now or your account will be suspended today.")
        assertTrue(a.ids().toString(), MLGuardianAI.ML_SCAM_LANGUAGE_ID in a.ids())
        assertTrue(atLeastSuspicious(a.riskLevel))
    }

    @Test
    fun `account blocked - verify KYC immediately is DANGEROUS`() {
        val a = text("Dear customer your account is blocked. verify your KYC immediately to avoid permanent suspension")
        assertTrue(a.ids().toString(), MLGuardianAI.ML_SCAM_LANGUAGE_ID in a.ids())
        assertEquals(RiskLevel.DANGEROUS, a.riskLevel)
    }

    @Test
    fun `KYC link phishing raises the suspicious-link signal`() {
        val a = text("URGENT: Your bank account will be blocked within 24 hours. Complete KYC verification at http://kyc-update.in")
        assertTrue(a.ids().toString(), "SUSPICIOUS_LINK" in a.ids())
        assertTrue(atLeastSuspicious(a.riskLevel))
    }

    @Test
    fun `SIM KYC asking for OTP raises OTP_REQUEST`() {
        val a = text("Your SIM KYC is incomplete. Call our executive and share the OTP to avoid deactivation.")
        assertTrue(a.ids().toString(), "OTP_REQUEST" in a.ids())
        assertTrue(atLeastSuspicious(a.riskLevel))
    }

    @Test
    fun `PAN not linked suspension threat is caught by rules even below ML threshold`() {
        val a = text("Your PAN card is not linked. Account will be suspended. Update KYC now")
        assertTrue(a.ids().toString(), "ACCOUNT_THREAT" in a.ids())
        assertTrue(atLeastSuspicious(a.riskLevel))
    }

    @Test
    fun `KYC fee message with UPI link raises a payment-request signal`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Your Paytm KYC verification failed. Pay Rs 10 verification fee to KYC Desk: " +
                "upi://pay?pa=kycdesk99@ybl&pn=KYC%20Desk&am=10"
        )
        assertTrue(a.ids().toString(), "PAYMENT_REQUEST" in a.ids())
        assertTrue(a.riskLevel != RiskLevel.SAFE)
    }

    @Test
    fun `fake cashback asking for a processing fee is DANGEROUS`() {
        val a = text("Congratulations! You have won a cashback of Rs 5000. Claim your prize now by paying a processing fee of Rs 99.")
        assertTrue(a.ids().toString(), "FAKE_REWARD" in a.ids())
        assertTrue(a.ids().toString(), MLGuardianAI.ML_SCAM_LANGUAGE_ID in a.ids())
        assertEquals(RiskLevel.DANGEROUS, a.riskLevel)
    }

    @Test
    fun `KYC scam with tampered link stacks language and mismatch signals`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Your KYC has expired. Pay Rs 99 to State Bank KYC Desk immediately or your account will be blocked: " +
                "upi://pay?pa=sbikyc.help@ybl&pn=Help%20Desk&am=9999"
        )
        assertTrue(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
        assertTrue(a.ids().toString(), "ACCOUNT_THREAT" in a.ids())
        assertEquals(RiskLevel.DANGEROUS, a.riskLevel)
    }

    @Test
    fun `genuine KYC confirmation is not flagged`() {
        val a = text("Your KYC was updated successfully. No action is needed.")
        assertEquals(a.ids().toString(), RiskLevel.SAFE, a.riskLevel)
    }

    @Test
    fun `ordinary friend payment message is not flagged`() {
        val a = text("Hi, sending you 500 for the dinner yesterday.")
        assertTrue(a.ids().toString(), MLGuardianAI.ML_SCAM_LANGUAGE_ID !in a.ids())
    }

    @Test
    fun `delivery notification is SAFE`() {
        val a = text("Your order has been delivered. Thank you for shopping with us.")
        assertEquals(a.ids().toString(), RiskLevel.SAFE, a.riskLevel)
    }
}
