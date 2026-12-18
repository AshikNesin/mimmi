package groot.mobile.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where the master key rests between launches. */
interface KeyStorage {
    fun load(): ByteArray?
    fun save(masterKey: ByteArray)
    fun clear()
}

/**
 * The master key wrapped by a non-exportable AES-GCM key in Android Keystore (hardware backed where available),
 * stored in an app-private file (DESIGN.md §4.5). Clearing deletes both.
 */
class KeystoreKeyStorage(private val file: File) : KeyStorage {
    private val alias = "mimmi-wrap"

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun wrappingKey(create: Boolean): SecretKey? {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun load(): ByteArray? {
        if (!file.exists()) return null
        val key = wrappingKey(create = false) ?: return null
        val data = file.readBytes()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }

    override fun save(masterKey: ByteArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrappingKey(create = true))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(c.iv + c.doFinal(masterKey))
        tmp.renameTo(file)
    }

    override fun clear() {
        file.delete()
        runCatching { keyStore().deleteEntry(alias) }
    }
}

/** For tests only. */
class InMemoryKeyStorage : KeyStorage {
    private var key: ByteArray? = null
    override fun load() = key
    override fun save(masterKey: ByteArray) { key = masterKey.copyOf() }
    override fun clear() { key = null }
}

/** Holds the master key for the life of the process once loaded or created. */
class Vault(private val storage: KeyStorage) {
    @Volatile private var masterKey: ByteArray? = null
    @Volatile private var cipher: RecordCipher? = null

    val isSetUp: Boolean get() = masterKey != null || storage.load()?.also(::install) != null

    fun records(): RecordCipher = cipher ?: storage.load()?.let { install(it); cipher } ?: error("vault is locked")

    fun recoveryKey(): String = RecoveryKey.encode(masterKey ?: storage.load() ?: error("no key"))

    fun create(): ByteArray = ByteArray(32).also(SecureRandom()::nextBytes)

    /** Persists [mk] and makes it the active key. */
    fun adopt(mk: ByteArray) {
        storage.save(mk)
        install(mk)
    }

    fun forget() {
        storage.clear()
        masterKey = null
        cipher = null
    }

    private fun install(mk: ByteArray) {
        masterKey = mk
        cipher = RecordCipher(mk)
    }
}
