package com.lifehub.app.ai

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API Key 的存取抽象；实现方必须保证不向日志或界面回显明文。 */
interface AiSecretStore {
    fun apiKey(): String?
    fun saveApiKey(value: String?)
}

/**
 * 基于 Android Keystore 的 API Key 存储。
 *
 * 使用 AES/GCM 加密后写入 SharedPreferences；密钥不可导出。
 * 解密失败（例如用户清除凭据或系统重置）时按未配置处理，不影响启动。
 */
class KeystoreAiSecretStore(
    private val preferences: SharedPreferences,
    private val alias: String = DEFAULT_ALIAS,
) : AiSecretStore {

    override fun apiKey(): String? {
        val cipherText = preferences.getString(KEY_CIPHER, null) ?: return null
        val iv = preferences.getString(KEY_IV, null) ?: return null
        return runCatching {
            val key = existingKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)),
            )
            String(
                cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)),
                Charsets.UTF_8,
            ).takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    override fun saveApiKey(value: String?) {
        if (value.isNullOrBlank()) {
            preferences.edit {
                remove(KEY_CIPHER)
                remove(KEY_IV)
            }
            return
        }
        runCatching {
            val key = existingKey() ?: createKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            preferences.edit {
                putString(KEY_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            }
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? =
        runCatching { keyStore().getKey(alias, null) as? SecretKey }.getOrNull()

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_ALIAS = "lifehub_ai_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val KEY_CIPHER = "ai_api_key_cipher"
        const val KEY_IV = "ai_api_key_iv"
    }
}
