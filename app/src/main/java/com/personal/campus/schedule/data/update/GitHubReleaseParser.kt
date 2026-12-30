package com.personal.campus.schedule.data.update

import java.util.Locale

/**
 * Pure-Kotlin, zero-token, zero-dependency GitHub Releases JSON parser and stable update selector.
 * Supports both `/releases/latest` (single JSON object) and `/releases` (JSON array) payloads.
 */
object GitHubReleaseParser {

    const val GITHUB_OWNER = "djjd7512-debug"
    const val GITHUB_REPO = "my-campus-schedule"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val RELEASES_LIST_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=10"
    const val RELEASES_WEB_URL =
        "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
    const val RELEASES_ATOM_URL =
        "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases.atom"

    private val SHA256_HEX_REGEX = Regex("""(?i)\b([0-9a-f]{64})\b""")
    private val BODY_SHA256_REGEX = Regex("""(?i)sha-?256\s*[:：=]?\s*`?([0-9a-f]{64})`?""")
    private val ATOM_ENTRY_REGEX = Regex("""<entry>([\s\S]*?)</entry>""")
    private val ATOM_TAG_LINK_REGEX = Regex("""href="https://github\.com/$GITHUB_OWNER/$GITHUB_REPO/releases/tag/([^"/?#]+)"""")
    private val ATOM_TITLE_REGEX = Regex("""<title[^>]*>([\s\S]*?)</title>""")
    private val ATOM_UPDATED_REGEX = Regex("""<updated>([^<]+)</updated>""")
    private val ATOM_CONTENT_REGEX = Regex("""<content[^>]*>([\s\S]*?)</content>""")
    private val APK_NAME_IN_TEXT_REGEX = Regex("""([A-Za-z0-9._-]+-release\.apk)""")
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    fun parseSingleRelease(json: String): GitHubReleaseInfo? {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{")) return null
        return parseReleaseObject(trimmed)
    }

    fun parseReleaseList(json: String): List<GitHubReleaseInfo> {
        val trimmed = json.trim()
        if (!trimmed.startsWith("[")) return emptyList()
        val inner = extractBracketContent(trimmed, 0, '[', ']') ?: return emptyList()
        return splitTopLevelObjects(inner).mapNotNull { parseReleaseObject(it) }
    }

    /**
     * Parses GitHub's public `releases.atom` feed as a secondary non-rate-limited fallback
     * when unauthenticated `api.github.com` encounters HTTP 403 rate limits on shared mirror IPs.
     *
     * Note: Atom entries do not expose asset byte lengths (`assetSizeBytes = 0L`), while the
     * canonical APK download URL and optional SHA-256 checksum are extracted cleanly and final
     * install trust ALWAYS depends on [ApkVerifier]'s signing certificate & package validation.
     */
    fun parseReleasesAtom(atomXml: String): List<GitHubReleaseInfo> {
        val trimmed = atomXml.trim()
        if (!trimmed.contains("<feed") || !trimmed.contains("<entry>")) return emptyList()

        return ATOM_ENTRY_REGEX.findAll(trimmed).mapNotNull { match ->
            val entry = match.groupValues[1]
            val tagName = ATOM_TAG_LINK_REGEX.find(entry)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (tagName.isEmpty()) return@mapNotNull null

            val parsedVer = SemanticVersion.parse(tagName) ?: return@mapNotNull null
            val rawTitle = ATOM_TITLE_REGEX.find(entry)?.groupValues?.getOrNull(1)?.let(::unescapeHtmlEntities)?.trim()
                .orEmpty().ifBlank { tagName }
            val updated = ATOM_UPDATED_REGEX.find(entry)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val rawContentEncoded = ATOM_CONTENT_REGEX.find(entry)?.groupValues?.getOrNull(1).orEmpty()
            val decodedHtml = unescapeHtmlEntities(rawContentEncoded)
            val plainChangelog = decodedHtml
                .replace(Regex("""(?i)<br\s*/?>"""), "\n")
                .replace(Regex("""(?i)</(p|li|h[1-6]|div)>"""), "\n")
                .replace(HTML_TAG_REGEX, "")
                .replace(Regex("""\n{3,}"""), "\n\n")
                .trim()

            val versionClean = tagName.removePrefix("v").removePrefix("V")
            val assetName = APK_NAME_IN_TEXT_REGEX.find(plainChangelog)?.groupValues?.getOrNull(1)
                ?: "my-campus-schedule-$tagName-release.apk"
            val downloadUrl = "$RELEASES_WEB_URL/download/$tagName/$assetName"
            val expectedSha256 = extractSha256(null, plainChangelog)

            GitHubReleaseInfo(
                tagName = tagName,
                versionName = versionClean,
                releaseTitle = rawTitle,
                changelog = plainChangelog,
                publishedAt = updated,
                htmlUrl = "$RELEASES_WEB_URL/tag/$tagName",
                assetName = assetName,
                downloadUrl = downloadUrl,
                assetSizeBytes = 0L,
                expectedSha256 = expectedSha256,
                isPrerelease = parsedVer.isPreRelease,
                isDraft = false
            )
        }.toList()
    }

    private fun unescapeHtmlEntities(raw: String): String {
        return raw
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
    }

    /**
     * Selects the newest stable (non-draft, non-prerelease, valid semver, HTTPS APK asset)
     * release strictly newer than [currentVersionName].
     */
    fun selectNewestStableUpdate(
        releases: List<GitHubReleaseInfo>,
        currentVersionName: String,
        skippedTag: String = "",
        ignoreSkipped: Boolean = false
    ): GitHubReleaseInfo? {
        val currentSemver = SemanticVersion.parse(currentVersionName) ?: return null
        val normalizedSkipped = skippedTag.trim()

        val candidates = releases.filter { rel ->
            if (rel.isDraft || rel.isPrerelease) return@filter false
            if (!rel.downloadUrl.startsWith("https://", ignoreCase = true)) return@filter false
            val ver = rel.parsedVersion ?: return@filter false
            if (ver.isPreRelease) return@filter false
            if (ver <= currentSemver) return@filter false
            if (!ignoreSkipped && normalizedSkipped.isNotEmpty() &&
                rel.tagName.equals(normalizedSkipped, ignoreCase = true)
            ) {
                return@filter false
            }
            true
        }

        return candidates.maxWithOrNull(compareBy<GitHubReleaseInfo> { it.parsedVersion })
    }

    private fun parseReleaseObject(obj: String): GitHubReleaseInfo? {
        val tagName = readTopLevelString(obj, "tag_name")?.trim().orEmpty()
        if (tagName.isEmpty()) return null

        val isDraft = readTopLevelBoolean(obj, "draft") ?: false
        val isPrerelease = readTopLevelBoolean(obj, "prerelease") ?: false
        val name = readTopLevelString(obj, "name")?.trim().orEmpty().ifBlank { tagName }
        val body = readTopLevelString(obj, "body").orEmpty()
        val publishedAt = readTopLevelString(obj, "published_at").orEmpty()
        val htmlUrl = readTopLevelString(obj, "html_url").orEmpty().ifBlank { "$RELEASES_WEB_URL/tag/$tagName" }

        val assetsArray = readTopLevelArrayContent(obj, "assets") ?: return null
        val assetObjs = splitTopLevelObjects(assetsArray)

        data class RawAsset(
            val name: String,
            val downloadUrl: String,
            val size: Long,
            val digest: String?,
            val state: String
        )

        val apkAssets = assetObjs.mapNotNull { a ->
            val aName = readTopLevelString(a, "name")?.trim().orEmpty()
            val url = readTopLevelString(a, "browser_download_url")?.trim().orEmpty()
            if (!aName.endsWith(".apk", ignoreCase = true) || !url.startsWith("https://", ignoreCase = true)) {
                return@mapNotNull null
            }
            val size = readTopLevelLong(a, "size") ?: 0L
            val digest = readTopLevelString(a, "digest")?.trim()
            val state = readTopLevelString(a, "state")?.trim().orEmpty()
            if (state.isNotEmpty() && !state.equals("uploaded", ignoreCase = true)) {
                return@mapNotNull null
            }
            RawAsset(aName, url, size, digest, state)
        }

        val chosen = apkAssets.firstOrNull { it.name.contains("release", ignoreCase = true) }
            ?: apkAssets.firstOrNull()
            ?: return null

        val expectedSha256 = extractSha256(chosen.digest, body)
        val versionClean = tagName.removePrefix("v").removePrefix("V")

        return GitHubReleaseInfo(
            tagName = tagName,
            versionName = versionClean,
            releaseTitle = name,
            changelog = body,
            publishedAt = publishedAt,
            htmlUrl = htmlUrl,
            assetName = chosen.name,
            downloadUrl = chosen.downloadUrl,
            assetSizeBytes = chosen.size,
            expectedSha256 = expectedSha256,
            isPrerelease = isPrerelease,
            isDraft = isDraft
        )
    }

    internal fun extractSha256(assetDigest: String?, releaseBody: String): String? {
        if (!assetDigest.isNullOrBlank()) {
            val cleaned = assetDigest.trim().removePrefix("sha256:").removePrefix("SHA256:")
            val m = SHA256_HEX_REGEX.matchEntire(cleaned)
            if (m != null) return m.groupValues[1].lowercase(Locale.ROOT)
        }
        val bodyMatch = BODY_SHA256_REGEX.find(releaseBody)
        if (bodyMatch != null) return bodyMatch.groupValues[1].lowercase(Locale.ROOT)
        return null
    }

    // ---- Lightweight depth-aware top-level JSON scanners (100% pure Kotlin) ----

    private fun findTopLevelFieldValueStart(jsonObj: String, fieldName: String): Int {
        var i = 0
        val len = jsonObj.length
        while (i < len && jsonObj[i] != '{') i++
        if (i >= len) return -1
        i++ // skip '{'

        var depth = 0
        var inStr = false
        var escaped = false

        while (i < len) {
            val ch = jsonObj[i]
            if (inStr) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inStr = false
                }
                i++
                continue
            }
            when (ch) {
                '{', '[' -> {
                    depth++
                    i++
                }
                '}', ']' -> {
                    if (depth == 0) return -1
                    depth--
                    i++
                }
                '"' -> {
                    if (depth == 0) {
                        val (key, endQuoteIdx) = readQuotedString(jsonObj, i) ?: return -1
                        var j = endQuoteIdx + 1
                        while (j < len && jsonObj[j].isWhitespace()) j++
                        if (j < len && jsonObj[j] == ':') {
                            j++
                            while (j < len && jsonObj[j].isWhitespace()) j++
                            if (key == fieldName) {
                                return j
                            }
                            // Skip value cleanly by continuing from j
                            i = j
                            continue
                        }
                        i = endQuoteIdx + 1
                    } else {
                        inStr = true
                        i++
                    }
                }
                else -> i++
            }
        }
        return -1
    }

    private fun readTopLevelString(jsonObj: String, fieldName: String): String? {
        val start = findTopLevelFieldValueStart(jsonObj, fieldName)
        if (start < 0 || start >= jsonObj.length || jsonObj[start] != '"') return null
        return readQuotedString(jsonObj, start)?.first
    }

    private fun readTopLevelBoolean(jsonObj: String, fieldName: String): Boolean? {
        val start = findTopLevelFieldValueStart(jsonObj, fieldName)
        if (start < 0) return null
        return when {
            jsonObj.startsWith("true", start) -> true
            jsonObj.startsWith("false", start) -> false
            else -> null
        }
    }

    private fun readTopLevelLong(jsonObj: String, fieldName: String): Long? {
        val start = findTopLevelFieldValueStart(jsonObj, fieldName)
        if (start < 0) return null
        var end = start
        if (end < jsonObj.length && jsonObj[end] == '-') end++
        while (end < jsonObj.length && jsonObj[end].isDigit()) end++
        if (end == start) return null
        return jsonObj.substring(start, end).toLongOrNull()
    }

    private fun readTopLevelArrayContent(jsonObj: String, fieldName: String): String? {
        val start = findTopLevelFieldValueStart(jsonObj, fieldName)
        if (start < 0 || start >= jsonObj.length || jsonObj[start] != '[') return null
        return extractBracketContent(jsonObj, start, '[', ']')
    }

    private fun extractBracketContent(src: String, openIdx: Int, openCh: Char, closeCh: Char): String? {
        if (openIdx < 0 || openIdx >= src.length || src[openIdx] != openCh) return null
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in openIdx until src.length) {
            val ch = src[i]
            if (inStr) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inStr = false
            } else {
                when (ch) {
                    '"' -> inStr = true
                    openCh -> depth++
                    closeCh -> {
                        depth--
                        if (depth == 0) return src.substring(openIdx + 1, i)
                    }
                }
            }
        }
        return null
    }

    private fun splitTopLevelObjects(arrayInner: String): List<String> {
        val result = ArrayList<String>()
        var depth = 0
        var start = -1
        var inStr = false
        var escaped = false
        for (i in arrayInner.indices) {
            val ch = arrayInner[i]
            if (inStr) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inStr = false
            } else {
                when (ch) {
                    '"' -> inStr = true
                    '{' -> {
                        if (depth == 0) start = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && start >= 0) {
                            result.add(arrayInner.substring(start, i + 1))
                            start = -1
                        }
                    }
                }
            }
        }
        return result
    }

    private fun readQuotedString(src: String, startQuoteIdx: Int): Pair<String, Int>? {
        if (startQuoteIdx >= src.length || src[startQuoteIdx] != '"') return null
        val sb = StringBuilder()
        var i = startQuoteIdx + 1
        while (i < src.length) {
            val ch = src[i]
            when {
                ch == '"' -> return sb.toString() to i
                ch == '\\' && i + 1 < src.length -> {
                    when (val next = src[i + 1]) {
                        '"' -> { sb.append('"'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        '/' -> { sb.append('/'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'u' -> {
                            if (i + 5 < src.length) {
                                val code = src.substring(i + 2, i + 6).toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    i += 6
                                } else {
                                    sb.append(ch); i++
                                }
                            } else {
                                sb.append(ch); i++
                            }
                        }
                        else -> { sb.append(next); i += 2 }
                    }
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return null
    }
}
