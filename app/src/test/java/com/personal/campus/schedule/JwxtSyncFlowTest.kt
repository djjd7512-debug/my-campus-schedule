package com.personal.campus.schedule

import com.personal.campus.schedule.data.importer.ExcelBinaryFormat
import com.personal.campus.schedule.data.importer.JwxtAutoSyncScripts
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.SessionExpiredException
import com.personal.campus.schedule.data.importer.SyncDiagnosticLog
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.ui.importer.buildStandardMobileUserAgent
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JwxtSyncFlowTest {

    @Test
    fun diagnosticLogStrictlyRedactsCredentialsCookiesTokensAndQueryStrings() {
        val log = SyncDiagnosticLog()
        log.recordUrlEvent(
            category = "NAV",
            action = "redirect",
            rawUrl = "https://auth.ccsut.cn/backstage/cas/login?ticket=ST-SECRET-999&username=202600000001&password=mySecretPass#frag",
            extra = "cookie=JSESSIONID=ABCD1234 token=tok_xyz xhid=998877"
        )

        val exported = log.exportText()
        assertFalse("Must never contain ticket value", exported.contains("ST-SECRET-999"))
        assertFalse("Must never contain username value", exported.contains("202600000001"))
        assertFalse("Must never contain password value", exported.contains("mySecretPass"))
        assertFalse("Must never contain cookie value", exported.contains("JSESSIONID=ABCD1234"))
        assertFalse("Must never contain token value", exported.contains("tok_xyz"))
        assertFalse("Must never contain xhid value", exported.contains("998877"))
        assertTrue("Should preserve sanitized host and path", exported.contains("https://auth.ccsut.cn/backstage/cas/login"))
        assertTrue("Should contain redacted marker", exported.contains("[REDACTED]"))
    }

    @Test
    fun standardMobileUserAgentStripsWebViewMarkers() {
        val rawWebViewUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.6478.122 Mobile Safari/537.36"
        val cleaned = buildStandardMobileUserAgent(rawWebViewUa)
        assertFalse("Should remove wv marker", cleaned.contains("; wv)"))
        assertFalse("Should remove Version/4.0 marker", cleaned.contains("Version/4.0"))
        assertTrue("Should preserve Chrome Mobile UA", cleaned.contains("Chrome/126.0.6478.122 Mobile Safari/537.36"))
    }

    @Test
    fun consoleErrorLoggingRedactsSensitiveValues() {
        val log = SyncDiagnosticLog()
        log.record("JS_ERROR", "https://auth.ccsut.cn/backstage/cas/login?ticket=SECRET123:42 | Failed csrf=abc999 password=pass1")
        val text = log.exportText()
        assertFalse(text.contains("SECRET123"))
        assertFalse(text.contains("abc999"))
        assertFalse(text.contains("pass1"))
        assertTrue(text.contains("https://auth.ccsut.cn/backstage/cas/login"))
    }

    @Test
    fun urlClassifierAndShortcutFallbackWorkAsExpected() {
        assertEquals(JwxtPageCategory.AUTH_LOGIN, JwxtSyncStateMachine.classifyUrl("https://auth.ccsut.cn/backstage/cas/login"))
        assertEquals(JwxtPageCategory.AUTH_LOGIN, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/login"))
        assertEquals(JwxtPageCategory.GATEWAY, JwxtSyncStateMachine.classifyUrl("https://zts.ccsut.cn/portal/shortcut.html?t=abc"))
        assertEquals(JwxtPageCategory.PORTAL_HOME, JwxtSyncStateMachine.classifyUrl("https://ehall.ccsut.cn/"))
        assertEquals(JwxtPageCategory.JWXT_HOME, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin?sfjrxk=1"))
        assertEquals(JwxtPageCategory.JWXT_MODULE_SHELL, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/indexMain/d8184de78b624cffb8abb3cad774121d"))
        assertEquals(JwxtPageCategory.JWXT_MODULE_SHELL, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/indexMain/b3205e6900c846d1acfdc9f5bcb086ae"))
        assertEquals(JwxtPageCategory.JWXT_SCHEDULE_PAGE, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd"))
        assertEquals(JwxtPageCategory.JWXT_SCHEDULE_PAGE, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/pkgl/xskb/printKb"))
        assertEquals(JwxtPageCategory.JWXT_APP, JwxtSyncStateMachine.classifyUrl("https://tls.ccsut.cn/admin/caslogin"))
        assertTrue(JwxtSyncStateMachine.isPrintSubpageUrl("https://tls.ccsut.cn/admin/pkgl/xskb/printKb?xnxq=2026-2027-1"))
        assertFalse(JwxtSyncStateMachine.isPrintSubpageUrl("https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd"))

        assertTrue(JwxtOnlineImportConfig.isOfficialSchoolHost("ehall.ccsut.cn"))
        assertTrue(JwxtOnlineImportConfig.isOfficialSchoolHost("tls.ccsut.cn"))
        assertTrue(JwxtOnlineImportConfig.isOfficialSchoolHost("auth.ccsut.cn"))
        assertTrue(JwxtOnlineImportConfig.isOfficialSchoolHost("zts.ccsut.cn"))
        assertFalse(JwxtOnlineImportConfig.isOfficialSchoolHost("evil-ccsut.cn.example.com"))

        assertTrue(JwxtOnlineImportConfig.isShortcutUrl(JwxtOnlineImportConfig.PERSONAL_SCHEDULE_SHORTCUT_URL))
        assertEquals(
            JwxtOnlineImportConfig.JWXT_ADMIN_URL,
            JwxtOnlineImportConfig.resolveShortcutFallback(JwxtOnlineImportConfig.PERSONAL_SCHEDULE_SHORTCUT_URL)
        )
    }

    @Test
    fun semesterNormalizationAndChangeDetectionWorksAcrossFormats() {
        assertEquals("2026-2027-1", JwxtSyncStateMachine.normalizeSemesterKey("2026-2027学年第1学期"))
        assertEquals("2026-2027-1", JwxtSyncStateMachine.normalizeSemesterKey("2026-2027学年第一学期"))
        assertEquals("2026-2027-1", JwxtSyncStateMachine.normalizeSemesterKey("2026-2027-1"))
        assertEquals("2026-2027-2", JwxtSyncStateMachine.normalizeSemesterKey("2026-2027 学年 第二学期"))

        assertFalse(JwxtSyncStateMachine.isSemesterChanged("2026-2027学年第1学期", "2026-2027学年第一学期"))
        assertFalse(JwxtSyncStateMachine.isSemesterChanged("2026-2027学年第1学期", "2026-2027-1"))
        assertFalse(JwxtSyncStateMachine.isSemesterChanged("2026-2027学年第1学期", null))
        assertTrue(JwxtSyncStateMachine.isSemesterChanged("2026-2027学年第1学期", "2026-2027学年第2学期"))
        assertTrue(JwxtSyncStateMachine.isSemesterChanged("2025-2026学年第2学期", "2026-2027学年第1学期"))
    }

    @Test
    fun sessionVerificationRequiresJsonRetZero() {
        assertTrue(JwxtSyncStateMachine.isSessionValidFromGetXlzc("""{"ret":0,"msg":"ok","data":{"zc":17}}"""))
        assertFalse(JwxtSyncStateMachine.isSessionValidFromGetXlzc("""{"ret":1,"msg":"not login"}"""))
        assertFalse(JwxtSyncStateMachine.isSessionValidFromGetXlzc("<html><body>CAS Login</body></html>"))
        assertFalse(JwxtSyncStateMachine.isSessionValidFromGetXlzc(""))
    }

    @Test
    fun extractsContentDispositionFilenamesSafely() {
        assertEquals(
            "个人课表.xlsx",
            JwxtOnlineImportConfig.extractFileNameFromDisposition(
                "attachment; filename*=UTF-8''%E4%B8%AA%E4%BA%BA%E8%AF%BE%E8%A1%A8.xlsx"
            )
        )
        assertEquals(
            "xskb_export.xls",
            JwxtOnlineImportConfig.extractFileNameFromDisposition(
                "attachment; filename=\"../evil/xskb_export.xls\""
            )
        )
    }

    @Test
    fun parsesOfficialQueryKbMetadataZclistAndSdpkkbListFallback() {
        val sampleHtml = """
            <form>
              <input type="hidden" id="xnxq" value="2026-2027-1" />
              <input type="hidden" id="xhid" value="SYNTHETIC_ID" />
              <input type="hidden" id="xqdm" value="01" />
              <a onclick="location.href='/admin/pkgl/xskb/exportKbExcel'">导出课表</a>
            </form>
        """.trimIndent()

        val meta = JwxtSyncStateMachine.extractQueryKbMetadata(sampleHtml)
        assertNotNull(meta)
        assertEquals("2026-2027-1", meta!!.xnxq)
        assertEquals("SYNTHETIC_ID", meta.xhid)
        assertEquals("01", meta.xqdm)
        assertTrue(meta.discoveredExportUrls.contains("https://tls.ccsut.cn/admin/pkgl/xskb/exportKbExcel"))

        val zclistJson = """
            {"ret":0,"data":{
              "zclist":[{"minrq":"2026-09-07"},{"minrq":"2026-09-14"},{"minrq":"2026-09-21"}],
              "jcsjszList":[{"jc":1,"kssj":"8:20","jssj":"9:05"},{"jc":2,"kssj":"9:15","jssj":"10:00"}]
            }}
        """.trimIndent()
        val cal = JwxtSyncStateMachine.parseZclistResponse(zclistJson)
        assertNotNull(cal)
        assertEquals("2026-09-07", cal!!.startDateIso)
        assertEquals(3, cal.totalWeeks)
        assertEquals("08:20" to "09:05", cal.periods[0])

        val kbJson = """
            {"ret":0,"data":[
              {"kcmc":"高等数学","tmc":"张老师","croommc":"7-北303","xingqi":1,"djc":3,"zcstr":"5,6,7,8"},
              {"kcmc":"高等数学","tmc":"张老师","croommc":"7-北303","xingqi":1,"djc":4,"zcstr":"5,6,7,8"},
              {"kcmc":"大学英语&nbsp;A1","tmc":"<b>周老师</b>","croommc":"4-北105","xingqi":3,"djc":1,"zcstr":"6,10,11,12"}
            ]}
        """.trimIndent()
        val preview = JwxtSyncStateMachine.parseSdpkkbListJson(kbJson, "2026-2027-1")
        assertEquals("2026-2027学年第1学期", preview.detectedSemesterName)
        assertEquals(2, preview.candidates.size)
        val math = preview.candidates.first { it.name == "高等数学" }
        assertEquals(3, math.startSection)
        assertEquals(4, math.endSection)
        assertEquals("5-8周", WeekMaskUtils.format(math.weekMask))

        val eng = preview.candidates.first { it.name.contains("大学英语") }
        assertEquals("大学英语 A1", eng.name)
        assertEquals("周老师", eng.teacher)
        assertEquals("6,10-12周", WeekMaskUtils.format(eng.weekMask))
    }

    @Test
    fun downloaderDetectsLoginHtmlAndAlwaysCleansTempFiles() {
        val tempCacheRoot = Files.createTempDirectory("jwxt_dl_test").toFile()
        try {
            // 1. HTML login response must throw SessionExpiredException and leave no temp files
            val htmlBytes = "<!DOCTYPE html><html><form>统一身份认证</form></html>".toByteArray()
            assertEquals(ExcelBinaryFormat.HTML_OR_LOGIN_PAGE, JwxtOnlineImportConfig.detectExcelMagic(htmlBytes))

            var threwExpired = false
            try {
                JwxtExcelDownloader.validateWriteParseAndCleanup(htmlBytes, "schedule.xlsx", tempCacheRoot)
            } catch (_: SessionExpiredException) {
                threwExpired = true
            }
            assertTrue("HTML login page must trigger SessionExpiredException", threwExpired)
            assertTrue(
                "Temp dir must be empty after failed download",
                JwxtExcelDownloader.getTempDir(tempCacheRoot).listFiles().orEmpty().isEmpty()
            )

            // 2. Valid synthetic .xlsx must parse cleanly AND delete temp file immediately in finally
            val validXlsx = buildTinySyntheticXlsx()
            val preview = JwxtExcelDownloader.validateWriteParseAndCleanup(validXlsx, "xskb.xlsx", tempCacheRoot)
            assertEquals(1, preview.candidates.size)
            assertEquals("线性代数", preview.candidates[0].name)
            assertTrue(
                "Temp file must be deleted after parsing",
                JwxtExcelDownloader.getTempDir(tempCacheRoot).listFiles().orEmpty().isEmpty()
            )
        } finally {
            tempCacheRoot.deleteRecursively()
        }
    }

    @Test
    fun confirmationPolicyProtectsFirstSyncOverridesAndManualConflicts() {
        val cand = ImportCourseCandidate(
            name = "高等数学",
            teacher = "张老师",
            location = "7-北303",
            dayOfWeek = 1,
            startSection = 3,
            endSection = 4,
            weekMask = WeekMaskUtils.fromRange(1, 16),
            weekExpressionRaw = "1-16周"
        )
        val preview = ImportPreviewResult(
            fileName = "sync.xlsx",
            detectedSemesterName = "2026-2027学年第1学期",
            detectedMaxWeek = 16,
            sheetRemark = null,
            candidates = listOf(cand),
            warnings = emptyList()
        )

        // 1. First sync (no imported sessions yet) -> requires confirmation
        val first = JwxtSyncStateMachine.evaluateSyncConfirmation(preview, emptyList(), emptyList(), emptyList())
        assertTrue(first.requiresConfirmation)

        // 2. Subsequent identical sync with no overrides & no manual conflicts -> safe for auto-commit
        val existingCourse = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "张老师")
        val existingImported = CourseSessionEntity(
            id = 10L, courseId = 1L, dayOfWeek = 1, startSection = 3, endSection = 4,
            location = "7-北303", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
        )
        val repeatClean = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview, listOf(existingCourse), listOf(existingImported), emptyList()
        )
        assertFalse(repeatClean.requiresConfirmation)

        // 3. Existing user override present -> MUST require confirmation
        val override = CourseOverrideEntity(
            id = 1L, targetSessionId = 10L, targetWeek = 5, operation = OverrideOperation.MODIFY
        )
        val withOverride = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview, listOf(existingCourse), listOf(existingImported), listOf(override),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertTrue(withOverride.requiresConfirmation)
        assertEquals(1, withOverride.userOverrideCount)

        // 4. Semester changed -> MUST require confirmation
        val semesterChangedDecision = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview.copy(detectedSemesterName = "2026-2027学年第2学期"),
            listOf(existingCourse),
            listOf(existingImported),
            emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertTrue(semesterChangedDecision.requiresConfirmation)
        assertTrue(semesterChangedDecision.semesterChanged)

        // 5. Same semester formatted differently -> NO false semester-change confirmation
        val sameSemesterVariant = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview.copy(detectedSemesterName = "2026-2027学年第一学期"),
            listOf(existingCourse),
            listOf(existingImported),
            emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertFalse(sameSemesterVariant.requiresConfirmation)
        assertFalse(sameSemesterVariant.semesterChanged)

        // 6. Manual course overlap -> MUST require confirmation
        val manualCourse = CourseEntity(id = 2L, semesterId = 1L, name = "竞赛集训", teacher = "王老师")
        val manualSession = CourseSessionEntity(
            id = 20L, courseId = 2L, dayOfWeek = 2, startSection = 1, endSection = 2,
            location = "实验楼", weekMask = WeekMaskUtils.fromRange(1, 8), source = SessionSource.MANUAL
        )
        val overlappingCand = ImportCourseCandidate(
            name = "大学物理", teacher = "刘老师", location = "3-201",
            dayOfWeek = 2, startSection = 2, endSection = 3,
            weekMask = WeekMaskUtils.fromRange(4, 12), weekExpressionRaw = "4-12周"
        )
        val withManualConflict = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview.copy(candidates = listOf(cand, overlappingCand)),
            listOf(existingCourse, manualCourse),
            listOf(existingImported, manualSession),
            emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertTrue(withManualConflict.requiresConfirmation)
        assertEquals(1, withManualConflict.manualConflictCount)

        // 7. Data completeness guard: empty or drastic (>50%) course drop -> MUST require confirmation
        val emptyPreviewDecision = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview.copy(candidates = emptyList()),
            listOf(existingCourse),
            listOf(existingImported),
            emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertTrue(emptyPreviewDecision.requiresConfirmation)

        val fourImported = (1..4).map { idx ->
            CourseSessionEntity(
                id = 100L + idx, courseId = 1L, dayOfWeek = idx, startSection = 1, endSection = 2,
                location = "7-北30$idx", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
            )
        }
        val drasticDrop = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview, // only 1 candidate vs 4 existing imported (< 50%)
            listOf(existingCourse),
            fourImported,
            emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertTrue(drasticDrop.requiresConfirmation)
    }

    @Test
    fun autoSyncScriptsMeetReliabilityAndPrivacyContracts() {
        val locateJs = JwxtAutoSyncScripts.buildLocateMyScheduleScript(runId = 1)
        val readyJs = JwxtAutoSyncScripts.buildWaitScheduleReadyScript(runId = 2)
        val printJs = JwxtAutoSyncScripts.buildPrintAndExportScript(runId = 3, printSubpageOnly = false)
        val subpageJs = JwxtAutoSyncScripts.buildPrintAndExportScript(runId = 4, printSubpageOnly = true)
        val cancelJs = JwxtAutoSyncScripts.buildCancelScript(nextRunId = 5)

        val allScripts = listOf(locateJs, readyJs, printJs, subpageJs, cancelJs)
        for (js in allScripts) {
            assertTrue(js.isNotBlank())
            assertTrue("Must guard runs with cancellation token", js.contains("__ccsutSyncRunId"))
            assertFalse("Must never rely on fixed screen coordinates", js.contains("elementFromPoint"))
            assertFalse("Must never read cookies", js.contains("document.cookie"))
            assertFalse("Must never read localStorage", js.contains("localStorage"))
            assertFalse("Must never read sessionStorage", js.contains("sessionStorage"))
            assertFalse("Must never access password inputs", js.contains("password"))
        }

        assertTrue("Locate script must support same-origin iframes", locateJs.contains("collectSameOriginDocs"))
        assertTrue("Locate script must use MutationObserver", locateJs.contains("MutationObserver"))
        assertTrue("Locate script must search for 我的课表", locateJs.contains("我的课表"))

        assertTrue("Readiness script must use MutationObserver", readyJs.contains("MutationObserver"))
        assertTrue("Readiness script must inspect semester & course grid", readyJs.contains("hasSemesterControl") && readyJs.contains("hasCourseGrid"))

        assertTrue("Export script must support 打印 -> Excel flow", printJs.contains("打印") && printJs.contains("excel"))
        assertTrue("Export script must exclude PDF exports", printJs.contains("pdf"))
        assertTrue("Export script must exclude unrelated print links and global nav", printJs.contains("isInsideGlobalNavigation") && printJs.contains("成绩"))
        assertTrue("Locate script must ignore /admin dashboard mini-timetable without sem control", locateJs.contains("isDashboardHomeDoc"))
        assertTrue("Subpage export script must support generic export dropdown -> Excel", subpageJs.contains("clicked_subpage_export_menu"))
        assertTrue("Export script must support Raqsoft report iframe Excel icon detection", printJs.contains("raqsoft") && printJs.contains("saveasexcel") && printJs.contains("clicked_report_excel"))
        assertTrue("Export script must support 导出Excel设置 dialog with xlsx, 不分页, formula unchecked and 确定", printJs.contains("导出Excel设置") && printJs.contains("不分页") && printJs.contains("clicked_excel_settings_confirm"))
        assertTrue("Export script must support format radio/select dialogs", printJs.contains("trySelectExcelFormatAndConfirm"))
    }

    private fun buildTinySyntheticXlsx(): ByteArray {
        val sheetXml = """<?xml version="1.0" encoding="UTF-8"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="4"><c r="A4" t="inlineStr"><is><t>节次</t></is></c><c r="B4" t="inlineStr"><is><t>星期一</t></is></c><c r="C4" t="inlineStr"><is><t>星期二</t></is></c><c r="D4" t="inlineStr"><is><t>星期三</t></is></c></row>
<row r="5"><c r="A5" t="n"><v>1.0</v></c><c r="B5" t="inlineStr"><is><t>线性代数

李老师【1-12周】
4-南202</t></is></c></row>
<row r="6"><c r="A6" t="n"><v>2.0</v></c><c r="B6" t="inlineStr"><is><t>线性代数

李老师【1-12周】
4-南202</t></is></c></row>
</sheetData></worksheet>"""
        val wbXml = """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets><sheet xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" name="xskb" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val relsXml = """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>"""
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(n: String, s: String) {
                zos.putNextEntry(ZipEntry(n))
                zos.write(s.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("xl/workbook.xml", wbXml)
            put("xl/_rels/workbook.xml.rels", relsXml)
            put("xl/worksheets/sheet1.xml", sheetXml)
        }
        return baos.toByteArray()
    }
}
