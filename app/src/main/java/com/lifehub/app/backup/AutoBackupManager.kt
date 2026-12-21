package com.lifehub.app.backup

import android.content.Context
import java.io.File
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 自动本地备份条目的元信息（时间来自文件名，数据解密后由预览校验）。 */
data class AutoBackupInfo(
    val id: String,
    val createdAt: Long,
    val sizeBytes: Long,
)

/**
 * 自动定期本地备份：保存在应用私有目录，使用随机密钥的 AES-256-GCM 加密（密钥同样保存在私有目录）。
 *
 * 无需用户口令，仅用于本机快速恢复（误删数据、误卸载插件等）；文件随卸载应用一并删除。
 * 需要长期保存、迁移或换机时仍应使用 [PluginBackupManager.export] 导出的口令加密备份。
 */
class AutoBackupManager(
    context: Context,
    private val backupManager: PluginBackupManager,
    private val now: () -> Long = System::currentTimeMillis,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val maxBackups: Int = MAX_BACKUPS,
) {
    private val directory = File(context.filesDir, DIR_NAME)
    private val keyFile = File(directory, KEY_FILE_NAME)

    /** 到达定期备份间隔时生成一份新的自动备份；未到期或没有可备份数据时返回 null。 */
    @Synchronized
    fun backupIfDue(): AutoBackupInfo? {
        val latest = listAutoBackups().firstOrNull()
        if (latest != null && now() - latest.createdAt < intervalMs) return null
        return runCatching { createBackup() }.getOrNull()
    }

    /** 立即生成一份自动备份（导出当前所有插件数据并用内部密钥加密落盘），保留最近 [maxBackups] 份。 */
    @Synchronized
    fun createBackup(): AutoBackupInfo? {
        val zip = runCatching { backupManager.buildArchive() }.getOrNull() ?: return null
        ensureDirectory()
        val recordedAt = now()
        val id = String.format(Locale.ROOT, "%013d-%04d", recordedAt, SecureRandom().nextInt(10000))
        val encrypted = encrypt(zip)
        val target = File(directory, id + SUFFIX)
        val temp = File(directory, id + ".tmp")
        temp.writeBytes(encrypted)
        if (!temp.renameTo(target)) {
            temp.delete()
            return null
        }
        listAutoBackups().drop(maxBackups).forEach { info ->
            runCatching { fileFor(info.id).delete() }
        }
        return AutoBackupInfo(id = id, createdAt = recordedAt, sizeBytes = target.length())
    }

    /** 按时间倒序列出自动备份。 */
    @Synchronized
    fun listAutoBackups(): List<AutoBackupInfo> {
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            ?: return emptyList()
        return files.mapNotNull { file ->
            val id = file.name.removeSuffix(SUFFIX)
            val createdAt = id.substringBefore('-').toLongOrNull() ?: return@mapNotNull null
            AutoBackupInfo(id = id, createdAt = createdAt, sizeBytes = file.length())
        }.sortedByDescending { it.createdAt }
    }

    /** 解密并校验指定自动备份，返回与手动导入相同的预览对象。 */
    @Synchronized
    fun preview(id: String): BackupPreview {
        val file = fileFor(id)
        if (!file.exists()) throw BackupException("自动备份不存在")
        return backupManager.previewPlain(decrypt(file.readBytes()))
    }

    @Synchronized
    fun delete(id: String) {
        if (!ID_PATTERN.matches(id)) return
        runCatching { fileFor(id).delete() }
    }

    private fun fileFor(id: String): File {
        if (!ID_PATTERN.matches(id)) throw BackupException("自动备份标识不合法")
        return File(directory, id + SUFFIX)
    }

    private fun ensureDirectory() {
        if (!directory.exists()) directory.mkdirs()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val key = loadOrCreateKey()
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return MAGIC + iv + cipher.doFinal(plain)
    }

    private fun decrypt(container: ByteArray): ByteArray {
        if (container.size <= MAGIC.size + IV_BYTES ||
            !container.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)
        ) {
            throw BackupException("自动备份文件已损坏")
        }
        val iv = container.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)
        val ciphertext = container.copyOfRange(MAGIC.size + IV_BYTES, container.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (error: BackupException) {
            throw error
        } catch (error: Exception) {
            throw BackupException("自动备份无法解密，可能密钥已失效", error)
        }
    }

    @Synchronized
    private fun loadOrCreateKey(): SecretKeySpec {
        ensureDirectory()
        val bytes = if (keyFile.exists()) {
            keyFile.readBytes()
        } else {
            ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }.also { keyFile.writeBytes(it) }
        }
        if (bytes.size != KEY_BYTES) throw BackupException("自动备份密钥已损坏")
        return SecretKeySpec(bytes, "AES")
    }

    private companion object {
        const val DIR_NAME = "auto_backups"
        const val KEY_FILE_NAME = ".auto_backup_key"
        const val SUFFIX = ".bak"
        const val MAGIC_TEXT = "LHAB1"
        val MAGIC = MAGIC_TEXT.toByteArray(Charsets.US_ASCII)
        val ID_PATTERN = Regex("""\d{13}-\d{4}""")
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val MAX_BACKUPS = 3
        const val DEFAULT_INTERVAL_MS = 24L * 60 * 60 * 1000
    }
}
