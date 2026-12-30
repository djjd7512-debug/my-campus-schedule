package com.personal.campus.schedule

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.auth.AuthPresentationMode
import com.personal.campus.schedule.data.auth.CasPageInspectionOutcome
import com.personal.campus.schedule.data.auth.NativeAuthScripts
import com.personal.campus.schedule.data.auth.NativeAuthStage
import com.personal.campus.schedule.data.auth.NativeAuthStateMachine
import com.personal.campus.schedule.data.auth.SendCodeOutcome
import com.personal.campus.schedule.data.importer.JwxtApiSyncScripts
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.preferences.AppPreferences
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Real Android 15 Emulator instrumentation tests for V1.4.0 Native SMS Auth (all mocked locally;
 * ZERO real school server calls):
 * 1) End-to-end native SMS flow: tls -> auth.ccsut.cn -> inspect executionKey -> sendCode ->
 *    top-level POST cas/login -> zts.ccsut.cn gateway -> auto caslogin -> getXlzc -> V1.3.0 L1 JSON sync
 * 2) Wrong SMS code stays on auth.ccsut.cn, refreshes executionKey, and succeeds cleanly on retry
 * 3) Security challenge (slider) & 403 native-unavailable fallback cleanly to official WebView +
 *    spoofed cross-origin JS bridge callback strictly rejected
 * 4) Persistent DataStore SMS cooldown, opt-in Remember Account wipe, and local CookieManager clear
 *    preserving Room database schedules intact
 */
@RunWith(AndroidJUnit4::class)
class V140NativeAuthEmulatorTest {

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun nativeSmsAuthFlowCompletesGatewayHandoffAndL1JsonSyncAutomatically() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext

        val casHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>统一身份认证</title></head>
            <body>
              <div>长沙工业学院统一身份认证</div>
              <script>window.__cfg = { flowExecutionKey: "e1s1_emulator_key" };</script>
            </body></html>
        """.trimIndent()
        val gatewayHtml = """<!DOCTYPE html><html><body><div>aTrust 校园网关门户</div></body></html>"""
        val jwxtAdminHtml = """<!DOCTYPE html><html><body><div>教务首页</div></body></html>"""
        val queryKbHtml = """
            <!DOCTYPE html><html><body>
              <input type="hidden" id="xhid" value="MOCK_XHID_V140" />
              <input type="hidden" id="xnxq" value="2026-2027-1" />
              <input type="hidden" id="xqdm" value="01" />
            </body></html>
        """.trimIndent()
        val kbJson = """
            {"ret":0,"data":[
              {"kcmc":"高等数学1(上)","tmc":"邱老师","croommc":"7-北303","xingqi":1,"djc":3,"djs":2,"zcstr":"5-18"},
              {"kcmc":"大学英语A1","tmc":"周老师","croommc":"4-北105","xingqi":3,"djc":3,"djs":2,"zcstr":"6-17"}
            ]}
        """.trimIndent()

        val events = CopyOnWriteArrayList<String>()
        val syncedCoursesCount = AtomicInteger(0)
        val syncedStartDate = AtomicReference<String?>(null)
        val syncedSlotCount = AtomicInteger(0)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true

            var stage = NativeAuthStage.CHECKING_EXISTING_SESSION
            var inspectReqId = 0
            var sendReqId = 0
            var submitReqId = 0
            var syncRunId = 0
            var sessionBound = false

            val bridge = object {
                @JavascriptInterface
                fun reportAuthPageInspected(reqId: Int, hasChallenge: Boolean, execKey: String, snippet: String, afterSubmit: Boolean) {
                    mainHandler.post {
                        val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                            currentPageUrl = wv.url,
                            presentationMode = AuthPresentationMode.NATIVE_GLASS,
                            currentStage = stage,
                            allowedStages = setOf(NativeAuthStage.PREPARING_AUTH),
                            callbackRequestId = reqId,
                            activeRequestId = inspectReqId
                        )
                        assertTrue("Auth inspect bridge guard must allow trusted auth.ccsut.cn", guard.allowed)
                        val out = NativeAuthStateMachine.classifyCasPageOrPostResult(wv.url, snippet, hasChallenge, execKey, afterSubmit)
                        assertTrue("Expected Ready with executionKey", out is CasPageInspectionOutcome.Ready)
                        val key = (out as CasPageInspectionOutcome.Ready).executionKey
                        events.add("INSPECT_OK:$key")

                        // Step 2: Send SMS code
                        stage = NativeAuthStage.SENDING_CODE
                        sendReqId += 1
                        wv.evaluateJavascript(NativeAuthScripts.buildSendSmsCodeScript(sendReqId, "202601020304"), null)
                    }
                }

                @JavascriptInterface
                fun reportSendSmsResult(reqId: Int, http: Int, retryAfter: Int, snippet: String, kind: String) {
                    mainHandler.post {
                        val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                            currentPageUrl = wv.url,
                            presentationMode = AuthPresentationMode.NATIVE_GLASS,
                            currentStage = stage,
                            allowedStages = setOf(NativeAuthStage.SENDING_CODE),
                            callbackRequestId = reqId,
                            activeRequestId = sendReqId
                        )
                        assertTrue("Send SMS bridge guard must pass", guard.allowed)
                        val out = NativeAuthStateMachine.classifySendCodeResponse(http, snippet, kind, retryAfter.takeIf { it > 0 })
                        assertTrue("Expected SendCodeOutcome.Sent", out is SendCodeOutcome.Sent)
                        events.add("SMS_SENT")

                        // Step 3: Submit standard CAS login form (top-level POST)
                        stage = NativeAuthStage.SUBMITTING_LOGIN
                        submitReqId += 1
                        wv.evaluateJavascript(
                            NativeAuthScripts.buildSubmitSmsLoginFormScript(
                                requestId = submitReqId,
                                normalizedDigitsAccount = "202601020304",
                                normalizedDigitsSmsCode = "482910",
                                executionKey = "e1s1_emulator_key"
                            ),
                            null
                        )
                    }
                }

                @JavascriptInterface
                fun reportLoginSubmitDispatched(reqId: Int, ok: Boolean, reason: String) {
                    mainHandler.post {
                        val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                            currentPageUrl = wv.url,
                            presentationMode = AuthPresentationMode.NATIVE_GLASS,
                            currentStage = stage,
                            allowedStages = setOf(NativeAuthStage.SUBMITTING_LOGIN),
                            callbackRequestId = reqId,
                            activeRequestId = submitReqId
                        )
                        assertTrue(guard.allowed)
                        assertTrue(ok)
                        events.add("FORM_SUBMITTED")
                    }
                }

                @JavascriptInterface
                fun reportL1SyncSuccess(runId: Int, xnxq: String, zc: String, kb: String, path: String) {
                    mainHandler.post {
                        val guard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(wv.url, runId, syncRunId)
                        assertTrue(guard.allowed)
                        val parsed = JwxtSyncStateMachine.parseSdpkkbListJson(kb, xnxq)
                        val cal = JwxtSyncStateMachine.validateCalendarInfo(
                            JwxtSyncStateMachine.parseZclistResponse(zc),
                            expectedXnxq = xnxq,
                            parsedCourseMaxWeek = parsed.detectedMaxWeek
                        )
                        syncedCoursesCount.set(parsed.candidates.size)
                        syncedStartDate.set(cal.startDateIso)
                        syncedSlotCount.set(cal.timeSlots.size)
                        events.add("L1_SYNCED:$path")
                        latch.countDown()
                    }
                }

                @JavascriptInterface
                fun reportL1SyncFailure(runId: Int, kind: String, http: Int, url: String, snip: String) {
                    events.add("L1_FAIL:$kind:$http")
                    latch.countDown()
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val host = uri.host.orEmpty()
                    val path = uri.path.orEmpty()
                    val method = request.method.orEmpty()
                    return when {
                        host == "tls.ccsut.cn" && !sessionBound && path == "/admin" ->
                            redirectResp("https://auth.ccsut.cn/backstage/cas/login?service=https%3A%2F%2Fzts.ccsut.cn%2Fportal%2Fshortcut.html")
                        host == "auth.ccsut.cn" && path == "/backstage/cas/login" && method.equals("GET", true) ->
                            htmlResp(casHtml)
                        host == "auth.ccsut.cn" && path == "/backstage/auth/verificationCode/sendCode" && method.equals("POST", true) ->
                            jsonResp(200, "OK", """{"message":"验证码已发送"}""")
                        host == "auth.ccsut.cn" && path == "/backstage/cas/login" && method.equals("POST", true) -> {
                            sessionBound = true
                            redirectResp("https://zts.ccsut.cn/portal/shortcut.html")
                        }
                        host == "zts.ccsut.cn" -> htmlResp(gatewayHtml)
                        host == "tls.ccsut.cn" && path == "/admin/caslogin" ->
                            redirectResp("https://tls.ccsut.cn/admin")
                        host == "tls.ccsut.cn" && path == "/admin" && sessionBound ->
                            htmlResp(jwxtAdminHtml)
                        host == "tls.ccsut.cn" && path == "/admin/xsd/pkgl/xskb/queryKbForXsd" ->
                            htmlResp(queryKbHtml)
                        host == "tls.ccsut.cn" && path == "/admin/api/getZclistByXnxq" ->
                            jsonResp(200, "OK", buildMock20WeekZclistJson())
                        host == "tls.ccsut.cn" && path == "/admin/xsd/pkgl/xskb/sdpkkbList" ->
                            jsonResp(200, "OK", kbJson)
                        else -> jsonResp(404, "Not Found", "")
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    val cur = url ?: return
                    when (JwxtSyncStateMachine.classifyUrl(cur)) {
                        JwxtPageCategory.AUTH_LOGIN -> {
                            stage = NativeAuthStage.PREPARING_AUTH
                            inspectReqId += 1
                            wv.evaluateJavascript(NativeAuthScripts.buildInspectAuthPageScript(inspectReqId, false), null)
                        }
                        JwxtPageCategory.GATEWAY -> {
                            if (JwxtSyncStateMachine.isGatewayPostAuthLandingUrl(cur)) {
                                stage = NativeAuthStage.COMPLETING_GATEWAY_HANDOFF
                                events.add("GATEWAY_TO_CASLOGIN")
                                wv.loadUrl(JwxtOnlineImportConfig.JWXT_CASLOGIN_URL)
                            }
                        }
                        JwxtPageCategory.JWXT_HOME -> {
                            stage = NativeAuthStage.SYNCING_SCHEDULE
                            syncRunId += 1
                            wv.evaluateJavascript(JwxtApiSyncScripts.buildL1JsonSyncScript(syncRunId, "2026-2027-1"), null)
                        }
                        else -> Unit
                    }
                }
            }
            wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
        }

        val done = latch.await(20, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue("End-to-end native SMS -> gateway -> L1 sync should pass; events=$events", done)
        assertTrue(events.contains("SMS_SENT"))
        assertTrue(events.contains("FORM_SUBMITTED"))
        assertTrue(events.contains("GATEWAY_TO_CASLOGIN"))
        assertTrue(events.contains("L1_SYNCED:/admin/xsd/pkgl/xskb/sdpkkbList"))
        assertEquals(2, syncedCoursesCount.get())
        assertEquals("2026-09-07", syncedStartDate.get())
        assertEquals(10, syncedSlotCount.get())
    }

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun wrongSmsCodeRefreshesExecutionKeyAndRecoversOnRetry() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext

        val postAttempts = AtomicInteger(0)
        val sawWrongCode = AtomicBoolean(false)
        val reachedGatewayOnRetry = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true

            var stage = NativeAuthStage.PREPARING_AUTH
            var inspectReqId = 0
            var submitReqId = 0

            val bridge = object {
                @JavascriptInterface
                fun reportAuthPageInspected(reqId: Int, hasChallenge: Boolean, execKey: String, snippet: String, afterSubmit: Boolean) {
                    mainHandler.post {
                        val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                            wv.url, AuthPresentationMode.NATIVE_GLASS, stage,
                            setOf(NativeAuthStage.PREPARING_AUTH, NativeAuthStage.SUBMITTING_LOGIN),
                            reqId, inspectReqId
                        )
                        assertTrue(guard.allowed)
                        val out = NativeAuthStateMachine.classifyCasPageOrPostResult(wv.url, snippet, hasChallenge, execKey, afterSubmit)
                        when (out) {
                            is CasPageInspectionOutcome.Ready -> {
                                stage = NativeAuthStage.SUBMITTING_LOGIN
                                submitReqId += 1
                                wv.evaluateJavascript(
                                    NativeAuthScripts.buildSubmitSmsLoginFormScript(submitReqId, "202601020304", "000000", out.executionKey),
                                    null
                                )
                            }
                            is CasPageInspectionOutcome.CodeInvalidOrExpired -> {
                                sawWrongCode.set(true)
                                assertEquals("e1s2_refreshed_key", out.refreshedExecutionKey)
                                // Retry with refreshed execution key & valid code!
                                stage = NativeAuthStage.SUBMITTING_LOGIN
                                submitReqId += 1
                                wv.evaluateJavascript(
                                    NativeAuthScripts.buildSubmitSmsLoginFormScript(submitReqId, "202601020304", "482910", out.refreshedExecutionKey!!),
                                    null
                                )
                            }
                            else -> latch.countDown()
                        }
                    }
                }

                @JavascriptInterface
                fun reportLoginSubmitDispatched(reqId: Int, ok: Boolean, reason: String) {
                    assertTrue(ok)
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val host = uri.host.orEmpty()
                    val path = uri.path.orEmpty()
                    val method = request.method.orEmpty()
                    return when {
                        host == "auth.ccsut.cn" && path == "/backstage/cas/login" && method.equals("GET", true) ->
                            htmlResp("""<html><body><script>var x={flowExecutionKey:"e1s1_initial"};</script></body></html>""")
                        host == "auth.ccsut.cn" && path == "/backstage/cas/login" && method.equals("POST", true) -> {
                            val n = postAttempts.incrementAndGet()
                            if (n == 1) {
                                htmlResp("""<html><body><div class="alert">短信验证码错误或已过期</div><script>var x={flowExecutionKey:"e1s2_refreshed_key"};</script></body></html>""")
                            } else {
                                redirectResp("https://zts.ccsut.cn/portal/shortcut.html")
                            }
                        }
                        host == "zts.ccsut.cn" -> htmlResp("<html><body>gateway ok</body></html>")
                        else -> jsonResp(404, "Not Found", "")
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    val cur = url ?: return
                    when (JwxtSyncStateMachine.classifyUrl(cur)) {
                        JwxtPageCategory.AUTH_LOGIN -> {
                            val afterSubmit = stage == NativeAuthStage.SUBMITTING_LOGIN
                            inspectReqId += 1
                            wv.evaluateJavascript(NativeAuthScripts.buildInspectAuthPageScript(inspectReqId, afterSubmit), null)
                        }
                        JwxtPageCategory.GATEWAY -> {
                            reachedGatewayOnRetry.set(true)
                            latch.countDown()
                        }
                        else -> Unit
                    }
                }
            }
            wv.loadUrl("https://auth.ccsut.cn/backstage/cas/login")
        }

        val done = latch.await(15, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue(done)
        assertTrue("First attempt must be detected as CodeInvalidOrExpired", sawWrongCode.get())
        assertTrue("Second attempt with refreshed executionKey must succeed to gateway", reachedGatewayOnRetry.get())
        assertEquals(2, postAttempts.get())
    }

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun securityChallenge403FallbackAndUntrustedBridgeRejectionWorkCleanly() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext

        val sawChallenge = AtomicBoolean(false)
        val sawUnavailable403 = AtomicBoolean(false)
        val spoofedRejected = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            var sendCallCount = 0
            var activeReq = 0

            val bridge = object {
                @JavascriptInterface
                fun reportSendSmsResult(reqId: Int, http: Int, retryAfter: Int, snippet: String, kind: String) {
                    mainHandler.post {
                        val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                            wv.url, AuthPresentationMode.NATIVE_GLASS, NativeAuthStage.SENDING_CODE,
                            setOf(NativeAuthStage.SENDING_CODE), reqId, activeReq
                        )
                        if (!guard.allowed) {
                            spoofedRejected.set(true)
                            latch.countDown()
                            return@post
                        }
                        val out = NativeAuthStateMachine.classifySendCodeResponse(http, snippet, kind, retryAfter.takeIf { it > 0 })
                        if (out is SendCodeOutcome.SecurityChallengeRequired) {
                            sawChallenge.set(true)
                            // Next test 403 unavailable fallback
                            activeReq += 1
                            wv.evaluateJavascript(NativeAuthScripts.buildSendSmsCodeScript(activeReq, "202601020304"), null)
                        } else if (out is SendCodeOutcome.NativeUnavailable) {
                            sawUnavailable403.set(true)
                            // Navigate to an untrusted origin and attempt a spoofed callback -> MUST be rejected!
                            wv.loadUrl("https://untrusted.example/phish")
                        }
                    }
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    return when {
                        uri.host == "auth.ccsut.cn" && uri.path == "/backstage/cas/login" ->
                            htmlResp("<html><body>cas</body></html>")
                        uri.host == "auth.ccsut.cn" && uri.path == "/backstage/auth/verificationCode/sendCode" -> {
                            sendCallCount += 1
                            if (sendCallCount == 1) {
                                jsonResp(200, "OK", """{"success":false,"message":"请完成滑块安全验证"}""")
                            } else {
                                jsonResp(403, "Forbidden", """{"message":"禁止接口直连"}""")
                            }
                        }
                        uri.host == "untrusted.example" ->
                            htmlResp("""<html><body><script>JwxtSyncBridge.reportSendSmsResult($activeReq, 200, 0, '{"message":"spoof"}', 'http_response');</script></body></html>""")
                        else -> jsonResp(404, "Not Found", "")
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url == "https://auth.ccsut.cn/backstage/cas/login") {
                        activeReq += 1
                        wv.evaluateJavascript(NativeAuthScripts.buildSendSmsCodeScript(activeReq, "202601020304"), null)
                    }
                }
            }
            wv.loadUrl("https://auth.ccsut.cn/backstage/cas/login")
        }

        val done = latch.await(15, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue(done)
        assertTrue("Slider challenge must classify SecurityChallengeRequired", sawChallenge.get())
        assertTrue("HTTP 403 must classify NativeUnavailable for WebView fallback", sawUnavailable403.get())
        assertTrue("Spoofed JS bridge call from untrusted.example MUST be rejected", spoofedRejected.get())
    }

    @Test
    fun persistentCooldownOptInRememberAccountAndLocalSessionClearPreserveRoomData() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = AppPreferences(context)

        // 1. Opt-in remember account: default OFF, opt-in saves, opt-out wipes cleanly
        prefs.clearSavedAuthAccount()
        val initial = prefs.getSnapshot()
        assertFalse(initial.rememberAuthAccount)
        assertEquals("", initial.savedAuthAccount)

        prefs.setRememberAuthAccount(true, "202601020304")
        val remembered = prefs.getSnapshot()
        assertTrue(remembered.rememberAuthAccount)
        assertEquals("202601020304", remembered.savedAuthAccount)

        prefs.setRememberAuthAccount(false)
        val wiped = prefs.getSnapshot()
        assertFalse(wiped.rememberAuthAccount)
        assertEquals("", wiped.savedAuthAccount)

        // 2. Persistent SMS cooldown survives fresh DataStore snapshot & refuses shortening
        val now = System.currentTimeMillis()
        val deadline = now + 90_000L
        prefs.updateSmsCooldownUntil(deadline)
        val afterSet = prefs.getSnapshot()
        assertTrue(afterSet.smsCooldownUntilEpochMs >= deadline)
        assertTrue(NativeAuthStateMachine.computeRemainingCooldownSeconds(afterSet.smsCooldownUntilEpochMs, now) >= 89)
        prefs.updateSmsCooldownUntil(now + 10_000L) // shorter attempt ignored
        assertTrue(prefs.getSnapshot().smsCooldownUntilEpochMs >= deadline)

        // 3. Clearing local CookieManager session preserves Room courses completely intact
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ScheduleRepository(db)
            val sem = repo.ensureInitialized()
            repo.addManualCourse(
                sem.id,
                CourseFormInput(
                    name = "线性代数", teacher = "李老师", location = "3-东108",
                    dayOfWeek = 2, startSection = 1, endSection = 2,
                    weekMask = WeekMaskUtils.fromRange(1, 16), colorIndex = 1, note = ""
                )
            )
            val clearLatch = CountDownLatch(1)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val cm = CookieManager.getInstance()
                cm.setCookie("https://tls.ccsut.cn", "JSESSIONID=MOCK_SESSION")
                cm.flush()
                cm.removeAllCookies {
                    cm.flush()
                    clearLatch.countDown()
                }
            }
            assertTrue(clearLatch.await(5, TimeUnit.SECONDS))
            val coursesAfterClear = repo.getCoursesSnapshot(sem.id)
            assertEquals("Clearing local session cookies must NEVER delete local Room schedule", 1, coursesAfterClear.size)
            assertEquals("线性代数", coursesAfterClear[0].name)
        } finally {
            db.close()
        }
    }

    private fun buildMock20WeekZclistJson(): String {
        val weeks = (1..20).joinToString(",") { w ->
            val d = LocalDate.of(2026, 9, 7).plusWeeks((w - 1).toLong())
            """{"zc":$w,"minrq":"$d"}"""
        }
        val slots = """
            {"jc":1,"kssj":"08:20","jssj":"09:05"},{"jc":2,"kssj":"09:15","jssj":"10:00"},
            {"jc":3,"kssj":"10:20","jssj":"11:05"},{"jc":4,"kssj":"11:15","jssj":"12:00"},
            {"jc":5,"kssj":"14:00","jssj":"14:45"},{"jc":6,"kssj":"14:55","jssj":"15:40"},
            {"jc":7,"kssj":"16:00","jssj":"16:45"},{"jc":8,"kssj":"16:55","jssj":"17:40"},
            {"jc":9,"kssj":"19:00","jssj":"19:45"},{"jc":10,"kssj":"19:55","jssj":"20:40"}
        """.trimIndent()
        return """{"ret":0,"data":{"zclist":[$weeks],"jcsjszList":[$slots]}}"""
    }

    private fun htmlResp(html: String): WebResourceResponse =
        WebResourceResponse("text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))

    private fun jsonResp(status: Int, reason: String, body: String): WebResourceResponse =
        WebResourceResponse("application/json", "UTF-8", status, reason, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))

    private fun redirectResp(location: String): WebResourceResponse {
        val escaped = location.replace("'", "\\'")
        val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body><script>window.location.replace('$escaped');</script></body></html>"
        return htmlResp(html)
    }
}
