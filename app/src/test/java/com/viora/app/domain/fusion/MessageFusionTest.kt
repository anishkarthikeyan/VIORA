package com.viora.app.domain.fusion

import com.viora.app.domain.model.InputType
import com.viora.app.domain.model.VioraContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [FusionInput.MessageContent]: what a message CLAIMS (payee, amount, UPI ID)
 * must land in the "visible" fields, kept separate from the link payload.
 */
class MessageFusionTest {

    private val engine = ContextFusionEngine()

    private fun fuseMessage(text: String) = engine.fuse(listOf(FusionInput.MessageContent(text)))

    private val payload = VioraContext(
        inputType = InputType.QR,
        rawContent = "upi://pay?pa=quickcash77@ybl&pn=Quick%20Cash&am=5000",
        upiId = "quickcash77@ybl",
        merchantName = "Quick Cash",
        amount = "5000"
    )

    @Test
    fun `payee after 'to' is extracted from the message`() {
        assertEquals("Ramesh Stores", fuseMessage("Pay ₹500 to Ramesh Stores for groceries").visibleMerchant)
    }

    @Test
    fun `payee after 'payee colon' is extracted`() {
        assertEquals("Sharma Electricals", fuseMessage("Payee: Sharma Electricals, amount Rs 1200").visibleMerchant)
    }

    @Test
    fun `lowercase prose after 'to' is never read as a payee`() {
        assertNull(fuseMessage("please send the money to my brother tonight").visibleMerchant)
    }

    @Test
    fun `pronouns and generic words after 'to' are rejected`() {
        assertNull(fuseMessage("Rs 200 will be credited To Your account").visibleMerchant)
    }

    @Test
    fun `sender after 'from' is not treated as the payee`() {
        assertNull(fuseMessage("Message from HDFC Bank: pay Rs 500 now").visibleMerchant)
    }

    @Test
    fun `claimed amount with rupee symbol and commas is normalized`() {
        assertEquals("1500", fuseMessage("Please pay ₹1,500 for the order").displayedAmount)
    }

    @Test
    fun `claimed amount written as INR is extracted`() {
        assertEquals("750", fuseMessage("Bill total INR 750 due today").displayedAmount)
    }

    @Test
    fun `the link's own pn and am are never read back as the message claim`() {
        val fused = fuseMessage("upi://pay?pa=x@ybl&pn=Fake%20Name&am=9999")
        assertNull(fused.visibleMerchant)
        assertNull(fused.displayedAmount)
        assertNull(fused.visibleUpiId)
    }

    @Test
    fun `UPI ID written in the message is captured as the claimed recipient`() {
        assertEquals("ramesh.stores@okaxis", fuseMessage("Send to UPI ID ramesh.stores@okaxis").visibleUpiId)
    }

    @Test
    fun `message claims and link payload stay in separate fields`() {
        val fused = engine.fuse(
            listOf(
                FusionInput.Parsed(payload),
                FusionInput.MessageContent("Pay ₹500 to Ramesh Stores: ${payload.rawContent}")
            )
        )
        assertEquals("5000", fused.amount)
        assertEquals("500", fused.displayedAmount)
        assertEquals("Quick Cash", fused.merchantName)
        assertEquals("Ramesh Stores", fused.visibleMerchant)
    }

    @Test
    fun `blank message contributes nothing`() {
        val fused = engine.fuse(listOf(FusionInput.Parsed(payload), FusionInput.MessageContent("   ")))
        assertNull(fused.visibleMerchant)
        assertNull(fused.displayedAmount)
    }
}
