package com.personal.campus.schedule

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.importer.JwxtApiSyncScripts
import com.personal.campus.schedule.data.importer.JwxtAutoSyncScripts
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.L1FailureAction
import com.personal.campus.schedule.data.importer.L1FailureCategory
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.usecase.WeekCalculator
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Real Android 15 Emulator instrumentation tests for V1.3.0:
 * 1) L1 primary JSON API sync on authenticated `https://tls.ccsut.cn` WebView using `/xsd/` endpoints
 *    (zero schedule-iframe / Raqsoft navigation needed)
 * 2) L1 `/xsd/` 404 compat fallback -> HTTP 403 permission denial -> automatic L2 Excel degradation
 *    (verifying HTTP 403 does NOT force relogin and calendar metadata enrichment still works!)
 * 3) L1 genuine HTTP 401 auth expiration -> classifies AUTH_EXPIRED + PROMPT_RELOGIN without degrading or looping
 * 4) Real Room v2 transactional commit of official startDate, totalWeeks & validated timeSlots +
 *    defense-in-depth rejection of corrupted timeSlots + preservation of MANUAL courses
 */
@RunWith(AndroidJUnit4::class)
class V130JsonSyncEmulatorTest {

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun l1JsonApiSyncSucceedsWithXsdEndpointsAndCalendarMetaWithoutMenuNavigation() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext

        val jwxtAdminHtml = """<!DOCTYPE html><html><head><meta charset="utf-8"><title>教务首页</title></head><body><h1>教务首页</h1></body></html>"""
        val queryKbHtml = """
            <!DOCTYPE html><html><body>
              <input type="hidden" id="xhid" value="MOCK_XHID_001" />
              <input type="hidden" id="xnxq" value="2026-2027-1" />
              <input type="hidden" id="xqdm" value="01" />
            </body></html>
        """.trimIndent()
        val zclistJson = buildMock20WeekZclistJson()
        val kbJson = """
            {"ret":0,"data":[
              {"kcmc":"高等数学1(上)","tmc":"邱老师","croommc":"7-北303","xingqi":1,"djc":3,"zcstr":"5,6,7,8,9,10,11,12,13,14,15,16,17,18"},
              {"kcmc":"高等数学1(上)","tmc":"邱老师","croommc":"7-北303","xingqi":1,"djc":4,"zcstr":"5,6,7,8,9,10,11,12,13,14,15,16,17,18"},
              {"kcmc":"大学英语&nbsp;A1","tmc":"周老师","croommc":"4-北105","xingqi":3,"djc":3,"djs":2,"zcstr":"6-17"},
              {"kcmc":"体育1","tmc":"向老师","croommc":"C-操场","xingqi":1,"djc":7,"djs":2,"zcstr":"1-15(单)"}
            ]}
        """.trimIndent()

        val requestedPaths = CopyOnWriteArrayList<String>()
        val resultXnxq = AtomicReference<String?>(null)
        val resultZclist = AtomicReference<String?>(null)
        val resultKb = AtomicReference<String?>(null)
        val resultPath = AtomicReference<String?>(null)
        val failureRef = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true

            val bridge = object {
                @JavascriptInterface
                fun reportL1SyncSuccess(runId: Int, xnxq: String, zc: String, kb: String, usedPath: String) {
                    resultXnxq.set(xnxq)
                    resultZclist.set(zc)
                    resultKb.set(kb)
                    resultPath.set(usedPath)
                    latch.countDown()
                }

                @JavascriptInterface
                fun reportL1SyncFailure(runId: Int, kind: String, http: Int, url: String, snip: String) {
                    failureRef.set("$kind:$http:$url:$snip")
                    latch.countDown()
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (uri.host != "tls.ccsut.cn") return null
                    val path = uri.path.orEmpty()
                    requestedPaths.add(path)
                    return when (path) {
                        "/admin" -> htmlResp(jwxtAdminHtml)
                        "/admin/xsd/pkgl/xskb/queryKbForXsd" -> htmlResp(queryKbHtml)
                        "/admin/api/getZclistByXnxq" -> jsonResp(200, "OK", zclistJson)
                        "/admin/xsd/pkgl/xskb/sdpkkbList" -> jsonResp(200, "OK", kbJson)
                        else -> jsonResp(404, "Not Found", """{"ret":-1}""")
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url == "https://tls.ccsut.cn/admin") {
                        assertTrue(JwxtSyncStateMachine.isTrustedJwxtOrigin(url))
                        mainHandler.post {
                            wv.evaluateJavascript(
                                JwxtApiSyncScripts.buildL1JsonSyncScript(runId = 1, preferredXnxq = "2026-2027-1"),
                                null
                            )
                        }
                    }
                }
            }
            wv.loadUrl("https://tls.ccsut.cn/admin")
        }

        val done = latch.await(15, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue("L1 JSON sync should complete cleanly; fail=${failureRef.get()}, paths=$requestedPaths", done)
        assertEquals(null, failureRef.get())
        assertEquals("/admin/xsd/pkgl/xskb/sdpkkbList", resultPath.get())
        assertEquals("2026-2027-1", resultXnxq.get())
        assertTrue(requestedPaths.contains("/admin/xsd/pkgl/xskb/queryKbForXsd"))
        assertTrue(requestedPaths.contains("/admin/api/getZclistByXnxq"))
        assertTrue(requestedPaths.contains("/admin/xsd/pkgl/xskb/sdpkkbList"))
        assertFalse("Should not hit legacy non-xsd path when /xsd/ succeeds", requestedPaths.contains("/admin/pkgl/xskb/sdpkkbList"))

        val parsed = JwxtSyncStateMachine.parseSdpkkbListJson(resultKb.get()!!, resultXnxq.get())
        val cal = JwxtSyncStateMachine.validateCalendarInfo(
            JwxtSyncStateMachine.parseZclistResponse(resultZclist.get()!!),
            expectedXnxq = resultXnxq.get(),
            parsedCourseMaxWeek = parsed.detectedMaxWeek
        )
        assertEquals(3, parsed.candidates.size)
        assertEquals("2026-09-07", cal.startDateIso)
        assertEquals(20, cal.totalWeeks)
        assertEquals(10, cal.timeSlots.size)
        assertEquals("08:20" to "09:05", cal.timeSlots[0])
        assertEquals("20:15" to "21:00", cal.timeSlots[9])
    }

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun l1Http404CompatFallbackAnd403PermissionDeniedDegradeAutomaticallyToL2Excel() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        val jwxtHomeHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>教务首页</title></head>
            <body>
              <a href="javascript:void(0)" id="menuMyKb">我的课表</a>
              <div id="workspace" style="width:100%;height:500px;"></div>
              <script>
                document.getElementById('menuMyKb').addEventListener('click', function() {
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '500px';
                  ifr.src = 'https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd';
                  document.getElementById('workspace').appendChild(ifr);
                });
              </script>
            </body></html>
        """.trimIndent()

        val compatQueryKbHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <input type="hidden" id="xhid" value="MOCK_XHID_002" />
              <input type="hidden" id="xnxq" value="2026-2027-1" />
              <input type="hidden" id="xqdm" value="01" />
              <select id="xnxqSel"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button id="btnPrint" type="button">打印</button>
              <table><tr><th>节次</th><th>星期一</th></tr><tr><td>1-2</td><td>数据结构 张老师【1-16周】 4-南302</td></tr></table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                document.getElementById('btnPrint').addEventListener('click', function() {
                  var menu = document.createElement('div');
                  menu.innerHTML = '<a href="javascript:void(0)" id="optExcel">导出Excel</a>';
                  document.body.appendChild(menu);
                  document.getElementById('optExcel').addEventListener('click', function() {
                    var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                    var a = document.createElement('a');
                    a.href = url;
                    a.download = 'l2-fallback.xlsx';
                    document.body.appendChild(a);
                    a.click();
                  });
                });
              </script>
            </body></html>
        """.trimIndent()

        val events = CopyOnWriteArrayList<String>()
        val enrichedCalendar = AtomicReference<String?>(null)
        val previewRef = AtomicReference<ImportPreviewResult?>(null)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            var runId = 1

            val bridge = object {
                @JavascriptInterface
                fun reportL1SyncSuccess(id: Int, xnxq: String, zc: String, kb: String, path: String) {
                    events.add("UNEXPECTED_L1_SUCCESS")
                    latch.countDown()
                }

                @JavascriptInterface
                fun reportL1SyncFailure(id: Int, kind: String, http: Int, url: String, snip: String) {
                    mainHandler.post {
                        val decision = JwxtSyncStateMachine.classifyL1Failure(http, url, snip, kind)
                        events.add("L1_FAIL:${decision.category}:${decision.action}")
                        assertEquals(L1FailureCategory.PERMISSION_DENIED, decision.category)
                        assertEquals(L1FailureAction.DEGRADE_TO_L2_EXCEL, decision.action)
                        // Degrade to L2 Excel + passive calendar enrichment without clearing session!
                        runId += 1
                        wv.evaluateJavascript(JwxtApiSyncScripts.buildCalendarMetaEnrichScript(runId, "2026-2027-1"), null)
                        runId += 1
                        wv.evaluateJavascript(JwxtAutoSyncScripts.buildLocateMyScheduleScript(runId), null)
                    }
                }

                @JavascriptInterface
                fun reportCalendarMetaEnriched(id: Int, xnxq: String, zc: String) {
                    enrichedCalendar.set(zc)
                    events.add("CAL_META_ENRICHED")
                }

                @JavascriptInterface
                fun reportScheduleLocated(id: Int, outcome: String, diag: String) {
                    mainHandler.post {
                        events.add("L2_LOCATE:$outcome")
                        if (outcome == "already_in_frame" || outcome == "clicked_menu_iframe") {
                            runId += 1
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildWaitScheduleReadyScript(runId), null)
                        }
                    }
                }

                @JavascriptInterface
                fun reportScheduleReady(id: Int, ready: Boolean, diag: String) {
                    mainHandler.post {
                        events.add("L2_READY:$ready")
                        if (ready) {
                            runId += 1
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildPrintAndExportScript(runId, false), null)
                        }
                    }
                }

                @JavascriptInterface
                fun reportExportStep(id: Int, step: String, diag: String) {
                    events.add("L2_EXPORT:$step")
                }

                @JavascriptInterface
                fun reportBinaryExport(dataUrl: String, fileName: String, originTag: String) {
                    try {
                        previewRef.set(JwxtExcelDownloader.parseFromBlobDataUrl(dataUrl, fileName, context.cacheDir))
                        events.add("L2_PARSED")
                    } finally {
                        latch.countDown()
                    }
                }

                @JavascriptInterface
                fun reportBinaryExportError(reason: String, hint: String) {
                    events.add("L2_BIN_ERR:$reason")
                    latch.countDown()
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.setDownloadListener { url, _, disp, mime, _ ->
                val name = JwxtOnlineImportConfig.extractFileNameFromDisposition(disp, url, mime)
                val escaped = url.replace("'", "\\'")
                val js = """
                    (function(){
                      fetch('$escaped').then(function(r){return r.blob();}).then(function(b){
                        var fr = new FileReader();
                        fr.onloadend = function(){ JwxtSyncBridge.reportBinaryExport(String(fr.result), '$name', 'l2-test'); };
                        fr.readAsDataURL(b);
                      });
                    })();
                """.trimIndent()
                wv.evaluateJavascript(js, null)
            }

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (uri.host != "tls.ccsut.cn") return null
                    return when (uri.path.orEmpty()) {
                        "/admin" -> htmlResp(jwxtHomeHtml)
                        // Primary /xsd/ queryKb returns 404 -> tests automatic compat fallback to /admin/pkgl/...
                        "/admin/xsd/pkgl/xskb/queryKbForXsd" -> jsonResp(404, "Not Found", """{"ret":-1}""")
                        "/admin/pkgl/xskb/queryKbForXsd" -> htmlResp(compatQueryKbHtml)
                        // Schedule JSON API returns HTTP 403 permission denied -> MUST degrade to L2 (NOT relogin!)
                        "/admin/pkgl/xskb/sdpkkbList",
                        "/admin/xsd/pkgl/xskb/sdpkkbList" -> jsonResp(403, "Forbidden", """{"ret":-1,"msg":"无权限访问"}""")
                        "/admin/api/getZclistByXnxq" -> jsonResp(200, "OK", buildMock20WeekZclistJson())
                        else -> null
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url == "https://tls.ccsut.cn/admin") {
                        mainHandler.post {
                            wv.evaluateJavascript(
                                JwxtApiSyncScripts.buildL1JsonSyncScript(runId = runId, preferredXnxq = "2026-2027-1"),
                                null
                            )
                        }
                    }
                }
            }
            wv.loadUrl("https://tls.ccsut.cn/admin")
        }

        val done = latch.await(20, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue("L1 403 -> L2 Excel fallback should finish cleanly; events=$events", done)
        assertTrue("Must classify 403 as PERMISSION_DENIED + DEGRADE_TO_L2_EXCEL; events=$events", events.contains("L1_FAIL:PERMISSION_DENIED:DEGRADE_TO_L2_EXCEL"))
        assertNotNull("Expected L2 Excel preview after degradation; events=$events", previewRef.get())
        assertEquals(1, previewRef.get()!!.candidates.size)
        assertEquals("数据结构", previewRef.get()!!.candidates[0].name)
        assertNotNull("Passive calendar metadata enrichment should still succeed", enrichedCalendar.get())
    }

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun l1Http401ClassifiesAsAuthExpiredAndPromptsReloginWithoutLooping() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext

        val l1Hits = AtomicInteger(0)
        val decisionRef = AtomicReference<Pair<L1FailureCategory, L1FailureAction>?>(null)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true

            val bridge = object {
                @JavascriptInterface
                fun reportL1SyncSuccess(id: Int, xnxq: String, zc: String, kb: String, path: String) {
                    latch.countDown()
                }

                @JavascriptInterface
                fun reportL1SyncFailure(id: Int, kind: String, http: Int, url: String, snip: String) {
                    val decision = JwxtSyncStateMachine.classifyL1Failure(http, url, snip, kind)
                    decisionRef.set(decision.category to decision.action)
                    latch.countDown()
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (uri.host != "tls.ccsut.cn") return null
                    return when (uri.path.orEmpty()) {
                        "/admin" -> htmlResp("<!DOCTYPE html><html><body>ok</body></html>")
                        "/admin/xsd/pkgl/xskb/queryKbForXsd" -> {
                            l1Hits.incrementAndGet()
                            jsonResp(401, "Unauthorized", """{"ret":1,"msg":"登录已过期"}""")
                        }
                        else -> jsonResp(404, "Not Found", "")
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url == "https://tls.ccsut.cn/admin") {
                        mainHandler.post {
                            wv.evaluateJavascript(
                                JwxtApiSyncScripts.buildL1JsonSyncScript(runId = 1, preferredXnxq = "2026-2027-1"),
                                null
                            )
                        }
                    }
                }
            }
            wv.loadUrl("https://tls.ccsut.cn/admin")
        }

        val done = latch.await(15, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue("401 auth failure should report promptly", done)
        assertEquals(L1FailureCategory.AUTH_EXPIRED to L1FailureAction.PROMPT_RELOGIN, decisionRef.get())
        assertEquals("Must stop immediately on 401 without retrying", 1, l1Hits.get())
    }

    @Test
    fun roomCommitAtomicallyPersistsValidatedCalendarMetaAndTimeSlotsAndProtectsManualCourses() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ScheduleRepository(db)
            val sem = repo.ensureInitialized()

            // Add a manual course first to prove L1 import preserves MANUAL courses cleanly
            repo.addManualCourse(
                semesterId = sem.id,
                input = CourseFormInput(
                    name = "个人自习",
                    teacher = "",
                    location = "图书馆3F",
                    dayOfWeek = 5,
                    startSection = 9,
                    endSection = 10,
                    weekMask = WeekMaskUtils.fromRange(1, 16),
                    colorIndex = 2,
                    note = "手动添加"
                )
            )

            // Parse mock L1 JSON + validated 20-week calendar & 10 custom official time slots
            val kbJson = """
                {"ret":0,"data":[
                  {"kcmc":"线性代数","tmc":"李老师","croommc":"3-东108","xingqi":1,"djc":1,"djs":2,"zcstr":"1-16"}
                ]}
            """.trimIndent()
            val rawPreview = JwxtSyncStateMachine.parseSdpkkbListJson(kbJson, "2026-2027-1")
            val validCal = JwxtSyncStateMachine.validateCalendarInfo(
                JwxtSyncStateMachine.parseZclistResponse(buildMock20WeekZclistJson(firstStart = "08:00", firstEnd = "08:45")),
                expectedXnxq = "2026-2027-1",
                parsedCourseMaxWeek = rawPreview.detectedMaxWeek
            )
            assertEquals("2026-09-07", validCal.startDateIso)
            assertEquals(10, validCal.timeSlots.size)

            val enriched = rawPreview.copy(
                detectedStartDateIso = validCal.startDateIso,
                detectedMaxWeek = validCal.totalWeeks ?: rawPreview.detectedMaxWeek,
                detectedTimeSlots = validCal.timeSlots
            )

            val summary = repo.commitImport(
                semesterId = sem.id,
                preview = enriched,
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = true,
                confirmedStartDateIso = enriched.detectedStartDateIso,
                applyDetectedTimeSlots = true,
                detectedTimeSlots = enriched.detectedTimeSlots
            )
            assertEquals(1, summary.insertedCount)

            // Verify SemesterEntity & TimeSlotEntity persisted accurately
            val updatedSem = repo.ensureInitialized()
            assertEquals("2026-2027学年第1学期", updatedSem.name)
            assertEquals("2026-09-07", updatedSem.startDate)
            assertEquals(20, updatedSem.totalWeeks)

            val persistedSlots = repo.getTimeSlotsSnapshot(updatedSem.id)
            assertEquals(10, persistedSlots.size)
            assertEquals("08:00", persistedSlots[0].startTime)
            assertEquals("08:45", persistedSlots[0].endTime)

            // Verify WeekCalculator computes exact current teaching week from synced startDate
            assertEquals(
                3,
                WeekCalculator.calculateCurrentWeek(
                    startDateIso = updatedSem.startDate,
                    totalWeeks = updatedSem.totalWeeks,
                    today = LocalDate.of(2026, 9, 21)
                ).rawWeek
            )

            // Verify manual course survived REPLACE_IMPORTED_KEEP_MANUAL untouched
            val sessions = repo.getSessionsSnapshot(updatedSem.id)
            assertEquals(2, sessions.size)
            assertTrue(sessions.any { it.source == SessionSource.MANUAL && it.location == "图书馆3F" })
            assertTrue(sessions.any { it.source == SessionSource.IMPORTED && it.location == "3-东108" })

            // Defense-in-depth: attempting commitImport with corrupted/overlapping timeSlots MUST NOT overwrite valid DB slots!
            val corruptedSlots = listOf("08:00" to "08:05", "08:02" to "08:10", "09:00" to "08:30", "10:00" to "10:45")
            repo.commitImport(
                semesterId = updatedSem.id,
                preview = enriched.copy(detectedTimeSlots = corruptedSlots),
                mode = ImportMode.MERGE_SKIP_DUPLICATES,
                applyDetectedSemesterMeta = false,
                confirmedStartDateIso = null,
                applyDetectedTimeSlots = true,
                detectedTimeSlots = corruptedSlots
            )
            val slotsAfterCorrupted = repo.getTimeSlotsSnapshot(updatedSem.id)
            assertEquals("Valid 10 timeSlots must remain intact after rejected anomalous payload", 10, slotsAfterCorrupted.size)
            assertEquals("08:00", slotsAfterCorrupted[0].startTime)
            assertEquals("08:45", slotsAfterCorrupted[0].endTime)
        } finally {
            db.close()
        }
    }

    private fun buildMock20WeekZclistJson(firstStart: String = "08:20", firstEnd: String = "09:05"): String {
        val weeks = (1..20).joinToString(",") { w ->
            val d = LocalDate.of(2026, 9, 7).plusWeeks((w - 1).toLong())
            """{"zc":$w,"minrq":"$d"}"""
        }
        val slots = """
            {"jc":1,"kssj":"$firstStart","jssj":"$firstEnd"},
            {"jc":2,"kssj":"09:15","jssj":"10:00"},
            {"jc":3,"kssj":"10:20","jssj":"11:05"},
            {"jc":4,"kssj":"11:15","jssj":"12:00"},
            {"jc":5,"kssj":"14:00","jssj":"14:45"},
            {"jc":6,"kssj":"14:55","jssj":"15:40"},
            {"jc":7,"kssj":"16:00","jssj":"16:45"},
            {"jc":8,"kssj":"16:55","jssj":"17:40"},
            {"jc":9,"kssj":"19:20","jssj":"20:05"},
            {"jc":10,"kssj":"20:15","jssj":"21:00"}
        """.trimIndent()
        return """{"ret":0,"data":{"zclist":[$weeks],"jcsjszList":[$slots]}}"""
    }

    private fun htmlResp(html: String): WebResourceResponse =
        WebResourceResponse("text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))

    private fun jsonResp(status: Int, reason: String, body: String): WebResourceResponse =
        WebResourceResponse("application/json", "UTF-8", status, reason, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))

    private fun buildSyntheticXlsx(): ByteArray {
        val sheetXml = """<?xml version="1.0" encoding="UTF-8"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="4"><c r="A4" t="inlineStr"><is><t>节次</t></is></c><c r="B4" t="inlineStr"><is><t>星期一</t></is></c><c r="C4" t="inlineStr"><is><t>星期二</t></is></c><c r="D4" t="inlineStr"><is><t>星期三</t></is></c></row>
<row r="5"><c r="A5" t="n"><v>1.0</v></c><c r="B5" t="inlineStr"><is><t>数据结构

张老师【1-16周】
4-南302</t></is></c></row>
<row r="6"><c r="A6" t="n"><v>2.0</v></c><c r="B6" t="inlineStr"><is><t>数据结构

张老师【1-16周】
4-南302</t></is></c></row>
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
