package com.personal.campus.schedule.data.importer

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.util.WeekMaskUtils
import java.time.LocalDate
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
    LOCATING_SCHEDULE,
    WAITING_SCHEDULE_READY,
    EXPORTING_EXCEL,
    FALLBACK_API_SYNC,
    PARSING,
    MANUAL_ASSIST
}

data class JwxtCalendarInfo(
    val startDateIso: String?,
    val totalWeeks: Int,
    val periods: List<Pair<String, String>>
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
    val removedCount: Int = 0,
    val manualConflictCount: Int,
    val userOverrideCount: Int,
    val semesterChanged: Boolean = false
)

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

    const val JWXT_SESSION_CHECK_URL = "https://tls.ccsut.cn/admin/api/getXlzc"
    const val JWXT_QUERY_KB_URL = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd"
    const val JWXT_ZCLIST_API_PREFIX = "https://tls.ccsut.cn/admin/api/getZclistByXnxq"
    const val JWXT_SCHEDULE_API_PREFIX = "https://tls.ccsut.cn/admin/pkgl/xskb/sdpkkbList"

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
        return !isAuthStep && (path.contains("/portal") || path == "/" || path.isEmpty())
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
     */
    fun parseZclistResponse(json: String): JwxtCalendarInfo? {
        if (json.isBlank() || !isSessionValidFromGetXlzc(json)) return null

        val minrqMatches = Regex(""""minrq"\s*:\s*"(\d{4}-\d{2}-\d{2})[^"]*"""")
            .findAll(json)
            .map { it.groupValues[1] }
            .toList()
        val startDate = minrqMatches.firstOrNull()
        val totalWeeks = minrqMatches.size.takeIf { it > 0 } ?: 20

        val periods = ArrayList<Pair<String, String>>()
        val periodRegex = Regex(
            """"kssj"\s*:\s*"(\d{1,2}:\d{2})"[^}]*?"jssj"\s*:\s*"(\d{1,2}:\d{2})""""
        )
        for (m in periodRegex.findAll(json)) {
            periods.add(padTime(m.groupValues[1]) to padTime(m.groupValues[2]))
        }

        return JwxtCalendarInfo(
            startDateIso = startDate,
            totalWeeks = totalWeeks.coerceIn(1, 30),
            periods = periods
        )
    }

    /**
     * Fallback parser for official `GET /admin/pkgl/xskb/sdpkkbList` JSON response
     * when the school page's Excel export button cannot be auto-triggered.
     * Produces the exact same [ImportPreviewResult] model as Excel import, merging
     * consecutive sections cleanly.
     */
    fun parseSdpkkbListJson(
        json: String,
        xnxq: String?,
        fileNameLabel: String = "教务系统在线同步"
    ): ImportPreviewResult {
        if (!isSessionValidFromGetXlzc(json)) {
            throw SessionExpiredException("教务课表接口返回未授权状态，请重新登录")
        }

        val dataArrayBody = extractJsonArrayContent(json, "data")
            ?: return ImportPreviewResult(
                fileName = fileNameLabel,
                detectedSemesterName = formatXnxqToSemesterName(xnxq),
                detectedMaxWeek = 20,
                sheetRemark = null,
                candidates = emptyList(),
                warnings = listOf("教务系统返回的个人课表为空")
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
        for (obj in objects) {
            val zcstr = extractJsonStringField(obj, "zcstr").orEmpty().trim()
            if (zcstr.isEmpty()) continue
            val weeks = zcstr.split(",")
                .mapNotNull { it.trim().toIntOrNull() }
                .filter { it in 1..WeekMaskUtils.MAX_WEEK }
            val mask = WeekMaskUtils.fromWeeks(weeks)
            if (mask == 0L) continue

            val name = stripHtml(extractJsonStringField(obj, "kcmc").orEmpty()).ifBlank { "未命名课程" }
            val teacher = stripHtml(extractJsonStringField(obj, "tmc").orEmpty())
            val room = stripHtml(extractJsonStringField(obj, "croommc").orEmpty())
            val day = (extractJsonIntField(obj, "xingqi") ?: 1).coerceIn(1, 7)
            val section = (extractJsonIntField(obj, "djc") ?: 1).coerceIn(1, 20)

            rawEntries.add(
                RawApiEntry(
                    name = name,
                    teacher = teacher,
                    location = room,
                    dayOfWeek = day,
                    section = section,
                    weekMask = mask,
                    weekRaw = WeekMaskUtils.format(mask)
                )
            )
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

        return ImportPreviewResult(
            fileName = fileNameLabel,
            detectedSemesterName = formatXnxqToSemesterName(xnxq),
            detectedMaxWeek = maxWeek,
            sheetRemark = null,
            candidates = sortedCandidates,
            warnings = if (sortedCandidates.isEmpty()) listOf("未在教务课表接口中解析到课程记录") else emptyList()
        )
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
     * Evaluates whether a sync result requires explicit user confirmation before writing:
     * - Data completeness guard: empty candidates or drastic >50% drop -> require confirmation
     * - First sync (no previously imported sessions in active semester) -> require confirmation
     * - Semester changed (detected semester differs from active semester) -> require confirmation
     * - Any existing user overrides on imported sessions -> require confirmation
     * - Any incoming course overlaps in week+day+section with a MANUAL course -> require confirmation
     * - Any parse warnings -> require confirmation
     * Otherwise (ordinary complete & conflict-free sync), safe to auto-apply non-destructively
     * while reporting a clear summary.
     */
    fun evaluateSyncConfirmation(
        preview: ImportPreviewResult,
        existingCourses: List<CourseEntity>,
        existingSessions: List<CourseSessionEntity>,
        existingOverrides: List<CourseOverrideEntity>,
        currentSemesterName: String? = null
    ): SyncConfirmationDecision {
        val reasons = ArrayList<String>()
        val courseMap = existingCourses.associateBy { it.id }

        val importedSessions = existingSessions.filter { it.source == SessionSource.IMPORTED }
        val manualSessions = existingSessions.filter { it.source == SessionSource.MANUAL }

        val existingImportedKeys = importedSessions.mapNotNull { s ->
            val c = courseMap[s.courseId] ?: return@mapNotNull null
            ImportCourseCandidate(
                name = c.name,
                teacher = c.teacher,
                location = s.location,
                dayOfWeek = s.dayOfWeek,
                startSection = s.startSection,
                endSection = s.endSection,
                weekMask = s.weekMask,
                weekExpressionRaw = ""
            ).semanticKey()
        }.toSet()

        val existingKeys = existingSessions.mapNotNull { s ->
            val c = courseMap[s.courseId] ?: return@mapNotNull null
            ImportCourseCandidate(
                name = c.name,
                teacher = c.teacher,
                location = s.location,
                dayOfWeek = s.dayOfWeek,
                startSection = s.startSection,
                endSection = s.endSection,
                weekMask = s.weekMask,
                weekExpressionRaw = ""
            ).semanticKey()
        }.toSet()

        val incomingKeys = preview.candidates.map { it.semanticKey() }.toSet()
        val newCandidates = preview.candidates.filter { it.semanticKey() !in existingKeys }
        val unchangedCount = preview.candidates.size - newCandidates.size
        val removedCount = existingImportedKeys.count { it !in incomingKeys }

        if (preview.candidates.isEmpty()) {
            reasons.add("未解析到有效课程数据，已中止自动更新，请核对导出内容")
        }

        if (importedSessions.isEmpty()) {
            reasons.add("首次同步课表，请确认课程内容、开学日期与导入策略")
        } else if (importedSessions.size >= 4 && preview.candidates.isNotEmpty() && preview.candidates.size * 2 < importedSessions.size) {
            reasons.add("同步课程数量（${preview.candidates.size} 条）明显少于现有课表（${importedSessions.size} 条），请人工核对完整性")
        }

        val semesterChanged = isSemesterChanged(currentSemesterName, preview.detectedSemesterName)
        if (semesterChanged) {
            reasons.add("检测到学期变更（当前「${currentSemesterName?.trim()}」→ 同步「${preview.detectedSemesterName?.trim()}」），请确认开学日期与导入策略")
        }

        if (existingOverrides.isNotEmpty()) {
            reasons.add("本地存在 ${existingOverrides.size} 条手动调课/修改记录，请确认导入策略以避免覆盖")
        }

        // Check time overlap between new imported candidates and existing manual courses
        var manualConflictCount = 0
        for (cand in newCandidates) {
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
            reasons.add("解析过程产生 ${preview.warnings.size} 条提示信息，请核对")
        }

        return SyncConfirmationDecision(
            requiresConfirmation = reasons.isNotEmpty(),
            reasons = reasons,
            addedCount = newCandidates.size,
            unchangedCount = unchangedCount,
            removedCount = removedCount,
            manualConflictCount = manualConflictCount,
            userOverrideCount = existingOverrides.size,
            semesterChanged = semesterChanged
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
