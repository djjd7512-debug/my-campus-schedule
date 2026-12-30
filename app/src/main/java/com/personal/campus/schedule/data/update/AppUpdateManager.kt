package com.personal.campus.schedule.data.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.personal.campus.schedule.BuildConfig
import com.personal.campus.schedule.data.preferences.AppPreferences
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class InstallLaunchStatus {
    LAUNCHED_INSTALLER,
    NEEDS_UNKNOWN_SOURCES_PERMISSION,
    APK_MISSING_OR_INVALID
}

/**
 * Manages public GitHub Releases update checking (zero embedded tokens),
 * 6-hour periodic WorkManager scheduling, Wi-Fi-aware auto-downloading,
 * strict APK integrity/signature verification, and user-confirmed installation.
 */
class AppUpdateManager(
    private val appContext: Context,
    private val preferences: AppPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checkInFlight = AtomicBoolean(false)
    private var downloadJob: Job? = null

    private val _uiState = MutableStateFlow(
        AppUpdateUiState(currentVersionName = BuildConfig.VERSION_NAME)
    )
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    companion object {
        private const val PERIODIC_UPDATE_WORK_NAME = "campus_schedule_github_update_check"
        private const val UPDATE_CACHE_SUBDIR = "updates"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_APK_BYTES = 80L * 1024L * 1024L
        private const val MAX_REDIRECTS = 5
    }

    fun getUpdatesDir(): File = File(appContext.cacheDir, UPDATE_CACHE_SUBDIR).apply { mkdirs() }

    fun scheduleOrCancelPeriodicCheckAsync() {
        scope.launch {
            val settings = preferences.getSnapshot()
            syncPeriodicWorker(settings.autoCheckUpdatesEnabled)
        }
    }

    fun syncPeriodicWorker(enabled: Boolean) {
        val wm = WorkManager.getInstance(appContext)
        if (!enabled) {
            wm.cancelUniqueWork(PERIODIC_UPDATE_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC_UPDATE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    /**
     * Non-blocking startup check (delayed slightly so cold UI renders first).
     * Never blocks or disturbs offline startup.
     */
    fun triggerStartupCheckIfEnabled() {
        scope.launch {
            cleanupObsoleteApks()
            val settings = preferences.getSnapshot()
            syncPeriodicWorker(settings.autoCheckUpdatesEnabled)
            if (!settings.autoCheckUpdatesEnabled) return@launch
            delay(1_500L)
            checkForUpdatesSuspend(manual = false, showDialogOnNew = true)
        }
    }

    fun checkForUpdatesManually() {
        scope.launch {
            checkForUpdatesSuspend(manual = true, showDialogOnNew = true)
        }
    }

    /**
     * Checks public GitHub Releases (`latest` + fallback list) with zero auth token.
     * Safe under offline / timeout / rate-limit conditions.
     */
    suspend fun checkForUpdatesSuspend(
        manual: Boolean,
        showDialogOnNew: Boolean
    ): GitHubReleaseInfo? {
        if (!checkInFlight.compareAndSet(false, true)) {
            return _uiState.value.availableRelease
        }
        val settings = preferences.getSnapshot()
        if (manual) {
            _uiState.update {
                it.copy(
                    phase = UpdatePhase.CHECKING,
                    statusMessage = "正在从 GitHub Releases 检查最新稳定版本…",
                    errorMessage = null
                )
            }
        }
        return try {
            val releases = fetchPublicGitHubReleases()
            val nowMs = System.currentTimeMillis()
            preferences.setLastUpdateCheckEpochMs(nowMs)

            val newest = GitHubReleaseParser.selectNewestStableUpdate(
                releases = releases,
                currentVersionName = BuildConfig.VERSION_NAME,
                skippedTag = settings.skippedUpdateTag,
                ignoreSkipped = manual
            )

            if (newest == null) {
                cleanupObsoleteApks()
                _uiState.update {
                    it.copy(
                        phase = if (manual) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE,
                        availableRelease = null,
                        verifiedApkPath = null,
                        statusMessage = if (manual) "当前已是最新稳定版本（v${BuildConfig.VERSION_NAME}）" else null,
                        errorMessage = null,
                        lastCheckedEpochMs = nowMs
                    )
                }
                null
            } else {
                // Check if this exact release APK is already downloaded & verified on disk
                val cachedApk = targetApkFile(newest.tagName)
                val cachedVerify = if (cachedApk.exists()) {
                    ApkVerifier.verifyApkForInstall(
                        context = appContext,
                        apkFile = cachedApk,
                        expectedSizeBytes = newest.assetSizeBytes,
                        expectedSha256 = newest.expectedSha256
                    )
                } else null

                val alreadyVerified = cachedVerify?.isValid == true
                _uiState.update {
                    it.copy(
                        phase = if (alreadyVerified) UpdatePhase.READY_TO_INSTALL else UpdatePhase.UPDATE_AVAILABLE,
                        availableRelease = newest,
                        downloadedBytes = if (alreadyVerified) cachedApk.length() else 0L,
                        totalBytes = newest.assetSizeBytes,
                        verifiedApkPath = if (alreadyVerified) cachedApk.absolutePath else null,
                        verifiedSha256 = cachedVerify?.computedSha256,
                        statusMessage = if (alreadyVerified) {
                            "安装包已就绪并通过完整性与签名校验，点击确认安装"
                        } else {
                            "发现新稳定版本 ${newest.tagName}"
                        },
                        errorMessage = null,
                        showDialog = showDialogOnNew || it.showDialog,
                        requiresInstallPermission = !canRequestPackageInstalls(),
                        lastCheckedEpochMs = nowMs,
                        isAutoDownloading = false
                    )
                }

                // Post heads-up system banner notification (deduped per version tag)
                if (!manual || settings.lastNotifiedUpdateTag != newest.tagName) {
                    val posted = ReminderNotificationHelper.postAppUpdateBanner(
                        context = appContext,
                        settings = settings,
                        versionTag = newest.tagName,
                        releaseTitle = newest.releaseTitle,
                        changelogSnippet = newest.conciseSummarySnippet()
                    )
                    if (posted) {
                        preferences.setLastNotifiedUpdateTag(newest.tagName)
                    }
                }

                // Auto-download in background ONLY if not already verified and Wi-Fi policy allows
                if (!alreadyVerified && shouldAutoDownloadNow(settings.wifiOnlyAutoDownload)) {
                    startDownloadAndVerify(newest, userInitiated = false)
                }
                newest
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val friendly = when {
                t.message?.contains("403") == true -> "GitHub API 访问频率受限，请稍后再试"
                t.message?.contains("404") == true -> "暂未获取到公开正式发布版本"
                else -> "网络暂不可用，检查更新失败（不影响日常离线使用）"
            }
            if (manual) {
                _uiState.update {
                    it.copy(
                        phase = UpdatePhase.ERROR,
                        errorMessage = friendly,
                        statusMessage = null
                    )
                }
            }
            null
        } finally {
            checkInFlight.set(false)
        }
    }

    fun startDownloadAndVerify(release: GitHubReleaseInfo, userInitiated: Boolean = true) {
        // Avoid duplicate concurrent download for the same release
        if (downloadJob?.isActive == true && _uiState.value.availableRelease?.tagName == release.tagName) {
            if (userInitiated) {
                _uiState.update { it.copy(showDialog = true) }
            }
            return
        }

        val cached = targetApkFile(release.tagName)
        if (cached.exists()) {
            val verify = ApkVerifier.verifyApkForInstall(
                context = appContext,
                apkFile = cached,
                expectedSizeBytes = release.assetSizeBytes,
                expectedSha256 = release.expectedSha256
            )
            if (verify.isValid) {
                _uiState.update {
                    it.copy(
                        phase = UpdatePhase.READY_TO_INSTALL,
                        availableRelease = release,
                        downloadedBytes = cached.length(),
                        totalBytes = release.assetSizeBytes.coerceAtLeast(cached.length()),
                        verifiedApkPath = cached.absolutePath,
                        verifiedSha256 = verify.computedSha256,
                        statusMessage = "已通过完整性、包名、版本号与签名校验，等待您确认安装",
                        errorMessage = null,
                        showDialog = if (userInitiated) true else it.showDialog,
                        requiresInstallPermission = !canRequestPackageInstalls(),
                        isAutoDownloading = false
                    )
                }
                return
            } else {
                cached.delete()
            }
        }

        downloadJob?.cancel()
        downloadJob = scope.launch {
            val tmpFile = File(getUpdatesDir(), "${safeFileToken(release.tagName)}.apk.tmp")
            val finalFile = targetApkFile(release.tagName)
            _uiState.update {
                it.copy(
                    phase = UpdatePhase.DOWNLOADING,
                    availableRelease = release,
                    downloadedBytes = 0L,
                    totalBytes = release.assetSizeBytes,
                    verifiedApkPath = null,
                    verifiedSha256 = null,
                    statusMessage = if (userInitiated) "正在下载 ${release.tagName} 安装包…" else "Wi-Fi 环境下正在后台下载新版本…",
                    errorMessage = null,
                    showDialog = if (userInitiated) true else it.showDialog,
                    isAutoDownloading = !userInitiated
                )
            }

            try {
                downloadHttpsFileWithProgress(
                    urlStr = release.downloadUrl,
                    destFile = tmpFile,
                    expectedBytes = release.assetSizeBytes
                ) { downloaded, total ->
                    _uiState.update {
                        it.copy(
                            downloadedBytes = downloaded,
                            totalBytes = if (total > 0L) total else release.assetSizeBytes
                        )
                    }
                }

                _uiState.update {
                    it.copy(
                        phase = UpdatePhase.VERIFYING,
                        statusMessage = "正在校验 APK 完整性、包名、版本号与数字签名…"
                    )
                }

                val verification = ApkVerifier.verifyApkForInstall(
                    context = appContext,
                    apkFile = tmpFile,
                    expectedSizeBytes = release.assetSizeBytes,
                    expectedSha256 = release.expectedSha256
                )
                if (!verification.isValid) {
                    tmpFile.delete()
                    _uiState.update {
                        it.copy(
                            phase = UpdatePhase.ERROR,
                            errorMessage = verification.errorMessage ?: "APK 安全校验未通过，已自动删除异常文件",
                            statusMessage = null,
                            isAutoDownloading = false
                        )
                    }
                    return@launch
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.copyTo(finalFile, overwrite = true)
                    tmpFile.delete()
                }
                cleanupObsoleteApks(keepFileName = finalFile.name)

                _uiState.update {
                    it.copy(
                        phase = UpdatePhase.READY_TO_INSTALL,
                        availableRelease = release,
                        downloadedBytes = finalFile.length(),
                        totalBytes = release.assetSizeBytes.coerceAtLeast(finalFile.length()),
                        verifiedApkPath = finalFile.absolutePath,
                        verifiedSha256 = verification.computedSha256,
                        statusMessage = "校验通过（包名、版本号与数字签名一致），请点击确认安装",
                        errorMessage = null,
                        requiresInstallPermission = !canRequestPackageInstalls(),
                        isAutoDownloading = false
                    )
                }
            } catch (ce: CancellationException) {
                tmpFile.delete()
                _uiState.update {
                    it.copy(
                        phase = UpdatePhase.UPDATE_AVAILABLE,
                        downloadedBytes = 0L,
                        statusMessage = "已取消下载",
                        isAutoDownloading = false
                    )
                }
                throw ce
            } catch (t: Throwable) {
                tmpFile.delete()
                _uiState.update {
                    it.copy(
                        phase = if (userInitiated) UpdatePhase.ERROR else UpdatePhase.UPDATE_AVAILABLE,
                        errorMessage = if (userInitiated) "下载失败：${t.message ?: "网络连接中断"}" else null,
                        statusMessage = if (userInitiated) null else "发现新稳定版本 ${release.tagName}",
                        isAutoDownloading = false
                    )
                }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun refreshInstallPermissionState() {
        _uiState.update { it.copy(requiresInstallPermission = !canRequestPackageInstalls()) }
    }

    fun buildUnknownSourcesSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Re-verifies the downloaded APK and launches Android's native PackageInstaller so the user
     * ALWAYS confirms installation explicitly. Never installs silently.
     */
    fun launchVerifiedInstaller(context: Context): InstallLaunchStatus {
        val current = _uiState.value
        val apkPath = current.verifiedApkPath
        val release = current.availableRelease
        if (apkPath.isNullOrBlank() || release == null) {
            return InstallLaunchStatus.APK_MISSING_OR_INVALID
        }
        val file = File(apkPath)
        val recheck = ApkVerifier.verifyApkForInstall(
            context = appContext,
            apkFile = file,
            expectedSizeBytes = release.assetSizeBytes,
            expectedSha256 = release.expectedSha256
        )
        if (!recheck.isValid) {
            file.delete()
            _uiState.update {
                it.copy(
                    phase = UpdatePhase.ERROR,
                    verifiedApkPath = null,
                    errorMessage = recheck.errorMessage ?: "安装前二次校验未通过，请重新下载"
                )
            }
            return InstallLaunchStatus.APK_MISSING_OR_INVALID
        }

        if (!canRequestPackageInstalls()) {
            _uiState.update { it.copy(requiresInstallPermission = true) }
            return InstallLaunchStatus.NEEDS_UNKNOWN_SOURCES_PERMISSION
        }

        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return InstallLaunchStatus.LAUNCHED_INSTALLER
    }

    fun dismissDialogForLater() {
        _uiState.update { it.copy(showDialog = false) }
    }

    fun openDialogIfAvailableOrCheck() {
        val current = _uiState.value
        if (current.availableRelease != null) {
            _uiState.update {
                it.copy(
                    showDialog = true,
                    requiresInstallPermission = !canRequestPackageInstalls()
                )
            }
        } else {
            checkForUpdatesManually()
        }
    }

    fun skipCurrentRelease() {
        val tag = _uiState.value.availableRelease?.tagName ?: return
        cancelDownload()
        scope.launch {
            preferences.setSkippedUpdateTag(tag)
            cleanupObsoleteApks()
        }
        _uiState.update {
            it.copy(
                showDialog = false,
                phase = UpdatePhase.IDLE,
                availableRelease = null,
                verifiedApkPath = null,
                statusMessage = "已跳过版本 $tag（可随时在设置页手动检查更新）",
                errorMessage = null
            )
        }
    }

    fun clearFeedbackMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun isOnUnmeteredWifi(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun shouldAutoDownloadNow(wifiOnly: Boolean): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return if (wifiOnly) {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } else {
            true
        }
    }

    private fun targetApkFile(tagName: String): File {
        return File(getUpdatesDir(), "my-campus-schedule-${safeFileToken(tagName)}.apk")
    }

    private fun safeFileToken(raw: String): String =
        raw.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "update" }

    fun cleanupObsoleteApks(keepFileName: String? = null) {
        val dir = getUpdatesDir()
        dir.listFiles()?.forEach { f ->
            if (keepFileName == null || f.name != keepFileName) {
                runCatching { f.delete() }
            }
        }
    }

    private fun fetchPublicGitHubReleases(): List<GitHubReleaseInfo> {
        // Prefer /releases/latest (single lightweight response); fall back to /releases?per_page=10
        val latestBody = runCatching { httpGetUtf8(GitHubReleaseParser.LATEST_RELEASE_API_URL) }.getOrNull()
        val latestSingle = latestBody?.let { GitHubReleaseParser.parseSingleRelease(it) }
        if (latestSingle != null && !latestSingle.isDraft && !latestSingle.isPrerelease) {
            return listOf(latestSingle)
        }
        val listBody = httpGetUtf8(GitHubReleaseParser.RELEASES_LIST_API_URL)
        return GitHubReleaseParser.parseReleaseList(listBody)
    }

    private fun httpGetUtf8(urlStr: String): String {
        require(urlStr.startsWith("https://", ignoreCase = true)) { "仅允许 HTTPS 请求" }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "MyCampusSchedule/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API HTTP $code")
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadHttpsFileWithProgress(
        urlStr: String,
        destFile: File,
        expectedBytes: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        var currentUrl = urlStr
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (true) {
                require(currentUrl.startsWith("https://", ignoreCase = true)) {
                    "仅允许通过 HTTPS 下载安装包"
                }
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "MyCampusSchedule/${BuildConfig.VERSION_NAME}")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                        throw IllegalStateException("下载重定向次数过多")
                    }
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    c.disconnect()
                    throw IllegalStateException("服务器返回 HTTP $code")
                }
                conn = c
                break
            }

            val activeConn = conn!!
            val contentLen = activeConn.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
            if (contentLen > MAX_APK_BYTES) {
                throw IllegalStateException("安装包体积超出安全限制")
            }

            destFile.parentFile?.mkdirs()
            var downloaded = 0L
            var lastReportedAt = 0L
            activeConn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        if (!isActive) throw CancellationException("Download cancelled")
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalStateException("安装包体积超出安全限制")
                        }
                        output.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastReportedAt >= 120L || (contentLen > 0L && downloaded >= contentLen)) {
                            lastReportedAt = now
                            onProgress(downloaded, contentLen)
                        }
                    }
                    output.flush()
                }
            }
            onProgress(downloaded, if (contentLen > 0L) contentLen else downloaded)
        } finally {
            conn?.disconnect()
        }
    }
}
