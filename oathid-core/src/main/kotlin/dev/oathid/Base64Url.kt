package dev.oathid

/**
 * base64url without padding (RFC 4648, section 5), as WebAuthn and PKCE use it.
 *
 * `java.util.Base64` needs Android API 26, thus the SDK has its own code for API 24.
 */
public object Base64Url {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val decodeTable = IntArray(128) { -1 }.also { t -> ALPHABET.forEachIndexed { i, c -> t[c.code] = i } }

    /** Encodes bytes without padding. */
    @JvmStatic
    public fun encode(bytes: ByteArray): String {
        val sb = StringBuilder((bytes.size * 4 + 2) / 3)
        var i = 0
        while (i + 3 <= bytes.size) {
            val n = (bytes[i].toInt() and 0xff shl 16) or (bytes[i + 1].toInt() and 0xff shl 8) or (bytes[i + 2].toInt() and 0xff)
            sb.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63])
                .append(ALPHABET[n shr 6 and 63]).append(ALPHABET[n and 63])
            i += 3
        }
        when (bytes.size - i) {
            1 -> {
                val n = bytes[i].toInt() and 0xff shl 16
                sb.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63])
            }
            2 -> {
                val n = (bytes[i].toInt() and 0xff shl 16) or (bytes[i + 1].toInt() and 0xff shl 8)
                sb.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63]).append(ALPHABET[n shr 6 and 63])
            }
        }
        return sb.toString()
    }

    /**
     * Decodes a base64url value. The decoder accepts padding at the end. It throws
     * [IllegalArgumentException] for a character that is not base64url, or for a length
     * that base64 cannot have.
     */
    @JvmStatic
    public fun decode(value: String): ByteArray {
        val text = value.trimEnd('=')
        require(value.length - text.length <= 2 && text.length % 4 != 1) { "base64url_length" }
        val out = ByteArray(text.length * 3 / 4)
        var buffer = 0
        var bits = 0
        var o = 0
        for (c in text) {
            val d = if (c.code < 128) decodeTable[c.code] else -1
            require(d >= 0) { "base64url_character" }
            buffer = (buffer shl 6) or d
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[o++] = (buffer shr bits and 0xff).toByte()
            }
        }
        return out
    }
}
