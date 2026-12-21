package com.lifehub.app.update

import android.content.Context
import com.lifehub.app.BuildConfig
import com.lifehub.app.market.install.ApkInstallSession
import com.lifehub.app.plugin.apk.ApkPackageInspector
import com.lifehub.app.plugin.runtime.version.PluginVersion
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import androidx.core.content.edit

data class AppUpdateRelease(
    val version: String,
    val tagName: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val apkSize: Long,
    /** GitHub 返回的 `sha256:` 摘要，可能为空。 */
    val sha256: String?,
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(val release: AppUpdateRelease) : AppUpdateState
    data class Downloading(val release: AppUpdateRelease) : AppUpdateState
    data class Installing(val release: AppUpdateRelease) : AppUpdateState

    /** [release] 非空表示下载/安装失败；为空表示检查失败。 */
    data class Failed(val message: String, val release: AppUpdateRelease? = null) : AppUpdateState
}

/**
 * 宿主自动更新：读取 GitHub 最新 Release，下载并交给系统安装器。
 *
 * 自动检查每天最多一次；用户可在侧边栏手动触发。
 */
class AppUpdateManager(
    private val context: Context,
    private val client: GitHubReleaseClient = GitHubReleaseClient(),
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val checkLock = Any()
    private var checking = false

    fun check(force: Boolean) {
        if (BuildConfig.DEBUG) {
            // 调试包的 applicationId 与发布包不同，不能覆盖安装。
            _state.value = AppUpdateState.UpToDate
            return
        }
        if (_state.value is AppUpdateState.Downloading ||
            _state.value is AppUpdateState.Installing
        ) {
            return
        }
        synchronized(checkLock) {
            if (checking) return
            if (!force && now() - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
                return
            }
            checking = true
        }
        _state.value = AppUpdateState.Checking
        scope.launch {
            val result = runCatching {
                val release = client.latestRelease(REPO)
                val version = normalizeReleaseVersion(release.tagName)
                if (!PluginVersion.isNewer(version, BuildConfig.VERSION_NAME)) {
                    _state.value = AppUpdateState.UpToDate
                    return@runCatching
                }
                _state.value = AppUpdateState.Available(buildRelease(release, version))
            }
            checking = false
            val error = result.exceptionOrNull()
            if (error != null) {
                // 失败不记录检查时间，下次启动可以重试。
                _state.value = AppUpdateState.Failed(error.message ?: "检查更新失败")
            } else {
                prefs.edit { putLong(KEY_LAST_CHECK, now()) }
            }
        }
    }

    fun downloadAndInstall() {
        val release = (_state.value as? AppUpdateState.Available)?.release ?: return
        _state.value = AppUpdateState.Downloading(release)
        scope.launch {
            val result = runCatching {
                val file = downloadApk(release)
                verifyApk(file)
                _state.value = AppUpdateState.Installing(release)
                ApkInstallSession(context).install(file, context.packageName).getOrThrow()
                // 系统安装界面已经接管，避免状态停留在“正在安装”。
                _state.value = AppUpdateState.Idle
            }
            result.exceptionOrNull()?.let { error ->
                _state.value = AppUpdateState.Failed(
                    error.message ?: "更新失败",
                    release,
                )
            }
        }
    }

    private fun buildRelease(release: GitHubRelease, version: String): AppUpdateRelease {
        val apk = release.assets.firstOrNull { asset ->
            asset.name.endsWith(".apk", ignoreCase = true) &&
                asset.downloadUrl.startsWith("https://")
        } ?: throw IOException("发布中没有 APK 产物")
        return AppUpdateRelease(
            version = version,
            tagName = release.tagName,
            notes = release.body.trim(),
            pageUrl = release.htmlUrl,
            apkUrl = apk.downloadUrl,
            apkSize = apk.size,
            sha256 = apk.digest?.substringAfter("sha256:")?.takeIf { SHA256.matches(it) },
        )
    }

    private fun downloadApk(release: AppUpdateRelease): File {
        val dir = File(context.cacheDir, "app_update").apply { mkdirs() }
        val target = File(dir, "lifehub-${release.version}.apk")
        val part = File(dir, "${target.name}.part")
        part.delete()

        var current = URI(release.apkUrl)
        repeat(MAX_REDIRECTS + 1) {
            require(current.scheme == "https") { "更新地址必须是 HTTPS" }
            val connection = current.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.setRequestProperty("Accept", "application/octet-stream")
                connection.setRequestProperty("User-Agent", USER_AGENT)

                val status = connection.responseCode
                if (status in REDIRECT_CODES) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("更新下载重定向缺少 Location")
                    current = current.resolve(location)
                    return@repeat
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    throw IOException("更新下载失败：HTTP $status")
                }
                val declared = connection.contentLengthLong
                if (declared > MAX_APK_BYTES) {
                    throw IOException("更新包超过大小上限")
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_APK_BYTES) {
                                throw IOException("更新包超过大小上限")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                    }
                }
                val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
                release.sha256?.let { expected ->
                    if (actual != expected) throw IOException("更新包 SHA-256 校验失败")
                }
                if (target.exists() && !target.delete()) {
                    throw IOException("无法替换更新包")
                }
                if (!part.renameTo(target)) {
                    throw IOException("无法保存更新包")
                }
                return target
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("更新下载重定向次数过多")
    }

    private fun verifyApk(file: File) {
        val info = ApkPackageInspector.archiveInfo(
            packageManager = context.packageManager,
            file = file,
            includeSignatures = true,
        ) ?: throw IOException("无法读取更新包信息")
        require(info.packageName == context.packageName) { "更新包包名与当前应用不一致" }
        require(ApkPackageInspector.versionCode(info) > BuildConfig.VERSION_CODE.toLong()) {
            "更新包版本不高于当前版本"
        }
        val signer = ApkPackageInspector.signerFingerprint(info)
            ?: throw IOException("无法读取更新包签名")
        val installed = ApkPackageInspector.signerFingerprint(
            context.packageManager,
            context.packageName,
        )
        requireUpdateSigner(installed, signer)
    }

    private companion object {
        const val REPO = "moke2585/lifehub"
        const val PREFERENCES = "app_update"
        const val KEY_LAST_CHECK = "last_check_at"
        const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        const val MAX_REDIRECTS = 3
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 120_000
        const val MAX_APK_BYTES = 128L * 1024 * 1024
        const val USER_AGENT = "LifeHub"
        val SHA256 = Regex("^[0-9a-f]{64}$")
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

/** 更新包签名必须与已安装版本一致；本机签名读取失败时拒绝更新（fail-closed）。 */
internal fun requireUpdateSigner(installed: String?, apk: String) {
    require(installed != null && installed == apk) { "更新包签名与已安装版本不一致" }
}
