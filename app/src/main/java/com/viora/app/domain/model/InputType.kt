package com.viora.app.domain.model

/**
 * Where a [VioraContext] came from. Used for history labels, for wording
 * explanations ("the message says" vs "screen shows"), and for the Result
 * screen's evidence labels.
 *
 *  QR      – a decoded QR code or a bare upi:// URI
 *  URL     – shared text that contains an http(s)/www link
 *  MESSAGE – a message with an embedded upi:// link (claims vs. link compared)
 *  IMAGE   – a screenshot or shared image (OCR, plus QR if present)
 *  TEXT    – plain shared or pasted text
 *  CAMERA  – the live camera scan (the fusion engine's starting value)
 */
enum class InputType {
    QR,
    URL,
    MESSAGE,
    IMAGE,
    TEXT,
    CAMERA
}
