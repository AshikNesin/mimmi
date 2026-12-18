package groot.mobile.data.crypto

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Thrown when a record, key check or blob fails authentication: wrong key, or tampered. */
class DecryptionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Records and the key check (spec/README.md): `0x01 ‖ nonce(12) ‖ AES-256-GCM(key, nonce, plaintext, aad)`.
 * The keys come from the master key by HKDF and never leave memory.
 */
class RecordCipher(masterKey: ByteArray, private val random: SecureRandom = SecureRandom()) {
    private val recordKey = SecretKeySpec(Hkdf.sha256(masterKey, null, "mimmi/v1/record".toByteArray(), 32), "AES")
    private val checkKey = SecretKeySpec(Hkdf.sha256(masterKey, null, "mimmi/v1/keycheck".toByteArray(), 32), "AES")

    fun encryptRecord(id: String, json: String): ByteArray =
        seal(recordKey, json.toByteArray(Charsets.UTF_8), ("record$id").toByteArray(Charsets.US_ASCII))

    fun decryptRecord(id: String, data: ByteArray): String =
        String(open(recordKey, data, ("record$id").toByteArray(Charsets.US_ASCII)), Charsets.UTF_8)

    fun makeKeycheck(): ByteArray = seal(checkKey, KEYCHECK, "keycheck".toByteArray())

    fun verifyKeycheck(data: ByteArray): Boolean =
        runCatching { open(checkKey, data, "keycheck".toByteArray()).contentEquals(KEYCHECK) }.getOrDefault(false)

    internal fun seal(key: SecretKeySpec, plaintext: ByteArray, aad: ByteArray, nonce: ByteArray? = null): ByteArray {
        val iv = nonce ?: ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        c.updateAAD(aad)
        val ct = c.doFinal(plaintext)
        return byteArrayOf(VERSION) + iv + ct
    }

    private fun open(key: SecretKeySpec, data: ByteArray, aad: ByteArray): ByteArray {
        if (data.size < 1 + 12 + 16 || data[0] != VERSION) throw DecryptionException("unknown record format")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 1, 12))
        c.updateAAD(aad)
        return try {
            c.doFinal(data, 13, data.size - 13)
        } catch (e: AEADBadTagException) {
            throw DecryptionException("record failed authentication", e)
        }
    }

    /** For test vectors only: encrypt with a fixed nonce. */
    internal fun encryptRecordWithNonce(id: String, json: String, nonce: ByteArray): ByteArray =
        seal(recordKey, json.toByteArray(Charsets.UTF_8), ("record$id").toByteArray(Charsets.US_ASCII), nonce)

    companion object {
        private const val VERSION: Byte = 0x01
        private val KEYCHECK = "mimmi-keycheck".toByteArray()
    }
}
