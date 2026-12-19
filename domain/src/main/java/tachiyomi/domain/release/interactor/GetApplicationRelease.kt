package tachiyomi.domain.release.interactor

import dev.zacsweers.metro.Inject
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

@Inject
class GetApplicationRelease(
    private val service: ReleaseService,
) {
    suspend fun await(arguments: Arguments): Result {
        val release = service.latest(arguments) ?: return Result.NoNewUpdate

        // Check if latest version is different from current version
        val isNewVersion = isNewVersion(
            arguments.isNightly,
            arguments.commitCount,
            arguments.versionName,
            release.version,
        )
        return when {
            isNewVersion -> Result.NewUpdate(release)
            else -> Result.NoNewUpdate
        }
    }

    private fun isNewVersion(
        isNightly: Boolean,
        commitCount: Int,
        versionName: String,
        versionTag: String,
    ): Boolean {
        if (isNightly) return (versionTag.removePrefix("r").toIntOrNull() ?: return false) > commitCount

        // Modified for Yomi: compare numeric components in order, including short tags like v1.2.
        fun components(version: String): List<Int>? {
            val parts = version.trim().removePrefix("v").split('.')
            return parts.map { it.toIntOrNull()?.takeIf { value -> value >= 0 } ?: return null }
        }

        val latest = components(versionTag) ?: return false
        val current = components(versionName.substringBefore('-')) ?: return false
        for (index in 0 until maxOf(latest.size, current.size)) {
            val next = latest.getOrElse(index) { 0 }
            val installed = current.getOrElse(index) { 0 }
            if (next != installed) return next > installed
        }
        return false
    }

    data class Arguments(
        val isFoss: Boolean,
        val isNightly: Boolean,
        val commitCount: Int,
        val versionName: String,
        val repository: String,
        val forceCheck: Boolean = false,
    )

    sealed interface Result {
        data class NewUpdate(val release: Release) : Result
        data object NoNewUpdate : Result
        data object OsTooOld : Result
    }
}
