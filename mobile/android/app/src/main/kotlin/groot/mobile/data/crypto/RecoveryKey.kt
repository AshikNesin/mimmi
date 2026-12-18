package groot.mobile.data.crypto

import java.security.MessageDigest

/** The human form of the master key (spec/README.md, "Recovery key"). */
object RecoveryKey {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val PREFIX = "MIMI"

    sealed interface Parsed {
        class Ok(val masterKey: ByteArray) : Parsed
        /** Right shape, wrong checksum: almost certainly a typo. */
        data object Typo : Parsed
        data object Invalid : Parsed
    }

    fun encode(masterKey: ByteArray): String {
        require(masterKey.size == 32)
        val body = base32(masterKey, 52)
        val check = base32(sha256(masterKey).copyOf(3), 4) // first 20 bits of 24
        return (PREFIX + body + check).chunked(4).joinToString("-")
    }

    fun parse(input: String): Parsed {
        var s = input.uppercase().filterNot { it == '-' || it.isWhitespace() }
        if (s.startsWith(PREFIX) && s.length == PREFIX.length + 56) s = s.removePrefix(PREFIX)
        s = s.map {
            when (it) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> it
            }
        }.joinToString("")
        if (s.length != 56 || s.any { it !in ALPHABET }) return Parsed.Invalid
        val bits = decodeBits(s.substring(0, 52))
        // 260 bits: 256 of key, 4 of zero padding.
        if (bits.takeLast(4).any { it }) return Parsed.Invalid
        val mk = ByteArray(32) { i -> (0 until 8).fold(0) { acc, b -> (acc shl 1) or (if (bits[i * 8 + b]) 1 else 0) }.toByte() }
        val expected = base32(sha256(mk).copyOf(3), 4)
        return if (expected == s.substring(52)) Parsed.Ok(mk) else Parsed.Typo
    }

    /** The first [chars] × 5 bits of [bytes] (zero-padded), as Crockford base32. */
    private fun base32(bytes: ByteArray, chars: Int): String {
        val sb = StringBuilder()
        for (c in 0 until chars) {
            var v = 0
            for (k in 0 until 5) {
                val bit = c * 5 + k
                val byte = bit / 8
                val on = byte < bytes.size && (bytes[byte].toInt() shr (7 - bit % 8)) and 1 == 1
                v = (v shl 1) or (if (on) 1 else 0)
            }
            sb.append(ALPHABET[v])
        }
        return sb.toString()
    }

    private fun decodeBits(s: String): List<Boolean> = s.flatMap { ch ->
        val v = ALPHABET.indexOf(ch)
        (4 downTo 0).map { (v shr it) and 1 == 1 }
    }

    private fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
}
