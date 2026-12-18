package groot.mobile.data

import groot.mobile.data.crypto.BlobCipher
import groot.mobile.data.crypto.DecryptionException
import groot.mobile.data.crypto.RecordCipher
import groot.mobile.data.crypto.RecoveryKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CryptoTest {
    private val mk = ByteArray(32) { it.toByte() }

    @Test
    fun `recovery key round trips and has the documented shape`() {
        val key = RecoveryKey.encode(mk)
        assertTrue(key, Regex("MIMI(-[0-9A-HJKMNP-TV-Z]{4}){14}").matches(key))
        val parsed = RecoveryKey.parse(key.lowercase().replace("-", " "))
        assertTrue(parsed is RecoveryKey.Parsed.Ok)
        assertArrayEquals(mk, (parsed as RecoveryKey.Parsed.Ok).masterKey)
    }

    @Test
    fun `recovery key accepts confusable letters and catches typos`() {
        val key = RecoveryKey.encode(mk)
        val confusable = key.replace('0', 'O').replace('1', 'I')
        assertTrue(RecoveryKey.parse(confusable) is RecoveryKey.Parsed.Ok)
        val i = key.indexOfFirst { it == 'A' || it == 'B' || it == 'C' }.coerceAtLeast(6)
        val typo = key.substring(0, i) + (if (key[i] == 'X') 'Y' else 'X') + key.substring(i + 1)
        assertEquals(RecoveryKey.Parsed.Typo, RecoveryKey.parse(typo))
        assertEquals(RecoveryKey.Parsed.Invalid, RecoveryKey.parse("hello"))
    }

    @Test
    fun `records round trip and are bound to their id`() {
        val c = RecordCipher(mk)
        val data = c.encryptRecord("a1", """{"id":"a1"}""")
        assertEquals(1, data[0].toInt())
        assertEquals("""{"id":"a1"}""", c.decryptRecord("a1", data))
        assertThrows { c.decryptRecord("a2", data) }
        assertThrows { RecordCipher(ByteArray(32)).decryptRecord("a1", data) }
        data[20] = (data[20].toInt() xor 1).toByte()
        assertThrows { c.decryptRecord("a1", data) }
    }

    @Test
    fun `key check verifies only with the right key`() {
        val check = RecordCipher(mk).makeKeycheck()
        assertTrue(RecordCipher(mk).verifyKeycheck(check))
        assertFalse(RecordCipher(ByteArray(32)).verifyKeycheck(check))
    }

    @Test
    fun `blobs round trip across segment boundaries and are bound to their id`() {
        val key = BlobCipher.newKey()
        for (size in listOf(0, 1, 1048520, 1048521, 3 * 1048576 + 7)) {
            val plain = Random(size).nextBytes(size)
            val ct = BlobCipher.encryptBytes(key, "b1", plain)
            assertArrayEquals("size $size", plain, BlobCipher.decryptBytes(key, "b1", ct))
            assertThrows { BlobCipher.decryptBytes(key, "b2", ct) }
        }
        val ct = BlobCipher.encryptBytes(key, "b1", ByteArray(2_000_000))
        assertThrows { BlobCipher.decryptBytes(key, "b1", ct.copyOf(ct.size - 100)) }
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (_: DecryptionException) {
            return
        }
        throw AssertionError("expected DecryptionException")
    }
}
