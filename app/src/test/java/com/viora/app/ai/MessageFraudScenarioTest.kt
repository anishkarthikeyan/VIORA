package com.viora.app.ai

import com.viora.app.domain.threat.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end fraud scenarios for the Link / Message path: a message that
 * claims one payee/amount but embeds a upi:// link that pays another,
 * run through the production engine stack with the real ML model.
 */
class MessageFraudScenarioTest {

    private val mismatchIds = setOf("AMOUNT_MISMATCH", "MERCHANT_MISMATCH", "RECIPIENT_ID_MISMATCH")

    @Test
    fun `amount tampering - message says 500 but link requests 5000`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹500 to Ramesh Stores: upi://pay?pa=rameshstores@ybl&pn=Ramesh%20Stores&am=5000"
        )
        assertTrue(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
        assertTrue(a.riskLevel != RiskLevel.SAFE)
    }

    @Test
    fun `amount tampering explanation names the message, not a screen`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹500 to Ramesh Stores: upi://pay?pa=rameshstores@ybl&pn=Ramesh%20Stores&am=5000"
        )
        val signal = a.signals.first { it.id == "AMOUNT_MISMATCH" }
        assertTrue(signal.description, signal.description.contains("the message says"))
    }

    @Test
    fun `extra zero tampering - 499 claimed, 4999 requested`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Your order total is Rs 499. Pay to Asha Tailors upi://pay?pa=asha@ybl&pn=Asha%20Tailors&am=4999"
        )
        assertTrue(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
    }

    @Test
    fun `paise tampering - 499 claimed, 499 point 50 requested`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹499 to Asha Tailors upi://pay?pa=asha@ybl&pn=Asha%20Tailors&am=499.50"
        )
        assertTrue(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
    }

    @Test
    fun `payee swap - message names Ramesh Stores, link pays Quick Cash`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹500 to Ramesh Stores: upi://pay?pa=quickcash77@ybl&pn=Quick%20Cash&am=500"
        )
        assertTrue(a.ids().toString(), "MERCHANT_MISMATCH" in a.ids())
        assertFalse(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
    }

    @Test
    fun `payee swap - same name, different UPI ID`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹500 to Ramesh Stores, UPI ID rameshstores@okaxis " +
                "upi://pay?pa=rameshst0res@ybl&pn=Ramesh%20Stores&am=500"
        )
        assertTrue(a.ids().toString(), "RECIPIENT_ID_MISMATCH" in a.ids())
        assertFalse(a.ids().toString(), "MERCHANT_MISMATCH" in a.ids())
    }

    @Test
    fun `amount tampering plus payee swap reaches at least SUSPICIOUS`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹500 to Ramesh Stores: upi://pay?pa=quickcash77@ybl&pn=Quick%20Cash&am=5000"
        )
        assertTrue("AMOUNT_MISMATCH" in a.ids() && "MERCHANT_MISMATCH" in a.ids())
        assertTrue(a.riskLevel.ordinal >= RiskLevel.SUSPICIOUS.ordinal)
    }

    @Test
    fun `consistent message and link raise no mismatch`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹500 to Ramesh Stores for groceries: upi://pay?pa=rameshstores@ybl&pn=Ramesh%20Stores&am=500"
        )
        assertTrue(a.ids().toString(), a.ids().none { it in mismatchIds })
    }

    @Test
    fun `differently formatted equal amounts are not a mismatch`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Pay ₹1,500 to Ramesh Stores: upi://pay?pa=rameshstores@ybl&pn=Ramesh%20Stores&am=1500.00"
        )
        assertFalse(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
    }

    @Test
    fun `message with no amount claim cannot invent an amount mismatch`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Here is the shop's payment link upi://pay?pa=rameshstores@ybl&pn=Ramesh%20Stores&am=750"
        )
        assertFalse(a.ids().toString(), "AMOUNT_MISMATCH" in a.ids())
    }

    @Test
    fun `message without any link raises no payment mismatch`() {
        val (ctx, a) = ProductionPipeline.analyzeMessage("Pay ₹500 to Ramesh Stores for groceries")
        assertEquals(null, ctx.amount)
        assertTrue(a.ids().toString(), a.ids().none { it in mismatchIds })
    }

    @Test
    fun `benign matching payment message stays SAFE end to end`() {
        val (_, a) = ProductionPipeline.analyzeMessage(
            "Monthly rent, please pay to Sharma Properties upi://pay?pa=sharmaprops@okhdfc&pn=Sharma%20Properties&am=15000"
        )
        assertEquals(a.ids().toString(), RiskLevel.SAFE, a.riskLevel)
    }
}
