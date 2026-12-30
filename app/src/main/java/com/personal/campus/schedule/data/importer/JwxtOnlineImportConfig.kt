package com.personal.campus.schedule.data.importer

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

enum class ExcelBinaryFormat {
    XLSX,
    XLS,
    HTML_OR_LOGIN_PAGE,
    UNKNOWN
}

class SessionExpiredException(message: String) : IllegalStateException(message)

/**
 * Verified official Changsha Institute of Technology (长沙工业学院) entry URLs
 * and pure-Kotlin security / parsing helpers for WebView-based online import.
 *
 * Never stores, logs, or extracts user credentials or query tokens.
 */
object JwxtOnlineImportConfig {

    /** Official fusion portal (primary entry). */
    const val PORTAL_URL = "https://ehall.ccsut.cn/"

    /** Official JWXT educational administration entry. */
    const val JWXT_ADMIN_URL = "https://tls.ccsut.cn/admin?sfjrxk=1"

    /** Official JWXT CAS SSO handoff entry used right after unified auth to bind tls session. */
    const val JWXT_CASLOGIN_URL = "https://tls.ccsut.cn/admin/caslogin"

    /**
     * Optional personal schedule shortcut observed in real user navigation.
     * The 32-char identifier may change across sessions/terms, so it is NEVER
     * treated as the sole entry and automatically falls back to [JWXT_ADMIN_URL].
     */
    const val PERSONAL_SCHEDULE_SHORTCUT_URL =
        "https://tls.ccsut.cn/admin/indexMain/d8184de78b624cffb8abb3cad774121d"

    const val SCHOOL_ROOT_DOMAIN = "ccsut.cn"

    val KNOWN_SCHOOL_HOSTS: Set<String> = setOf(
        "ehall.ccsut.cn",
        "tls.ccsut.cn",
        "auth.ccsut.cn",
        "zts.ccsut.cn"
    )

    fun extractDisplayHost(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return runCatching {
            val uri = URI(url.trim())
            uri.host?.lowercase(Locale.ROOT).orEmpty()
        }.getOrDefault("")
    }

    fun isOfficialSchoolHost(host: String): Boolean {
        val normalized = host.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        return normalized == SCHOOL_ROOT_DOMAIN || normalized.endsWith(".$SCHOOL_ROOT_DOMAIN")
    }

    fun isHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.trim().lowercase(Locale.ROOT).startsWith("https://")
    }

    /**
     * Validates WebView main-frame navigation URLs:
     * - Strictly rejects dangerous schemes (`javascript:`, `file:`, `intent:`, `content:`, `data:`).
     * - Strictly rejects cleartext `http://` downgrade on official school domains (`*.ccsut.cn`).
     * - Allows `https://` navigation so official campus SSO, gateway, and third-party captcha/QR flows work cleanly.
     */
    fun isAllowedWebViewNavigationUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("https://")) {
            return extractDisplayHost(trimmed).isNotBlank()
        }
        // Reject cleartext http:// downgrade on official school hosts & reject all non-HTTPS schemes
        return false
    }

    /**
     * Validates URLs accepted for automatic Excel HTTP download fallback:
     * must be HTTPS on an official school host (`*.ccsut.cn`).
     */
    fun isTrustedDownloadUrl(url: String?): Boolean {
        if (!isHttpsUrl(url)) return false
        return isOfficialSchoolHost(extractDisplayHost(url))
    }

    fun isBlobUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.trim().lowercase(Locale.ROOT).startsWith("blob:")
    }

    fun isShortcutUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.trim().startsWith(PERSONAL_SCHEDULE_SHORTCUT_URL, ignoreCase = true) ||
            url.contains("/admin/indexMain/", ignoreCase = true)
    }

    fun resolveShortcutFallback(failedUrl: String?): String {
        val host = extractDisplayHost(failedUrl)
        return if (host == "tls.ccsut.cn") JWXT_ADMIN_URL else PORTAL_URL
    }

    /**
     * Strips query strings and fragments so tokens/tickets never appear in UI or logs.
     */
    fun sanitizeUrlForDisplay(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return runCatching {
            val uri = URI(url.trim())
            val scheme = uri.scheme ?: "https"
            val host = uri.host ?: return ""
            val path = uri.path.orEmpty()
            "$scheme://$host$path"
        }.getOrDefault("")
    }

    /**
     * Detects whether a URL represents a redirect back to CAS/aTrust login pages,
     * which signals that the user's JWXT session has expired during a download attempt.
     */
    fun isAuthRedirectUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase(Locale.ROOT)
        val host = extractDisplayHost(lower)
        if (host == "auth.ccsut.cn") return true
        if (host == "zts.ccsut.cn" && (lower.contains("/login") || lower.contains("/portal") || lower.contains("shortcut"))) {
            return true
        }
        return lower.contains("/cas/login") || lower.contains("/caslogin") || lower.contains("/login?")
    }

    fun extractFileNameFromDisposition(
        contentDisposition: String?,
        fallbackUrl: String? = null,
        mimeType: String? = null
    ): String {
        var rawName: String? = null

        if (!contentDisposition.isNullOrBlank()) {
            // 1. RFC 5987: filename*=UTF-8''encoded_name.xlsx
            val rfc5987 = Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)?''([^;]+)""", RegexOption.IGNORE_CASE)
                .find(contentDisposition)
            if (rfc5987 != null) {
                rawName = runCatching {
                    URLDecoder.decode(rfc5987.groupValues[1].trim().trim('"'), "UTF-8")
                }.getOrNull()
            }
            // 2. Standard: filename="name.xlsx" or filename=name.xlsx
            if (rawName.isNullOrBlank()) {
                val standard = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
                    .find(contentDisposition)
                if (standard != null) {
                    val candidate = standard.groupValues[1].trim()
                    rawName = runCatching {
                        if (candidate.contains("%")) URLDecoder.decode(candidate, "UTF-8") else candidate
                    }.getOrDefault(candidate)
                }
            }
        }

        if (rawName.isNullOrBlank() && !fallbackUrl.isNullOrBlank()) {
            val pathPart = runCatching { URI(fallbackUrl).path }.getOrNull().orEmpty()
            val lastSeg = pathPart.substringAfterLast('/')
            if (lastSeg.endsWith(".xlsx", true) || lastSeg.endsWith(".xls", true)) {
                rawName = lastSeg
            }
        }

        val cleaned = (rawName ?: "jwxt_schedule")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .ifEmpty { "jwxt_schedule" }

        return when {
            cleaned.endsWith(".xlsx", true) || cleaned.endsWith(".xls", true) -> cleaned
            mimeType?.contains("spreadsheetml", true) == true -> "$cleaned.xlsx"
            mimeType?.contains("ms-excel", true) == true -> "$cleaned.xls"
            else -> "$cleaned.xlsx"
        }
    }

    fun detectExcelMagic(bytes: ByteArray): ExcelBinaryFormat {
        if (bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte()
        ) {
            return ExcelBinaryFormat.XLSX
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0xD0.toByte() &&
            bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() &&
            bytes[3] == 0xE0.toByte()
        ) {
            return ExcelBinaryFormat.XLS
        }
        val prefix = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8)
            .trimStart()
            .lowercase(Locale.ROOT)
        if (prefix.startsWith("<!doctype") ||
            prefix.startsWith("<html") ||
            prefix.startsWith("<script") ||
            prefix.contains("<form") ||
            prefix.contains("flowexecutionkey") ||
            prefix.contains("统一身份认证")
        ) {
            return ExcelBinaryFormat.HTML_OR_LOGIN_PAGE
        }
        return ExcelBinaryFormat.UNKNOWN
    }
}
