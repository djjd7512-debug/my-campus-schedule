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
 * In-memory sanitized diagnostic logger for troubleshooting WebView/native auth,
 * gateway, and sync compatibility on real Android devices.
 *
 * Security invariants:
 * - Strips ALL URL query parameters and fragments before recording
 * - Redacts credentials, phone_msg### SMS codes, execution/flowExecutionKey tokens,
 *   cookies, xhid, and 11-14 digit student/phone numbers
 * - Never writes to disk or transmits over network; user explicitly copies if desired
 */
class SyncDiagnosticLog(private val maxEntries: Int = 180) {

    private val entries = CopyOnWriteArrayList<DiagnosticEvent>()
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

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
        appendLine("=== 我的课表 V1.4 认证与在线同步脱敏诊断日志 ===")
        appendLine("说明：已自动移除所有查询参数、凭据、短信验证码、手机号、学号、Cookie 与 Token")
        for (e in entries) {
            appendLine("[${e.timestamp}] [${e.category}] ${e.message}")
        }
    }

    companion object {
        private val PHONE_MSG_REGEX = Regex("""(?i)phone_msg###\S+""")
        private val SENSITIVE_JSON_KV_REGEX = Regex(
            """(?i)"(password|passwd|pwd|username|user|account|ticket|token|csrf|csrftoken|cookie|authorization|execution|flowexecutionkey|captcha|code|smscode|verifycode|validatecode|xhid|xh|studentid|xm|phone|mobile|jsessionid|sessionid|sid|deviceid)"\s*:\s*"[^"]*""""
        )
        private val SENSITIVE_KV_REGEX = Regex(
            """(?i)\b(password|passwd|pwd|username|user|account|ticket|token|csrf|csrftoken|cookie|set-cookie|authorization|execution|flowexecutionkey|captcha|code|smscode|verifycode|validatecode|xhid|xh|studentid|xm|phone|mobile|jsessionid|sessionid|sid|deviceid)\s*[:=]\s*[^,\s;&"']+"""
        )
        // Redacts bare 11-14 digit numeric identifiers (e.g. student ID or mobile number)
        private val LONG_NUMERIC_ID_REGEX = Regex("""(?<![\d.])\d{11,14}(?!\d)""")

        fun sanitizeMessage(input: String): String {
            val noQueryUrls = Regex("""https?://[^\s"'<>]+""").replace(input) { m ->
                JwxtOnlineImportConfig.sanitizeUrlForDisplay(m.value).ifEmpty { "[url]" }
            }
            val noPhoneMsg = PHONE_MSG_REGEX.replace(noQueryUrls, "phone_msg###[REDACTED]")
            val redactedJsonKv = SENSITIVE_JSON_KV_REGEX.replace(noPhoneMsg) { m ->
                "\"${m.groupValues[1]}\":\"[REDACTED]\""
            }
            val redactedKv = SENSITIVE_KV_REGEX.replace(redactedJsonKv) { m ->
                "${m.groupValues[1]}=[REDACTED]"
            }
            return LONG_NUMERIC_ID_REGEX.replace(redactedKv, "[REDACTED_ID]")
        }
    }
}
