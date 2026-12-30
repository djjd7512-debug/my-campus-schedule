package com.personal.campus.schedule

import com.personal.campus.schedule.data.importer.JwxtApiSyncScripts
import com.personal.campus.schedule.data.importer.JwxtCalendarInfo
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.L1FailureAction
import com.personal.campus.schedule.data.importer.L1FailureCategory
import com.personal.campus.schedule.data.importer.SessionExpiredException
import com.personal.campus.schedule.data.importer.SyncDiagnosticLog
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.3.0 JVM unit tests using strictly explicit mock responses (no live school server calls):
 * 1) Primary `/xsd/` API path fix, compat paths, strict origin check & relative path allowlist
 * 2) L1 failure classifier strictly separating HTTP 403 gateway/permission vs genuine auth expiration
 * 3) Strict data consistency validation for automatic startDate, totalWeeks & timeSlots
 * 4) Full mock sdpkkbList JSON parsing (all fields, HTML entities, CSV/range/odd-even weeks, djs spans, merging)
 * 5) User-customized startDate & timeSlots confirmation protection
 * 6) JS L1 script security/privacy contracts & SyncDiagnosticLog student-ID redaction
 */
class V130JsonSyncAndCalendarMetaTest {

    @Test
    fun primaryEndpointsIncludeXsdAndStrictOriginAndTargetAllowlistWork() {
        assertEquals(
            "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/queryKbForXsd",
            JwxtSyncStateMachine.JWXT_QUERY_KB_URL
        )
        assertEquals(
            "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            JwxtSyncStateMachine.JWXT_QUERY_KB_COMPAT_URL
        )
        assertEquals(
            "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList",
            JwxtSyncStateMachine.JWXT_SCHEDULE_API_PREFIX
        )
        assertEquals(
            "https://tls.ccsut.cn/admin/pkgl/xskb/sdpkkbList",
            JwxtSyncStateMachine.JWXT_SCHEDULE_API_COMPAT_PREFIX
        )

        // Both primary /xsd/ and compat paths classify cleanly as JWXT_SCHEDULE_PAGE
        assertEquals(
            JwxtPageCategory.JWXT_SCHEDULE_PAGE,
            JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/xsd/pkgl/xskb/queryKbForXsd?xnxq=2026-2027-1")
        )
        assertEquals(
            JwxtPageCategory.JWXT_SCHEDULE_PAGE,
            JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd")
        )

        // Strict origin verification (https://tls.ccsut.cn only)
        assertTrue(JwxtSyncStateMachine.isTrustedJwxtOrigin("https://tls.ccsut.cn/admin"))
        assertTrue(JwxtSyncStateMachine.isTrustedJwxtOrigin("https://tls.ccsut.cn/admin/xsd/pkgl/xskb/queryKbForXsd"))
        assertFalse(JwxtSyncStateMachine.isTrustedJwxtOrigin("http://tls.ccsut.cn/admin"))
        assertFalse(JwxtSyncStateMachine.isTrustedJwxtOrigin("https://auth.ccsut.cn/backstage/cas/login"))
        assertFalse(JwxtSyncStateMachine.isTrustedJwxtOrigin("https://zts.ccsut.cn/portal/shortcut.html"))
        assertFalse(JwxtSyncStateMachine.isTrustedJwxtOrigin("https://tls.ccsut.cn.evil.example/admin"))
        assertFalse(JwxtSyncStateMachine.isTrustedJwxtOrigin(""))
        assertFalse(JwxtSyncStateMachine.isTrustedJwxtOrigin(null))

        // Strict target allowlist
        assertTrue(JwxtSyncStateMachine.isAllowedL1RequestTarget("/admin/xsd/pkgl/xskb/queryKbForXsd?xnxq=2026-2027-1"))
        assertTrue(JwxtSyncStateMachine.isAllowedL1RequestTarget("/admin/pkgl/xskb/queryKbForXsd"))
        assertTrue(JwxtSyncStateMachine.isAllowedL1RequestTarget("/admin/api/getZclistByXnxq?xnxq=2026-2027-1&xqid=01"))
        assertTrue(JwxtSyncStateMachine.isAllowedL1RequestTarget("/admin/xsd/pkgl/xskb/sdpkkbList?xnxq=2026-2027-1"))
        assertTrue(JwxtSyncStateMachine.isAllowedL1RequestTarget("https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList"))
        assertFalse(JwxtSyncStateMachine.isAllowedL1RequestTarget("/admin/xsd/cjgl/queryCj"))
        assertFalse(JwxtSyncStateMachine.isAllowedL1RequestTarget("/admin/xsd/pkgl/xskb/../../secret"))
        assertFalse(JwxtSyncStateMachine.isAllowedL1RequestTarget("//evil.example/admin/api/getZclistByXnxq"))
        assertFalse(JwxtSyncStateMachine.isAllowedL1RequestTarget("http://tls.ccsut.cn/admin/api/getZclistByXnxq"))
        assertFalse(JwxtSyncStateMachine.isAllowedL1RequestTarget("https://evil.example/admin/api/getZclistByXnxq"))
    }

    @Test
    fun classifyL1FailureSeparatesHttp403GatewayAndPermissionFromAuthExpired() {
        // 1. HTTP 403 from aTrust / zts gateway / WAF -> GATEWAY_REJECTED + DEGRADE_TO_L2_EXCEL (NEVER force relogin)
        val gw403ByHost = JwxtSyncStateMachine.classifyL1Failure(
            httpStatus = 403,
            finalResponseUrl = "https://zts.ccsut.cn/forbidden",
            responseBodySnippet = "Forbidden by gateway",
            errorKind = "http_status"
        )
        assertEquals(L1FailureCategory.GATEWAY_REJECTED, gw403ByHost.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, gw403ByHost.action)

        val gw403ByBody = JwxtSyncStateMachine.classifyL1Failure(
            httpStatus = 403,
            finalResponseUrl = "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList",
            responseBodySnippet = "<html><body>aTrust 安全策略访问拦截</body></html>",
            errorKind = "http_status"
        )
        assertEquals(L1FailureCategory.GATEWAY_REJECTED, gw403ByBody.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, gw403ByBody.action)

        // 2. HTTP 403 generic permission denial -> PERMISSION_DENIED + DEGRADE_TO_L2_EXCEL (NEVER force relogin)
        val perm403 = JwxtSyncStateMachine.classifyL1Failure(
            httpStatus = 403,
            finalResponseUrl = "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList",
            responseBodySnippet = """{"ret":-1,"msg":"无权限访问该接口"}""",
            errorKind = "http_status"
        )
        assertEquals(L1FailureCategory.PERMISSION_DENIED, perm403.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, perm403.action)

        // 3. HTTP 403 ONLY triggers AUTH_EXPIRED if body explicitly contains a CAS login form or auth-expired text
        val auth403WithLoginForm = JwxtSyncStateMachine.classifyL1Failure(
            httpStatus = 403,
            finalResponseUrl = "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList",
            responseBodySnippet = "<html><form>统一身份认证 flowExecutionKey</form></html>",
            errorKind = "http_status"
        )
        assertEquals(L1FailureCategory.AUTH_EXPIRED, auth403WithLoginForm.category)
        assertEquals(L1FailureAction.PROMPT_RELOGIN, auth403WithLoginForm.action)

        // 4. Genuine auth expiration cases -> AUTH_EXPIRED + PROMPT_RELOGIN
        val http401 = JwxtSyncStateMachine.classifyL1Failure(401, "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList")
        assertEquals(L1FailureCategory.AUTH_EXPIRED, http401.category)
        assertEquals(L1FailureAction.PROMPT_RELOGIN, http401.action)

        val casRedirect = JwxtSyncStateMachine.classifyL1Failure(200, "https://auth.ccsut.cn/backstage/cas/login")
        assertEquals(L1FailureCategory.AUTH_EXPIRED, casRedirect.category)
        assertEquals(L1FailureAction.PROMPT_RELOGIN, casRedirect.action)

        val sessionExpiredText = JwxtSyncStateMachine.classifyL1Failure(
            httpStatus = 200,
            finalResponseUrl = "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList",
            responseBodySnippet = """{"ret":1,"msg":"会话已过期，请重新登录"}"""
        )
        assertEquals(L1FailureCategory.AUTH_EXPIRED, sessionExpiredText.category)
        assertEquals(L1FailureAction.PROMPT_RELOGIN, sessionExpiredText.action)

        // 5. 404 / 500 / timeout / invalid data -> DEGRADE_TO_L2_EXCEL
        val notFound = JwxtSyncStateMachine.classifyL1Failure(404, "https://tls.ccsut.cn/admin/pkgl/xskb/sdpkkbList", errorKind = "endpoint_unavailable")
        assertEquals(L1FailureCategory.ENDPOINT_UNAVAILABLE, notFound.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, notFound.action)

        val server500 = JwxtSyncStateMachine.classifyL1Failure(500, "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList")
        assertEquals(L1FailureCategory.ENDPOINT_UNAVAILABLE, server500.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, server500.action)

        val timeout = JwxtSyncStateMachine.classifyL1Failure(-2, "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList", errorKind = "timeout")
        assertEquals(L1FailureCategory.TIMEOUT_OR_NETWORK, timeout.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, timeout.action)

        val malformed = JwxtSyncStateMachine.classifyL1Failure(200, "https://tls.ccsut.cn/admin/xsd/pkgl/xskb/sdpkkbList", responseBodySnippet = "not-json")
        assertEquals(L1FailureCategory.EMPTY_OR_INVALID_DATA, malformed.category)
        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, malformed.action)
    }

    @Test
    fun calendarParsingSortsOutOfOrderPayloadAndStrictValidationRejectsAnomalousData() {
        // 1. Out-of-order zclist (20 weeks, zc=2 before zc=1, mid-week date aligned to Monday) & out-of-order jcsjszList
        val weeksJson = buildString {
            append("""{"zc":2,"minrq":"2026-09-14"},{"zc":1,"minrq":"2026-09-09"}""")
            for (w in 3..20) {
                val d = java.time.LocalDate.of(2026, 9, 7).plusWeeks((w - 1).toLong())
                append(""",{"zc":$w,"minrq":"$d"}""")
            }
        }
        val slotsJson = """
            {"jc":2,"kssj":"9:15","jssj":"10:00"},
            {"jc":1,"kssj":"8:20","jssj":"9:05"},
            {"jc":4,"kssj":"11:15","jssj":"12:00"},
            {"jc":3,"kssj":"10:20","jssj":"11:05"},
            {"jc":5,"kssj":"14:00","jssj":"14:45"},
            {"jc":6,"kssj":"14:55","jssj":"15:40"},
            {"jc":7,"kssj":"16:00","jssj":"16:45"},
            {"jc":8,"kssj":"16:55","jssj":"17:40"}
        """.trimIndent()
        val rawJson = """{"ret":0,"data":{"zclist":[$weeksJson],"jcsjszList":[$slotsJson]}}"""

        val parsed = JwxtSyncStateMachine.parseZclistResponse(rawJson)
        assertNotNull(parsed)
        assertEquals("2026-09-09", parsed!!.startDateIso)
        assertEquals(20, parsed.totalWeeks)
        assertEquals(8, parsed.periods.size)
        assertEquals("08:20" to "09:05", parsed.periods[0])
        assertEquals("09:15" to "10:00", parsed.periods[1])

        val valid = JwxtSyncStateMachine.validateCalendarInfo(parsed, expectedXnxq = "2026-2027-1", parsedCourseMaxWeek = 18)
        assertEquals("2026-09-07", valid.startDateIso) // Wednesday 2026-09-09 aligned to Monday 2026-09-07
        assertEquals(20, valid.totalWeeks)
        assertEquals(8, valid.timeSlots.size)
        assertTrue("Valid calendar should produce zero warnings: ${valid.warnings}", valid.warnings.isEmpty())

        // 2. Reject invalid date, out-of-range year, and term-window mismatch (March date for autumn term 1)
        val badDate = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo("invalid-date", 20, emptyList()),
            expectedXnxq = "2026-2027-1"
        )
        assertNull(badDate.startDateIso)
        assertTrue(badDate.warnings.isNotEmpty())

        val badYear = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo("1999-09-06", 20, emptyList()),
            expectedXnxq = "2026-2027-1"
        )
        assertNull(badYear.startDateIso)

        val wrongTermWindow = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo("2026-03-02", 20, emptyList()),
            expectedXnxq = "2026-2027-1"
        )
        assertNull("March 2026 does not belong to 2026-2027-1 autumn term", wrongTermWindow.startDateIso)
        assertTrue(wrongTermWindow.warnings.any { it.contains("不匹配") })

        // 3. Reject out-of-bounds totalWeeks (<10 or >30), and expand when parsedCourseMaxWeek > totalWeeks
        val tooFewWeeks = JwxtSyncStateMachine.validateCalendarInfo(JwxtCalendarInfo("2026-09-07", 3, emptyList()), "2026-2027-1")
        assertNull(tooFewWeeks.totalWeeks)

        val tooManyWeeks = JwxtSyncStateMachine.validateCalendarInfo(JwxtCalendarInfo("2026-09-07", 42, emptyList()), "2026-2027-1")
        assertNull(tooManyWeeks.totalWeeks)

        val expandedWeeks = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo("2026-09-07", 16, emptyList()),
            expectedXnxq = "2026-2027-1",
            parsedCourseMaxWeek = 18
        )
        assertEquals(18, expandedWeeks.totalWeeks)
        assertTrue(expandedWeeks.warnings.isNotEmpty())

        // 4. Reject anomalous timeSlots: <4 slots, non-consecutive jc, reversed time, 5m duration, overlapping slots
        val tooFewSlots = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo("2026-09-07", 20, listOf("08:20" to "09:05", "09:15" to "10:00"), listOf(1, 2)),
            "2026-2027-1"
        )
        assertTrue(tooFewSlots.timeSlots.isEmpty())

        val nonConsecutiveJc = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo(
                "2026-09-07", 20,
                listOf("08:20" to "09:05", "09:15" to "10:00", "10:20" to "11:05", "11:15" to "12:00"),
                listOf(1, 2, 4, 5)
            ),
            "2026-2027-1"
        )
        assertTrue(nonConsecutiveJc.timeSlots.isEmpty())

        val reversedTime = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo(
                "2026-09-07", 20,
                listOf("09:05" to "08:20", "09:15" to "10:00", "10:20" to "11:05", "11:15" to "12:00"),
                listOf(1, 2, 3, 4)
            ),
            "2026-2027-1"
        )
        assertTrue(reversedTime.timeSlots.isEmpty())

        val tooShortDuration = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo(
                "2026-09-07", 20,
                listOf("08:20" to "08:25", "09:15" to "10:00", "10:20" to "11:05", "11:15" to "12:00"),
                listOf(1, 2, 3, 4)
            ),
            "2026-2027-1"
        )
        assertTrue(tooShortDuration.timeSlots.isEmpty())

        val overlappingSlots = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtCalendarInfo(
                "2026-09-07", 20,
                listOf("08:20" to "09:20", "09:15" to "10:00", "10:20" to "11:05", "11:15" to "12:00"),
                listOf(1, 2, 3, 4)
            ),
            "2026-2027-1"
        )
        assertTrue(overlappingSlots.timeSlots.isEmpty())
    }

    @Test
    fun parseSdpkkbListJsonCoversAllFieldsWeekFormatsHtmlEntitiesSpansAndErrors() {
        val mockJson = """
            {
              "ret": 0,
              "data": [
                {"kcmc":"高等数学&nbsp;1(&amp;上)","tmc":"<b>邱老师</b>","croommc":"7-北303","xingqi":1,"djc":3,"zcstr":"5,6,7,8"},
                {"kcmc":"高等数学&nbsp;1(&amp;上)","tmc":"<b>邱老师</b>","croommc":"7-北303","xingqi":1,"djc":4,"zcstr":"5,6,7,8"},
                {"kcmc":"大学物理 &lt;实验&gt;","tmc":"刘老师","croommc":"实验楼201","xingqi":2,"djc":5,"djs":2,"zcstr":"1-15(单)"},
                {"kcmc":"体育&quot;1&quot;","tmc":"向&#39;老师","croommc":"C-操场","xingqi":2,"djc":5,"djs":2,"zcstr":"2-16双周"},
                {"kcmc":"面向对象设计","tmc":"陈老师","croommc":"4-南304","xingqi":3,"djc":1,"zcstr":"1-4,8,10-12"},
                {"kcmc":"面向对象设计","tmc":"陈老师","croommc":"4-南304","xingqi":3,"djc":2,"zcstr":"1-4,8,10-12"},
                {"kcmc":"面向对象设计","tmc":"陈老师","croommc":"4-南304","xingqi":3,"djc":7,"zcstr":"1-4,8,10-12"},
                {"kcmc":"面向对象设计","tmc":"陈老师","croommc":"4-南304","xingqi":3,"djc":8,"zcstr":"1-4,8,10-12"},
                {"kcmc":"非法星期记录","tmc":"无","croommc":"","xingqi":9,"djc":1,"zcstr":"1,2"},
                {"kcmc":"空周次记录","tmc":"无","croommc":"","xingqi":4,"djc":1,"zcstr":""}
              ]
            }
        """.trimIndent()

        val preview = JwxtSyncStateMachine.parseSdpkkbListJson(mockJson, "2026-2027-1")
        assertEquals("L1_JSON_API", preview.syncSourceTag)
        assertEquals("2026-2027学年第1学期", preview.detectedSemesterName)
        assertEquals(5, preview.candidates.size)
        assertTrue("Invalid rows should emit a warning", preview.warnings.any { it.contains("已跳过 2 条") })

        // 1. Merged consecutive sections + HTML entity decoding
        val math = preview.candidates.first { it.name.startsWith("高等数学") }
        assertEquals("高等数学 1(&上)", math.name)
        assertEquals("邱老师", math.teacher)
        assertEquals(1, math.dayOfWeek)
        assertEquals(3, math.startSection)
        assertEquals(4, math.endSection)
        assertEquals(listOf(5, 6, 7, 8), WeekMaskUtils.toWeekList(math.weekMask))

        // 2. Odd & even week courses occupying the same slot with djs=2 both preserved cleanly
        val physics = preview.candidates.first { it.name.contains("大学物理") }
        assertEquals("大学物理 <实验>", physics.name)
        assertEquals(5, physics.startSection)
        assertEquals(6, physics.endSection)
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15), WeekMaskUtils.toWeekList(physics.weekMask))

        val pe = preview.candidates.first { it.name.contains("体育") }
        assertEquals("体育\"1\"", pe.name)
        assertEquals("向'老师", pe.teacher)
        assertEquals(5, pe.startSection)
        assertEquals(6, pe.endSection)
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), WeekMaskUtils.toWeekList(pe.weekMask))

        // 3. Non-consecutive sections (1-2 and 7-8) split into 2 distinct sessions with discontinuous weeks
        val oop = preview.candidates.filter { it.name == "面向对象设计" }
        assertEquals(2, oop.size)
        assertEquals(1 to 2, oop[0].startSection to oop[0].endSection)
        assertEquals(7 to 8, oop[1].startSection to oop[1].endSection)
        assertEquals(listOf(1, 2, 3, 4, 8, 10, 11, 12), WeekMaskUtils.toWeekList(oop[0].weekMask))

        // 4. ret != 0 auth error throws SessionExpiredException, while non-auth business error throws IllegalStateException
        var threwSessionExpired = false
        try {
            JwxtSyncStateMachine.parseSdpkkbListJson("""{"ret":1,"msg":"用户未登录"}""", "2026-2027-1")
        } catch (_: SessionExpiredException) {
            threwSessionExpired = true
        }
        assertTrue(threwSessionExpired)

        var threwBusinessError = false
        try {
            JwxtSyncStateMachine.parseSdpkkbListJson("""{"ret":-1,"msg":"系统繁忙请稍后再试"}""", "2026-2027-1")
        } catch (e: IllegalStateException) {
            assertFalse(e is SessionExpiredException)
            threwBusinessError = true
        }
        assertTrue(threwBusinessError)
    }

    @Test
    fun confirmationPolicyProtectsUserCustomizedStartDateAndTimeSlots() {
        val cand = ImportCourseCandidate(
            name = "高等数学", teacher = "邱老师", location = "7-北303",
            dayOfWeek = 1, startSection = 3, endSection = 4,
            weekMask = WeekMaskUtils.fromRange(1, 16), weekExpressionRaw = "1-16周"
        )
        val officialSlots = listOf(
            "08:00" to "08:45",
            "08:55" to "09:40",
            "10:00" to "10:45",
            "10:55" to "11:40"
        )
        val preview = ImportPreviewResult(
            fileName = "教务 JSON 同步",
            detectedSemesterName = "2026-2027学年第1学期",
            detectedMaxWeek = 20,
            detectedStartDateIso = "2026-09-07",
            detectedTimeSlots = officialSlots,
            sheetRemark = null,
            candidates = listOf(cand),
            warnings = emptyList(),
            syncSourceTag = "L1_JSON_API"
        )
        val existingCourse = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "邱老师")
        val existingSession = CourseSessionEntity(
            id = 10L, courseId = 1L, dayOfWeek = 1, startSection = 3, endSection = 4,
            location = "7-北303", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
        )
        val defaultEntities = DateTimeUtils.defaultTimeSlots.mapIndexed { idx, p ->
            TimeSlotEntity(id = idx + 1L, semesterId = 1L, sectionNumber = idx + 1, startTime = p.first, endTime = p.second)
        }
        val customEntities = listOf(
            TimeSlotEntity(1L, 1L, 1, "08:10", "08:55"),
            TimeSlotEntity(2L, 1L, 2, "09:05", "09:50"),
            TimeSlotEntity(3L, 1L, 3, "10:10", "10:55"),
            TimeSlotEntity(4L, 1L, 4, "11:05", "11:50")
        )

        // 1. User NOT customized -> safe for automatic update
        val autoOk = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = preview,
            existingCourses = listOf(existingCourse),
            existingSessions = listOf(existingSession),
            existingOverrides = emptyList(),
            currentSemesterName = "2026-2027学年第1学期",
            currentStartDateIso = "2026-08-31",
            currentTimeSlots = defaultEntities,
            userCustomizedStartDate = false,
            userCustomizedTimeSlots = false
        )
        assertFalse(autoOk.requiresConfirmation)
        assertFalse(autoOk.startDateConflictWithUserCustom)
        assertFalse(autoOk.timeSlotsConflictWithUserCustom)

        // 2. User manually calibrated startDate -> MUST prompt confirmation
        val startDateConflict = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = preview,
            existingCourses = listOf(existingCourse),
            existingSessions = listOf(existingSession),
            existingOverrides = emptyList(),
            currentSemesterName = "2026-2027学年第1学期",
            currentStartDateIso = "2026-08-31",
            currentTimeSlots = defaultEntities,
            userCustomizedStartDate = true,
            userCustomizedTimeSlots = false
        )
        assertTrue(startDateConflict.requiresConfirmation)
        assertTrue(startDateConflict.startDateConflictWithUserCustom)

        // 3. Legacy user whose DB time slots differ from defaults (even with flag=false) -> MUST prompt confirmation!
        assertTrue(JwxtSyncStateMachine.hasCustomizedTimeSlotsComparedToDefault(customEntities))
        assertFalse(JwxtSyncStateMachine.hasCustomizedTimeSlotsComparedToDefault(defaultEntities))
        val slotConflict = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = preview,
            existingCourses = listOf(existingCourse),
            existingSessions = listOf(existingSession),
            existingOverrides = emptyList(),
            currentSemesterName = "2026-2027学年第1学期",
            currentStartDateIso = "2026-09-07",
            currentTimeSlots = customEntities,
            userCustomizedStartDate = false,
            userCustomizedTimeSlots = false
        )
        assertTrue(slotConflict.requiresConfirmation)
        assertTrue(slotConflict.timeSlotsConflictWithUserCustom)
    }

    @Test
    fun l1ScriptsAndDiagnosticLogEnforceOriginAllowlistTimeoutAndPrivacyRedaction() {
        val l1Script = JwxtApiSyncScripts.buildL1JsonSyncScript(runId = 7, preferredXnxq = "2026-2027-1")
        val metaScript = JwxtApiSyncScripts.buildCalendarMetaEnrichScript(runId = 8, preferredXnxq = "2026-2027-1")

        for (js in listOf(l1Script, metaScript)) {
            assertTrue("Must enforce https://tls.ccsut.cn origin check", js.contains("window.location.protocol !== 'https:'") && js.contains("tls.ccsut.cn"))
            assertTrue("Must enforce AbortController request timeout", js.contains("AbortController"))
            assertFalse("Must never touch document.cookie", js.contains("document.cookie"))
            assertFalse("Must never touch localStorage", js.contains("localStorage"))
            assertFalse("Must never touch sessionStorage", js.contains("sessionStorage"))
            assertFalse("Must never touch password fields", js.contains("password"))
            assertFalse("Must never scrape student name", js.contains("xsxm"))
        }

        assertTrue(l1Script.contains("ALLOWED_PATHS"))
        assertTrue(l1Script.contains("/admin/xsd/pkgl/xskb/queryKbForXsd"))
        assertTrue(l1Script.contains("/admin/xsd/pkgl/xskb/sdpkkbList"))
        assertTrue(l1Script.contains("/admin/api/getZclistByXnxq"))
        assertTrue(l1Script.contains("Promise.all"))

        // Privacy redaction for student IDs, xhid, phone numbers, cookies, tokens
        val log = SyncDiagnosticLog()
        log.record("L1", "failed xhid=202601020304 xh=202601020305 mobile=13800138000 xm=张三 sid=ABC999 bare=202612345678")
        val text = log.exportText()
        assertFalse(text.contains("202601020304"))
        assertFalse(text.contains("202601020305"))
        assertFalse(text.contains("13800138000"))
        assertFalse(text.contains("张三"))
        assertFalse(text.contains("ABC999"))
        assertFalse(text.contains("202612345678"))
        assertTrue(text.contains("[REDACTED]"))
    }
}
