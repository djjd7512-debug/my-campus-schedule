package com.personal.campus.schedule

import com.personal.campus.schedule.data.auth.AccountKind
import com.personal.campus.schedule.data.auth.AccountValidationResult
import com.personal.campus.schedule.data.auth.AuthPresentationMode
import com.personal.campus.schedule.data.auth.CasPageInspectionOutcome
import com.personal.campus.schedule.data.auth.NativeAuthScripts
import com.personal.campus.schedule.data.auth.NativeAuthStage
import com.personal.campus.schedule.data.auth.NativeAuthStateMachine
import com.personal.campus.schedule.data.auth.SendCodeOutcome
import com.personal.campus.schedule.data.auth.SmsCodeValidationResult
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.SyncDiagnosticLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.4.0 JVM unit tests using strictly explicit mock responses (ZERO live school requests):
 * 1) Account & 6-digit SMS code validation + display masking
 * 2) SMS sendCode response classification (normal, 429/text rate limit, slider challenge, 403/404 fallback, invalid account, timeout/5xx)
 * 3) CAS page & form submit result classification (ready, gateway redirect, wrong/expired code, 75500006 online conflict, slider/forced password change)
 * 4) Persistent SMS cooldown monotonicity (survives rebuild/restart; never shortens server throttle)
 * 5) Strict JS Bridge origin + mode + stage + request-ID trust guards
 * 6) Gateway post-auth landing URL expansion (eliminating manual 「教务系统」 click)
 * 7) NativeAuthScripts security contracts & SyncDiagnosticLog redaction of phone_msg###, execution, accounts, cookies & tokens
 */
class V140NativeAuthUnitTest {

    @Test
    fun accountAndSmsValidationAndMaskingWorkAccurately() {
        val mobile = NativeAuthStateMachine.validateAccount("13812345678")
        assertTrue(mobile is AccountValidationResult.Valid)
        assertEquals(AccountKind.MOBILE_11, (mobile as AccountValidationResult.Valid).kind)

        val sid = NativeAuthStateMachine.validateAccount("202601020304")
        assertTrue(sid is AccountValidationResult.Valid)
        assertEquals(AccountKind.STUDENT_ID_12, (sid as AccountValidationResult.Valid).kind)

        assertTrue(NativeAuthStateMachine.validateAccount("") is AccountValidationResult.Invalid)
        assertTrue(NativeAuthStateMachine.validateAccount("12345") is AccountValidationResult.Invalid)
        assertTrue(NativeAuthStateMachine.validateAccount("20260102abcd") is AccountValidationResult.Invalid)
        assertTrue(NativeAuthStateMachine.validateAccount("01234567890") is AccountValidationResult.Invalid)

        assertTrue(NativeAuthStateMachine.validateSmsCode("482910") is SmsCodeValidationResult.Valid)
        assertTrue(NativeAuthStateMachine.validateSmsCode("") is SmsCodeValidationResult.Invalid)
        assertTrue(NativeAuthStateMachine.validateSmsCode("12345") is SmsCodeValidationResult.Invalid)
        assertTrue(NativeAuthStateMachine.validateSmsCode("12ab56") is SmsCodeValidationResult.Invalid)

        assertEquals("138****5678", NativeAuthStateMachine.maskAccountForDisplay("13812345678"))
        assertEquals("202****0304", NativeAuthStateMachine.maskAccountForDisplay("202601020304"))
    }

    @Test
    fun sendCodeClassifierHandlesSuccessRateLimitChallengeUnavailableInvalidAccountAndErrors() {
        // 1. Normal 200 success
        val ok = NativeAuthStateMachine.classifySendCodeResponse(200, """{"message":"验证码已发送至尾号5678手机"}""")
        assertTrue(ok is SendCodeOutcome.Sent)
        assertEquals(60, (ok as SendCodeOutcome.Sent).cooldownSeconds)

        // 2. Rate limits: HTTP 429 with Retry-After, Chinese seconds, Chinese minutes
        val rl429 = NativeAuthStateMachine.classifySendCodeResponse(429, """{"message":"请求过于频繁"}""", retryAfterHeaderSeconds = 120)
        assertTrue(rl429 is SendCodeOutcome.RateLimited)
        assertEquals(120, (rl429 as SendCodeOutcome.RateLimited).retryAfterSeconds)

        val rlTextMin = NativeAuthStateMachine.classifySendCodeResponse(400, """{"message":"短信发送过于频繁，请3分钟后再试"}""")
        assertTrue(rlTextMin is SendCodeOutcome.RateLimited)
        assertEquals(180, (rlTextMin as SendCodeOutcome.RateLimited).retryAfterSeconds)

        // 3. Security challenge (slider / graphic captcha) -> NEVER bypass
        val challenge = NativeAuthStateMachine.classifySendCodeResponse(200, """{"success":false,"message":"请先完成滑块安全验证"}""")
        assertTrue(challenge is SendCodeOutcome.SecurityChallengeRequired)

        // 4. Native endpoint disallowed or moved (403/404/405) -> clean fallback to official WebView
        assertTrue(NativeAuthStateMachine.classifySendCodeResponse(403, "Forbidden") is SendCodeOutcome.NativeUnavailable)
        assertTrue(NativeAuthStateMachine.classifySendCodeResponse(404, "Not Found") is SendCodeOutcome.NativeUnavailable)
        assertTrue(NativeAuthStateMachine.classifySendCodeResponse(405, "Method Not Allowed") is SendCodeOutcome.NativeUnavailable)

        // 5. Invalid / unbound account
        val badAcc = NativeAuthStateMachine.classifySendCodeResponse(400, """{"error":{"message":"用户不存在或未绑定手机号"}}""")
        assertTrue(badAcc is SendCodeOutcome.InvalidAccount)

        // 6. Timeout, network error, 5xx
        assertTrue(NativeAuthStateMachine.classifySendCodeResponse(-2, "", "timeout") is SendCodeOutcome.NetworkError)
        assertTrue(NativeAuthStateMachine.classifySendCodeResponse(-1, "", "network") is SendCodeOutcome.NetworkError)
        assertTrue(NativeAuthStateMachine.classifySendCodeResponse(503, "Service Unavailable") is SendCodeOutcome.NetworkError)
    }

    @Test
    fun casPageAndSubmitResultClassifierHandlesAllStatesAccurately() {
        val sampleHtml = """<script>var cfg = { flowExecutionKey: "e1s1_mock_execution_token" };</script>"""
        assertEquals("e1s1_mock_execution_token", NativeAuthStateMachine.extractFlowExecutionKey(sampleHtml))

        // 1. Clean initial auth page
        val ready = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://auth.ccsut.cn/backstage/cas/login?service=https://zts.ccsut.cn",
            bodySnippet = "统一身份认证 短信验证码登录",
            hasVisibleCaptchaOrSlider = false,
            extractedExecutionKey = "e1s1_mock_execution_token",
            wasAfterSubmit = false
        )
        assertTrue(ready is CasPageInspectionOutcome.Ready)
        assertEquals("e1s1_mock_execution_token", (ready as CasPageInspectionOutcome.Ready).executionKey)

        // 2. Left auth.ccsut.cn to gateway/JWXT -> RedirectingToGateway
        val left = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://zts.ccsut.cn/portal/shortcut.html",
            bodySnippet = "",
            hasVisibleCaptchaOrSlider = false,
            extractedExecutionKey = null,
            wasAfterSubmit = true
        )
        assertTrue(left is CasPageInspectionOutcome.RedirectingToGateway)

        // 3. Wrong / expired SMS code -> CodeInvalidOrExpired with refreshed execution key
        val wrongCode = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://auth.ccsut.cn/backstage/cas/login",
            bodySnippet = "短信验证码错误或已过期，请重试",
            hasVisibleCaptchaOrSlider = false,
            extractedExecutionKey = "e1s2_refreshed_key",
            wasAfterSubmit = true
        )
        assertTrue(wrongCode is CasPageInspectionOutcome.CodeInvalidOrExpired)
        assertEquals("e1s2_refreshed_key", (wrongCode as CasPageInspectionOutcome.CodeInvalidOrExpired).refreshedExecutionKey)

        // 4. Sangfor aTrust concurrent online protection (75500006)
        val onlineConflict = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://auth.ccsut.cn/backstage/cas/login",
            bodySnippet = "错误码 75500006 当前账号已在线",
            hasVisibleCaptchaOrSlider = false,
            extractedExecutionKey = "e1s2",
            wasAfterSubmit = true
        )
        assertTrue(onlineConflict is CasPageInspectionOutcome.AccountAlreadyOnline)

        // 5. Visible slider / captcha OR forced default-password change -> SecurityChallengeRequired
        val sliderChallenge = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://auth.ccsut.cn/backstage/cas/login",
            bodySnippet = "请完成拼图验证",
            hasVisibleCaptchaOrSlider = true,
            extractedExecutionKey = "e1s2",
            wasAfterSubmit = false
        )
        assertTrue(sliderChallenge is CasPageInspectionOutcome.SecurityChallengeRequired)

        val forcedPwdChange = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://auth.ccsut.cn/backstage/cas/login",
            bodySnippet = "使用默认密码登录后须强制修改登录密码",
            hasVisibleCaptchaOrSlider = false,
            extractedExecutionKey = "e1s2",
            wasAfterSubmit = true
        )
        assertTrue(forcedPwdChange is CasPageInspectionOutcome.SecurityChallengeRequired)

        // 6. Missing execution key -> NativeUnavailable fallback
        val missingKey = NativeAuthStateMachine.classifyCasPageOrPostResult(
            currentUrl = "https://auth.ccsut.cn/backstage/cas/login",
            bodySnippet = "未知页面结构",
            hasVisibleCaptchaOrSlider = false,
            extractedExecutionKey = null,
            wasAfterSubmit = false
        )
        assertTrue(missingKey is CasPageInspectionOutcome.NativeUnavailable)
    }

    @Test
    fun persistentCooldownNeverResetsOrShortensActiveServerLimit() {
        val now = 1_700_000_000_000L
        val firstDeadline = NativeAuthStateMachine.computeNextCooldownUntilEpochMs(0L, now, 60)
        assertEquals(60, NativeAuthStateMachine.computeRemainingCooldownSeconds(firstDeadline, now))
        // Simulates screen recreation 15s later: still 45s remaining!
        assertEquals(45, NativeAuthStateMachine.computeRemainingCooldownSeconds(firstDeadline, now + 15_000L))

        // Server enforces 180s cooldown
        val serverDeadline = NativeAuthStateMachine.computeNextCooldownUntilEpochMs(firstDeadline, now + 15_000L, 180)
        assertEquals(180, NativeAuthStateMachine.computeRemainingCooldownSeconds(serverDeadline, now + 15_000L))

        // Subsequent 60s request must NEVER shorten the active 180s server deadline
        val attemptedShorten = NativeAuthStateMachine.computeNextCooldownUntilEpochMs(serverDeadline, now + 20_000L, 60)
        assertEquals(serverDeadline, attemptedShorten)

        // Expired deadline returns 0
        assertEquals(0, NativeAuthStateMachine.computeRemainingCooldownSeconds(serverDeadline, serverDeadline + 1_000L))
    }

    @Test
    fun strictJsBridgeGuardsEnforceOriginModeStageAndRequestId() {
        // 1. Valid auth bridge call passes
        val ok = NativeAuthStateMachine.validateNativeAuthBridgeCall(
            currentPageUrl = "https://auth.ccsut.cn/backstage/cas/login?service=https://zts.ccsut.cn",
            presentationMode = AuthPresentationMode.NATIVE_GLASS,
            currentStage = NativeAuthStage.SENDING_CODE,
            allowedStages = setOf(NativeAuthStage.SENDING_CODE),
            callbackRequestId = 3,
            activeRequestId = 3
        )
        assertTrue(ok.allowed)

        // 2. Untrusted origins strictly rejected
        for (badUrl in listOf(
            "https://evil.example/backstage/cas/login",
            "http://auth.ccsut.cn/backstage/cas/login",
            "https://auth.ccsut.cn.evil.example/login",
            "https://tls.ccsut.cn/admin",
            "",
            null
        )) {
            val res = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                currentPageUrl = badUrl,
                presentationMode = AuthPresentationMode.NATIVE_GLASS,
                currentStage = NativeAuthStage.SENDING_CODE,
                allowedStages = setOf(NativeAuthStage.SENDING_CODE),
                callbackRequestId = 3,
                activeRequestId = 3
            )
            assertFalse("Untrusted origin $badUrl must be rejected", res.allowed)
            assertTrue(res.rejectReason.startsWith("untrusted_origin"))
        }

        // 3. Wrong presentation mode rejected
        val wrongMode = NativeAuthStateMachine.validateNativeAuthBridgeCall(
            currentPageUrl = "https://auth.ccsut.cn/backstage/cas/login",
            presentationMode = AuthPresentationMode.OFFICIAL_WEBVIEW,
            currentStage = NativeAuthStage.SENDING_CODE,
            allowedStages = setOf(NativeAuthStage.SENDING_CODE),
            callbackRequestId = 3,
            activeRequestId = 3
        )
        assertFalse(wrongMode.allowed)
        assertTrue(wrongMode.rejectReason.startsWith("wrong_mode"))

        // 4. Wrong stage rejected
        val wrongStage = NativeAuthStateMachine.validateNativeAuthBridgeCall(
            currentPageUrl = "https://auth.ccsut.cn/backstage/cas/login",
            presentationMode = AuthPresentationMode.NATIVE_GLASS,
            currentStage = NativeAuthStage.READY_FOR_INPUT,
            allowedStages = setOf(NativeAuthStage.SENDING_CODE),
            callbackRequestId = 3,
            activeRequestId = 3
        )
        assertFalse(wrongStage.allowed)
        assertTrue(wrongStage.rejectReason.startsWith("unexpected_stage"))

        // 5. Stale or zero requestId rejected
        val staleId = NativeAuthStateMachine.validateNativeAuthBridgeCall(
            currentPageUrl = "https://auth.ccsut.cn/backstage/cas/login",
            presentationMode = AuthPresentationMode.NATIVE_GLASS,
            currentStage = NativeAuthStage.SENDING_CODE,
            allowedStages = setOf(NativeAuthStage.SENDING_CODE),
            callbackRequestId = 2,
            activeRequestId = 3
        )
        assertFalse(staleId.allowed)
        assertTrue(staleId.rejectReason.startsWith("stale_request_id"))

        // 6. JWXT sync bridge guard enforces https://tls.ccsut.cn + matching runId
        assertTrue(NativeAuthStateMachine.validateJwxtSyncBridgeCall("https://tls.ccsut.cn/admin", 5, 5).allowed)
        assertFalse(NativeAuthStateMachine.validateJwxtSyncBridgeCall("https://auth.ccsut.cn/backstage/cas/login", 5, 5).allowed)
        assertFalse(NativeAuthStateMachine.validateJwxtSyncBridgeCall("https://tls.ccsut.cn/admin", 4, 5).allowed)
    }

    @Test
    fun gatewayPostAuthLandingAndAllowlistRulesWorkAsExpected() {
        assertTrue(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/portal/shortcut.html"))
        assertTrue(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/app_center"))
        assertTrue(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/home"))
        assertTrue(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/"))
        assertFalse(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/passport/v1/public/casLogin"))
        assertFalse(JwxtSyncStateMachine.isGatewayPostAuthLandingUrl("https://zts.ccsut.cn/controller/v1/public/verify"))

        assertTrue(NativeAuthStateMachine.isAllowedAuthRequestTarget("/backstage/auth/verificationCode/sendCode?username=123"))
        assertTrue(NativeAuthStateMachine.isAllowedAuthRequestTarget("https://auth.ccsut.cn/backstage/cas/login"))
        assertFalse(NativeAuthStateMachine.isAllowedAuthRequestTarget("/backstage/other"))
        assertFalse(NativeAuthStateMachine.isAllowedAuthRequestTarget("https://evil.example/backstage/cas/login"))
        assertFalse(NativeAuthStateMachine.isAllowedAuthRequestTarget("/backstage/../secret"))
    }

    @Test
    fun nativeAuthScriptsAndDiagnosticLogsMeetSecurityAndRedactionContracts() {
        val inspectJs = NativeAuthScripts.buildInspectAuthPageScript(requestId = 1, wasAfterSubmit = false)
        val sendJs = NativeAuthScripts.buildSendSmsCodeScript(requestId = 2, normalizedDigitsAccount = "202601020304")
        val submitJs = NativeAuthScripts.buildSubmitSmsLoginFormScript(
            requestId = 3,
            normalizedDigitsAccount = "202601020304",
            normalizedDigitsSmsCode = "482910",
            executionKey = "e1s1_mock"
        )

        for (js in listOf(inspectJs, sendJs, submitJs)) {
            assertTrue("Must enforce https://auth.ccsut.cn origin check", js.contains("window.location.protocol !== 'https:'") && js.contains("auth.ccsut.cn"))
            assertFalse("Must never read document.cookie", js.contains("document.cookie"))
            assertFalse("Must never read localStorage", js.contains("localStorage"))
            assertFalse("Must never read sessionStorage", js.contains("sessionStorage"))
        }
        assertTrue(sendJs.contains("AbortController"))
        assertTrue(sendJs.contains("/backstage/auth/verificationCode/sendCode"))
        assertTrue(submitJs.contains("phone_msg###"))
        assertTrue(submitJs.contains("form.submit()"))

        // Strict log redaction
        val log = SyncDiagnosticLog()
        log.record(
            "AUTH",
            """submit phone_msg###482910 password=phone_msg###999888 execution=e1s1_secret "flowExecutionKey":"e2s1_secret" username=202601020304 mobile=13812345678 smsCode=482910 cookie=JSESSIONID=XYZ999"""
        )
        val exported = log.exportText()
        assertFalse(exported.contains("482910"))
        assertFalse(exported.contains("999888"))
        assertFalse(exported.contains("e1s1_secret"))
        assertFalse(exported.contains("e2s1_secret"))
        assertFalse(exported.contains("202601020304"))
        assertFalse(exported.contains("13812345678"))
        assertFalse(exported.contains("XYZ999"))
        assertTrue(exported.contains("phone_msg###[REDACTED]"))
        assertTrue(exported.contains("password=[REDACTED]"))
    }
}
