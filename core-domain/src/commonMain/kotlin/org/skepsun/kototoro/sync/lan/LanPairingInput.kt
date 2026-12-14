package org.skepsun.kototoro.sync.lan

/** Only a Kototoro invitation, not a URL, IP address, device name, or grant of trust. */
class LanPairingQr private constructor(
    val discoveryId: String,
    private val secret: String,
) {
    /** Render locally only. Do not log the returned text or put it in service discovery. */
    fun toScannableText(): String = "$PREFIX$discoveryId:$secret"

    /** Pass only to the authenticated handshake for the resolved nearby peer. */
    fun <T> usePassword(block: (String) -> T): T = block(secret)

    override fun toString(): String = "LanPairingQr(redacted)"

    companion object {
        private const val PREFIX = "kototoro-lan:v1:"
        private const val FIELD_LENGTH = 32
        private val hexField = Regex("[0-9a-f]{32}")

        fun fromInvitation(invitation: LanPairingWindow.Invitation): LanPairingQr =
            LanPairingQr(invitation.discoveryId, invitation.qrSecret)

        fun parse(scannedText: String): LanPairingQr? {
            if (scannedText.length != PREFIX.length + FIELD_LENGTH * 2 + 1 ||
                !scannedText.startsWith(PREFIX) || scannedText[PREFIX.length + FIELD_LENGTH] != ':'
            ) return null
            val id = scannedText.substring(PREFIX.length, PREFIX.length + FIELD_LENGTH)
            val secret = scannedText.takeLast(FIELD_LENGTH)
            return if (hexField.matches(id) && hexField.matches(secret)) LanPairingQr(id, secret) else null
        }
    }
}

/** A six-digit code is a string, so a leading zero survives validation and entry. */
fun isLanPairingCode(text: String): Boolean = text.length == 6 && text.all { it in '0'..'9' }
