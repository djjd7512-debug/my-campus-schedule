package com.personal.campus.schedule.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

data class ApkVerificationResult(
    val isValid: Boolean,
    val computedSha256: String? = null,
    val archivePackageName: String? = null,
    val archiveVersionName: String? = null,
    val archiveVersionCode: Long = -1L,
    val errorMessage: String? = null
)

/**
 * Verifies downloaded update APKs before invoking Android PackageInstaller:
 * 1) File existence, non-empty size, and exact byte-length match with GitHub release asset
 * 2) Valid ZIP/APK container containing AndroidManifest.xml and DEX bytecode
 * 3) SHA-256 digest verification against GitHub asset digest / release checksum
 * 4) Package name exact match (`com.personal.campus.schedule`)
 * 5) Version code strictly newer than currently installed version (prevents downgrades)
 * 6) Signing certificate SHA-256 exact match with installed app (prevents tampering & preserves Room DB)
 */
object ApkVerifier {

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Pure-Kotlin integrity verification (file size + ZIP/APK structure + SHA-256 digest)
     * reusable in both JVM unit tests and Android runtime.
     */
    fun verifyFileIntegrity(
        apkFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String?
    ): ApkVerificationResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            return ApkVerificationResult(false, errorMessage = "安装包文件不存在")
        }
        val actualSize = apkFile.length()
        if (actualSize <= 0L) {
            return ApkVerificationResult(false, errorMessage = "安装包文件为空")
        }
        if (expectedSizeBytes > 0L && actualSize != expectedSizeBytes) {
            return ApkVerificationResult(
                false,
                errorMessage = "安装包大小校验失败（期望 ${formatByteSize(expectedSizeBytes)}，实际 ${formatByteSize(actualSize)}）"
            )
        }

        // Verify valid ZIP/APK structure containing AndroidManifest.xml
        val hasManifestAndDex = runCatching {
            ZipFile(apkFile).use { zip ->
                val hasManifest = zip.getEntry("AndroidManifest.xml") != null
                val hasDex = zip.entries().asSequence().any { it.name.startsWith("classes") && it.name.endsWith(".dex") }
                hasManifest && hasDex
            }
        }.getOrDefault(false)
        if (!hasManifestAndDex) {
            return ApkVerificationResult(false, errorMessage = "下载文件不是有效的 Android APK 安装包")
        }

        val sha256 = runCatching { computeFileSha256(apkFile) }.getOrNull()
            ?: return ApkVerificationResult(false, errorMessage = "无法计算安装包 SHA-256 摘要")

        if (!expectedSha256.isNullOrBlank() && !sha256.equals(expectedSha256.trim(), ignoreCase = true)) {
            return ApkVerificationResult(
                isValid = false,
                computedSha256 = sha256,
                errorMessage = "安装包 SHA-256 完整性校验未通过，文件可能已损坏或被篡改"
            )
        }

        return ApkVerificationResult(isValid = true, computedSha256 = sha256)
    }

    /**
     * Pure-Kotlin metadata compatibility validator (package name, signing cert digest, version code).
     */
    fun verifyPackageMetadata(
        expectedPackageName: String,
        installedVersionCode: Long,
        installedSignerSha256s: Set<String>,
        archivePackageName: String?,
        archiveVersionCode: Long,
        archiveVersionName: String?,
        archiveSignerSha256s: Set<String>,
        allowSameOrHigherVersionForTest: Boolean = false
    ): ApkVerificationResult {
        if (archivePackageName.isNullOrBlank() || archivePackageName != expectedPackageName) {
            return ApkVerificationResult(
                isValid = false,
                archivePackageName = archivePackageName,
                archiveVersionName = archiveVersionName,
                archiveVersionCode = archiveVersionCode,
                errorMessage = "安装包包名不匹配（期望 $expectedPackageName，实际 ${archivePackageName ?: "未知"}）"
            )
        }
        val versionOk = if (allowSameOrHigherVersionForTest) {
            archiveVersionCode >= installedVersionCode
        } else {
            archiveVersionCode > installedVersionCode
        }
        if (!versionOk) {
            return ApkVerificationResult(
                isValid = false,
                archivePackageName = archivePackageName,
                archiveVersionName = archiveVersionName,
                archiveVersionCode = archiveVersionCode,
                errorMessage = "安装包版本号（$archiveVersionCode）不高于当前已安装版本（$installedVersionCode），已拒绝降级安装"
            )
        }
        if (installedSignerSha256s.isEmpty() || archiveSignerSha256s.isEmpty()) {
            return ApkVerificationResult(
                isValid = false,
                archivePackageName = archivePackageName,
                archiveVersionName = archiveVersionName,
                archiveVersionCode = archiveVersionCode,
                errorMessage = "无法读取安装包数字签名信息，已中止安装"
            )
        }
        val normalizedInstalled = installedSignerSha256s.map { it.lowercase(Locale.ROOT) }.toSet()
        val normalizedArchive = archiveSignerSha256s.map { it.lowercase(Locale.ROOT) }.toSet()
        if (normalizedInstalled.intersect(normalizedArchive).isEmpty()) {
            return ApkVerificationResult(
                isValid = false,
                archivePackageName = archivePackageName,
                archiveVersionName = archiveVersionName,
                archiveVersionCode = archiveVersionCode,
                errorMessage = "安装包数字签名与当前已安装版本不一致，拒绝安装以保护本地课表数据"
            )
        }
        return ApkVerificationResult(
            isValid = true,
            archivePackageName = archivePackageName,
            archiveVersionName = archiveVersionName,
            archiveVersionCode = archiveVersionCode
        )
    }

    /**
     * Full end-to-end Android verification combining file integrity, SHA-256, package name,
     * version code, and signing certificate matching against the currently installed app.
     */
    @Suppress("DEPRECATION")
    fun verifyApkForInstall(
        context: Context,
        apkFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        allowSameOrHigherVersionForTest: Boolean = false
    ): ApkVerificationResult {
        val integrity = verifyFileIntegrity(apkFile, expectedSizeBytes, expectedSha256)
        if (!integrity.isValid) return integrity

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

        val installedInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(context.packageName, flags)
            }
        }.getOrNull() ?: return ApkVerificationResult(false, integrity.computedSha256, errorMessage = "无法读取当前应用签名信息")

        val archiveInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull() ?: return ApkVerificationResult(false, integrity.computedSha256, errorMessage = "无法解析 APK 包信息，文件可能已损坏")

        val installedCode = getLongVersionCodeCompat(installedInfo)
        val archiveCode = getLongVersionCodeCompat(archiveInfo)
        val installedSigners = extractSignerSha256Set(installedInfo)
        val archiveSigners = extractSignerSha256Set(archiveInfo)

        val metaResult = verifyPackageMetadata(
            expectedPackageName = context.packageName,
            installedVersionCode = installedCode,
            installedSignerSha256s = installedSigners,
            archivePackageName = archiveInfo.packageName,
            archiveVersionCode = archiveCode,
            archiveVersionName = archiveInfo.versionName,
            archiveSignerSha256s = archiveSigners,
            allowSameOrHigherVersionForTest = allowSameOrHigherVersionForTest
        )
        return metaResult.copy(computedSha256 = integrity.computedSha256)
    }

    @Suppress("DEPRECATION")
    private fun getLongVersionCodeCompat(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSignerSha256Set(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            when {
                signingInfo == null -> emptyArray()
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                else -> signingInfo.signingCertificateHistory
            }
        } else {
            info.signatures ?: emptyArray()
        }
        val md = MessageDigest.getInstance("SHA-256")
        return signatures.mapNotNull { sig ->
            runCatching {
                md.reset()
                md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }.toSet()
    }
}
