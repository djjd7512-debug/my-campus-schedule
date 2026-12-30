package com.personal.campus.schedule.data.update

import java.util.Locale

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val isPreRelease: Boolean = false
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        // Stable release is newer than a prerelease of the same numeric triplet
        return when {
            !isPreRelease && other.isPreRelease -> 1
            isPreRelease && !other.isPreRelease -> -1
            else -> 0
        }
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val SEMVER_REGEX = Regex("""^[vV]?(\d+)\.(\d+)(?:\.(\d+))?(?:-(.+))?$""")

        /**
         * Parses version tags like "v1.2.1", "1.2.1", "1.2.1-debug", or "v1.1.0-sync-preview".
         * The local Android build suffix "-debug" is treated as equivalent to its base stable
         * triplet so debug builds can accurately compare against GitHub stable tags.
         */
        fun parse(raw: String?): SemanticVersion? {
            val cleaned = raw?.trim().orEmpty()
            if (cleaned.isEmpty()) return null
            val m = SEMVER_REGEX.matchEntire(cleaned) ?: return null
            val maj = m.groupValues[1].toIntOrNull() ?: return null
            val min = m.groupValues[2].toIntOrNull() ?: return null
            val pat = m.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val suffix = m.groupValues[4].trim().lowercase(Locale.ROOT)
            val preRelease = suffix.isNotEmpty() && suffix != "debug"
            return SemanticVersion(maj, min, pat, isPreRelease = preRelease)
        }
    }
}

data class GitHubReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseTitle: String,
    val changelog: String,
    val publishedAt: String,
    val htmlUrl: String,
    val assetName: String,
    val downloadUrl: String,
    val assetSizeBytes: Long,
    val expectedSha256: String?,
    val isPrerelease: Boolean,
    val isDraft: Boolean
) {
    val parsedVersion: SemanticVersion? get() = SemanticVersion.parse(versionName.ifBlank { tagName })

    val formattedSize: String get() = formatByteSize(assetSizeBytes)

    val publishedDateOnly: String
        get() = publishedAt.substringBefore('T').takeIf { it.length == 10 } ?: publishedAt

    fun conciseSummarySnippet(maxChars: Int = 68): String {
        val firstMeaningful = changelog
            .lineSequence()
            .map { it.trim().trimStart('#', '-', '*', '•', ' ') }
            .firstOrNull { line ->
                line.isNotEmpty() &&
                    !line.startsWith("SHA-256", ignoreCase = true) &&
                    !line.startsWith("我的课表")
            }
            ?: releaseTitle
        return if (firstMeaningful.length > maxChars) {
            firstMeaningful.take(maxChars - 1) + "…"
        } else {
            firstMeaningful
        }
    }
}

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    ERROR
}

data class AppUpdateUiState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val currentVersionName: String = "",
    val availableRelease: GitHubReleaseInfo? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val verifiedApkPath: String? = null,
    val verifiedSha256: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val showDialog: Boolean = false,
    val requiresInstallPermission: Boolean = false,
    val lastCheckedEpochMs: Long = 0L,
    val isAutoDownloading: Boolean = false,
    val activeRouteLabel: String? = null
) {
    val downloadProgress: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "未知大小"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.1f KB", kb)
        else -> "$bytes B"
    }
}
