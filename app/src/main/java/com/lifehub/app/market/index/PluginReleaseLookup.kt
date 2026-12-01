package com.lifehub.app.market.index

import com.lifehub.app.update.GitHubReleaseClient
import com.lifehub.app.update.githubRepoSlug
import com.lifehub.app.update.normalizeReleaseVersion
import java.util.concurrent.ConcurrentHashMap

/**
 * 查询插件仓库最新 GitHub Release 的版本号。
 *
 * 签名索引仍然是安装依据；这里只用于在索引同步前更早提示“有新版本”。
 * 每个仓库缓存 10 分钟，网络失败时沿用上次结果。
 */
class PluginReleaseLookup(
    private val client: GitHubReleaseClient = GitHubReleaseClient(),
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val cache = ConcurrentHashMap<String, CachedVersion>()

    fun latestVersion(repoUrl: String, force: Boolean): String? {
        val slug = githubRepoSlug(repoUrl) ?: return null
        val cached = cache[slug]
        if (!force && cached != null && now() - cached.fetchedAt < CACHE_TTL_MS) {
            return cached.version
        }
        val release = runCatching { client.latestRelease(slug) }.getOrNull()
            ?: return cached?.version
        val version = normalizeReleaseVersion(release.tagName)
        if (version.isBlank()) return cached?.version
        cache[slug] = CachedVersion(version, now())
        return version
    }

    private data class CachedVersion(val version: String, val fetchedAt: Long)

    private companion object {
        const val CACHE_TTL_MS = 10L * 60 * 1000
    }
}
