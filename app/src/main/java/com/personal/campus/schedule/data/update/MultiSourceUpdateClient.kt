package com.personal.campus.schedule.data.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

data class RouteAttemptLog(
    val routeId: String,
    val routeName: String,
    val succeeded: Boolean,
    val detail: String
)

data class VersionCheckOutcome(
    val releases: List<GitHubReleaseInfo>,
    val winningNode: UpdateSourceNode?,
    val usedAtomFallback: Boolean,
    val attempts: List<RouteAttemptLog>,
    val errorSummary: String?
) {
    val isSuccess: Boolean get() = winningNode != null && releases.isNotEmpty()
}

data class ApkDownloadOutcome(
    val winningNode: UpdateSourceNode?,
    val verification: ApkVerificationResult?,
    val attempts: List<RouteAttemptLog>,
    val errorSummary: String?
) {
    val isSuccess: Boolean get() = winningNode != null && verification?.isValid == true
}

data class TextHttpResponse(
    val statusCode: Int,
    val contentType: String?,
    val body: String
)

/**
 * Pluggable HTTP transport for [MultiSourceUpdateClient] so all failover, timeout,
 * redirect, HTML-trap, and corruption scenarios can be deterministically verified in unit tests.
 */
interface UpdateHttpTransport {
    suspend fun getText(
        url: String,
        activeNode: UpdateSourceNode,
        acceptHeader: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): TextHttpResponse

    suspend fun downloadBinary(
        url: String,
        activeNode: UpdateSourceNode,
        destFile: File,
        expectedBytes: Long,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): Long
}

class HttpUrlConnectionUpdateTransport(
    private val userAgent: String,
    private val allowLoopbackForTest: Boolean = false
) : UpdateHttpTransport {

    companion object {
        const val MAX_REDIRECTS = 6
        const val MAX_TEXT_BYTES = 512 * 1024 // 512 KB cap for release metadata
        const val MAX_APK_BYTES = 80L * 1024L * 1024L // 80 MB cap for APK payload
    }

    override suspend fun getText(
        url: String,
        activeNode: UpdateSourceNode,
        acceptHeader: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): TextHttpResponse = withContext(Dispatchers.IO) {
        val conn = openValidatedHttpsConnection(
            initialUrl = url,
            activeNode = activeNode,
            acceptHeader = acceptHeader,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        )
        try {
            val code = conn.responseCode
            val contentType = conn.contentType
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: return@withContext TextHttpResponse(code, contentType, ""))
            val body = stream.use { input ->
                val buf = ByteArray(8 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_TEXT_BYTES) {
                        throw IllegalStateException("响应体积超过元数据安全上限")
                    }
                    out.write(buf, 0, n)
                }
                out.toString(Charsets.UTF_8.name())
            }
            TextHttpResponse(code, contentType, body)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun downloadBinary(
        url: String,
        activeNode: UpdateSourceNode,
        destFile: File,
        expectedBytes: Long,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): Long = withContext(Dispatchers.IO) {
        val conn = openValidatedHttpsConnection(
            initialUrl = url,
            activeNode = activeNode,
            acceptHeader = "application/octet-stream, application/vnd.android.package-archive",
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        )
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val contentType = conn.contentType
            if (UpdateSourceRegistry.isSuspiciousNonBinaryContentType(contentType)) {
                throw IllegalStateException("返回了非安装包内容（$contentType）")
            }
            val headerLen = conn.contentLengthLong
            if (headerLen > MAX_APK_BYTES) {
                throw IllegalStateException("安装包体积超出 80MB 安全上限")
            }
            val totalLen = headerLen.takeIf { it > 0L } ?: expectedBytes

            destFile.parentFile?.mkdirs()
            var downloaded = 0L
            var checkedMagic = false
            var lastReportedAt = 0L
            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (!checkedMagic) {
                            checkedMagic = true
                            if (!UpdateSourceRegistry.hasZipApkMagicHeader(buf, n)) {
                                throw IllegalStateException("响应内容不是有效的 APK/ZIP 二进制文件")
                            }
                        }
                        downloaded += n
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalStateException("安装包体积超出 80MB 安全上限")
                        }
                        output.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastReportedAt >= 120L || (totalLen > 0L && downloaded >= totalLen)) {
                            lastReportedAt = now
                            onProgress(downloaded, totalLen)
                        }
                    }
                    output.flush()
                }
            }
            if (!checkedMagic || downloaded <= 0L) {
                throw IllegalStateException("下载内容为空")
            }
            onProgress(downloaded, if (totalLen > 0L) totalLen else downloaded)
            downloaded
        } finally {
            conn.disconnect()
        }
    }

    private fun openValidatedHttpsConnection(
        initialUrl: String,
        activeNode: UpdateSourceNode,
        acceptHeader: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            if (!UpdateSourceRegistry.isAllowedRedirectUrl(currentUrl, activeNode, allowLoopbackForTest)) {
                throw IllegalStateException("目标地址未通过 HTTPS 或域名安全校验")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                // Privacy invariant: NEVER send cookies, Authorization, or school credentials.
                setRequestProperty("Accept", acceptHeader)
                setRequestProperty("User-Agent", userAgent)
                if (activeNode.isOfficial && acceptHeader.contains("github+json")) {
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                    throw IllegalStateException("重定向次数过多或地址为空")
                }
                currentUrl = URL(URL(currentUrl), loc).toString()
                redirects++
                continue
            }
            return conn
        }
    }
}

/**
 * Multi-source failover coordinator separating:
 * 1) **Version Check** (hedged race in AUTO mode -> avoids waiting long official timeouts,
 *    with automatic `releases.atom` fallback if `api.github.com` hits HTTP 403 rate limits).
 * 2) **APK Download** (independent ordered failover across verified mirrors + independent
 *    APK-only mirrors + official direct, with early HTML-trap rejection and full post-download
 *    [ApkVerifier] cryptographic verification on every route).
 */
class MultiSourceUpdateClient(
    private val transport: UpdateHttpTransport,
    private val checkConnectTimeoutMs: Int = DEFAULT_CHECK_CONNECT_TIMEOUT_MS,
    private val checkReadTimeoutMs: Int = DEFAULT_CHECK_READ_TIMEOUT_MS,
    private val checkOverallTimeoutMs: Long = DEFAULT_CHECK_OVERALL_TIMEOUT_MS,
    private val hedgeStaggerMs: Long = DEFAULT_HEDGE_STAGGER_MS,
    private val downloadConnectTimeoutMs: Int = DEFAULT_DOWNLOAD_CONNECT_TIMEOUT_MS,
    private val downloadReadTimeoutMs: Int = DEFAULT_DOWNLOAD_READ_TIMEOUT_MS,
    private val downloadOverallTimeoutMs: Long = DEFAULT_DOWNLOAD_OVERALL_TIMEOUT_MS
) {

    companion object {
        const val DEFAULT_CHECK_CONNECT_TIMEOUT_MS = 3_500
        const val DEFAULT_CHECK_READ_TIMEOUT_MS = 5_000
        const val DEFAULT_CHECK_OVERALL_TIMEOUT_MS = 18_000L
        const val DEFAULT_HEDGE_STAGGER_MS = 450L

        const val DEFAULT_DOWNLOAD_CONNECT_TIMEOUT_MS = 5_000
        const val DEFAULT_DOWNLOAD_READ_TIMEOUT_MS = 12_000
        const val DEFAULT_DOWNLOAD_OVERALL_TIMEOUT_MS = 90_000L
    }

    suspend fun fetchReleasesWithFailover(
        plannedRoutes: List<UpdateSourceNode>,
        enableHedgedRace: Boolean
    ): VersionCheckOutcome {
        if (plannedRoutes.isEmpty()) {
            return VersionCheckOutcome(
                releases = emptyList(),
                winningNode = null,
                usedAtomFallback = false,
                attempts = emptyList(),
                errorSummary = "没有可用的更新检测线路"
            )
        }

        val attempts = CopyOnWriteArrayList<RouteAttemptLog>()
        return try {
            withTimeout(checkOverallTimeoutMs) {
                if (enableHedgedRace && plannedRoutes.size >= 2) {
                    // Wave 1: Hedged staggered race among the top 3 routes so a blocked official
                    // connection or a single down mirror never forces a full timeout wait.
                    val wave1 = plannedRoutes.take(3)
                    val wave1Winner = runHedgedVersionCheckWave(wave1, attempts)
                    if (wave1Winner != null) {
                        return@withTimeout wave1Winner
                    }
                    // Wave 2: Bounded sequential failover through any remaining routes.
                    for (node in plannedRoutes.drop(3)) {
                        currentCoroutineContext().ensureActive()
                        val res = tryFetchReleasesFromSingleNode(node, attempts)
                        if (res != null) {
                            return@withTimeout VersionCheckOutcome(
                                releases = res.first,
                                winningNode = node,
                                usedAtomFallback = res.second,
                                attempts = attempts.toList(),
                                errorSummary = null
                            )
                        }
                    }
                } else {
                    for (node in plannedRoutes) {
                        currentCoroutineContext().ensureActive()
                        val res = tryFetchReleasesFromSingleNode(node, attempts)
                        if (res != null) {
                            return@withTimeout VersionCheckOutcome(
                                releases = res.first,
                                winningNode = node,
                                usedAtomFallback = res.second,
                                attempts = attempts.toList(),
                                errorSummary = null
                            )
                        }
                    }
                }

                VersionCheckOutcome(
                    releases = emptyList(),
                    winningNode = null,
                    usedAtomFallback = false,
                    attempts = attempts.toList(),
                    errorSummary = buildFriendlyCheckError(attempts, plannedRoutes.size)
                )
            }
        } catch (ce: CancellationException) {
            if (currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == true) {
                // Caused by withTimeout overall deadline
                VersionCheckOutcome(
                    releases = emptyList(),
                    winningNode = null,
                    usedAtomFallback = false,
                    attempts = attempts.toList(),
                    errorSummary = "所有更新线路均响应超时（已尝试 ${attempts.size.coerceAtLeast(1)} 条线路），请稍后重试或在设置中切换更新线路"
                )
            } else {
                throw ce
            }
        }
    }

    private suspend fun runHedgedVersionCheckWave(
        waveNodes: List<UpdateSourceNode>,
        attempts: CopyOnWriteArrayList<RouteAttemptLog>
    ): VersionCheckOutcome? {
        val winner = CompletableDeferred<VersionCheckOutcome?>()
        val remaining = AtomicInteger(waveNodes.size)
        val waveScope = CoroutineScope(currentCoroutineContext() + SupervisorJob(currentCoroutineContext()[kotlinx.coroutines.Job]))

        waveNodes.forEachIndexed { idx, node ->
            waveScope.launch(Dispatchers.IO) {
                try {
                    if (idx > 0 && hedgeStaggerMs > 0L) {
                        delay(hedgeStaggerMs * idx)
                    }
                    if (winner.isCompleted) return@launch
                    val res = tryFetchReleasesFromSingleNode(node, attempts)
                    if (res != null) {
                        winner.complete(
                            VersionCheckOutcome(
                                releases = res.first,
                                winningNode = node,
                                usedAtomFallback = res.second,
                                attempts = attempts.toList(),
                                errorSummary = null
                            )
                        )
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                        winner.complete(null)
                    }
                }
            }
        }

        return try {
            winner.await()
        } finally {
            waveScope.cancel()
        }
    }

    private suspend fun tryFetchReleasesFromSingleNode(
        node: UpdateSourceNode,
        attempts: CopyOnWriteArrayList<RouteAttemptLog>
    ): Pair<List<GitHubReleaseInfo>, Boolean>? {
        val errors = ArrayList<String>()

        // 1) Primary: GitHub Releases JSON API (/releases/latest, then /releases?per_page=10)
        if (node.supportsApiJson) {
            val latestUrl = UpdateSourceRegistry.buildRequestUrl(node, GitHubReleaseParser.LATEST_RELEASE_API_URL)
            val latestRes = runCatching {
                transport.getText(
                    url = latestUrl,
                    activeNode = node,
                    acceptHeader = "application/vnd.github+json",
                    connectTimeoutMs = checkConnectTimeoutMs,
                    readTimeoutMs = checkReadTimeoutMs
                )
            }
            if (latestRes.isSuccess) {
                val resp = latestRes.getOrThrow()
                if (resp.statusCode in 200..299) {
                    val single = GitHubReleaseParser.parseSingleRelease(resp.body)
                    if (single != null && !single.isDraft && !single.isPrerelease) {
                        attempts.add(RouteAttemptLog(node.id, node.displayName, true, "API latest HTTP ${resp.statusCode}"))
                        return listOf(single) to false
                    }
                    errors.add("API latest 响应格式无效或非正式版")
                } else {
                    errors.add("API latest HTTP ${resp.statusCode}")
                }
            } else {
                val ex = latestRes.exceptionOrNull()
                if (ex is CancellationException) throw ex
                errors.add("API latest ${ex?.message ?: "连接失败"}")
            }

            // Secondary API list (only when latest wasn't HTTP 403/429 rate-limited)
            val hitRateLimit = errors.any { it.contains("HTTP 403") || it.contains("HTTP 429") }
            if (!hitRateLimit) {
                val listUrl = UpdateSourceRegistry.buildRequestUrl(node, GitHubReleaseParser.RELEASES_LIST_API_URL)
                val listRes = runCatching {
                    transport.getText(
                        url = listUrl,
                        activeNode = node,
                        acceptHeader = "application/vnd.github+json",
                        connectTimeoutMs = checkConnectTimeoutMs,
                        readTimeoutMs = checkReadTimeoutMs
                    )
                }
                if (listRes.isSuccess) {
                    val resp = listRes.getOrThrow()
                    if (resp.statusCode in 200..299) {
                        val parsedList = GitHubReleaseParser.parseReleaseList(resp.body)
                        if (parsedList.isNotEmpty()) {
                            attempts.add(RouteAttemptLog(node.id, node.displayName, true, "API list HTTP ${resp.statusCode}"))
                            return parsedList to false
                        }
                        errors.add("API list 无有效 APK 发布记录")
                    } else {
                        errors.add("API list HTTP ${resp.statusCode}")
                    }
                } else {
                    val ex = listRes.exceptionOrNull()
                    if (ex is CancellationException) throw ex
                    errors.add("API list ${ex?.message ?: "连接失败"}")
                }
            }
        }

        // 2) Secondary: Public releases.atom feed (not subject to 60/hr API rate limits!)
        if (node.supportsReleasesAtom) {
            val atomUrl = UpdateSourceRegistry.buildRequestUrl(node, GitHubReleaseParser.RELEASES_ATOM_URL)
            val atomRes = runCatching {
                transport.getText(
                    url = atomUrl,
                    activeNode = node,
                    acceptHeader = "application/atom+xml, application/xml, text/xml",
                    connectTimeoutMs = checkConnectTimeoutMs,
                    readTimeoutMs = checkReadTimeoutMs
                )
            }
            if (atomRes.isSuccess) {
                val resp = atomRes.getOrThrow()
                if (resp.statusCode in 200..299) {
                    val atomReleases = GitHubReleaseParser.parseReleasesAtom(resp.body)
                    if (atomReleases.isNotEmpty()) {
                        attempts.add(RouteAttemptLog(node.id, node.displayName, true, "Atom fallback HTTP ${resp.statusCode}"))
                        return atomReleases to true
                    }
                    errors.add("Atom 响应不包含有效版本记录")
                } else {
                    errors.add("Atom HTTP ${resp.statusCode}")
                }
            } else {
                val ex = atomRes.exceptionOrNull()
                if (ex is CancellationException) throw ex
                errors.add("Atom ${ex?.message ?: "连接失败"}")
            }
        }

        attempts.add(
            RouteAttemptLog(
                routeId = node.id,
                routeName = node.displayName,
                succeeded = false,
                detail = errors.joinToString("; ").ifBlank { "线路不可用" }
            )
        )
        return null
    }

    /**
     * Downloads and verifies an APK across independent [plannedRoutes].
     * Any failed download, HTML trap, or failed [ApkVerifier] check immediately cleans up
     * [tmpFile] and fails over to the next verified route within [downloadOverallTimeoutMs].
     */
    suspend fun downloadAndVerifyWithFailover(
        release: GitHubReleaseInfo,
        plannedRoutes: List<UpdateSourceNode>,
        tmpFile: File,
        verifyApk: (File) -> ApkVerificationResult,
        onRouteAttempt: (node: UpdateSourceNode, index: Int, total: Int) -> Unit,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): ApkDownloadOutcome {
        if (plannedRoutes.isEmpty()) {
            return ApkDownloadOutcome(null, null, emptyList(), "没有可用的安装包下载线路")
        }

        val attempts = ArrayList<RouteAttemptLog>()
        var lastSecurityError: String? = null

        return try {
            withTimeout(downloadOverallTimeoutMs) {
                plannedRoutes.forEachIndexed { idx, node ->
                    currentCoroutineContext().ensureActive()
                    onRouteAttempt(node, idx + 1, plannedRoutes.size)
                    if (tmpFile.exists()) tmpFile.delete()

                    val reqUrl = runCatching {
                        UpdateSourceRegistry.buildRequestUrl(node, release.downloadUrl)
                    }.getOrElse { ex ->
                        attempts.add(RouteAttemptLog(node.id, node.displayName, false, ex.message ?: "URL 不合法"))
                        return@forEachIndexed
                    }

                    val dlRes = runCatching {
                        transport.downloadBinary(
                            url = reqUrl,
                            activeNode = node,
                            destFile = tmpFile,
                            expectedBytes = release.assetSizeBytes,
                            connectTimeoutMs = downloadConnectTimeoutMs,
                            readTimeoutMs = downloadReadTimeoutMs,
                            onProgress = onProgress
                        )
                    }
                    if (dlRes.isFailure) {
                        val ex = dlRes.exceptionOrNull()
                        if (ex is CancellationException) {
                            tmpFile.delete()
                            throw ex
                        }
                        tmpFile.delete()
                        attempts.add(RouteAttemptLog(node.id, node.displayName, false, ex?.message ?: "下载中断"))
                        return@forEachIndexed
                    }

                    // Run strict 5-layer verification (size, ZIP/APK, SHA-256, packageName, versionCode, signing cert).
                    val verification = verifyApk(tmpFile)
                    if (verification.isValid) {
                        attempts.add(RouteAttemptLog(node.id, node.displayName, true, "下载并校验通过"))
                        return@withTimeout ApkDownloadOutcome(
                            winningNode = node,
                            verification = verification,
                            attempts = attempts.toList(),
                            errorSummary = null
                        )
                    } else {
                        tmpFile.delete()
                        val err = verification.errorMessage ?: "APK 安全校验未通过"
                        lastSecurityError = err
                        attempts.add(RouteAttemptLog(node.id, node.displayName, false, "校验失败: $err"))
                    }
                }

                val summary = if (lastSecurityError != null && attempts.all { it.detail.startsWith("校验失败") }) {
                    lastSecurityError
                } else {
                    "全部 ${plannedRoutes.size} 条下载线路均失败（请检查网络后点击重试，或在设置中切换更新线路）"
                }
                ApkDownloadOutcome(
                    winningNode = null,
                    verification = null,
                    attempts = attempts.toList(),
                    errorSummary = summary
                )
            }
        } catch (ce: CancellationException) {
            tmpFile.delete()
            if (currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == true) {
                ApkDownloadOutcome(
                    winningNode = null,
                    verification = null,
                    attempts = attempts.toList(),
                    errorSummary = "下载总耗时超出限制（${downloadOverallTimeoutMs / 1000}s），请点击重试或切换更新线路"
                )
            } else {
                throw ce
            }
        }
    }

    private fun buildFriendlyCheckError(attempts: List<RouteAttemptLog>, totalPlanned: Int): String {
        val allRateLimited = attempts.isNotEmpty() && attempts.all {
            it.detail.contains("HTTP 403") || it.detail.contains("HTTP 429")
        }
        return when {
            allRateLimited -> "更新源当前访问频率受限，请稍后重试或切换更新线路"
            totalPlanned == 1 -> {
                val routeName = attempts.firstOrNull()?.routeName ?: "当前线路"
                "通过「$routeName」检查更新失败，可重试或在设置中切回「自动选择」"
            }
            else -> "已自动尝试 $totalPlanned 条更新线路（含国内镜像与官方源）均暂不可用，不影响离线使用，请稍后重试"
        }
    }
}
