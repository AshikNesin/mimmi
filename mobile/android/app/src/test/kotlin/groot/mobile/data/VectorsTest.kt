package groot.mobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import groot.mobile.data.crypto.BlobCipher
import groot.mobile.data.crypto.Hkdf
import groot.mobile.data.crypto.RecordCipher
import groot.mobile.data.crypto.RecoveryKey
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * spec/vectors: written by this test when MIMMI_WRITE_VECTORS=1, otherwise checked against this implementation.
 * The web app's tests read the same files.
 */
@RunWith(AndroidJUnit4::class)
class VectorsTest {
    private val dir = File("../../../spec/vectors")
    private val write = System.getenv("MIMMI_WRITE_VECTORS") == "1"
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun pattern(n: Int) = ByteArray(n) { (it % 251).toByte() }
    private fun sha(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))

    private val keys = listOf(
        ByteArray(32),
        ByteArray(32) { 0xff.toByte() },
        ByteArray(32) { it.toByte() },
        unhex("8f3a1c5e7b2d4f6091a3c5e7f9b1d3f5a7c9e1f3b5d7f9a1c3e5f7b9d1f3a5c7"),
    )

    @Test
    fun recovery() {
        val f = File(dir, "recovery.json")
        if (write) {
            val cases = JSONArray()
            keys.forEach { k -> cases.put(JSONObject().put("master_key_hex", hex(k)).put("recovery_key", RecoveryKey.encode(k))) }
            val k = RecoveryKey.encode(keys[3])
            val typo = k.substring(0, 10) + (if (k[10] == 'X') 'Y' else 'X') + k.substring(11)
            val o = JSONObject()
                .put("note", "recovery_key = encode(master_key). Parsing each must give master_key back, also lower-cased, with spaces for dashes, and with O→0, I/L→1. Each 'typo' must be reported as a typo (check fails), each 'invalid' as not a key.")
                .put("cases", cases)
                .put("typo", JSONArray().put(typo))
                .put("invalid", JSONArray().put("").put("MIMI-1234").put("hello world"))
            dir.mkdirs(); f.writeText(o.toString(2) + "\n")
        }
        val o = JSONObject(f.readText())
        val cases = o.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            assertEquals(c.getString("recovery_key"), RecoveryKey.encode(unhex(c.getString("master_key_hex"))))
            val p = RecoveryKey.parse(c.getString("recovery_key"))
            assertArrayEquals(unhex(c.getString("master_key_hex")), (p as RecoveryKey.Parsed.Ok).masterKey)
        }
        assertEquals(RecoveryKey.Parsed.Typo, RecoveryKey.parse(o.getJSONArray("typo").getString(0)))
    }

    @Test
    fun records() {
        val f = File(dir, "records.json")
        val mk = keys[3]
        if (write) {
            val c = RecordCipher(mk)
            val cases = JSONArray()
            val samples = listOf(
                "6f1c2a9e-3b4d-4e5f-8a7b-1c2d3e4f5a6b" to """{"v":1,"type":"entry","id":"6f1c2a9e-3b4d-4e5f-8a7b-1c2d3e4f5a6b","text":"# Hello\nWorld"}""",
                "00000000-0000-4000-8000-000000000000" to "{}",
                "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d" to """{"text":"Ünïcödé ✓ 日記 🙂"}""",
            )
            samples.forEachIndexed { i, (id, json) ->
                val nonce = ByteArray(12) { (i * 16 + it).toByte() }
                cases.put(
                    JSONObject().put("id", id).put("plaintext", json).put("nonce_hex", hex(nonce))
                        .put("ciphertext_b64", b64.encodeToString(c.encryptRecordWithNonce(id, json, nonce))),
                )
            }
            val o = JSONObject()
                .put("note", "record_key = HKDF-SHA256(master_key, salt=empty, info='mimmi/v1/record', 32). ciphertext = 0x01 || nonce || AES-256-GCM(record_key, nonce, plaintext, aad='record'+id). keycheck decrypts with keycheck_key and aad 'keycheck' to 'mimmi-keycheck'. Decrypting 'tampered' must fail.")
                .put("master_key_hex", hex(mk))
                .put("record_key_hex", hex(Hkdf.sha256(mk, null, "mimmi/v1/record".toByteArray(), 32)))
                .put("keycheck_key_hex", hex(Hkdf.sha256(mk, null, "mimmi/v1/keycheck".toByteArray(), 32)))
                .put("keycheck_b64", b64.encodeToString(c.makeKeycheck()))
                .put("cases", cases)
            val t = unb64.decode(cases.getJSONObject(0).getString("ciphertext_b64")).also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            o.put("tampered", JSONObject().put("id", cases.getJSONObject(0).getString("id")).put("ciphertext_b64", b64.encodeToString(t)))
            dir.mkdirs(); f.writeText(o.toString(2) + "\n")
        }
        val o = JSONObject(f.readText())
        val c = RecordCipher(unhex(o.getString("master_key_hex")))
        assertTrue(c.verifyKeycheck(unb64.decode(o.getString("keycheck_b64"))))
        val cases = o.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val x = cases.getJSONObject(i)
            val ct = unb64.decode(x.getString("ciphertext_b64"))
            assertEquals(x.getString("plaintext"), c.decryptRecord(x.getString("id"), ct))
            assertArrayEquals(ct, c.encryptRecordWithNonce(x.getString("id"), x.getString("plaintext"), unhex(x.getString("nonce_hex"))))
        }
    }

    @Test
    fun blobs() {
        val f = File(dir, "blobs.json")
        val key = keys[2]
        val sizes = listOf(0, 1, 1000, 1048520, 1048521)
        if (write) {
            val cases = JSONArray()
            for (n in sizes) {
                val id = "b10b0000-0000-4000-8000-%012d".format(n)
                val ct = BlobCipher.encryptBytes(key, id, pattern(n))
                val name = "blob-$n.bin"
                File(dir, name).writeBytes(ct)
                cases.put(JSONObject().put("blob_id", id).put("size", n).put("plaintext_sha256", sha(pattern(n))).put("file", name).put("ciphertext_size", ct.size))
            }
            val o = JSONObject()
                .put("note", "Tink AES256_GCM_HKDF_1MB streaming, aad = 'blob'+blob_id. plaintext[i] = i mod 251. Each file must decrypt to plaintext of that size and hash; flipping any byte, or truncating, must fail.")
                .put("key_b64", b64.encodeToString(key))
                .put("cases", cases)
            f.writeText(o.toString(2) + "\n")
        }
        val o = JSONObject(f.readText())
        val k = unb64.decode(o.getString("key_b64"))
        val cases = o.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val x = cases.getJSONObject(i)
            val plain = BlobCipher.decryptBytes(k, x.getString("blob_id"), File(dir, x.getString("file")).readBytes())
            assertEquals(x.getString("plaintext_sha256"), sha(plain))
        }
    }
}
