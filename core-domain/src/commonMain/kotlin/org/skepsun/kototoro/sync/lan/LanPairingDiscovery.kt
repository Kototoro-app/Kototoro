package org.skepsun.kototoro.sync.lan

/** Fresh pairing only. Neither a successful discovery lookup nor this preface grants trust. */
object LanPairingDiscovery {
    const val SERVICE_TYPE = "_kototoro-pair._tcp"
    private const val VERSION = "1"

    fun advertisement(discoveryId: String): Map<String, String> {
        require(validPairingDiscoveryId(discoveryId))
        return mapOf("v" to VERSION, "id" to discoveryId)
    }

    fun parse(fields: Map<String, String>): String? =
        fields["id"]?.takeIf { fields.size == 2 && fields["v"] == VERSION && validPairingDiscoveryId(it) }
}

/** Only a version/method selector and public ephemeral invite ID. Exact length, before native PAKE. */
object LanPairingPrelude {
    const val SIZE = 21
    private val magic = byteArrayOf('K'.code.toByte(), 'L'.code.toByte(), 'P'.code.toByte(), 1)

    fun encode(context: LanPairingContext): ByteArray = ByteArray(SIZE).also { out ->
        magic.copyInto(out)
        out[4] = if (context.method == LanPairingMethod.CODE) 1 else 2
        context.discoveryId.hexToByteArray().copyInto(out, destinationOffset = 5)
    }

    fun parse(bytes: ByteArray): LanPairingContext? {
        if (bytes.size != SIZE || magic.indices.any { bytes[it] != magic[it] }) return null
        val method = when (bytes[4].toInt()) {
            1 -> LanPairingMethod.CODE
            2 -> LanPairingMethod.QR
            else -> return null
        }
        return LanPairingContext(bytes.toHexString(startIndex = 5), method)
    }
}

internal fun validPairingDiscoveryId(value: String): Boolean =
    value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' }
