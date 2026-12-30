package com.personal.campus.schedule

import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.PostAuthProbeAction
import com.personal.campus.schedule.data.update.ApkVerifier
import com.personal.campus.schedule.data.update.GitHubReleaseParser
import com.personal.campus.schedule.data.update.SemanticVersion
import com.personal.campus.schedule.reminder.NotificationCategory
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V121UpdatesBannersAndFirstLoginTest {

    // ---- 1. P0 First-Login Post-Auth Session Recovery & Loop/Dedup Guards ----

    @Test
    fun postAuthProbeFailureRetriesSteppedAndReloadsJwxtBeforeFallback() {
        // Retry 0 right after login on /admin -> stepped retry (600ms), NEVER bounce back to portal
        val r0 = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = 0,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = 0,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.RETRY_PROBE, r0.action)
        assertEquals(600L, r0.delayMs)

        // Retry 1 -> stepped retry (1200ms)
        val r1 = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = 1,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = 0,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.RETRY_PROBE, r1.action)
        assertEquals(1200L, r1.delayMs)

        // Retry 2 with no reload yet -> single controlled reload of JWXT_ADMIN_URL to settle cookies
        val r2 = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = 2,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = 0,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.RELOAD_JWXT_ADMIN, r2.action)

        // If parked on caslogin/ticket URL immediately after login -> reload JWXT admin entry once
        val rCas = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = 0,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = 0,
            currentUrl = "https://tls.ccsut.cn/admin/caslogin?ticket=ST-123"
        )
        assertEquals(PostAuthProbeAction.RELOAD_JWXT_ADMIN, rCas.action)

        // Retry 3 after reload already attempted -> stepped retry (2500ms)
        val r3 = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = 3,
            postAuthAdminReloadCount = 1,
            totalAutoRedirects = 1,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.RETRY_PROBE, r3.action)
        assertEquals(2500L, r3.delayMs)

        // Exhausted bounded retries -> fallback cleanly to manual assist (preserving cookies!)
        val rExhausted = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = JwxtSyncStateMachine.MAX_SESSION_PROBE_RETRIES,
            postAuthAdminReloadCount = 1,
            totalAutoRedirects = 1,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.FALLBACK_MANUAL_ASSIST, rExhausted.action)

        // Global redirect budget reached -> immediately block infinite loop
        val rBudget = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = true,
            httpCode = 401,
            retryCount = 0,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = JwxtSyncStateMachine.MAX_AUTO_REDIRECT_BUDGET,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.FALLBACK_MANUAL_ASSIST, rBudget.action)
    }

    @Test
    fun coldStartUnauthenticatedRedirectsToPortalAndRetriesAbortedFetchOnce() {
        val abortRetry = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = false,
            httpCode = -1,
            retryCount = 0,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = 0,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.RETRY_PROBE, abortRetry.action)

        val cold401 = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
            hasVisitedAuthLogin = false,
            httpCode = 401,
            retryCount = 0,
            postAuthAdminReloadCount = 0,
            totalAutoRedirects = 0,
            currentUrl = "https://tls.ccsut.cn/admin"
        )
        assertEquals(PostAuthProbeAction.REDIRECT_TO_PORTAL_AUTH, cold401.action)
    }

    @Test
    fun gatewayPostAuthLandingAndCasHandoffClassificationWorkAccurately() {
        assertTrue(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/portal/shortcut.html"))
        assertTrue(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/portal/#!/service_center"))
        assertFalse(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/passport/v1/public/casLogin"))
        assertFalse(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/controller/v1/public/verify"))
        assertFalse(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://auth.ccsut.cn/backstage/cas/login"))

        assertTrue(JwxtSyncStateMachine.isCasHandoffUrl("https://tls.ccsut.cn/admin/caslogin?ticket=ST-abc"))
        assertTrue(JwxtSyncStateMachine.isCasHandoffUrl("https://tls.ccsut.cn/admin?ticket=ST-abc"))
        assertFalse(JwxtSyncStateMachine.isCasHandoffUrl("https://tls.ccsut.cn/admin?sfjrxk=1"))
    }

    @Test
    fun duplicateDownloadTriggerGuardSuppressesConcurrentAndRapidRepeats() {
        val fp = "https://tls.ccsut.cn/report/export|timetable.xlsx|12345"
        // First trigger accepted
        assertTrue(JwxtSyncStateMachine.shouldAcceptDownloadTrigger(false, 0L, 1_000L, null, fp))
        // In-flight duplicate blocked
        assertFalse(JwxtSyncStateMachine.shouldAcceptDownloadTrigger(true, 1_000L, 1_500L, fp, fp))
        // Rapid duplicate within 10s dedup window blocked even after completion
        assertFalse(JwxtSyncStateMachine.shouldAcceptDownloadTrigger(false, 1_000L, 5_000L, fp, fp))
        // After 10s window expires, fresh download allowed
        assertTrue(JwxtSyncStateMachine.shouldAcceptDownloadTrigger(false, 1_000L, 12_000L, fp, fp))
    }

    // ---- 2. Heads-Up Banner Notification Channel Profile Resolution ----

    @Test
    fun notificationChannelIdsEncodeIndependentBannerSoundVibrationAndMapLegacyKeys() {
        assertEquals(
            NotificationCategory.PRE_CLASS,
            ReminderNotificationHelper.categoryFromLegacyOrKey(ReminderNotificationHelper.CHANNEL_PRE_CLASS)
        )
        assertEquals(
            NotificationCategory.NEXT_DAY,
            ReminderNotificationHelper.categoryFromLegacyOrKey(ReminderNotificationHelper.CHANNEL_NEXT_DAY)
        )
        assertEquals(
            NotificationCategory.FESTIVAL,
            ReminderNotificationHelper.categoryFromLegacyOrKey(ReminderNotificationHelper.CHANNEL_FESTIVAL)
        )
        assertEquals(
            NotificationCategory.PERSONAL_EVENT,
            ReminderNotificationHelper.categoryFromLegacyOrKey(ReminderNotificationHelper.CHANNEL_PERSONAL_EVENT)
        )
        assertEquals(
            NotificationCategory.APP_UPDATE,
            ReminderNotificationHelper.categoryFromLegacyOrKey(ReminderNotificationHelper.CHANNEL_APP_UPDATE)
        )

        val bannerFull = ReminderNotificationHelper.resolveChannelId(
            NotificationCategory.NEXT_DAY, bannerEnabled = true, soundEnabled = true, vibrationEnabled = true
        )
        val bannerSilent = ReminderNotificationHelper.resolveChannelId(
            NotificationCategory.NEXT_DAY, bannerEnabled = true, soundEnabled = false, vibrationEnabled = true
        )
        val noBanner = ReminderNotificationHelper.resolveChannelId(
            NotificationCategory.NEXT_DAY, bannerEnabled = false, soundEnabled = false, vibrationEnabled = false
        )

        assertEquals("v2_next_day_b1_s1_v1", bannerFull)
        assertEquals("v2_next_day_b1_s0_v1", bannerSilent)
        assertEquals("v2_next_day_b0_s0_v0", noBanner)
        assertNotEquals(bannerFull, bannerSilent)
        assertNotEquals(bannerFull, noBanner)
        assertTrue(ReminderNotificationHelper.LEGACY_CHANNEL_IDS.contains("channel_next_day"))
        assertTrue(ReminderNotificationHelper.LEGACY_CHANNEL_IDS.contains("channel_festival"))
    }

    // ---- 3. GitHub Releases Parser, SemanticVersion & APK Verifier ----

    @Test
    fun semanticVersionComparesStablePreReleaseAndDebugSuffixAccurately() {
        val v120 = SemanticVersion.parse("v1.2.0")!!
        val v121 = SemanticVersion.parse("1.2.1")!!
        val v121Debug = SemanticVersion.parse("1.2.1-debug")!!
        val v121Rc = SemanticVersion.parse("v1.2.1-rc1")!!
        val v122 = SemanticVersion.parse("v1.2.2")!!

        assertTrue(v121 > v120)
        assertEquals(0, v121.compareTo(v121Debug))
        assertFalse(v121Debug.isPreRelease)
        assertTrue(v121Rc.isPreRelease)
        assertTrue(v121 > v121Rc)
        assertTrue(v122 > v121)
        assertNull(SemanticVersion.parse("not-a-version"))
    }

    @Test
    fun githubReleaseParserParsesRealPayloadExtractsSha256AndFiltersPrereleaseDraft() {
        val sampleArrayJson = """
            [
              {
                "tag_name": "v1.3.0-beta1",
                "name": "V1.3.0 Beta",
                "draft": false,
                "prerelease": true,
                "published_at": "2026-12-31T08:00:00Z",
                "html_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/v1.3.0-beta1",
                "body": "Pre-release preview",
                "assets": [
                  {
                    "name": "my-campus-schedule-v1.3.0-beta1-release.apk",
                    "size": 2100000,
                    "state": "uploaded",
                    "browser_download_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.3.0-beta1/my-campus-schedule-v1.3.0-beta1-release.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.2.2",
                "name": "V1.2.2 稳定优化版",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-30T10:00:00Z",
                "html_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/v1.2.2",
                "body": "## 更新内容\n- 顶部横幅提醒优化\n- 修复首次登录自动同步",
                "assets": [
                  {
                    "name": "checksums.txt",
                    "size": 128,
                    "state": "uploaded",
                    "browser_download_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.2.2/checksums.txt"
                  },
                  {
                    "name": "my-campus-schedule-v1.2.2-release.apk",
                    "size": 2054321,
                    "state": "uploaded",
                    "digest": "sha256:7eaf693132467d4643a0290d109b2e7422ca3f18b3f6fe9fe693893d136cd6c4",
                    "browser_download_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.2.2/my-campus-schedule-v1.2.2-release.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.2.3",
                "name": "Draft Release",
                "draft": true,
                "prerelease": false,
                "assets": [
                  {
                    "name": "my-campus-schedule-v1.2.3-release.apk",
                    "size": 2060000,
                    "state": "uploaded",
                    "browser_download_url": "https://github.com/djjd7512-debug/my-campus-schedule/releases/download/v1.2.3/my-campus-schedule-v1.2.3-release.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val parsed = GitHubReleaseParser.parseReleaseList(sampleArrayJson)
        assertEquals(3, parsed.size)

        // Must ignore draft v1.2.3 and prerelease v1.3.0-beta1, returning stable v1.2.2
        val chosen = GitHubReleaseParser.selectNewestStableUpdate(
            releases = parsed,
            currentVersionName = "1.2.1",
            skippedTag = "",
            ignoreSkipped = false
        )
        assertNotNull(chosen)
        assertEquals("v1.2.2", chosen!!.tagName)
        assertEquals("1.2.2", chosen.versionName)
        assertEquals("my-campus-schedule-v1.2.2-release.apk", chosen.assetName)
        assertEquals(2054321L, chosen.assetSizeBytes)
        assertEquals("7eaf693132467d4643a0290d109b2e7422ca3f18b3f6fe9fe693893d136cd6c4", chosen.expectedSha256)
        assertTrue(chosen.changelog.contains("顶部横幅提醒优化"))

        // Skipped version must be suppressed on auto-check, but returned on manual check
        val skippedAuto = GitHubReleaseParser.selectNewestStableUpdate(
            releases = parsed,
            currentVersionName = "1.2.1",
            skippedTag = "v1.2.2",
            ignoreSkipped = false
        )
        assertNull(skippedAuto)

        val skippedManual = GitHubReleaseParser.selectNewestStableUpdate(
            releases = parsed,
            currentVersionName = "1.2.1",
            skippedTag = "v1.2.2",
            ignoreSkipped = true
        )
        assertEquals("v1.2.2", skippedManual?.tagName)

        // Already up-to-date when on v1.2.2
        val upToDate = GitHubReleaseParser.selectNewestStableUpdate(
            releases = parsed,
            currentVersionName = "1.2.2"
        )
        assertNull(upToDate)
    }

    @Test
    fun apkVerifierValidatesIntegritySha256PackageNameVersionCodeAndSignature() {
        val tempApk = File.createTempFile("v121_test_valid_", ".apk")
        val tempNotApk = File.createTempFile("v121_test_bad_", ".apk")
        try {
            ZipOutputStream(FileOutputStream(tempApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write("fake-manifest-bytes".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write("fake-dex-bytes".toByteArray())
                zos.closeEntry()
            }
            tempNotApk.writeText("<html>404 Not Found</html>")

            val actualSha = ApkVerifier.computeFileSha256(tempApk)
            assertEquals(64, actualSha.length)

            // Valid integrity + size + SHA-256 passes
            val ok = ApkVerifier.verifyFileIntegrity(tempApk, tempApk.length(), actualSha)
            assertTrue("Expected valid APK integrity: ${ok.errorMessage}", ok.isValid)

            // Wrong SHA-256 rejected
            val badSha = ApkVerifier.verifyFileIntegrity(tempApk, tempApk.length(), "0".repeat(64))
            assertFalse(badSha.isValid)
            assertTrue(badSha.errorMessage!!.contains("SHA-256"))

            // Size mismatch rejected
            val badSize = ApkVerifier.verifyFileIntegrity(tempApk, tempApk.length() + 100L, actualSha)
            assertFalse(badSize.isValid)

            // Non-ZIP HTML error file rejected
            val badZip = ApkVerifier.verifyFileIntegrity(tempNotApk, tempNotApk.length(), null)
            assertFalse(badZip.isValid)

            // Metadata check: valid upgrade passes
            val cert = setOf("47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311")
            val metaOk = ApkVerifier.verifyPackageMetadata(
                expectedPackageName = "com.personal.campus.schedule",
                installedVersionCode = 7L,
                installedSignerSha256s = cert,
                archivePackageName = "com.personal.campus.schedule",
                archiveVersionCode = 8L,
                archiveVersionName = "1.2.1",
                archiveSignerSha256s = cert
            )
            assertTrue(metaOk.isValid)

            // Wrong package name rejected
            val wrongPkg = ApkVerifier.verifyPackageMetadata(
                expectedPackageName = "com.personal.campus.schedule",
                installedVersionCode = 7L,
                installedSignerSha256s = cert,
                archivePackageName = "com.evil.fake.schedule",
                archiveVersionCode = 8L,
                archiveVersionName = "1.2.1",
                archiveSignerSha256s = cert
            )
            assertFalse(wrongPkg.isValid)

            // Downgrade or same version rejected
            val downgrade = ApkVerifier.verifyPackageMetadata(
                expectedPackageName = "com.personal.campus.schedule",
                installedVersionCode = 8L,
                installedSignerSha256s = cert,
                archivePackageName = "com.personal.campus.schedule",
                archiveVersionCode = 8L,
                archiveVersionName = "1.2.1",
                archiveSignerSha256s = cert
            )
            assertFalse(downgrade.isValid)

            // Mismatched signing certificate rejected (protects Room DB & prevents tampering!)
            val wrongCert = ApkVerifier.verifyPackageMetadata(
                expectedPackageName = "com.personal.campus.schedule",
                installedVersionCode = 7L,
                installedSignerSha256s = cert,
                archivePackageName = "com.personal.campus.schedule",
                archiveVersionCode = 8L,
                archiveVersionName = "1.2.1",
                archiveSignerSha256s = setOf("ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff")
            )
            assertFalse(wrongCert.isValid)
        } finally {
            tempApk.delete()
            tempNotApk.delete()
        }
    }
}
