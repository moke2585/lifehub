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

/** API Key 的存取抽象，按档案 ID 隔离；实现方必须保证不向日志或界面回显明文。 */
interface AiSecretStore {
    fun apiKey(profileId: String): String?

    fun saveApiKey(profileId: String, value: String?)
}

/**
 * 基于 Android Keystore 的 API Key 存储。
 *
 * 使用 AES/GCM 加密后按档案 ID 写入 SharedPreferences；密钥不可导出。
 * 解密失败（例如用户清除凭据或系统重置）时按未配置处理，不影响启动。
 * 旧版单配置保存在无档案前缀的键中，迁移生成的默认档案继续读取该键。
 */
class KeystoreAiSecretStore(
    private val preferences: SharedPreferences,
    private val alias: String = DEFAULT_ALIAS,
) : AiSecretStore {

    override fun apiKey(profileId: String): String? {
        val id = normalize(profileId)
        val cipherText = preferences.getString(cipherKey(id), null)
            ?: legacyValue(id, KEY_CIPHER)
            ?: return null
        val iv = preferences.getString(ivKey(id), null)
            ?: legacyValue(id, KEY_IV)
            ?: return null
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

    override fun saveApiKey(profileId: String, value: String?) {
        val id = normalize(profileId)
        if (value.isNullOrBlank()) {
            preferences.edit {
                remove(cipherKey(id))
                remove(ivKey(id))
                if (id == AI_LEGACY_PROFILE_ID) {
                    remove(KEY_CIPHER)
                    remove(KEY_IV)
                }
            }
            return
        }
        runCatching {
            val key = existingKey() ?: createKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            preferences.edit {
                putString(cipherKey(id), Base64.encodeToString(encrypted, Base64.NO_WRAP))
                putString(ivKey(id), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                if (id == AI_LEGACY_PROFILE_ID) {
                    remove(KEY_CIPHER)
                    remove(KEY_IV)
                }
            }
        }
    }

    private fun legacyValue(id: String, key: String): String? =
        if (id == AI_LEGACY_PROFILE_ID) preferences.getString(key, null) else null

    private fun cipherKey(id: String): String = "$KEY_CIPHER_PREFIX$id"

    private fun ivKey(id: String): String = "$KEY_IV_PREFIX$id"

    /** 档案 ID 只允许字母、数字、下划线与连字符，避免键名注入。 */
    private fun normalize(profileId: String): String {
        val sanitized = profileId
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            .take(MAX_ID_LENGTH)
        return sanitized.ifBlank { AI_LEGACY_PROFILE_ID }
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
        const val MAX_ID_LENGTH = 40
        const val KEY_CIPHER = "ai_api_key_cipher"
        const val KEY_IV = "ai_api_key_iv"
        const val KEY_CIPHER_PREFIX = "ai_api_key_cipher_"
        const val KEY_IV_PREFIX = "ai_api_key_iv_"
    }
}
