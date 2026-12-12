package com.viora.app.domain.model

/**
 * Everything Viora knows about one payment check, gathered from every source.
 *
 * Two sides are kept apart on purpose, so a mismatch between them can be seen:
 *  - PAYLOAD side, what the money will actually do (from the QR / upi:// link):
 *    [upiId] (`pa`), [merchantName] (`pn`), [amount] (`am`), [currency], [note].
 *  - VISIBLE side, what the user is told (from OCR of the screen, or from the
 *    message text): [visibleUpiId], [visibleMerchant], [displayedAmount].
 *
 * Immutable: each stage produces a new copy (`copy(...)`); nothing edits it in place.
 *
 * @property rawContent the original input (QR string, message text, OCR text).
 * @property extractedText free text the language engines analyze.
 * @property detectedUrls http(s)/www links found in the input.
 * @property sourceApplication package that shared the content, if known.
 */
data class VioraContext(
    val inputType: InputType,
    val rawContent: String,
    val upiId: String? = null,
    val merchantName: String? = null,
    val amount: String? = null,
    val currency: String? = null,
    val note: String? = null,
    val extractedText: String? = null,
    val detectedUrls: List<String> = emptyList(),
    val sourceApplication: String? = null,
    /** Merchant name as visibly rendered in the scene (OCR). Kept separate from the QR's pn. */
    val visibleMerchant: String? = null,
    /** Amount as visibly displayed in the scene (OCR). Kept separate from the QR's am. */
    val displayedAmount: String? = null,
    /** UPI ID (payment address) as visibly rendered in the scene (OCR). Kept separate from the QR's pa. */
    val visibleUpiId: String? = null
)
