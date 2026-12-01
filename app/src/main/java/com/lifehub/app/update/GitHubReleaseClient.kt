package com.lifehub.app.update

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** GitHub Release 的最小子集，只保留更新检测需要的字段。 */
@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class GitHubAsset(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val size: Long = 0,
    /** 形如 `sha256:...`，新版 GitHub API 才会返回。 */
    val digest: String? = null,
)

/**
 * 读取仓库最新 Release 的最小客户端。
 *
 * 只访问 GitHub 公开 API，不做鉴权；频率受限时返回可读错误。
 */
class GitHubReleaseClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
    private val maxBytes: Int = 1024 * 1024,
) {

    fun latestRelease(repoSlug: String): GitHubRelease {
        require(SLUG.matches(repoSlug)) { "仓库格式无效：$repoSlug" }
        var current = URI("https://api.github.com/repos/$repoSlug/releases/latest")
        repeat(MAX_REDIRECTS + 1) {
            require(current.scheme == "https") { "GitHub 地址必须是 HTTPS" }
            val connection = current.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                connection.setRequestProperty("User-Agent", USER_AGENT)

                val status = connection.responseCode
                if (status in REDIRECT_CODES) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("GitHub 重定向缺少 Location")
                    current = current.resolve(location)
                    return@repeat
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    throw IOException(errorMessage(status))
                }
                val body = connection.inputStream.use { readBounded(it) }
                val release = JSON.decodeFromString<GitHubRelease>(
                    body.toString(Charsets.UTF_8),
                )
                require(release.tagName.isNotBlank()) { "GitHub 发布缺少版本标签" }
                return release
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("GitHub 重定向次数过多")
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("GitHub 响应超过大小上限")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun errorMessage(status: Int): String = when (status) {
        HttpURLConnection.HTTP_NOT_FOUND -> "仓库还没有发布版本"
        HttpURLConnection.HTTP_FORBIDDEN -> "GitHub 接口请求过于频繁，请稍后再试"
        else -> "GitHub 请求失败：HTTP $status"
    }

    private companion object {
        const val MAX_REDIRECTS = 3
        const val USER_AGENT = "LifeHub"
        val SLUG = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

/** 去掉标签前缀，得到用于比较的版本号。 */
fun normalizeReleaseVersion(tag: String): String =
    tag.trim().removePrefix("v").removePrefix("V")

/** 从 `https://github.com/owner/repo` 提取 `owner/repo`。 */
fun githubRepoSlug(repoUrl: String): String? {
    val uri = runCatching { URI(repoUrl) }.getOrNull() ?: return null
    if (!uri.host.equals("github.com", ignoreCase = true)) return null
    val parts = uri.path.orEmpty().trim('/').split('/')
    if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) return null
    return "${parts[0]}/${parts[1]}"
}
