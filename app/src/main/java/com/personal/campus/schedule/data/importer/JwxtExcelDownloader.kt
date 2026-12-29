package com.personal.campus.schedule.data.importer

import com.personal.campus.schedule.domain.model.ImportPreviewResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Base64
import java.util.UUID

/**
 * Downloads user-initiated Excel exports from the official JWXT WebView session into an
 * isolated cache directory, validates binary format, delegates parsing to V1.0 [ScheduleImporter],
 * and guarantees immediate cleanup of all temporary files.
 */
object JwxtExcelDownloader {

    private const val MAX_DOWNLOAD_BYTES = 15 * 1024 * 1024 // 15 MB
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 25_000

    fun getTempDir(cacheDir: File): File = File(cacheDir, "jwxt_import_tmp")

    fun cleanupTempDir(cacheDir: File) {
        val dir = getTempDir(cacheDir)
        if (dir.exists()) {
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    /**
     * Fetches an Excel export triggered by WebView's DownloadListener over standard HTTPS
     * using the active WebView session cookies, without logging or persisting credentials.
     */
    fun downloadAndParseFromHttp(
        url: String,
        cookieProvider: (String) -> String?,
        userAgent: String?,
        referer: String?,
        contentDisposition: String?,
        mimeType: String?,
        cacheDir: File
    ): ImportPreviewResult {
        if (!JwxtOnlineImportConfig.isHttpsUrl(url)) {
            throw IllegalArgumentException("仅支持通过 HTTPS 安全连接下载教务课表文件")
        }

        var currentUrl = url
        var finalBytes: ByteArray? = null
        var finalDisposition = contentDisposition
        var finalMime = mimeType

        for (hop in 0..MAX_REDIRECTS) {
            if (!JwxtOnlineImportConfig.isHttpsUrl(currentUrl)) {
                throw IllegalArgumentException("下载重定向至非 HTTPS 地址，已中止下载")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                if (!userAgent.isNullOrBlank()) {
                    setRequestProperty("User-Agent", userAgent)
                }
                if (!referer.isNullOrBlank() && JwxtOnlineImportConfig.isHttpsUrl(referer)) {
                    setRequestProperty("Referer", referer)
                }
                val host = JwxtOnlineImportConfig.extractDisplayHost(currentUrl)
                if (JwxtOnlineImportConfig.isOfficialSchoolHost(host)) {
                    val cookie = cookieProvider(currentUrl)
                    if (!cookie.isNullOrBlank()) {
                        setRequestProperty("Cookie", cookie)
                    }
                }
            }

            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("下载跳转缺少目标地址，请重试")
                    val resolved = URI(currentUrl).resolve(loc).toString()
                    if (JwxtOnlineImportConfig.isAuthRedirectUrl(resolved)) {
                        throw SessionExpiredException("登录状态已过期，请重新登录后再导出课表")
                    }
                    currentUrl = resolved
                    continue
                }

                if (code == 401 || code == 403) {
                    throw SessionExpiredException("教务登录会话已失效 (HTTP $code)，请重新登录后再试")
                }
                if (code !in 200..299) {
                    throw IllegalStateException("课表导出下载失败 (HTTP $code)，请稍后重试")
                }

                val respDisp = conn.getHeaderField("Content-Disposition")
                if (!respDisp.isNullOrBlank()) finalDisposition = respDisp
                val respType = conn.contentType
                if (!respType.isNullOrBlank()) finalMime = respType

                finalBytes = conn.inputStream.use { input -> readLimited(input, MAX_DOWNLOAD_BYTES) }
                break
            } finally {
                conn.disconnect()
            }
        }

        val bytes = finalBytes ?: throw IllegalStateException("下载重定向次数过多，未能获取到课表文件")
        val fileName = JwxtOnlineImportConfig.extractFileNameFromDisposition(
            contentDisposition = finalDisposition,
            fallbackUrl = currentUrl,
            mimeType = finalMime
        )
        return validateWriteParseAndCleanup(bytes, fileName, cacheDir)
    }

    /**
     * Parses a user-triggered `blob:` Excel download encoded as a base64 data URL.
     */
    fun parseFromBlobDataUrl(
        dataUrl: String,
        suggestedFileName: String?,
        cacheDir: File
    ): ImportPreviewResult {
        val base64Part = dataUrl.substringAfter("base64,", "")
        if (base64Part.isBlank()) {
            throw IllegalArgumentException("未能读取页面导出的课表文件数据")
        }
        val estimatedSize = (base64Part.length * 3L) / 4L
        if (estimatedSize > MAX_DOWNLOAD_BYTES) {
            throw IllegalArgumentException("导出的文件体积超出限制（最大 15 MB）")
        }
        val bytes = Base64.getDecoder().decode(base64Part.trim())
        val fileName = JwxtOnlineImportConfig.extractFileNameFromDisposition(
            contentDisposition = suggestedFileName?.let { "filename=\"$it\"" },
            fallbackUrl = null,
            mimeType = null
        )
        return validateWriteParseAndCleanup(bytes, fileName, cacheDir)
    }

    /**
     * Validates binary Excel magic bytes, writes to a temporary cache file for parsing,
     * invokes V1.0 [ScheduleImporter.parseStream], and unconditionally deletes the temp file.
     */
    internal fun validateWriteParseAndCleanup(
        bytes: ByteArray,
        fileName: String,
        cacheDir: File
    ): ImportPreviewResult {
        if (bytes.isEmpty()) {
            throw IllegalArgumentException("下载到的课表文件为空，请重新点击导出")
        }
        when (JwxtOnlineImportConfig.detectExcelMagic(bytes)) {
            ExcelBinaryFormat.HTML_OR_LOGIN_PAGE -> {
                throw SessionExpiredException("导出返回了网页或登录页（可能登录已过期），请重新登录后再试")
            }
            ExcelBinaryFormat.UNKNOWN -> {
                throw IllegalArgumentException("下载的文件不是有效的 Excel 课表（.xlsx / .xls）")
            }
            ExcelBinaryFormat.XLSX, ExcelBinaryFormat.XLS -> {
                // Valid binary Excel payload
            }
        }

        val tempDir = getTempDir(cacheDir).apply { mkdirs() }
        val ext = if (JwxtOnlineImportConfig.detectExcelMagic(bytes) == ExcelBinaryFormat.XLS) ".xls" else ".xlsx"
        val tempFile = File(tempDir, "tmp_${UUID.randomUUID()}$ext")

        return try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
            FileInputStream(tempFile).use { fis ->
                ScheduleImporter.parseStream(fis, fileName)
            }
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("下载文件体积超出 15 MB 限制")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
