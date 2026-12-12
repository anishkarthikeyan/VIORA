package com.viora.app.domain.processing

import com.viora.app.domain.fusion.ContextFusionEngine
import com.viora.app.domain.fusion.FusionInput
import com.viora.app.domain.model.InputType
import com.viora.app.domain.model.VioraContext
import com.viora.app.domain.parser.UpiParseResult
import com.viora.app.domain.parser.UpiParser

/**
 * Result of processing shared content from the Android Share Sheet.
 */
sealed interface ShareProcessResult {

    /** Shareable content was understood and converted into a [VioraContext]. */
    data class Valid(val context: VioraContext) : ShareProcessResult

    /** Content was null, blank, or otherwise unusable — nothing to analyze. */
    data object Empty : ShareProcessResult
}

/**
 * Converts text received via `ACTION_SEND` into a [VioraContext].
 *
 * Extraction only — no safety judgement happens here; that is GuardianAI's job.
 *
 * Behaviour:
 * - URLs inside the text are detected and collected in [VioraContext.detectedUrls].
 *   Both explicit (`https://…`) and bare (`www.example.com`) forms are recognised.
 * - If the whole payload is a UPI URI, the existing UPI parser fills the payment
 *   fields (`upiId`, `amount`, …) instead of treating it as an opaque URL.
 * - If a UPI URI is EMBEDDED in a message ("Pay ₹500 to Ramesh Stores:
 *   upi://pay?…"), the link is parsed AND the message text is fused through
 *   [ContextFusionEngine] as [FusionInput.MessageContent], so the payee/amount
 *   the message claims are kept beside what the link actually pays. ThreatEngine
 *   then compares them exactly as it compares a QR against on-screen text.
 * - Plain text without URLs becomes `InputType.TEXT` with the raw content preserved.
 * - Null / blank input yields [ShareProcessResult.Empty] so callers can degrade gracefully.
 */
class ShareInputProcessor(
    private val upiParser: UpiParser? = null,
    private val fusionEngine: ContextFusionEngine = ContextFusionEngine()
) {

    fun process(rawText: String?, sourceApplication: String? = null): ShareProcessResult {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty()) return ShareProcessResult.Empty

        // A message that carries a upi:// link → compare message claims vs. link payload.
        val embeddedLink = ContextFusionEngine.UPI_LINK_REGEX.find(text)?.value
            ?.trimEnd('.', ',', ';', '!', '?')
        if (embeddedLink != null && !isBareUpiPayload(text, embeddedLink)) {
            return processMessageWithLink(text, embeddedLink, sourceApplication)
        }

        // Whole payload is a UPI deep link → reuse the dedicated parser for payment fields.
        if (text.startsWith("upi://", ignoreCase = true)) {
            val parser = upiParser ?: return fallbackContext(text, sourceApplication)
            return when (val parsed = parser.parse(text)) {
                is UpiParseResult.MalformedUpi -> ShareProcessResult.Empty
                is UpiParseResult.UpiPayment ->
                    ShareProcessResult.Valid(parsed.context.copy(sourceApplication = sourceApplication))
                is UpiParseResult.Url ->
                    ShareProcessResult.Valid(parsed.context.copy(sourceApplication = sourceApplication))
                is UpiParseResult.Text ->
                    ShareProcessResult.Valid(parsed.context.copy(sourceApplication = sourceApplication))
            }
        }

        return fallbackContext(text, sourceApplication)
    }

    /**
     * True when the text is just a UPI URI (possibly with unencoded spaces in
     * `pn`, which the link regex would cut short) rather than a message that
     * contains one. Anything left after the link that still carries query
     * syntax (`=`) is part of the same URI, not message text.
     */
    private fun isBareUpiPayload(text: String, link: String): Boolean {
        if (!text.startsWith("upi://", ignoreCase = true)) return false
        val rest = text.removePrefix(link).trim()
        return rest.isEmpty() || '=' in rest
    }

    private fun processMessageWithLink(
        text: String,
        link: String,
        sourceApplication: String?
    ): ShareProcessResult {
        val parser = upiParser ?: return fallbackContext(text, sourceApplication)
        val payload = when (val parsed = parser.parse(link)) {
            is UpiParseResult.UpiPayment -> parsed.context
            // A broken link inside a message is still a message worth checking
            // for scam language — never drop it on the floor.
            else -> return fallbackContext(text, sourceApplication)
        }

        val fused = fusionEngine.fuse(
            listOf(FusionInput.Parsed(payload), FusionInput.MessageContent(text))
        )
        return ShareProcessResult.Valid(
            fused.copy(
                inputType = InputType.MESSAGE,
                rawContent = text,
                // Whole message goes to the language engines (scam phrasing lives here).
                extractedText = text,
                detectedUrls = extractUrls(text),
                sourceApplication = sourceApplication
            )
        )
    }

    private fun fallbackContext(text: String, sourceApplication: String?): ShareProcessResult.Valid {
        val urls = extractUrls(text)

        val context = VioraContext(
            inputType = if (urls.isNotEmpty()) InputType.URL else InputType.TEXT,
            rawContent = text,
            extractedText = text,
            detectedUrls = urls,
            sourceApplication = sourceApplication
        )
        return ShareProcessResult.Valid(context)
    }

    companion object {
        /**
         * Matches:
         *  - explicit scheme URLs:  https://x, http://x  (stops at whitespace or closing bracket)
         *  - bare www. hosts:       www.example.com/path
         * Trailing sentence punctuation (. , ; : ! ? ) is trimmed off.
         */
        private val URL_PATTERN = Regex(
            pattern = "(?:https?://|www\\.)[^\\s<>\"']+",
            options = setOf(RegexOption.IGNORE_CASE)
        )

        /** Shared URL extraction used for both shared text and OCR'd screenshot text. */
        fun extractUrls(text: String): List<String> = URL_PATTERN.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']') }
            .distinct()
            .toList()
    }
}
