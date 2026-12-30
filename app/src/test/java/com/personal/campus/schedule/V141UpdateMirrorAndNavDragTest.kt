package com.personal.campus.schedule

import com.personal.campus.schedule.data.update.ApkVerificationResult
import com.personal.campus.schedule.data.update.ApkVerifier
import com.personal.campus.schedule.data.update.GitHubReleaseInfo
import com.personal.campus.schedule.data.update.GitHubReleaseParser
import com.personal.campus.schedule.data.update.MultiSourceUpdateClient
import com.personal.campus.schedule.data.update.TextHttpResponse
import com.personal.campus.schedule.data.update.UpdateHttpTransport
import com.personal.campus.schedule.data.update.UpdateRoutePreference
import com.personal.campus.schedule.data.update.UpdateSourceNode
import com.personal.campus.schedule.data.update.UpdateSourceRegistry
import com.personal.campus.schedule.ui.components.LiquidNavDragMath
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

class V141UpdateMirrorAndNavDragTest {

    // =========================================================================
    // PART 1: GitHub Multi-Source Updater Resilience & Security Tests
    // =========================================================================

    @Test
    fun mirrorUrlBuilderConcatenatesCanonicalUrlsAndRejectsUntrustedTargets() {
        val apiUrl = GitHubReleaseParser.LATEST_RELEASE_API_URL
        val apkUrl = "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.4.1/my-campus-schedule-v1.4.1-release.apk"

        assertEquals(apiUrl, UpdateSourceRegistry.buildRequestUrl(UpdateSourceRegistry.OFFICIAL, apiUrl))
        assertEquals(
            "https://edgeone.gh-proxy.com/$apiUrl",
            UpdateSourceRegistry.buildRequestUrl(UpdateSourceRegistry.EDGEONE_GH_PROXY, apiUrl)
        )
        assertEquals(
            "https://gh-proxy.com/$apkUrl",
            UpdateSourceRegistry.buildRequestUrl(UpdateSourceRegistry.GH_PROXY_COM, apkUrl)
        )
        assertEquals(
            "https://ghfile.geekertao.top/$apkUrl",
            UpdateSourceRegistry.buildRequestUrl(UpdateSourceRegistry.GHFILE_GEEKERTAO, apkUrl)
        )

        // Reject non-HTTPS, other repos, arbitrary hosts, or header-injection newlines
        assertFalse(UpdateSourceRegistry.isCanonicalRepoUrl("http://github.com/djjd7512-debug/my-campus-schedule/releases"))
        assertFalse(UpdateSourceRegistry.isCanonicalRepoUrl("https://github.com/attacker/evil-repo/releases/download/v9.9.9/evil.apk"))
        assertFalse(UpdateSourceRegistry.isCanonicalRepoUrl("https://evil.example.com/fake.apk"))
        assertFalse(UpdateSourceRegistry.isCanonicalRepoUrl("$apkUrl\r\nX-Injected: 1"))
    }

    @Test
    fun redirectValidatorEnforcesHttpsBlocksPrivateIpsAndRejectsEvilHosts() {
        val mirror = UpdateSourceRegistry.EDGEONE_GH_PROXY
        val official = UpdateSourceRegistry.OFFICIAL

        // Allowed HTTPS GitHub CDN & mirror domain redirects
        assertTrue(UpdateSourceRegistry.isAllowedRedirectUrl("https://objects.githubusercontent.com/github-production-release-asset/foo.apk", official))
        assertTrue(UpdateSourceRegistry.isAllowedRedirectUrl("https://release-assets.githubusercontent.com/abc.apk", mirror))
        assertTrue(UpdateSourceRegistry.isAllowedRedirectUrl("https://edgeone.gh-proxy.com/cache/foo.apk", mirror))
        assertTrue(UpdateSourceRegistry.isAllowedRedirectUrl("https://cdn.gh-proxy.com/cache/foo.apk", mirror))

        // Blocked: HTTP downgrade, private/loopback SSRF, arbitrary third-party hosts
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("http://objects.githubusercontent.com/foo.apk", official))
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("https://127.0.0.1/evil.apk", mirror))
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("https://localhost/evil.apk", mirror))
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("https://192.168.1.10/evil.apk", mirror))
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("https://10.0.0.5/evil.apk", mirror))
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("https://169.254.169.254/latest/meta-data", mirror))
        assertFalse(UpdateSourceRegistry.isAllowedRedirectUrl("https://malicious-cdn.example.net/payload.apk", mirror))
    }

    @Test
    fun independentRoutePlanningDecouplesVersionCheckFromApkOnlyMirrorsAndHonorsCacheTtl() {
        val now = 1_798_600_000_000L

        // Version check routes MUST NEVER contain APK-only mirrors (ghfile.geekertao.top / gh.dpik.top)
        val autoCheck = UpdateSourceRegistry.planVersionCheckRoutes(UpdateRoutePreference.AUTO, "", 0L, now)
        assertTrue(autoCheck.all { it.supportsApiJson || it.supportsReleasesAtom })
        assertFalse(autoCheck.any { it.id == UpdateSourceRegistry.GHFILE_GEEKERTAO.id })
        assertFalse(autoCheck.any { it.id == UpdateSourceRegistry.GH_DPIK_TOP.id })
        assertTrue(autoCheck.any { it.isOfficial })

        // APK download routes MUST include independent APK-only mirrors AND official direct
        val autoDl = UpdateSourceRegistry.planApkDownloadRoutes(UpdateRoutePreference.AUTO, "", 0L, "", now)
        assertTrue(autoDl.any { it.id == UpdateSourceRegistry.GHFILE_GEEKERTAO.id })
        assertTrue(autoDl.any { it.id == UpdateSourceRegistry.GH_DPIK_TOP.id })
        assertTrue(autoDl.any { it.isOfficial })

        // Fresh cached working route (< 24h) is promoted to #1
        val cachedCheck = UpdateSourceRegistry.planVersionCheckRoutes(
            preference = UpdateRoutePreference.AUTO,
            lastWorkingCheckRouteId = UpdateSourceRegistry.HK_GH_PROXY.id,
            lastWorkingCheckAtMs = now - 60_000L,
            nowMs = now
        )
        assertEquals(UpdateSourceRegistry.HK_GH_PROXY.id, cachedCheck.first().id)

        // Expired cache (> 24h) is ignored
        val expiredCheck = UpdateSourceRegistry.planVersionCheckRoutes(
            preference = UpdateRoutePreference.AUTO,
            lastWorkingCheckRouteId = UpdateSourceRegistry.HK_GH_PROXY.id,
            lastWorkingCheckAtMs = now - UpdateSourceRegistry.ROUTE_CACHE_TTL_MS - 1_000L,
            nowMs = now
        )
        assertEquals(UpdateSourceRegistry.EDGEONE_GH_PROXY.id, expiredCheck.first().id)

        // Fresh download route cache is independent from check route cache
        val cachedDl = UpdateSourceRegistry.planApkDownloadRoutes(
            preference = UpdateRoutePreference.AUTO,
            lastWorkingDownloadRouteId = UpdateSourceRegistry.GHFILE_GEEKERTAO.id,
            lastWorkingDownloadAtMs = now - 10_000L,
            lastWorkingCheckRouteId = UpdateSourceRegistry.OFFICIAL.id,
            nowMs = now
        )
        assertEquals(UpdateSourceRegistry.GHFILE_GEEKERTAO.id, cachedDl.first().id)

        // Explicit preference restricts route list deterministically
        val explicitOfficial = UpdateSourceRegistry.planVersionCheckRoutes(UpdateRoutePreference.OFFICIAL_DIRECT, "", 0L, now)
        assertEquals(listOf(UpdateSourceRegistry.OFFICIAL), explicitOfficial)
        val explicitCom = UpdateSourceRegistry.planApkDownloadRoutes(UpdateRoutePreference.GH_PROXY_COM, "", 0L, "", now)
        assertEquals(listOf(UpdateSourceRegistry.GH_PROXY_COM), explicitCom)
    }

    @Test
    fun hedgedVersionCheckSucceedsFastViaMirrorWithoutWaitingForStalledOfficialRoute() = runBlocking {
        val validJson = sampleReleaseJson("v1.4.2", 2_200_000L, "a".repeat(64))
        val transport = object : UpdateHttpTransport {
            override suspend fun getText(
                url: String,
                activeNode: UpdateSourceNode,
                acceptHeader: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int
            ): TextHttpResponse {
                return if (activeNode.isOfficial) {
                    // Simulate blocked Mainland China direct GitHub hanging for 4 seconds
                    delay(4_000L)
                    throw java.net.SocketTimeoutException("connect timed out")
                } else {
                    delay(30L)
                    TextHttpResponse(200, "application/json", validJson)
                }
            }

            override suspend fun downloadBinary(
                url: String,
                activeNode: UpdateSourceNode,
                destFile: File,
                expectedBytes: Long,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
                onProgress: (Long, Long) -> Unit
            ): Long = error("unused")
        }

        val client = MultiSourceUpdateClient(
            transport = transport,
            checkConnectTimeoutMs = 3_000,
            checkReadTimeoutMs = 4_000,
            checkOverallTimeoutMs = 6_000L,
            hedgeStaggerMs = 60L
        )

        val t0 = System.currentTimeMillis()
        val outcome = client.fetchReleasesWithFailover(
            plannedRoutes = listOf(UpdateSourceRegistry.OFFICIAL, UpdateSourceRegistry.EDGEONE_GH_PROXY, UpdateSourceRegistry.GH_PROXY_COM),
            enableHedgedRace = true
        )
        val elapsed = System.currentTimeMillis() - t0

        assertTrue("Hedged check must succeed via mirror", outcome.isSuccess)
        assertEquals(UpdateSourceRegistry.EDGEONE_GH_PROXY.id, outcome.winningNode?.id)
        assertEquals("v1.4.2", outcome.releases.first().tagName)
        assertTrue("Must NOT wait for stalled 4s official timeout; elapsed=${elapsed}ms", elapsed < 1_500L)
    }

    @Test
    fun versionCheckFallsBackToReleasesAtomWhenApiReturns403RateLimit() = runBlocking {
        val sampleSha = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
        val sampleAtom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <updated>2026-12-31T08:00:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/v1.4.2"/>
                <title>V1.4.2 稳定优化版</title>
                <content type="html">&lt;p&gt;优化镜像检测与稳定性&lt;/p&gt;&lt;p&gt;文件：my-campus-schedule-v1.4.2-release.apk&lt;/p&gt;&lt;p&gt;SHA-256: $sampleSha&lt;/p&gt;</content>
              </entry>
              <entry>
                <updated>2026-12-30T08:00:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/v1.4.0"/>
                <title>V1.4.0</title>
                <content type="html">&lt;p&gt;旧版&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()

        val transport = object : UpdateHttpTransport {
            override suspend fun getText(
                url: String,
                activeNode: UpdateSourceNode,
                acceptHeader: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int
            ): TextHttpResponse {
                return if (url.contains("api.github.com")) {
                    TextHttpResponse(403, "application/json", """{"message":"API rate limit exceeded"}""")
                } else if (url.contains("releases.atom")) {
                    TextHttpResponse(200, "application/atom+xml", sampleAtom)
                } else {
                    TextHttpResponse(404, "text/plain", "not found")
                }
            }

            override suspend fun downloadBinary(
                url: String,
                activeNode: UpdateSourceNode,
                destFile: File,
                expectedBytes: Long,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
                onProgress: (Long, Long) -> Unit
            ): Long = error("unused")
        }

        val client = MultiSourceUpdateClient(transport = transport, hedgeStaggerMs = 10L)
        val outcome = client.fetchReleasesWithFailover(
            plannedRoutes = listOf(UpdateSourceRegistry.GH_PROXY_COM),
            enableHedgedRace = false
        )

        assertTrue("Atom fallback must recover from API 403 rate limit", outcome.isSuccess)
        assertTrue(outcome.usedAtomFallback)
        val newest = GitHubReleaseParser.selectNewestStableUpdate(outcome.releases, "1.4.1")
        assertNotNull(newest)
        assertEquals("v1.4.2", newest!!.tagName)
        assertEquals("my-campus-schedule-v1.4.2-release.apk", newest.assetName)
        assertEquals(
            "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.4.2/my-campus-schedule-v1.4.2-release.apk",
            newest.downloadUrl
        )
        assertEquals(sampleSha, newest.expectedSha256)
    }

    @Test
    fun versionCheckRejectsHtmlTrapMalformedJsonStaleVersionsAndAllRouteFailures() = runBlocking {
        // Case A: First mirror returns HTTP 200 HTML landing page, second returns stale v1.4.0 JSON -> parsed cleanly, stale rejected by selector
        val staleJson = sampleReleaseJson("v1.4.0", 2_100_171L, "b".repeat(64))
        val transportA = object : UpdateHttpTransport {
            override suspend fun getText(
                url: String,
                activeNode: UpdateSourceNode,
                acceptHeader: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int
            ): TextHttpResponse {
                return if (activeNode.id == UpdateSourceRegistry.EDGEONE_GH_PROXY.id) {
                    TextHttpResponse(200, "text/html", "<html><body>Mirror Landing Page</body></html>")
                } else {
                    TextHttpResponse(200, "application/json", staleJson)
                }
            }

            override suspend fun downloadBinary(
                url: String,
                activeNode: UpdateSourceNode,
                destFile: File,
                expectedBytes: Long,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
                onProgress: (Long, Long) -> Unit
            ): Long = error("unused")
        }

        val clientA = MultiSourceUpdateClient(transport = transportA, hedgeStaggerMs = 10L)
        val outcomeA = clientA.fetchReleasesWithFailover(
            plannedRoutes = listOf(UpdateSourceRegistry.EDGEONE_GH_PROXY, UpdateSourceRegistry.GH_PROXY_COM),
            enableHedgedRace = false
        )
        assertTrue(outcomeA.isSuccess)
        assertEquals(UpdateSourceRegistry.GH_PROXY_COM.id, outcomeA.winningNode?.id)
        // Stale v1.4.0 MUST be rejected when current version is 1.4.1!
        assertNull(GitHubReleaseParser.selectNewestStableUpdate(outcomeA.releases, "1.4.1"))

        // Case B: All routes fail -> clear error summary, no uncaught exception
        val transportFail = object : UpdateHttpTransport {
            override suspend fun getText(
                url: String,
                activeNode: UpdateSourceNode,
                acceptHeader: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int
            ): TextHttpResponse = throw java.io.IOException("network unreachable")

            override suspend fun downloadBinary(
                url: String,
                activeNode: UpdateSourceNode,
                destFile: File,
                expectedBytes: Long,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
                onProgress: (Long, Long) -> Unit
            ): Long = error("unused")
        }
        val clientFail = MultiSourceUpdateClient(transport = transportFail, hedgeStaggerMs = 5L)
        val outcomeFail = clientFail.fetchReleasesWithFailover(
            plannedRoutes = listOf(UpdateSourceRegistry.EDGEONE_GH_PROXY, UpdateSourceRegistry.OFFICIAL),
            enableHedgedRace = true
        )
        assertFalse(outcomeFail.isSuccess)
        assertNotNull(outcomeFail.errorSummary)
        assertTrue(outcomeFail.errorSummary!!.contains("暂不可用"))
    }

    @Test
    fun apkDownloadFailsOverPastHtmlTrapAndTamperedSignatureToVerifiedRoute() = runBlocking {
        val goodApk = buildTempValidZipApk("good_v142")
        val tamperedApk = buildTempValidZipApk("tampered_v142")
        val tmpDest = File.createTempFile("v141_dl_failover_", ".apk.tmp")
        try {
            val goodSha = ApkVerifier.computeFileSha256(goodApk)
            val tamperedSha = ApkVerifier.computeFileSha256(tamperedApk)
            val release = GitHubReleaseInfo(
                tagName = "v1.4.2",
                versionName = "1.4.2",
                releaseTitle = "V1.4.2",
                changelog = "Test",
                publishedAt = "2026-12-31T00:00:00Z",
                htmlUrl = "https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/v1.4.2",
                assetName = "my-campus-schedule-v1.4.2-release.apk",
                downloadUrl = "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.4.2/my-campus-schedule-v1.4.2-release.apk",
                assetSizeBytes = goodApk.length(),
                expectedSha256 = goodSha,
                isPrerelease = false,
                isDraft = false
            )

            val attemptedIds = CopyOnWriteArrayList<String>()
            val transport = object : UpdateHttpTransport {
                override suspend fun getText(
                    url: String,
                    activeNode: UpdateSourceNode,
                    acceptHeader: String,
                    connectTimeoutMs: Int,
                    readTimeoutMs: Int
                ): TextHttpResponse = error("unused")

                override suspend fun downloadBinary(
                    url: String,
                    activeNode: UpdateSourceNode,
                    destFile: File,
                    expectedBytes: Long,
                    connectTimeoutMs: Int,
                    readTimeoutMs: Int,
                    onProgress: (Long, Long) -> Unit
                ): Long {
                    attemptedIds.add(activeNode.id)
                    return when (activeNode.id) {
                        // Route 1: Simulates HTML mirror trap caught by content-type/magic check
                        UpdateSourceRegistry.EDGEONE_GH_PROXY.id ->
                            throw IllegalStateException("返回了非安装包内容（text/html）")
                        // Route 2: Simulates tampered APK served by bad mirror
                        UpdateSourceRegistry.GH_PROXY_COM.id -> {
                            tamperedApk.copyTo(destFile, overwrite = true)
                            destFile.length()
                        }
                        // Route 3: Independent APK mirror serves authentic signed APK
                        UpdateSourceRegistry.GHFILE_GEEKERTAO.id -> {
                            goodApk.copyTo(destFile, overwrite = true)
                            onProgress(destFile.length(), destFile.length())
                            destFile.length()
                        }
                        else -> throw java.io.IOException("unexpected route")
                    }
                }
            }

            // Simulate strict signing-certificate anchor: ONLY authentic signer passes, NEVER SHA-256 alone!
            val trustedCert = setOf("47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311")
            val evilCert = setOf("1111111111111111111111111111111111111111111111111111111111111111")

            val client = MultiSourceUpdateClient(transport = transport)
            val outcome = client.downloadAndVerifyWithFailover(
                release = release,
                plannedRoutes = listOf(
                    UpdateSourceRegistry.EDGEONE_GH_PROXY,
                    UpdateSourceRegistry.GH_PROXY_COM,
                    UpdateSourceRegistry.GHFILE_GEEKERTAO
                ),
                tmpFile = tmpDest,
                verifyApk = { file ->
                    val actualSha = ApkVerifier.computeFileSha256(file)
                    val fileSigner = if (actualSha == goodSha) trustedCert else evilCert
                    // Even if expectedSha256 were spoofed to match tamperedSha, signing cert MUST reject it!
                    val integrity = ApkVerifier.verifyFileIntegrity(file, file.length(), actualSha)
                    if (!integrity.isValid) return@downloadAndVerifyWithFailover integrity
                    ApkVerifier.verifyPackageMetadata(
                        expectedPackageName = "com.personal.campus.schedule",
                        installedVersionCode = 11L,
                        installedSignerSha256s = trustedCert,
                        archivePackageName = "com.personal.campus.schedule",
                        archiveVersionCode = 12L,
                        archiveVersionName = "1.4.2",
                        archiveSignerSha256s = fileSigner
                    ).copy(computedSha256 = actualSha)
                },
                onRouteAttempt = { _, _, _ -> },
                onProgress = { _, _ -> }
            )

            assertTrue("Failover must recover via Route 3 after HTML trap & bad signature", outcome.isSuccess)
            assertEquals(UpdateSourceRegistry.GHFILE_GEEKERTAO.id, outcome.winningNode?.id)
            assertEquals(
                listOf(
                    UpdateSourceRegistry.EDGEONE_GH_PROXY.id,
                    UpdateSourceRegistry.GH_PROXY_COM.id,
                    UpdateSourceRegistry.GHFILE_GEEKERTAO.id
                ),
                attemptedIds
            )
            assertEquals(goodSha, outcome.verification?.computedSha256)
            assertFalse(tamperedSha == goodSha)

            // Verify HTML / magic-byte detection utilities directly
            assertTrue(UpdateSourceRegistry.isSuspiciousNonBinaryContentType("text/html; charset=utf-8"))
            assertTrue(UpdateSourceRegistry.isSuspiciousNonBinaryContentType("application/json"))
            assertFalse(UpdateSourceRegistry.isSuspiciousNonBinaryContentType("application/vnd.android.package-archive"))
            assertFalse(UpdateSourceRegistry.isSuspiciousNonBinaryContentType("application/octet-stream"))
            assertTrue(UpdateSourceRegistry.hasZipApkMagicHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00), 5))
            assertFalse(UpdateSourceRegistry.hasZipApkMagicHeader("<html>".toByteArray(), 6))
        } finally {
            goodApk.delete()
            tamperedApk.delete()
            tmpDest.delete()
        }
    }

    // =========================================================================
    // PART 2: Liquid Glass Bottom Navigation Bar 1:1 Drag Math Tests
    // =========================================================================

    @Test
    fun dragMathProvidesExactOneToOneTrackingAcrossMultipleScreenWidthsAndDensities() {
        // Test across compact (320dp @ 2x), standard (360dp @ 3x), and large (412dp @ 3.5x) screens
        val configs = listOf(
            Triple(272f * 2f, 6f * 2f, 64f * 2f),     // 320dp phone, xhdpi
            Triple(312f * 3f, 6f * 3f, 64f * 3f),     // 360dp phone, xxhdpi
            Triple(324f * 3.5f, 6f * 3.5f, 64f * 3.5f) // 412dp phone (capped at max 324dp), xxxhdpi
        )

        for ((barW, insetPx, barH) in configs) {
            val metrics = LiquidNavDragMath.computeMetrics(barW, insetPx, itemCount = 3)
            val startX = metrics.minCenterPx
            val endX = metrics.maxCenterPx
            val steps = 20
            val stepDelta = (endX - startX) / steps

            var prevLensX = LiquidNavDragMath.mapFingerXToLensCenterX(startX, metrics)
            assertEquals(startX, prevLensX, 0.001f)

            for (i in 1..steps) {
                val fingerX = startX + stepDelta * i
                val frame = LiquidNavDragMath.evaluateDragFrame(
                    fingerX = fingerX,
                    fingerY = barH * 0.5f,
                    barHeightPx = barH,
                    velocityXPxPerSec = 450f,
                    metrics = metrics,
                    previousHoverIndex = 0,
                    maxEdgePullXPx = insetPx * 1.6f,
                    maxPullYPx = insetPx * 0.5f
                )
                val actualDelta = frame.lensCenterX - prevLensX
                assertEquals(
                    "Inside [minCenter, maxCenter], droplet MUST move strictly 1:1 with finger (width=$barW, step=$i)",
                    stepDelta,
                    actualDelta,
                    0.01f
                )
                assertEquals(
                    "Capsule must stay planted (barTranslateX == 0) inside normal tab bounds so screen-space tracking stays 1:1",
                    0f,
                    frame.targetBarTranslateX,
                    0.001f
                )
                prevLensX = frame.lensCenterX
            }
            assertEquals(endX, prevLensX, 0.01f)
        }
    }

    @Test
    fun dragMathAppliesGentleRubberBandDampingOnlyPastOuterBoundaries() {
        val metrics = LiquidNavDragMath.computeMetrics(barWidthPx = 972f, horizontalInsetPx = 18f, itemCount = 3)
        val maxOvershoot = metrics.slotWidthPx * 0.14f

        // Left boundary overshoot: damped smoothly, strictly bounded, negative over-pull
        val leftNear = LiquidNavDragMath.mapFingerXToLensCenterX(metrics.minCenterPx - 40f, metrics)
        val leftFar = LiquidNavDragMath.mapFingerXToLensCenterX(metrics.minCenterPx - 500f, metrics)
        assertTrue(leftNear < metrics.minCenterPx)
        assertTrue(leftFar < leftNear)
        assertTrue("Left overshoot must be rubber-band damped < finger delta", (metrics.minCenterPx - leftFar) < 500f)
        assertTrue("Left overshoot must stay within maxOvershoot", (metrics.minCenterPx - leftFar) <= maxOvershoot + 0.01f)
        assertTrue(LiquidNavDragMath.computeBoundaryOverPull(metrics.minCenterPx - 80f, metrics) < 0f)

        // Right boundary overshoot: damped smoothly, strictly bounded, positive over-pull
        val rightNear = LiquidNavDragMath.mapFingerXToLensCenterX(metrics.maxCenterPx + 40f, metrics)
        val rightFar = LiquidNavDragMath.mapFingerXToLensCenterX(metrics.maxCenterPx + 500f, metrics)
        assertTrue(rightNear > metrics.maxCenterPx)
        assertTrue(rightFar > rightNear)
        assertTrue("Right overshoot must be rubber-band damped < finger delta", (rightFar - metrics.maxCenterPx) < 500f)
        assertTrue("Right overshoot must stay within maxOvershoot", (rightFar - metrics.maxCenterPx) <= maxOvershoot + 0.01f)
        assertTrue(LiquidNavDragMath.computeBoundaryOverPull(metrics.maxCenterPx + 80f, metrics) > 0f)
    }

    @Test
    fun dragMathHandlesRapidReversalFlickSnappingTapAndGestureCancellation() {
        val metrics = LiquidNavDragMath.computeMetrics(barWidthPx = 972f, horizontalInsetPx = 18f, itemCount = 3)
        val c0 = LiquidNavDragMath.tabCenterFor(0, metrics)
        val c1 = LiquidNavDragMath.tabCenterFor(1, metrics)
        val c2 = LiquidNavDragMath.tabCenterFor(2, metrics)

        // Drag forward 0 -> 2, then reverse cleanly back to 0
        var hovered = 0
        hovered = LiquidNavDragMath.computeHoveredIndex(c1, metrics, hovered)
        assertEquals(1, hovered)
        hovered = LiquidNavDragMath.computeHoveredIndex(c2, metrics, hovered)
        assertEquals(2, hovered)
        hovered = LiquidNavDragMath.computeHoveredIndex(c1, metrics, hovered)
        assertEquals(1, hovered)
        hovered = LiquidNavDragMath.computeHoveredIndex(c0, metrics, hovered)
        assertEquals(0, hovered)

        // Release at center of tab 2 with zero velocity -> snaps to tab 2
        assertEquals(
            2,
            LiquidNavDragMath.resolveSnapTargetIndex(
                lensCenterX = c2,
                releaseVelocityXPxPerSec = 0f,
                metrics = metrics,
                hoveredIndex = 2,
                fallbackSelectedIndex = 0,
                committed = true,
                wasDragged = true
            )
        )

        // Quick rightward flick slightly before the tab 0|1 seam snaps forward to tab 1
        val nearSeam01 = metrics.insetPx + metrics.slotWidthPx - 12f
        assertEquals(
            1,
            LiquidNavDragMath.resolveSnapTargetIndex(
                lensCenterX = nearSeam01,
                releaseVelocityXPxPerSec = 1_500f,
                metrics = metrics,
                hoveredIndex = 0,
                fallbackSelectedIndex = 0,
                committed = true,
                wasDragged = true
            )
        )

        // Pure tap on tab 2 (wasDragged = false) commits tab 2 directly
        assertEquals(
            2,
            LiquidNavDragMath.resolveSnapTargetIndex(
                lensCenterX = c0,
                releaseVelocityXPxPerSec = 0f,
                metrics = metrics,
                hoveredIndex = 2,
                fallbackSelectedIndex = 0,
                committed = true,
                wasDragged = false
            )
        )

        // Gesture cancellation MUST revert to fallbackSelectedIndex (never commits unintended tab!)
        assertEquals(
            0,
            LiquidNavDragMath.resolveSnapTargetIndex(
                lensCenterX = c2,
                releaseVelocityXPxPerSec = 800f,
                metrics = metrics,
                hoveredIndex = 2,
                fallbackSelectedIndex = 0,
                committed = false,
                wasDragged = true
            )
        )

        // Droplet visual left clamping stays strictly centered inside [minCenter, maxCenter]
        val lensW = metrics.slotWidthPx * 0.86f
        val leftAtCenter1 = LiquidNavDragMath.computeDropletLeftPx(c1, lensW, metrics.widthPx, edgeMarginPx = 9f)
        assertEquals(c1 - lensW * 0.5f, leftAtCenter1, 0.01f)
        assertTrue(abs((leftAtCenter1 + lensW * 0.5f) - c1) < 0.01f)
    }

    // ---- Helpers ----

    private fun sampleReleaseJson(tag: String, sizeBytes: Long, sha256: String): String = """
        {
          "tag_name": "$tag",
          "name": "我的课表 $tag",
          "draft": false,
          "prerelease": false,
          "published_at": "2026-12-31T08:00:00Z",
          "html_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/$tag",
          "body": "多源更新测试版\nSHA-256: $sha256",
          "assets": [
            {
              "name": "my-campus-schedule-$tag-release.apk",
              "size": $sizeBytes,
              "state": "uploaded",
              "digest": "sha256:$sha256",
              "browser_download_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/$tag/my-campus-schedule-$tag-release.apk"
            }
          ]
        }
    """.trimIndent()

    private fun buildTempValidZipApk(prefix: String): File {
        val f = File.createTempFile(prefix, ".apk")
        ZipOutputStream(FileOutputStream(f)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write("manifest-$prefix".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("dex-$prefix".toByteArray())
            zos.closeEntry()
        }
        return f
    }
}
