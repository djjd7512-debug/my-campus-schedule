package com.personal.campus.schedule.data.importer

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList

data class DiagnosticEvent(
    val timestamp: String,
    val category: String,
    val message: String
)

/**
 * In-memory sanitized diagnostic logger for troubleshooting WebView auth/gateway/download
 * compatibility on real Android devices.
 *
 * Security invariants:
 * - Strips ALL URL query parameters and fragments before recording
 * - Redacts any accidental key=value patterns resembling credentials, cookies, or tokens
 * - Never writes to disk or transmits over network; user explicitly copies if desired
 */
class SyncDiagnosticLog(private val maxEntries: Int = 150) {

    private val entries = CopyOnWriteArrayList<DiagnosticEvent>()
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    private val sensitiveKeyValueRegex = Regex(
        """(?i)\b(password|passwd|pwd|username|user|account|ticket|token|csrf|cookie|set-cookie|authorization|execution|captcha|code|validatecode|xhid|session|jsessionid|sid|t)\s*[:=]\s*[^,\s;&"']+"""
    )

    fun record(category: String, rawMessage: String) {
        val safeMsg = sanitizeMessage(rawMessage)
        val ts = LocalTime.now().format(timeFormatter)
        entries.add(DiagnosticEvent(ts, category.uppercase(), safeMsg))
        while (entries.size > maxEntries) {
            entries.removeAt(0)
        }
    }

    fun recordUrlEvent(category: String, action: String, rawUrl: String?, extra: String = "") {
        val safeUrl = JwxtOnlineImportConfig.sanitizeUrlForDisplay(rawUrl).ifEmpty { "(unknown)" }
        val host = JwxtOnlineImportConfig.extractDisplayHost(rawUrl).ifEmpty { "-" }
        val cat = JwxtSyncStateMachine.classifyUrl(rawUrl)
        val suffix = if (extra.isNotBlank()) " | ${sanitizeMessage(extra)}" else ""
        record(category, "$action host=$host cat=$cat url=$safeUrl$suffix")
    }

    fun snapshot(): List<DiagnosticEvent> = entries.toList()

    fun clear() {
        entries.clear()
    }

    fun exportText(): String = buildString {
        appendLine("=== 我的课表 V1.1 在线同步脱敏诊断日志 ===")
        appendLine("说明：已自动移除所有查询参数、凭据、验证码、Cookie 与 Token")
        for (e in entries) {
            appendLine("[${e.timestamp}] [${e.category}] ${e.message}")
        }
    }

    companion object {
        fun sanitizeMessage(input: String): String {
            // 1. Strip any embedded query strings in http(s) URLs
            val noQueryUrls = Regex("""https?://[^\s"'<>]+""").replace(input) { m ->
                JwxtOnlineImportConfig.sanitizeUrlForDisplay(m.value).ifEmpty { "[url]" }
            }
            // 2. Redact sensitive key=value / key:value fragments
            return Regex(
                """(?i)\b(password|passwd|pwd|username|account|ticket|token|csrf|cookie|set-cookie|authorization|execution|captcha|validatecode|xhid|jsessionid|sessionid)\s*[:=]\s*[^,\s;&"']+"""
            ).replace(noQueryUrls) { m ->
                "${m.groupValues[1]}=[REDACTED]"
            }
        }
    }
}
