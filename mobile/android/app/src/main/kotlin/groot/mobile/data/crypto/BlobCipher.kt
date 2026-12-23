package groot.mobile.data.crypto

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom

/**
 * Media files in Tink's AES-GCM-HKDF streaming format, 1 MB segments, one random key per file
 * (spec/README.md, "Blobs"). Constant memory for any size.
 */
object BlobCipher {
    private const val SEGMENT = 1 shl 20
    private const val HEADER = 40
    private const val TAG = 16
    private val random = SecureRandom()

    fun newKey(): ByteArray = ByteArray(32).also(random::nextBytes)

    /** The size of the encrypted form of [plainBytes] bytes (spec/README.md, "Blobs"). */
    fun encryptedSize(plainBytes: Long): Long {
        val perSegment = (SEGMENT - TAG).toLong()
        val segments = maxOf(1L, (plainBytes + HEADER + perSegment - 1) / perSegment)
        return HEADER + plainBytes + segments * TAG
    }

    private fun aead(key: ByteArray) = AesGcmHkdfStreaming(key, "HmacSha256", 32, SEGMENT, 0)

    private fun aad(blobId: String) = "blob$blobId".toByteArray(Charsets.US_ASCII)

    fun encrypt(key: ByteArray, blobId: String, input: InputStream, output: OutputStream) {
        aead(key).newEncryptingStream(output, aad(blobId)).use { enc -> input.copyTo(enc, SEGMENT) }
    }

    fun encryptFile(key: ByteArray, blobId: String, plain: File, cipher: File) {
        val tmp = File(cipher.parentFile, cipher.name + ".tmp")
        plain.inputStream().use { i -> tmp.outputStream().use { o -> encrypt(key, blobId, i, o) } }
        if (!tmp.renameTo(cipher)) throw java.io.IOException("rename failed")
    }

    /** Decrypts everything or throws [DecryptionException]; a partial output is deleted by the caller. */
    fun decrypt(key: ByteArray, blobId: String, input: InputStream, output: OutputStream) {
        try {
            aead(key).newDecryptingStream(input, aad(blobId)).use { dec -> dec.copyTo(output, SEGMENT) }
        } catch (e: java.io.IOException) {
            throw DecryptionException("blob failed authentication", e)
        } catch (e: GeneralSecurityException) {
            throw DecryptionException("blob failed authentication", e)
        }
    }

    fun decryptFile(key: ByteArray, blobId: String, cipher: File, plain: File) {
        val tmp = File(plain.parentFile, plain.name + ".tmp")
        try {
            cipher.inputStream().use { i -> tmp.outputStream().use { o -> decrypt(key, blobId, i, o) } }
            if (!tmp.renameTo(plain)) throw java.io.IOException("rename failed")
        } finally {
            tmp.delete()
        }
    }

    fun decryptBytes(key: ByteArray, blobId: String, data: ByteArray): ByteArray =
        java.io.ByteArrayOutputStream().also { decrypt(key, blobId, data.inputStream(), it) }.toByteArray()

    fun encryptBytes(key: ByteArray, blobId: String, data: ByteArray): ByteArray =
        java.io.ByteArrayOutputStream().also { encrypt(key, blobId, data.inputStream(), it) }.toByteArray()
}
