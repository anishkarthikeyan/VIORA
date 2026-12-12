package com.viora.app.domain.fusion

import com.viora.app.domain.model.OcrResult
import com.viora.app.domain.model.VioraContext

/**
 * A single contribution to the fused [VioraContext].
 *
 * The sealed design makes adding future sources (URL, message, image, AI
 * reasoning) a matter of declaring a new variant and teaching the fusion engine
 * how to merge it — existing sources remain untouched.
 */
sealed interface FusionInput {

    /** Structured payload already normalized into a [VioraContext] (parsed QR/UPI). */
    data class Parsed(val context: VioraContext) : FusionInput

    /** Raw visible text captured from the camera scene (OCR). */
    data class SceneText(val result: OcrResult) : FusionInput

    /**
     * Free-form message text (SMS / WhatsApp / pasted text) that accompanies a
     * payment link. The payee, amount and UPI ID the MESSAGE claims are merged
     * into the same "visible" fields as OCR scene text, so the same mismatch
     * rules compare "what the message says" against "what the link pays".
     */
    data class MessageContent(val text: String) : FusionInput

    // Future variants, e.g.:
    // data class UrlInspection(...) : FusionInput
    // data class ImageMetadata(...) : FusionInput
    // data class AiReasoning(...) : FusionInput
}
