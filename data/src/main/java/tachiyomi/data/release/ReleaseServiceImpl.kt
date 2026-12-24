package tachiyomi.data.release

import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class ReleaseServiceImpl(
    private val networkService: NetworkHelper,
    private val json: Json,
) : ReleaseService {

    override suspend fun published(repository: String, isFoss: Boolean): List<Release> = withContext(Dispatchers.IO) {
        val entries = with(json) {
            networkService.client
                .newCall(GET("https://api.github.com/repos/$repository/releases?per_page=100"))
                .awaitSuccess()
                .parseAs<List<GithubRelease>>()
        }
        entries.asSequence()
            .filter { !it.draft && it.publishedAt != null }
            .sortedByDescending { it.publishedAt }
            .mapNotNull { item ->
                val url = getDownloadLink(item, isFoss) ?: return@mapNotNull null
                if (!url.startsWith("https://github.com/$repository/releases/download/")) return@mapNotNull null
                Release(
                    version = item.version,
                    info = item.info.orEmpty().substringBeforeLast("<!-->"),
                    releaseLink = item.releaseLink,
                    downloadLink = url,
                    prerelease = item.prerelease,
                    publishedAt = item.publishedAt.orEmpty(),
                )
            }
            .toList()
    }

    override suspend fun latest(arguments: GetApplicationRelease.Arguments): Release? {
        val release = withContext(Dispatchers.IO) {
            with(json) {
                networkService.client
                    .newCall(GET("https://api.github.com/repos/${arguments.repository}/releases/latest"))
                    .awaitSuccess()
                    .parseAs<GithubRelease>()
            }
        }

        val downloadLink = getDownloadLink(release = release, isFoss = arguments.isFoss) ?: return null

        return Release(
            version = release.version,
            info = release.info.orEmpty().substringBeforeLast("<!-->").replace(gitHubUsernameMentionRegex) { mention ->
                "[${mention.value}](https://github.com/${mention.value.substring(1)})"
            },
            releaseLink = release.releaseLink,
            downloadLink = downloadLink,
        )
    }

    private fun getDownloadLink(release: GithubRelease, isFoss: Boolean): String? {
        // Modified for Yomi: prefer a matching APK and ignore checksums and other attachments.
        val packages = release.assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && ("foss" in it.name.lowercase()) == isFoss
        }
        fun abi(asset: GitHubAsset) = BUILD_TYPES.firstOrNull { asset.name.contains(it, ignoreCase = true) }
        for (supported in Build.SUPPORTED_ABIS) {
            packages.firstOrNull { abi(it) == supported }?.let { return it.downloadLink }
        }
        return packages.firstOrNull { abi(it) == null }?.downloadLink
    }

    companion object {
        private val BUILD_TYPES = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

        /**
         * Regular expression that matches a mention to a valid GitHub username, like it's
         * done in GitHub Flavored Markdown. It follows these constraints:
         *
         * - Alphanumeric with single hyphens (no consecutive hyphens)
         * - Cannot begin or end with a hyphen
         * - Max length of 39 characters
         *
         * Reference: https://stackoverflow.com/a/30281147
         */
        private val gitHubUsernameMentionRegex = """\B@([a-z0-9](?:-(?=[a-z0-9])|[a-z0-9]){0,38}(?<=[a-z0-9]))"""
            .toRegex(RegexOption.IGNORE_CASE)
    }
}
