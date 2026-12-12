package com.viora.app.domain.processing

import com.viora.app.domain.model.InputType
import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.parser.UpiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message that EMBEDS a upi:// link: parse the link AND keep the message's claims. */
class ShareMessageLinkTest {

    private val processor = ShareInputProcessor(UpiParser())

    private fun valid(text: String): VioraContext {
        val result = processor.process(text)
        assertTrue("expected Valid, got $result", result is ShareProcessResult.Valid)
        return (result as ShareProcessResult.Valid).context
    }

    private val message =
        "Pay ₹500 to Ramesh Stores for groceries: upi://pay?pa=quickcash77@ybl&pn=Quick%20Cash&am=5000&cu=INR"

    @Test
    fun `embedded upi link makes the input a MESSAGE`() {
        assertEquals(InputType.MESSAGE, valid(message).inputType)
    }

    @Test
    fun `embedded link payload fields are parsed`() {
        val ctx = valid(message)
        assertEquals("quickcash77@ybl", ctx.upiId)
        assertEquals("Quick Cash", ctx.merchantName)
        assertEquals("5000", ctx.amount)
        assertEquals("INR", ctx.currency)
    }

    @Test
    fun `message claims are kept beside the payload`() {
        val ctx = valid(message)
        assertEquals("Ramesh Stores", ctx.visibleMerchant)
        assertEquals("500", ctx.displayedAmount)
    }

    @Test
    fun `whole message is passed on for language analysis`() {
        val ctx = valid(message)
        assertEquals(message, ctx.extractedText)
        assertEquals(message, ctx.rawContent)
    }

    @Test
    fun `link at the end of a sentence loses its trailing full stop`() {
        val ctx = valid("Pay Rs 200 to Asha Tailors upi://pay?pa=asha@ybl&pn=Asha%20Tailors&am=200.")
        assertEquals("200", ctx.amount)
    }

    @Test
    fun `http links in the same message are still collected`() {
        val ctx = valid("Verify at https://kyc-help.in then pay upi://pay?pa=k@ybl&am=10")
        assertEquals(listOf("https://kyc-help.in"), ctx.detectedUrls)
        assertEquals("10", ctx.amount)
    }

    @Test
    fun `bare upi payload with unencoded spaces keeps the old whole-text parse`() {
        val ctx = valid("upi://pay?pa=shop@ybl&pn=Big Bazaar&am=300")
        assertEquals(InputType.QR, ctx.inputType)
        assertEquals("Big Bazaar", ctx.merchantName)
        assertEquals("300", ctx.amount)
    }

    @Test
    fun `malformed embedded link still yields an analyzable message, not Empty`() {
        val ctx = valid("Urgent! pay now upi://pay?pa=x@ybl&pn=%ZZbad&am=10")
        assertEquals(InputType.TEXT, ctx.inputType)
        assertNull(ctx.upiId)
    }

    @Test
    fun `without a parser an embedded link falls back to plain text`() {
        val result = ShareInputProcessor(upiParser = null).process(message)
        val ctx = (result as ShareProcessResult.Valid).context
        assertEquals(InputType.TEXT, ctx.inputType)
        assertNull(ctx.amount)
    }

    @Test
    fun `source application is attached to message results`() {
        val result = processor.process(message, sourceApplication = "com.whatsapp")
        assertEquals("com.whatsapp", (result as ShareProcessResult.Valid).context.sourceApplication)
    }
}
