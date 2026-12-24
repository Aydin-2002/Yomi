package app.yomi

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object VaultCrypto {
    private const val PROVIDER = "AndroidKeyStore"

    @Synchronized
    private fun key(alias: String, signing: Boolean): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val algorithm = if (signing) KeyProperties.KEY_ALGORITHM_HMAC_SHA256 else KeyProperties.KEY_ALGORITHM_AES
        val purposes = if (signing) {
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        } else {
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        }
        val spec = KeyGenParameterSpec.Builder(alias, purposes).setKeySize(256)
        if (signing) {
            spec.setDigests(KeyProperties.DIGEST_SHA256)
        } else {
            spec.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            spec.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        }
        return KeyGenerator.getInstance(algorithm, PROVIDER).run {
            init(spec.build())
            generateKey()
        }
    }

    private val dataKey by lazy { key("yomi.private.data.1", false) }
    private val accessKey by lazy { key("yomi.private.access.1", true) }

    fun prepareAccess() {
        // Load the existing key off the input path. Never retain a credential or a derived value.
        accessKey
    }

    fun token(label: String, value: ByteArray): String = Mac.getInstance("HmacSHA256").run {
        init(accessKey)
        update(label.toByteArray())
        Base64.encodeToString(doFinal(value), Base64.NO_WRAP)
    }

    fun matches(label: String, token: String, value: ByteArray): Boolean =
        MessageDigest.isEqual(token.toByteArray(), this.token(label, value).toByteArray())

    fun write(file: File, data: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, dataKey)
        cipher.updateAAD(file.name.toByteArray())
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(cipher.doFinal(data))
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    fun read(file: File): ByteArray {
        val bytes = AtomicFile(file).readFully()
        require(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, dataKey, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(file.name.toByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }
}
