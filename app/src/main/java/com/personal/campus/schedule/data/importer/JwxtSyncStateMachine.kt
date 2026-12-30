package com.personal.campus.schedule.data.importer

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.model.ScheduleFieldNormalizer
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class JwxtPageCategory {
    AUTH_LOGIN,
    GATEWAY,
    PORTAL_HOME,
    JWXT_HOME,
    JWXT_MODULE_SHELL,
    JWXT_SCHEDULE_PAGE,
    JWXT_APP,
    OTHER
}

enum class SyncStage {
    CHECKING_SESSION,
    AWAITING_USER_AUTH,
    VERIFYING_JWXT_SESSION,
    SYNCING_JSON_API,
    LOCATING_SCHEDULE,
    WAITING_SCHEDULE_READY,
    EXPORTING_EXCEL,
    FALLBACK_API_SYNC,
    PARSING,
    MANUAL_ASSIST
}

enum class L1FailureCategory {
    AUTH_EXPIRED,
    GATEWAY_REJECTED,
    PERMISSION_DENIED,
    ENDPOINT_UNAVAILABLE,
    EMPTY_OR_INVALID_DATA,
    TIMEOUT_OR_NETWORK
}

enum class L1FailureAction {
    PROMPT_RELOGIN,
    DEGRADE_TO_L2_EXCEL
}

data class L1FailureDecision(
    val category: L1FailureCategory,
    val action: L1FailureAction,
    val userMessage: String,
    val diagReason: String
)

data class ValidatedCalendarMeta(
    val startDateIso: String?,
    val totalWeeks: Int?,
    val timeSlots: List<Pair<String, String>>,
    val warnings: List<String>
)

data class JwxtCalendarInfo(
    val startDateIso: String?,
    val totalWeeks: Int,
    val periods: List<Pair<String, String>>,
    val sectionNumbers: List<Int> = periods.indices.map { it + 1 },
    val warnings: List<String> = emptyList(),
    val weekNumbers: List<Int> = emptyList(),
    val weekStartDates: List<String> = emptyList()
)

data class JwxtQueryKbMetadata(
    val xnxq: String,
    val xhid: String,
    val xqdm: String,
    val discoveredExportUrls: List<String>
)

data class SyncConfirmationDecision(
    val requiresConfirmation: Boolean,
    val reasons: List<String>,
    val addedCount: Int,
    val unchangedCount: Int,
    val updatedCount: Int = 0,
    val removedCount: Int = 0,
    val manualConflictCount: Int,
    val userOverrideCount: Int,
    val semesterChanged: Boolean = false,
    val startDateConflictWithUserCustom: Boolean = false,
    val timeSlotsConflictWithUserCustom: Boolean = false,
    val completenessStatus: CompletenessStatus = CompletenessStatus.COMPLETE,
    val allowAutoDelete: Boolean = true,
    val allowDestructiveDelete: Boolean = true,
    val conflicts: List<SyncConflict> = emptyList(),
    val diffSummary: ScheduleDiffResult? = null,
    val isNewSemesterTarget: Boolean = false
) {
    val hasRemovedOverrideConflicts: Boolean
        get() = conflicts.any { it.type == SyncConflictType.OFFICIAL_REMOVED_WITH_LOCAL_OVERRIDE }

    val hasModifiedOverrideConflicts: Boolean
        get() = conflicts.any { it.type == SyncConflictType.OFFICIAL_MODIFIED_WITH_LOCAL_OVERRIDE }
}

enum class PostAuthProbeAction {
    /** Retry same-origin getXlzc probe after [delayMs] while session/cookies settle. */
    RETRY_PROBE,
    /** Reload official JWXT admin entry once to complete CAS/aTrust cookie handoff. */
    RELOAD_JWXT_ADMIN,
    /** Redirect to official portal for normal user authentication (cold/expired session). */
    REDIRECT_TO_PORTAL_AUTH,
    /** Bounded retries/hops exhausted: fall back safely to manual assist without clearing cookies. */
    FALLBACK_MANUAL_ASSIST
}

data class PostAuthProbeDecision(
    val action: PostAuthProbeAction,
    val delayMs: Long = 0L,
    val reason: String
)

/**
 * Pure-Kotlin state classification, official JWXT response parsers, and confirmation
 * policy for semi-automatic schedule sync. Zero Android runtime dependencies so every
 * piece is 100% JVM unit-testable.
 */
object JwxtSyncStateMachine {

    const val JWXT_SAME_ORIGIN_HOST = "tls.ccsut.cn"
    const val JWXT_SESSION_CHECK_URL = "https://tls.ccsut.cn/admin/api/getXlzc"
    /** Primary student-portal endpoint (confirmed with `/xsd/` segment). */
    const val JWXT_QUERY_KB_URL = "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/queryKbForXsd"
    /** Compatibility fallback endpoint (legacy path without `/xsd/`, only probed on 404). */
    const val JWXT_QUERY_KB_COMPAT_URL = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd"
    const val JWXT_ZCLIST_API_PREFIX = "https://tls.ccsut.cn/admin/api/getZclistByXnxq"
    /** Primary student-portal schedule JSON API (confirmed with `/xsd/` segment). */
    const val JWXT_SCHEDULE_API_PREFIX = "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList"
    /** Compatibility fallback JSON API path (without `/xsd/`, only probed on 404). */
    const val JWXT_SCHEDULE_API_COMPAT_PREFIX = "https://tls.ccsut.cn/admin/pkgl/xskb/sdpkkbList"

    val ALLOWED_L1_RELATIVE_PATHS: Set<String> = setOf(
        "/admin/xsd/pkgl/xskb/queryKbForXsd",
        "/admin/pkgl/xskb/queryKbForXsd",
        "/admin/api/getZclistByXnxq",
        "/admin/xsd/pkgl/xskb/sdpkkbList",
        "/admin/pkgl/xskb/sdpkkbList"
    )

    const val MIN_VALID_SEMESTER_WEEKS = 10
    const val MAX_VALID_SEMESTER_WEEKS = 30
    const val MIN_VALID_TIME_SLOTS = 4
    const val MIN_SECTION_DURATION_MINUTES = 20L
    const val MAX_SECTION_DURATION_MINUTES = 180L
    const val L1_TOTAL_TIMEOUT_MS = 18_000L

    /**
     * Strictly verifies that the current WebView page origin is `https://tls.ccsut.cn`
     * before executing any same-origin L1/L2 API script.
     */
    fun isTrustedJwxtOrigin(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return runCatching {
            val uri = java.net.URI(url.trim())
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals(JWXT_SAME_ORIGIN_HOST, ignoreCase = true)
        }.getOrDefault(false)
    }

    /**
     * Strictly restricts L1 same-origin fetch targets to the explicit JWXT relative path allowlist
     * (never allowing arbitrary external hosts, protocol-relative URLs, or path traversal).
     */
    fun isAllowedL1RequestTarget(urlOrPath: String?): Boolean {
        if (urlOrPath.isNullOrBlank()) return false
        val trimmed = urlOrPath.trim()
        if (trimmed.contains("..") || trimmed.startsWith("//")) return false
        return runCatching {
            val pathOnly = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                val uri = java.net.URI(trimmed)
                if (!uri.scheme.equals("https", ignoreCase = true) ||
                    !uri.host.equals(JWXT_SAME_ORIGIN_HOST, ignoreCase = true)
                ) {
                    return false
                }
                uri.path.orEmpty()
            } else {
                if (!trimmed.startsWith("/")) return false
                trimmed.substringBefore('?').substringBefore('#')
            }
            ALLOWED_L1_RELATIVE_PATHS.any { it.equals(pathOnly, ignoreCase = true) }
        }.getOrDefault(false)
    }

    /**
     * Classifies an L1 JSON API failure into an explicit recovery action.
     *
     * Key security & reliability invariants:
     * - HTTP 403 is NEVER blindly equated to session expiration:
     *   1) Gateway/WAF/aTrust 403 -> [L1FailureCategory.GATEWAY_REJECTED] -> degrade to L2 (preserve session)
     *   2) Endpoint permission 403 -> [L1FailureCategory.PERMISSION_DENIED] -> degrade to L2 (preserve session)
     *   3) Only explicit auth/login markers inside 403 (or 401 / auth redirect / login HTML / auth ret!=0)
     *      trigger [L1FailureCategory.AUTH_EXPIRED] -> [L1FailureAction.PROMPT_RELOGIN].
     */
    fun classifyL1Failure(
        httpStatus: Int,
        finalResponseUrl: String? = null,
        responseBodySnippet: String? = null,
        errorKind: String? = null
    ): L1FailureDecision {
        val kind = errorKind?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val bodyLower = responseBodySnippet.orEmpty().lowercase(Locale.ROOT)
        val urlCat = classifyUrl(finalResponseUrl)
        val finalHost = JwxtOnlineImportConfig.extractDisplayHost(finalResponseUrl)

        val hasLoginFormBody = bodyLower.contains("flowexecutionkey") ||
            bodyLower.contains("统一身份认证") ||
            bodyLower.contains("/cas/login") ||
            (bodyLower.contains("<form") && (bodyLower.contains("password") || bodyLower.contains("登录")))

        val hasAuthExpiredMessage = bodyLower.contains("未登录") ||
            bodyLower.contains("登录已过期") ||
            bodyLower.contains("登录失效") ||
            bodyLower.contains("会话已过期") ||
            bodyLower.contains("会话失效") ||
            bodyLower.contains("请重新登录") ||
            bodyLower.contains("not login") ||
            bodyLower.contains("session expired") ||
            bodyLower.contains("unauthorized")

        val hasGatewayRejectMarkers = finalHost == "zts.ccsut.cn" ||
            urlCat == JwxtPageCategory.GATEWAY ||
            bodyLower.contains("atrust") ||
            bodyLower.contains("zts.ccsut.cn") ||
            bodyLower.contains("网关") ||
            bodyLower.contains("安全策略") ||
            bodyLower.contains("访问拦截") ||
            bodyLower.contains("waf") ||
            bodyLower.contains("gateway")

        // 1. Definite session expiration (401, redirected to CAS login, login HTML, or explicit auth-expired error)
        if (httpStatus == 401 ||
            urlCat == JwxtPageCategory.AUTH_LOGIN ||
            kind == "auth_expired" ||
            hasLoginFormBody ||
            (hasAuthExpiredMessage && !hasGatewayRejectMarkers)
        ) {
            return L1FailureDecision(
                category = L1FailureCategory.AUTH_EXPIRED,
                action = L1FailureAction.PROMPT_RELOGIN,
                userMessage = "教务登录会话已失效，请重新完成身份认证后再同步",
                diagReason = "auth_expired(http=$httpStatus, cat=$urlCat, kind=$kind)"
            )
        }

        // 2. HTTP 403 -> distinguish gateway rejection vs endpoint permission denial (do NOT force relogin!)
        if (httpStatus == 403) {
            return if (hasGatewayRejectMarkers) {
                L1FailureDecision(
                    category = L1FailureCategory.GATEWAY_REJECTED,
                    action = L1FailureAction.DEGRADE_TO_L2_EXCEL,
                    userMessage = "校园网关拒绝了接口直连请求，正在自动切换至网页 Excel 导出同步…",
                    diagReason = "gateway_rejected_403(host=$finalHost, kind=$kind)"
                )
            } else {
                L1FailureDecision(
                    category = L1FailureCategory.PERMISSION_DENIED,
                    action = L1FailureAction.DEGRADE_TO_L2_EXCEL,
                    userMessage = "教务接口返回权限受限(403)，正在自动切换至网页 Excel 导出同步…",
                    diagReason = "permission_denied_403(host=$finalHost, kind=$kind)"
                )
            }
        }

        // 3. Gateway landing/interception on non-403 status
        if (hasGatewayRejectMarkers) {
            return L1FailureDecision(
                category = L1FailureCategory.GATEWAY_REJECTED,
                action = L1FailureAction.DEGRADE_TO_L2_EXCEL,
                userMessage = "网关拦截了直连请求，正在自动切换至网页 Excel 导出同步…",
                diagReason = "gateway_rejected(http=$httpStatus, host=$finalHost)"
            )
        }

        // 4. Timeout / aborted / network failure -> degrade cleanly to L2
        if (httpStatus <= 0 || kind == "timeout" || kind == "network" || kind == "origin_mismatch") {
            return L1FailureDecision(
                category = L1FailureCategory.TIMEOUT_OR_NETWORK,
                action = L1FailureAction.DEGRADE_TO_L2_EXCEL,
                userMessage = "接口直连超时或网络异常，正在自动切换至网页 Excel 导出同步…",
                diagReason = "timeout_or_network(http=$httpStatus, kind=$kind)"
            )
        }

        // 5. Endpoint changed / 404 / 5xx -> degrade cleanly to L2
        if (httpStatus == 404 || httpStatus == 405 || httpStatus >= 500 || kind == "endpoint_unavailable") {
            return L1FailureDecision(
                category = L1FailureCategory.ENDPOINT_UNAVAILABLE,
                action = L1FailureAction.DEGRADE_TO_L2_EXCEL,
                userMessage = "教务直连接口暂不可用(HTTP $httpStatus)，正在自动切换至网页 Excel 导出同步…",
                diagReason = "endpoint_unavailable(http=$httpStatus, kind=$kind)"
            )
        }

        // 6. Empty / non-JSON / parse error -> degrade cleanly to L2
        return L1FailureDecision(
            category = L1FailureCategory.EMPTY_OR_INVALID_DATA,
            action = L1FailureAction.DEGRADE_TO_L2_EXCEL,
            userMessage = "接口返回数据结构异常，正在自动切换至网页 Excel 导出同步…",
            diagReason = "invalid_data(http=$httpStatus, kind=$kind)"
        )
    }

    /**
     * Strictly validates automatic semester metadata (startDate, totalWeeks, timeSlots)
     * so anomalous/corrupted API responses NEVER overwrite valid local data.
     */
    fun validateCalendarInfo(
        cal: JwxtCalendarInfo?,
        expectedXnxq: String? = null,
        parsedCourseMaxWeek: Int = 0
    ): ValidatedCalendarMeta {
        if (cal == null) {
            return ValidatedCalendarMeta(null, null, emptyList(), emptyList())
        }
        val warnings = ArrayList<String>(cal.warnings)

        // 1. Validate startDateIso (valid ISO, plausible year & semester window, Monday alignment)
        var validStartDate: String? = null
        val rawDate = cal.startDateIso?.trim().orEmpty()
        if (rawDate.isNotEmpty()) {
            val parsed = DateTimeUtils.parseDate(rawDate)
            if (parsed == null) {
                warnings.add("校历开学日期格式异常（$rawDate），已保留本地开学日期")
            } else if (parsed.year !in 2020..2045) {
                warnings.add("校历开学日期年份超出合理范围（$rawDate），已保留本地开学日期")
            } else {
                val alignedMonday = DateTimeUtils.mondayOf(parsed)
                val xnxqKey = normalizeSemesterKey(expectedXnxq)
                val windowOk = if (xnxqKey != null) {
                    val m = Regex("""^(\d{4})-(\d{4})-([12])$""").matchEntire(xnxqKey)
                    if (m != null) {
                        val y1 = m.groupValues[1].toInt()
                        val y2 = m.groupValues[2].toInt()
                        val term = m.groupValues[3]
                        val (minD, maxD) = if (term == "1") {
                            LocalDate.of(y1, 7, 1) to LocalDate.of(y2, 1, 31)
                        } else {
                            LocalDate.of(y2, 1, 15) to LocalDate.of(y2, 7, 31)
                        }
                        !alignedMonday.isBefore(minD) && !alignedMonday.isAfter(maxD)
                    } else true
                } else true

                if (!windowOk) {
                    warnings.add("校历开学日期（$rawDate）与当前学期（$expectedXnxq）不匹配，已保留本地开学日期")
                } else {
                    validStartDate = DateTimeUtils.formatDate(alignedMonday)
                }
            }
        }

        // 1b. Validate calendar week continuity when multiple week records are supplied
        if (cal.weekNumbers.size >= 2) {
            val expectedNums = (1..cal.weekNumbers.size).toList()
            if (cal.weekNumbers != expectedNums) {
                warnings.add("校历周次编号不连续或存在重复，已保留本地开学日期与总周数")
                validStartDate = null
            }
        }
        if (cal.weekStartDates.size >= 2 && validStartDate != null) {
            val parsedMondays = cal.weekStartDates.mapNotNull { DateTimeUtils.parseDate(it)?.let(DateTimeUtils::mondayOf) }
            if (parsedMondays.size == cal.weekStartDates.size) {
                var discontinuous = false
                for (idx in 1 until parsedMondays.size) {
                    val gap = ChronoUnit.DAYS.between(parsedMondays[idx - 1], parsedMondays[idx])
                    if (gap != 7L) {
                        discontinuous = true
                        break
                    }
                }
                if (discontinuous) {
                    warnings.add("校历每周起始日期不连续，已保留本地开学日期")
                    validStartDate = null
                }
            }
        }

        // 2. Validate totalWeeks (must be 10..30 and never smaller than valid parsed course max week)
        val hasContinuityIssue = warnings.any { it.contains("校历周次编号不连续") || it.contains("校历每周起始日期不连续") }
        val validTotalWeeks = when {
            hasContinuityIssue -> null
            cal.totalWeeks !in MIN_VALID_SEMESTER_WEEKS..MAX_VALID_SEMESTER_WEEKS -> {
                warnings.add("校历总周数异常（${cal.totalWeeks} 周），已保留本地总周数")
                null
            }
            parsedCourseMaxWeek in 1..MAX_VALID_SEMESTER_WEEKS && cal.totalWeeks < parsedCourseMaxWeek -> {
                warnings.add("校历总周数（${cal.totalWeeks}）小于课表最大周次（$parsedCourseMaxWeek），已自动取较大值")
                parsedCourseMaxWeek
            }
            else -> cal.totalWeeks
        }

        // 3. Validate timeSlots (strictly consecutive 1..N, >=4 slots, HH:mm valid, 20-180m duration, non-overlapping)
        val validSlots = validateTimeSlotsStrict(cal.periods, cal.sectionNumbers, warnings)

        return ValidatedCalendarMeta(
            startDateIso = validStartDate,
            totalWeeks = validTotalWeeks,
            timeSlots = validSlots,
            warnings = warnings
        )
    }

    private fun validateTimeSlotsStrict(
        periods: List<Pair<String, String>>,
        sectionNumbers: List<Int>,
        warnings: MutableList<String>
    ): List<Pair<String, String>> {
        if (periods.isEmpty()) return emptyList()
        if (periods.size < MIN_VALID_TIME_SLOTS || periods.size > 20) {
            warnings.add("作息节次数量异常（${periods.size} 节），已保留本地作息时间")
            return emptyList()
        }
        if (sectionNumbers.size == periods.size) {
            val expectedNums = (1..periods.size).toList()
            if (sectionNumbers != expectedNums) {
                warnings.add("作息节次编号不连续或存在重复，已保留本地作息时间")
                return emptyList()
            }
        }
        val normalized = ArrayList<Pair<String, String>>(periods.size)
        var prevEnd: java.time.LocalTime? = null
        for ((idx, pair) in periods.withIndex()) {
            val start = DateTimeUtils.parseTime(pair.first)
            val end = DateTimeUtils.parseTime(pair.second)
            if (start == null || end == null || !start.isBefore(end)) {
                warnings.add("第 ${idx + 1} 节作息时间非法（${pair.first}-${pair.second}），已保留本地作息时间")
                return emptyList()
            }
            val durationMin = ChronoUnit.MINUTES.between(start, end)
            if (durationMin !in MIN_SECTION_DURATION_MINUTES..MAX_SECTION_DURATION_MINUTES) {
                warnings.add("第 ${idx + 1} 节时长异常（${durationMin} 分钟），已保留本地作息时间")
                return emptyList()
            }
            if (prevEnd != null && start.isBefore(prevEnd)) {
                warnings.add("第 ${idx + 1} 节开始时间早于上一节结束时间，已保留本地作息时间")
                return emptyList()
            }
            prevEnd = end
            normalized.add(DateTimeUtils.formatTime(start) to DateTimeUtils.formatTime(end))
        }
        return normalized
    }

    /**
     * Detects whether existing DB time slots differ from the app's built-in defaults
     * (used to protect legacy V1.0-V1.2 users who customized time slots before V1.3).
     */
    fun hasCustomizedTimeSlotsComparedToDefault(existingSlots: List<TimeSlotEntity>): Boolean {
        if (existingSlots.isEmpty()) return false
        val currentPairs = existingSlots.sortedBy { it.sectionNumber }.map { it.startTime.trim() to it.endTime.trim() }
        return currentPairs != DateTimeUtils.defaultTimeSlots
    }

    fun areTimeSlotListsEqual(
        existingSlots: List<TimeSlotEntity>,
        incomingPairs: List<Pair<String, String>>
    ): Boolean {
        val currentPairs = existingSlots.sortedBy { it.sectionNumber }.map { it.startTime.trim() to it.endTime.trim() }
        return currentPairs == incomingPairs
    }

    // V1.2.1 P0: Bounded post-auth session establishment & redirect loop guards
    const val MAX_SESSION_PROBE_RETRIES = 4
    const val MAX_PORTAL_AUTO_HOPS = 2
    const val MAX_GATEWAY_POST_AUTH_HOPS = 2
    const val MAX_AUTO_REDIRECT_BUDGET = 6
    const val PROBE_WATCHDOG_TIMEOUT_MS = 5_000L
    const val DOWNLOAD_DEDUP_WINDOW_MS = 10_000L
    val SESSION_PROBE_RETRY_DELAYS_MS: List<Long> = listOf(600L, 1200L, 1800L, 2500L)

    /**
     * Detects when a Sangfor aTrust gateway URL (`zts.ccsut.cn`) is a post-auth gateway portal
     * landing page (e.g. `/portal/shortcut.html` or `/portal/...`) rather than an active login/verify step.
     */
    fun isGatewayPostAuthLandingUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase(Locale.ROOT)
        val host = JwxtOnlineImportConfig.extractDisplayHost(lower)
        if (host != "zts.ccsut.cn") return false
        val path = runCatching { java.net.URI(lower).path.orEmpty() }.getOrDefault(lower)
        val isAuthStep = path.contains("caslogin") ||
            path.contains("/login") ||
            path.contains("/verify") ||
            path.contains("/auth") ||
            path.contains("/passport")
        return !isAuthStep && (
            path.contains("/portal") ||
                path.contains("/app_center") ||
                path.contains("/home") ||
                path.contains("/index") ||
                path == "/" ||
                path.isEmpty()
            )
    }

    /**
     * Detects intermediate CAS ticket / caslogin handoff URLs on `tls.ccsut.cn` where session
     * cookies may still be settling immediately after first-time unified login.
     */
    fun isCasHandoffUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase(Locale.ROOT)
        val host = JwxtOnlineImportConfig.extractDisplayHost(lower)
        if (host != "tls.ccsut.cn") return false
        return lower.contains("caslogin") || lower.contains("ticket=") || lower.contains("/sso")
    }

    /**
     * Pure-Kotlin decision policy when same-origin `getXlzc` probe returns `retZero == false`
     * (or times out / aborts with `httpCode <= 0`).
     *
     * Key guarantees:
     * 1) Right after first-time user login (`hasVisitedAuthLogin == true`), NEVER immediately kick
     *    back to portal login on the first transient 401/network race; perform bounded stepped retries
     *    and an optional single JWXT reload to let CAS/aTrust cookies finish settling.
     * 2) On cold start (`hasVisitedAuthLogin == false`), a clean HTTP 401/403/302/200-HTML immediately
     *    guides user to official login; only transient network/abort (`httpCode <= 0`) retries once.
     * 3) Strictly enforces [MAX_AUTO_REDIRECT_BUDGET] to prevent infinite redirect loops.
     */
    fun evaluatePostAuthProbeFailure(
        hasVisitedAuthLogin: Boolean,
        httpCode: Int,
        retryCount: Int,
        postAuthAdminReloadCount: Int,
        totalAutoRedirects: Int,
        currentUrl: String?
    ): PostAuthProbeDecision {
        if (totalAutoRedirects >= MAX_AUTO_REDIRECT_BUDGET) {
            return PostAuthProbeDecision(
                action = PostAuthProbeAction.FALLBACK_MANUAL_ASSIST,
                reason = "自动重定向次数已达上限($totalAutoRedirects/$MAX_AUTO_REDIRECT_BUDGET)，避免循环跳转"
            )
        }

        if (!hasVisitedAuthLogin) {
            // Cold entry before user login: only retry once if fetch itself was aborted/timed out
            if (httpCode <= 0 && retryCount == 0) {
                return PostAuthProbeDecision(
                    action = PostAuthProbeAction.RETRY_PROBE,
                    delayMs = SESSION_PROBE_RETRY_DELAYS_MS.first(),
                    reason = "首次会话核验请求中断(http=$httpCode)，重试一次确认"
                )
            }
            return PostAuthProbeDecision(
                action = PostAuthProbeAction.REDIRECT_TO_PORTAL_AUTH,
                reason = "尚无有效教务会话(http=$httpCode)，前往官方融合门户登录"
            )
        }

        // User has just completed authentication in this sync session -> allow bounded session settle
        if (retryCount < MAX_SESSION_PROBE_RETRIES) {
            // If stuck on a caslogin/ticket URL or after 2 failed probes, reload JWXT admin entry once to finalize session cookies
            if (postAuthAdminReloadCount == 0 && (isCasHandoffUrl(currentUrl) || retryCount == 2)) {
                return PostAuthProbeDecision(
                    action = PostAuthProbeAction.RELOAD_JWXT_ADMIN,
                    delayMs = 500L,
                    reason = "首次登录后会话尚未就绪(http=$httpCode, 第${retryCount + 1}次)，重新进入教务入口完成会话建立"
                )
            }
            val delayMs = SESSION_PROBE_RETRY_DELAYS_MS.getOrElse(retryCount) { SESSION_PROBE_RETRY_DELAYS_MS.last() }
            return PostAuthProbeDecision(
                action = PostAuthProbeAction.RETRY_PROBE,
                delayMs = delayMs,
                reason = "首次登录后会话建立中(http=$httpCode)，${delayMs}ms 后进行第 ${retryCount + 1}/$MAX_SESSION_PROBE_RETRIES 次核验"
            )
        }

        // Bounded retries exhausted -> fall back cleanly to manual assist while keeping cookies intact
        return PostAuthProbeDecision(
            action = PostAuthProbeAction.FALLBACK_MANUAL_ASSIST,
            reason = "首次登录后连续 $MAX_SESSION_PROBE_RETRIES 次会话核验未就绪(http=$httpCode)，已保留登录态并切换手动辅助"
        )
    }

    /**
     * Guard against duplicate download callbacks triggered within [DOWNLOAD_DEDUP_WINDOW_MS]
     * or while a download/parse is already in progress.
     */
    fun shouldAcceptDownloadTrigger(
        downloadOrParseInFlight: Boolean,
        lastAcceptedAtMs: Long,
        nowMs: Long,
        lastFingerprint: String?,
        currentFingerprint: String
    ): Boolean {
        if (downloadOrParseInFlight) return false
        if (lastAcceptedAtMs > 0L &&
            (nowMs - lastAcceptedAtMs) in 0L until DOWNLOAD_DEDUP_WINDOW_MS &&
            !lastFingerprint.isNullOrBlank() &&
            lastFingerprint == currentFingerprint
        ) {
            return false
        }
        return true
    }

    /**
     * Classifies a WebView URL so the sync controller knows whether the user is still
     * authenticating vs ready for verified JWXT session probing.
     * Note: Leaving AUTH_LOGIN NEVER counts as authenticated on its own; we ALWAYS require
     * a verified `ret == 0` response from [JWXT_SESSION_CHECK_URL].
     */
    fun classifyUrl(url: String?): JwxtPageCategory {
        if (url.isNullOrBlank()) return JwxtPageCategory.OTHER
        val lower = url.trim().lowercase(Locale.ROOT)
        val host = JwxtOnlineImportConfig.extractDisplayHost(lower)

        return when {
            host == "auth.ccsut.cn" ||
                lower.contains("/cas/login") ||
                lower.contains("/backstage/cas") -> JwxtPageCategory.AUTH_LOGIN

            host == "zts.ccsut.cn" -> JwxtPageCategory.GATEWAY

            host == "ehall.ccsut.cn" -> {
                if (lower.contains("/login") || lower.contains("cas/login")) {
                    JwxtPageCategory.AUTH_LOGIN
                } else {
                    JwxtPageCategory.PORTAL_HOME
                }
            }

            host == "tls.ccsut.cn" -> {
                val path = runCatching { java.net.URI(lower).path.orEmpty() }.getOrDefault(lower)
                when {
                    path.contains("/login") && !path.contains("caslogin") -> JwxtPageCategory.AUTH_LOGIN

                    path.contains("querykbforxsd") ||
                        path.contains("/xskb") ||
                        path.contains("/grkb") ||
                        path.contains("/wdkb") ||
                        path.contains("kbquery") ||
                        path.contains("printkb") ||
                        path.contains("dykb") -> JwxtPageCategory.JWXT_SCHEDULE_PAGE

                    path.startsWith("/admin/indexmain") -> JwxtPageCategory.JWXT_MODULE_SHELL

                    path == "/admin" ||
                        path == "/admin/" ||
                        path == "/admin/index" ||
                        path.startsWith("/admin/home") -> JwxtPageCategory.JWXT_HOME

                    else -> JwxtPageCategory.JWXT_APP
                }
            }

            else -> JwxtPageCategory.OTHER
        }
    }

    /**
     * Verifies `GET /admin/api/getXlzc` JSON response from `tls.ccsut.cn`.
     * Returns true ONLY when the response is JSON containing `"ret": 0`.
     */
    fun isSessionValidFromGetXlzc(responseBody: String?): Boolean {
        if (responseBody.isNullOrBlank()) return false
        val trimmed = responseBody.trim()
        if (!trimmed.startsWith("{")) return false
        return Regex(""""ret"\s*:\s*0\b""").containsMatchIn(trimmed)
    }

    /**
     * Infers the current academic semester code (e.g. "2026-2027-1") from a calendar date.
     */
    fun inferCurrentXnxq(today: LocalDate = LocalDate.now()): String {
        val year = today.year
        return when {
            today.monthValue >= 8 -> "$year-${year + 1}-1"
            today.monthValue == 1 -> "${year - 1}-$year-1"
            else -> "${year - 1}-$year-2"
        }
    }

    fun formatXnxqToSemesterName(xnxq: String?): String? {
        if (xnxq.isNullOrBlank()) return null
        val match = Regex("""^(\d{4}-\d{4})-([12])$""").find(xnxq.trim()) ?: return xnxq.trim()
        return "${match.groupValues[1]}学年第${match.groupValues[2]}学期"
    }

    /**
     * Derives a fallback Monday start date directly from an official semester code (e.g. "2026-2027-2" -> Monday near 2027-02-24)
     * without relying on the device's current calendar month.
     */
    fun defaultStartDateForSemesterCode(semesterCode: String?, fallbackDate: LocalDate = LocalDate.now()): String {
        val key = normalizeSemesterKey(semesterCode)
        val m = key?.let { Regex("""^(\d{4})-(\d{4})-([12])$""").matchEntire(it) }
        val baseDate = if (m != null) {
            val y1 = m.groupValues[1].toInt()
            val y2 = m.groupValues[2].toInt()
            val term = m.groupValues[3]
            if (term == "1") LocalDate.of(y1, 9, 1) else LocalDate.of(y2, 2, 24)
        } else {
            fallbackDate
        }
        return DateTimeUtils.formatDate(DateTimeUtils.mondayOf(baseDate))
    }

    /**
     * Extracts `xnxq`, `xhid`, `xqdm` hidden form inputs and any official Excel export URLs
     * present in the authenticated `queryKbForXsd` HTML response.
     */
    fun extractQueryKbMetadata(html: String): JwxtQueryKbMetadata? {
        if (html.isBlank()) return null
        val xhid = extractInputValue(html, "xhid") ?: return null
        val xnxq = extractInputValue(html, "xnxq") ?: return null
        val xqdm = extractInputValue(html, "xqdm").orEmpty().ifBlank { "01" }

        val exportUrls = LinkedHashSet<String>()
        val urlRegex = Regex(
            """['"]((?:/admin)?/[^'"\s]*(?:export|dc|excel|xskb)[^'"\s]*)['"]""",
            RegexOption.IGNORE_CASE
        )
        for (m in urlRegex.findAll(html)) {
            val candidate = m.groupValues[1].trim()
            if (candidate.contains("export", ignoreCase = true) ||
                candidate.contains("excel", ignoreCase = true) ||
                candidate.contains("dckb", ignoreCase = true) ||
                candidate.contains("kbdc", ignoreCase = true)
            ) {
                val full = if (candidate.startsWith("http", ignoreCase = true)) {
                    candidate
                } else {
                    "https://tls.ccsut.cn${if (candidate.startsWith("/")) candidate else "/$candidate"}"
                }
                exportUrls.add(full)
            }
        }

        return JwxtQueryKbMetadata(
            xnxq = xnxq,
            xhid = xhid,
            xqdm = xqdm,
            discoveredExportUrls = exportUrls.toList()
        )
    }

    private fun extractInputValue(html: String, idOrName: String): String? {
        val byId = Regex(
            """id\s*=\s*["']$idOrName["'][^>]*value\s*=\s*["']([^"']*)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.get(1)?.trim()
        if (!byId.isNullOrEmpty()) return byId

        val valueBeforeId = Regex(
            """value\s*=\s*["']([^"']*)["'][^>]*id\s*=\s*["']$idOrName["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.get(1)?.trim()
        if (!valueBeforeId.isNullOrEmpty()) return valueBeforeId

        val byName = Regex(
            """name\s*=\s*["']$idOrName["'][^>]*value\s*=\s*["']([^"']*)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.get(1)?.trim()
        return byName?.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses `GET /admin/api/getZclistByXnxq` response to retrieve official semester start date
     * (`minrq`), week count, and time slot periods (`jcsjszList`).
     * Sorts `zclist` by week number (`zc`) or date and sorts `jcsjszList` by section number (`jc`)
     * instead of relying on server array ordering.
     */
    fun parseZclistResponse(json: String): JwxtCalendarInfo? {
        if (json.isBlank() || !isSessionValidFromGetXlzc(json)) return null

        val warnings = ArrayList<String>()

        // 1. Parse zclist array objects with (zc, minrq)
        val zclistBody = extractJsonArrayContent(json, "zclist")
        data class RawWeekItem(val zc: Int?, val minrq: String)
        val weekItems = if (zclistBody != null) {
            splitTopLevelJsonObjects(zclistBody).mapNotNull { obj ->
                val minrq = extractJsonStringField(obj, "minrq")?.trim()?.take(10)
                    ?.takeIf { Regex("""^\d{4}-\d{2}-\d{2}$""").matches(it) }
                    ?: return@mapNotNull null
                val zc = extractJsonIntField(obj, "zc")
                RawWeekItem(zc, minrq)
            }
        } else {
            Regex(""""minrq"\s*:\s*"(\d{4}-\d{2}-\d{2})[^"]*"""")
                .findAll(json)
                .map { RawWeekItem(null, it.groupValues[1]) }
                .toList()
        }

        val sortedWeeks = weekItems.sortedWith(
            compareBy<RawWeekItem> { it.zc ?: Int.MAX_VALUE }.thenBy { it.minrq }
        )
        val startDate = sortedWeeks.firstOrNull()?.minrq
        val totalWeeks = sortedWeeks.size

        // 2. Parse jcsjszList objects sorted by jc (section number)
        val jcsjBody = extractJsonArrayContent(json, "jcsjszList")
        data class RawPeriod(val jc: Int, val start: String, val end: String)
        val parsedPeriods = if (jcsjBody != null) {
            val rawList = splitTopLevelJsonObjects(jcsjBody).mapIndexedNotNull { idx, obj ->
                val kssj = extractJsonStringField(obj, "kssj")?.trim() ?: return@mapIndexedNotNull null
                val jssj = extractJsonStringField(obj, "jssj")?.trim() ?: return@mapIndexedNotNull null
                val jc = extractJsonIntField(obj, "jc") ?: (idx + 1)
                RawPeriod(jc, padTime(kssj), padTime(jssj))
            }
            val sorted = rawList.sortedBy { it.jc }
            if (sorted.map { it.jc }.distinct().size != sorted.size) {
                warnings.add("作息时间表存在重复节次编号")
            }
            sorted
        } else {
            val periodRegex = Regex(
                """"kssj"\s*:\s*"(\d{1,2}:\d{2})"[^}]*?"jssj"\s*:\s*"(\d{1,2}:\d{2})""""
            )
            periodRegex.findAll(json).mapIndexed { idx, m ->
                RawPeriod(idx + 1, padTime(m.groupValues[1]), padTime(m.groupValues[2]))
            }.toList()
        }

        return JwxtCalendarInfo(
            startDateIso = startDate,
            totalWeeks = totalWeeks,
            periods = parsedPeriods.map { it.start to it.end },
            sectionNumbers = parsedPeriods.map { it.jc },
            warnings = warnings,
            weekNumbers = sortedWeeks.mapNotNull { it.zc },
            weekStartDates = sortedWeeks.map { it.minrq }
        )
    }

    /**
     * Structured parser for official `GET /admin/xsd/pkgl/xskb/sdpkkbList` JSON response
     * (L1 primary channel in V1.3.0). Produces the exact same [ImportPreviewResult] model
     * as Excel import, supporting CSV/range/odd-even `zcstr`, optional `djs` span, full HTML
     * entity decoding, strict range validation, and consecutive-section merging.
     */
    fun parseSdpkkbListJson(
        json: String,
        xnxq: String?,
        fileNameLabel: String = "教务系统在线同步",
        syncSourceTag: String = "L1_JSON_API"
    ): ImportPreviewResult {
        if (!isSessionValidFromGetXlzc(json)) {
            val msg = extractJsonStringField(json, "msg")
                ?: extractJsonStringField(json, "message")
                ?: ""
            val lower = (msg + " " + json.take(400)).lowercase(Locale.ROOT)
            val isAuthIssue = lower.contains("未登录") ||
                lower.contains("登录") ||
                lower.contains("会话") ||
                lower.contains("unauthorized") ||
                lower.contains("not login") ||
                lower.contains("flowexecutionkey") ||
                lower.contains("统一身份认证")
            if (isAuthIssue) {
                throw SessionExpiredException(msg.ifBlank { "教务课表接口返回未授权状态，请重新登录" })
            }
            throw IllegalStateException(msg.ifBlank { "教务课表接口返回异常状态" })
        }

        val dataArrayBody = extractJsonArrayContent(json, "data")
            ?: return ImportPreviewResult(
                fileName = fileNameLabel,
                detectedSemesterName = formatXnxqToSemesterName(xnxq),
                detectedMaxWeek = 20,
                sheetRemark = null,
                candidates = emptyList(),
                warnings = listOf("教务系统返回的个人课表为空"),
                syncSourceTag = syncSourceTag
            )

        val objects = splitTopLevelJsonObjects(dataArrayBody)
        data class RawApiEntry(
            val name: String,
            val teacher: String,
            val location: String,
            val dayOfWeek: Int,
            val section: Int,
            val weekMask: Long,
            val weekRaw: String
        )

        val rawEntries = ArrayList<RawApiEntry>()
        val warnings = ArrayList<String>()
        var skippedInvalid = 0

        for (obj in objects) {
            val zcstr = stripHtml(extractJsonStringField(obj, "zcstr").orEmpty()).trim()
            if (zcstr.isEmpty()) {
                skippedInvalid++
                continue
            }
            val mask = parseApiWeekMask(zcstr)
            if (mask == 0L) {
                skippedInvalid++
                continue
            }

            val day = extractJsonIntField(obj, "xingqi")
            val djc = extractJsonIntField(obj, "djc")
            if (day == null || day !in 1..7 || djc == null || djc !in 1..20) {
                skippedInvalid++
                continue
            }
            val span = (extractJsonIntField(obj, "djs") ?: 1).coerceIn(1, 6)

            val name = ScheduleFieldNormalizer.cleanDisplay(
                stripHtml(extractJsonStringField(obj, "kcmc").orEmpty())
            ).ifBlank { "未命名课程" }
            val teacher = ScheduleFieldNormalizer.cleanDisplay(
                stripHtml(extractJsonStringField(obj, "tmc").orEmpty())
            )
            val room = ScheduleFieldNormalizer.cleanDisplay(
                stripHtml(extractJsonStringField(obj, "croommc").orEmpty())
            )

            for (offset in 0 until span) {
                val sec = djc + offset
                if (sec !in 1..20) break
                rawEntries.add(
                    RawApiEntry(
                        name = name,
                        teacher = teacher,
                        location = room,
                        dayOfWeek = day,
                        section = sec,
                        weekMask = mask,
                        weekRaw = WeekMaskUtils.format(mask)
                    )
                )
            }
        }

        if (skippedInvalid > 0) {
            warnings.add("已跳过 $skippedInvalid 条节次或周次格式不完整的接口记录")
        }

        // Merge consecutive sections identically to Excel parser
        data class Key(
            val name: String,
            val teacher: String,
            val location: String,
            val dayOfWeek: Int,
            val weekMask: Long
        )
        val grouped = LinkedHashMap<Key, MutableList<Int>>()
        for (e in rawEntries) {
            grouped.getOrPut(Key(e.name, e.teacher, e.location, e.dayOfWeek, e.weekMask)) { ArrayList() }
                .add(e.section)
        }

        val candidates = ArrayList<ImportCourseCandidate>()
        for ((k, secList) in grouped) {
            val sorted = secList.distinct().sorted()
            var start = sorted[0]
            var prev = sorted[0]
            for (i in 1 until sorted.size) {
                val curr = sorted[i]
                if (curr == prev + 1) {
                    prev = curr
                } else {
                    candidates.add(
                        ImportCourseCandidate(
                            name = k.name,
                            teacher = k.teacher,
                            location = k.location,
                            dayOfWeek = k.dayOfWeek,
                            startSection = start,
                            endSection = prev,
                            weekMask = k.weekMask,
                            weekExpressionRaw = WeekMaskUtils.format(k.weekMask)
                        )
                    )
                    start = curr
                    prev = curr
                }
            }
            candidates.add(
                ImportCourseCandidate(
                    name = k.name,
                    teacher = k.teacher,
                    location = k.location,
                    dayOfWeek = k.dayOfWeek,
                    startSection = start,
                    endSection = prev,
                    weekMask = k.weekMask,
                    weekExpressionRaw = WeekMaskUtils.format(k.weekMask)
                )
            )
        }

        val sortedCandidates = candidates.sortedWith(
            compareBy<ImportCourseCandidate> { it.dayOfWeek }
                .thenBy { it.startSection }
                .thenBy { it.name }
                .thenBy { WeekMaskUtils.toWeekList(it.weekMask).firstOrNull() ?: 0 }
        )

        val maxWeek = sortedCandidates
            .maxOfOrNull { WeekMaskUtils.maxWeekIn(it.weekMask) }
            ?.coerceAtLeast(16)
            ?: 20

        if (sortedCandidates.isEmpty()) {
            warnings.add("未在教务课表接口中解析到有效课程记录")
        }

        return ImportPreviewResult(
            fileName = fileNameLabel,
            detectedSemesterName = formatXnxqToSemesterName(xnxq),
            detectedMaxWeek = maxWeek,
            sheetRemark = null,
            candidates = sortedCandidates,
            warnings = warnings,
            syncSourceTag = syncSourceTag
        )
    }

    /**
     * Parses API `zcstr` supporting both pure comma-separated week lists ("5,6,7,8")
     * and range/odd-even expressions ("1-8,10-16(双)", "1-15单周").
     */
    internal fun parseApiWeekMask(zcstr: String): Long {
        val cleaned = zcstr.trim()
        if (cleaned.isEmpty()) return 0L
        val parts = cleaned.split(",", "，", "、", ";", "；").map { it.trim() }.filter { it.isNotEmpty() }
        val allPlainInts = parts.isNotEmpty() && parts.all { it.toIntOrNull() != null }
        if (allPlainInts) {
            val weeks = parts.mapNotNull { it.toIntOrNull() }.filter { it in 1..WeekMaskUtils.MAX_WEEK }
            return WeekMaskUtils.fromWeeks(weeks)
        }
        return WeekMaskUtils.parseExpression(cleaned)
    }

    /**
     * Normalizes semester labels such as "2026-2027学年第1学期", "2026-2027学年第一学期",
     * and "2026-2027-1" into a canonical key ("2026-2027-1") for reliable semester-change detection.
     */
    fun normalizeSemesterKey(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val compact = raw.trim().replace(Regex("\\s+"), "")
        val yearMatch = Regex("""(\d{4}-\d{4})""").find(compact)
        if (yearMatch != null) {
            val year = yearMatch.groupValues[1]
            val afterYear = compact.substring(yearMatch.range.last + 1)
            val term = when {
                afterYear.contains("1") || afterYear.contains("一") || afterYear.contains("上") -> "1"
                afterYear.contains("2") || afterYear.contains("二") || afterYear.contains("下") -> "2"
                else -> null
            }
            if (term != null) return "$year-$term"
        }
        return compact.lowercase(Locale.ROOT)
    }

    /**
     * Returns true when both current and detected semester names are known and represent different terms.
     */
    fun isSemesterChanged(currentSemesterName: String?, detectedSemesterName: String?): Boolean {
        val currentKey = normalizeSemesterKey(currentSemesterName) ?: return false
        val detectedKey = normalizeSemesterKey(detectedSemesterName) ?: return false
        return currentKey != detectedKey
    }

    /**
     * Returns true when a `tls.ccsut.cn` URL looks like a dedicated print preview subpage
     * opened after clicking 「打印」.
     */
    fun isPrintSubpageUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase(Locale.ROOT)
        return JwxtOnlineImportConfig.extractDisplayHost(lower) == "tls.ccsut.cn" &&
            (lower.contains("print") || lower.contains("dykb") || lower.contains("kcdy") || lower.contains("preview"))
    }

    /**
     * Evaluates whether a sync result requires explicit user confirmation before writing,
     * using [ScheduleDiffEngine] and [DataCompletenessEvaluator]:
     * - Multi-dimensional data completeness guard (never relies solely on 50% count drop)
     * - First sync (no previously imported sessions in active semester) -> require confirmation
     * - Semester changed -> require confirmation
     * - Official changes conflicting with local overrides (or any local overrides present) -> require confirmation
     * - Any incoming course overlaps in week+day+section with a MANUAL course -> require confirmation
     * - Any parse warnings -> require confirmation
     * - User-customized start date or time slots differing from official -> require confirmation
     */
    fun evaluateSyncConfirmation(
        preview: ImportPreviewResult,
        existingCourses: List<CourseEntity>,
        existingSessions: List<CourseSessionEntity>,
        existingOverrides: List<CourseOverrideEntity>,
        currentSemesterName: String? = null,
        currentStartDateIso: String? = null,
        currentTimeSlots: List<TimeSlotEntity> = emptyList(),
        userCustomizedStartDate: Boolean = false,
        userCustomizedTimeSlots: Boolean = false
    ): SyncConfirmationDecision {
        val reasons = ArrayList<String>()

        val importedSessions = existingSessions.filter { it.source == SessionSource.IMPORTED }
        val manualSessions = existingSessions.filter { it.source == SessionSource.MANUAL }

        val diff = ScheduleDiffEngine.computeDiff(
            existingCourses = existingCourses,
            existingSessions = existingSessions,
            existingOverrides = existingOverrides,
            incomingCandidates = preview.candidates
        )
        val completeness = DataCompletenessEvaluator.evaluate(
            preview = preview,
            existingCourses = existingCourses,
            existingImportedSessions = importedSessions,
            diff = diff
        )

        if (preview.candidates.isEmpty()) {
            reasons.add("未解析到有效课程数据，已中止自动更新，请核对导出内容")
        }

        if (importedSessions.isEmpty()) {
            reasons.add("首次同步课表，请确认课程内容、开学日期与导入策略")
        } else if (completeness.status != CompletenessStatus.COMPLETE) {
            for (r in completeness.reasons) {
                if (r !in reasons) reasons.add(r)
            }
        }

        val semesterChanged = isSemesterChanged(currentSemesterName, preview.detectedSemesterName)
        if (semesterChanged) {
            reasons.add("检测到学期变更（当前「${currentSemesterName?.trim()}」→ 同步「${preview.detectedSemesterName?.trim()}」），请确认开学日期与导入策略")
        }

        if (diff.conflicts.isNotEmpty()) {
            reasons.add("检测到 ${diff.conflicts.size} 处官方排课变更与本地调课记录冲突，请选择处理方式")
        } else if (existingOverrides.isNotEmpty()) {
            reasons.add("本地存在 ${existingOverrides.size} 条手动调课/修改记录，请确认同步策略")
        }

        // Check time overlap between newly added / time-changed candidates and existing manual courses
        val checkCandidates = diff.added + diff.updated.map { it.incoming }
        var manualConflictCount = 0
        for (cand in checkCandidates) {
            val conflictsManual = manualSessions.any { m ->
                m.dayOfWeek == cand.dayOfWeek &&
                    m.startSection <= cand.endSection &&
                    m.endSection >= cand.startSection &&
                    (m.weekMask and cand.weekMask) != 0L
            }
            if (conflictsManual) manualConflictCount++
        }
        if (manualConflictCount > 0) {
            reasons.add("有 $manualConflictCount 条新同步课程与你手动添加的课程时间重叠，请确认")
        }

        if (preview.warnings.isNotEmpty()) {
            val warnReason = "解析过程产生 ${preview.warnings.size} 条提示信息，请核对"
            if (reasons.none { it.contains("告警") || it.contains("提示信息") }) {
                reasons.add(warnReason)
            }
        }

        // Protect user-calibrated start date & custom time slots from silent overwrite
        val startDateConflictWithUserCustom = userCustomizedStartDate &&
            !preview.detectedStartDateIso.isNullOrBlank() &&
            !currentStartDateIso.isNullOrBlank() &&
            preview.detectedStartDateIso != currentStartDateIso
        if (startDateConflictWithUserCustom) {
            reasons.add("检测到官方开学日期（${preview.detectedStartDateIso}）与你手动校准的日期（$currentStartDateIso）不同，请确认是否覆盖")
        }

        val effectiveCustomSlots = userCustomizedTimeSlots || hasCustomizedTimeSlotsComparedToDefault(currentTimeSlots)
        val timeSlotsConflictWithUserCustom = effectiveCustomSlots &&
            preview.detectedTimeSlots.isNotEmpty() &&
            currentTimeSlots.isNotEmpty() &&
            !areTimeSlotListsEqual(currentTimeSlots, preview.detectedTimeSlots)
        if (timeSlotsConflictWithUserCustom) {
            reasons.add("检测到官方作息时间表（${preview.detectedTimeSlots.size} 节）与你当前的自定义作息不同，请确认是否覆盖")
        }

        return SyncConfirmationDecision(
            requiresConfirmation = reasons.isNotEmpty(),
            reasons = reasons,
            addedCount = diff.addedCount,
            unchangedCount = diff.unchangedCount,
            updatedCount = diff.updatedCount,
            removedCount = diff.removedCount,
            manualConflictCount = manualConflictCount,
            userOverrideCount = existingOverrides.size,
            semesterChanged = semesterChanged,
            startDateConflictWithUserCustom = startDateConflictWithUserCustom,
            timeSlotsConflictWithUserCustom = timeSlotsConflictWithUserCustom,
            completenessStatus = completeness.status,
            allowAutoDelete = completeness.allowAutoDelete,
            allowDestructiveDelete = completeness.allowDestructiveDelete,
            conflicts = diff.conflicts,
            diffSummary = diff
        )
    }

    private fun padTime(raw: String): String {
        val parts = raw.split(":")
        if (parts.size != 2) return raw
        val h = parts[0].padStart(2, '0')
        val m = parts[1].padStart(2, '0')
        return "$h:$m"
    }

    private fun stripHtml(raw: String): String = raw
        .replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("\\n", " ")
        .trim()

    private fun extractJsonArrayContent(json: String, fieldName: String): String? {
        val keyRegex = Regex(""""$fieldName"\s*:\s*\[""")
        val match = keyRegex.find(json) ?: return null
        val startIdx = match.range.last // points at '['
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in startIdx until json.length) {
            val ch = json[i]
            if (inStr) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inStr = false
                }
            } else {
                when (ch) {
                    '"' -> inStr = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) {
                            return json.substring(startIdx + 1, i)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun splitTopLevelJsonObjects(arrayInner: String): List<String> {
        val result = ArrayList<String>()
        var depth = 0
        var start = -1
        var inStr = false
        var escaped = false
        for (i in arrayInner.indices) {
            val ch = arrayInner[i]
            if (inStr) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inStr = false
                }
            } else {
                when (ch) {
                    '"' -> inStr = true
                    '{' -> {
                        if (depth == 0) start = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && start >= 0) {
                            result.add(arrayInner.substring(start, i + 1))
                            start = -1
                        }
                    }
                }
            }
        }
        return result
    }

    private fun extractJsonStringField(obj: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""")
        val raw = regex.find(obj)?.groupValues?.get(1) ?: return null
        return unescapeJsonString(raw)
    }

    private fun extractJsonIntField(obj: String, key: String): Int? {
        val numRegex = Regex(""""$key"\s*:\s*"?(-?\d+)"?""")
        return numRegex.find(obj)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun unescapeJsonString(raw: String): String = buildString(raw.length) {
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    '"' -> { append('"'); i += 2 }
                    '\\' -> { append('\\'); i += 2 }
                    '/' -> { append('/'); i += 2 }
                    'n' -> { append('\n'); i += 2 }
                    'r' -> { append('\r'); i += 2 }
                    't' -> { append('\t'); i += 2 }
                    'u' -> {
                        if (i + 5 < raw.length) {
                            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                append(code.toChar())
                                i += 6
                            } else {
                                append(ch)
                                i++
                            }
                        } else {
                            append(ch)
                            i++
                        }
                    }
                    else -> { append(next); i += 2 }
                }
            } else {
                append(ch)
                i++
            }
        }
    }
}
