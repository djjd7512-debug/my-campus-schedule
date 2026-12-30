package com.personal.campus.schedule.data.update

import java.net.URI
import java.util.Locale

/**
 * User-selectable update route preference persisted in DataStore.
 * Default is [AUTO] so students in Mainland China need zero manual configuration.
 */
enum class UpdateRoutePreference(
    val id: String,
    val label: String,
    val description: String
) {
    AUTO(
        id = "auto",
        label = "自动选择",
        description = "优先最近成功线路，自动容错切换国内镜像与官方源"
    ),
    OFFICIAL_DIRECT(
        id = "official",
        label = "官方直连",
        description = "仅直连 GitHub 官方接口与下载源"
    ),
    EDGEONE_MIRROR(
        id = "edgeone_gh_proxy",
        label = "EdgeOne 镜像",
        description = "通过 edgeone.gh-proxy.com 访问（支持检测与下载）"
    ),
    GH_PROXY_COM(
        id = "gh_proxy_com",
        label = "gh-proxy.com",
        description = "通过 gh-proxy.com 访问（支持检测与下载）"
    ),
    GH_PROXY_ORG(
        id = "gh_proxy_org",
        label = "gh-proxy.org",
        description = "通过 gh-proxy.org 访问（支持检测与下载）"
    ),
    HK_GH_PROXY(
        id = "hk_gh_proxy",
        label = "HK 节点",
        description = "通过 hk.gh-proxy.com 访问（支持检测与下载）"
    );

    companion object {
        fun fromId(raw: String?): UpdateRoutePreference {
            val cleaned = raw?.trim().orEmpty()
            return entries.firstOrNull { it.id.equals(cleaned, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Describes a single verified update endpoint with explicit capability flags.
 * Version-check capability ([supportsApiJson] / [supportsReleasesAtom]) and APK download
 * capability ([supportsApkDownload]) are strictly decoupled because several public mirrors
 * proxy release binaries while rejecting `api.github.com` with HTTP 403.
 */
data class UpdateSourceNode(
    val id: String,
    val displayName: String,
    val proxyPrefix: String,
    val host: String,
    val isOfficial: Boolean,
    val supportsApiJson: Boolean,
    val supportsReleasesAtom: Boolean,
    val supportsApkDownload: Boolean
)

/**
 * Empirical registry and planner for GitHub Releases multi-source update routing.
 *
 * Security invariants:
 * - Only canonical public URLs under `djjd7512-debug/my-campus-schedule` may be proxied.
 * - Only HTTPS requests and HTTPS redirects are permitted (no HTTP downgrade).
 * - Loopback/private network targets are rejected in production builds.
 * - No credentials, cookies, tokens, or personal data are ever attached to any route.
 * - Mirrors are treated strictly as untrusted transport relays: final install trust ALWAYS rests
 *   on the currently installed app's signing certificate match in [ApkVerifier].
 */
object UpdateSourceRegistry {

    const val ROUTE_CACHE_TTL_MS = 24L * 60L * 60L * 1000L // 24 hours

    val OFFICIAL = UpdateSourceNode(
        id = "official",
        displayName = "GitHub 官方直连",
        proxyPrefix = "",
        host = "github.com",
        isOfficial = true,
        supportsApiJson = true,
        supportsReleasesAtom = true,
        supportsApkDownload = true
    )

    val EDGEONE_GH_PROXY = UpdateSourceNode(
        id = "edgeone_gh_proxy",
        displayName = "EdgeOne 镜像",
        proxyPrefix = "https://edgeone.gh-proxy.com/",
        host = "edgeone.gh-proxy.com",
        isOfficial = false,
        supportsApiJson = true,
        supportsReleasesAtom = true,
        supportsApkDownload = true
    )

    val GH_PROXY_COM = UpdateSourceNode(
        id = "gh_proxy_com",
        displayName = "gh-proxy.com 镜像",
        proxyPrefix = "https://gh-proxy.com/",
        host = "gh-proxy.com",
        isOfficial = false,
        supportsApiJson = true,
        supportsReleasesAtom = true,
        supportsApkDownload = true
    )

    val GH_PROXY_ORG = UpdateSourceNode(
        id = "gh_proxy_org",
        displayName = "gh-proxy.org 镜像",
        proxyPrefix = "https://gh-proxy.org/",
        host = "gh-proxy.org",
        isOfficial = false,
        supportsApiJson = true,
        supportsReleasesAtom = true,
        supportsApkDownload = true
    )

    val HK_GH_PROXY = UpdateSourceNode(
        id = "hk_gh_proxy",
        displayName = "HK 节点镜像",
        proxyPrefix = "https://hk.gh-proxy.com/",
        host = "hk.gh-proxy.com",
        isOfficial = false,
        supportsApiJson = true,
        supportsReleasesAtom = true,
        supportsApkDownload = true
    )

    // Independent third-party APK download mirrors (empirically verified: API=403, APK=200 SHA-256 exact match).
    // Strictly excluded from version checking; used exclusively as independent fallback APK download pools.
    val GHFILE_GEEKERTAO = UpdateSourceNode(
        id = "ghfile_geekertao",
        displayName = "Geekertao 下载镜像",
        proxyPrefix = "https://ghfile.geekertao.top/",
        host = "ghfile.geekertao.top",
        isOfficial = false,
        supportsApiJson = false,
        supportsReleasesAtom = false,
        supportsApkDownload = true
    )

    val GH_DPIK_TOP = UpdateSourceNode(
        id = "gh_dpik_top",
        displayName = "dpik 下载镜像",
        proxyPrefix = "https://gh.dpik.top/",
        host = "gh.dpik.top",
        isOfficial = false,
        supportsApiJson = false,
        supportsReleasesAtom = false,
        supportsApkDownload = true
    )

    val ALL_NODES: List<UpdateSourceNode> = listOf(
        EDGEONE_GH_PROXY,
        GH_PROXY_COM,
        GH_PROXY_ORG,
        HK_GH_PROXY,
        GHFILE_GEEKERTAO,
        GH_DPIK_TOP,
        OFFICIAL
    )

    private val ALLOWED_CANONICAL_PREFIXES = listOf(
        "https://api.github.com/repos/${GitHubReleaseParser.GITHUB_OWNER}/${GitHubReleaseParser.GITHUB_REPO}/",
        "https://github.com/${GitHubReleaseParser.GITHUB_OWNER}/${GitHubReleaseParser.GITHUB_REPO}/"
    )

    fun findById(id: String?): UpdateSourceNode? {
        val cleaned = id?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        return ALL_NODES.firstOrNull { it.id.equals(cleaned, ignoreCase = true) }
    }

    fun nodeForPreference(preference: UpdateRoutePreference): UpdateSourceNode? = when (preference) {
        UpdateRoutePreference.AUTO -> null
        UpdateRoutePreference.OFFICIAL_DIRECT -> OFFICIAL
        UpdateRoutePreference.EDGEONE_MIRROR -> EDGEONE_GH_PROXY
        UpdateRoutePreference.GH_PROXY_COM -> GH_PROXY_COM
        UpdateRoutePreference.GH_PROXY_ORG -> GH_PROXY_ORG
        UpdateRoutePreference.HK_GH_PROXY -> HK_GH_PROXY
    }

    /**
     * Validates that [canonicalGitHubUrl] points strictly to our public GitHub repo over HTTPS.
     */
    fun isCanonicalRepoUrl(canonicalGitHubUrl: String): Boolean {
        val trimmed = canonicalGitHubUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        if (trimmed.contains('\r') || trimmed.contains('\n') || trimmed.contains(' ')) return false
        return ALLOWED_CANONICAL_PREFIXES.any { trimmed.startsWith(it, ignoreCase = false) }
    }

    /**
     * Builds the final HTTPS request URL for [node] using empirically verified concatenation rules.
     */
    fun buildRequestUrl(node: UpdateSourceNode, canonicalGitHubUrl: String): String {
        val cleaned = canonicalGitHubUrl.trim()
        require(isCanonicalRepoUrl(cleaned)) {
            "目标更新地址不在允许的公开仓库范围内"
        }
        if (node.isOfficial || node.proxyPrefix.isEmpty()) return cleaned
        val normalizedPrefix = if (node.proxyPrefix.endsWith("/")) node.proxyPrefix else "${node.proxyPrefix}/"
        require(normalizedPrefix.startsWith("https://", ignoreCase = true)) {
            "仅允许通过 HTTPS 镜像访问"
        }
        return normalizedPrefix + cleaned
    }

    /**
     * Validates a redirect destination URL during version check or APK download.
     * - Strictly requires HTTPS.
     * - Blocks loopback / link-local / RFC1918 private hosts to prevent SSRF via malicious mirror redirects.
     * - Permits GitHub CDN hosts (`github.com`, `*.githubusercontent.com`) or the active mirror's host.
     */
    fun isAllowedRedirectUrl(
        urlStr: String,
        activeNode: UpdateSourceNode,
        allowLoopbackForTest: Boolean = false
    ): Boolean {
        val uri = runCatching { URI(urlStr.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty()) return false
        if (allowLoopbackForTest && (host == "127.0.0.1" || host == "localhost")) {
            return scheme == "http" || scheme == "https"
        }
        if (scheme != "https") return false
        if (isPrivateOrLoopbackHost(host)) return false

        val isGitHubHost = host == "github.com" ||
            host == "api.github.com" ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com") ||
            host == "githubassets.com" ||
            host.endsWith(".githubassets.com")
        if (isGitHubHost) return true

        val mirrorHost = activeNode.host.lowercase(Locale.ROOT)
        if (!activeNode.isOfficial && mirrorHost.isNotEmpty()) {
            if (host == mirrorHost || host.endsWith(".$mirrorHost")) return true
            // Allow sibling edge subdomain under the same second-level domain (e.g., gh-proxy.com -> cdn.gh-proxy.com)
            val rootDomain = extractRegistrableDomain(mirrorHost)
            if (rootDomain != null && (host == rootDomain || host.endsWith(".$rootDomain"))) return true
        }
        return false
    }

    /**
     * Independent version-check route planner.
     * Only includes nodes empirically verified to support GitHub Releases metadata (`supportsApiJson` or `supportsReleasesAtom`).
     * In [UpdateRoutePreference.AUTO] mode:
     * - Prioritizes a fresh (<24h) cached working check node.
     * - Ensures both fast China-friendly mirrors and official direct are represented early so
     *   hedged execution never stalls waiting for a single blocked route.
     */
    fun planVersionCheckRoutes(
        preference: UpdateRoutePreference,
        lastWorkingCheckRouteId: String = "",
        lastWorkingCheckAtMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): List<UpdateSourceNode> {
        val explicit = nodeForPreference(preference)
        if (explicit != null) {
            return if (explicit.supportsApiJson || explicit.supportsReleasesAtom) listOf(explicit) else listOf(OFFICIAL)
        }

        val ordered = LinkedHashSet<UpdateSourceNode>()
        val isFreshCache = lastWorkingCheckRouteId.isNotBlank() &&
            lastWorkingCheckAtMs > 0L &&
            (nowMs - lastWorkingCheckAtMs) in 0L..ROUTE_CACHE_TTL_MS

        if (isFreshCache) {
            val cached = findById(lastWorkingCheckRouteId)
            if (cached != null && (cached.supportsApiJson || cached.supportsReleasesAtom)) {
                ordered.add(cached)
            }
        }

        // Default AUTO order: China-friendly verified mirrors + Official direct in first hedged wave,
        // followed by backup verified mirror domains.
        val defaultAutoOrder = listOf(
            EDGEONE_GH_PROXY,
            OFFICIAL,
            GH_PROXY_COM,
            GH_PROXY_ORG,
            HK_GH_PROXY
        )
        defaultAutoOrder.filter { it.supportsApiJson || it.supportsReleasesAtom }.forEach { ordered.add(it) }
        return ordered.toList()
    }

    /**
     * Independent APK download route planner.
     * Includes independent third-party APK-only mirrors ([GHFILE_GEEKERTAO], [GH_DPIK_TOP]) in addition
     * to full-stack mirrors and official direct.
     */
    fun planApkDownloadRoutes(
        preference: UpdateRoutePreference,
        lastWorkingDownloadRouteId: String = "",
        lastWorkingDownloadAtMs: Long = 0L,
        lastWorkingCheckRouteId: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): List<UpdateSourceNode> {
        val explicit = nodeForPreference(preference)
        if (explicit != null) {
            return listOf(explicit)
        }

        val ordered = LinkedHashSet<UpdateSourceNode>()
        val isFreshDlCache = lastWorkingDownloadRouteId.isNotBlank() &&
            lastWorkingDownloadAtMs > 0L &&
            (nowMs - lastWorkingDownloadAtMs) in 0L..ROUTE_CACHE_TTL_MS

        if (isFreshDlCache) {
            findById(lastWorkingDownloadRouteId)?.takeIf { it.supportsApkDownload }?.let { ordered.add(it) }
        }
        // If no fresh download cache yet, hint from the route that just succeeded on version check!
        findById(lastWorkingCheckRouteId)?.takeIf { it.supportsApkDownload }?.let { ordered.add(it) }

        val defaultDownloadOrder = listOf(
            EDGEONE_GH_PROXY,
            GH_PROXY_COM,
            GH_PROXY_ORG,
            HK_GH_PROXY,
            GHFILE_GEEKERTAO,
            GH_DPIK_TOP,
            OFFICIAL
        )
        defaultDownloadOrder.filter { it.supportsApkDownload }.forEach { ordered.add(it) }
        return ordered.toList()
    }

    /**
     * Early content-type & ZIP/APK magic-byte screening so HTML mirror landing/error pages
     * returning HTTP 200 are rejected immediately without wasting bandwidth.
     */
    fun isSuspiciousNonBinaryContentType(contentTypeHeader: String?): Boolean {
        val ct = contentTypeHeader?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim().orEmpty()
        if (ct.isEmpty()) return false
        return ct.startsWith("text/") ||
            ct == "application/json" ||
            ct == "application/xml" ||
            ct == "application/xhtml+xml" ||
            ct == "application/javascript"
    }

    fun hasZipApkMagicHeader(firstBytes: ByteArray, length: Int): Boolean {
        return length >= 4 &&
            firstBytes[0] == 0x50.toByte() && // 'P'
            firstBytes[1] == 0x4B.toByte() && // 'K'
            firstBytes[2] == 0x03.toByte() &&
            firstBytes[3] == 0x04.toByte()
    }

    private fun extractRegistrableDomain(host: String): String? {
        val parts = host.split('.').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        return "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
    }

    private fun isPrivateOrLoopbackHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host == "::1" || host == "[::1]") return true
        val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host)
        if (ipv4 != null) {
            val a = ipv4.groupValues[1].toIntOrNull() ?: return true
            val b = ipv4.groupValues[2].toIntOrNull() ?: return true
            if (a == 127 || a == 10 || a == 0) return true
            if (a == 169 && b == 254) return true
            if (a == 172 && b in 16..31) return true
            if (a == 192 && b == 168) return true
            if (a == 100 && b in 64..127) return true
        }
        return false
    }
}
