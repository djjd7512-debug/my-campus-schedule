package com.personal.campus.schedule.data.auth

import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import java.net.URI
import java.util.Locale

/**
 * Pure-Kotlin state classification, input validation, persistent cooldown math,
 * and strict JS-bridge trust guards for V1.4.0 native SMS authentication.
 *
 * Security & compliance invariants:
 * - Never bypasses slider/TAC/CAPTCHA verification or aTrust zero-trust gateway checks
 * - Strictly restricts native auth JS execution and callbacks to `https://auth.ccsut.cn`
 * - Enforces client-side + server-respecting SMS cooldowns that cannot be shortened
 * - Never stores or logs passwords, SMS codes, execution tokens, or raw accounts
 */
object NativeAuthStateMachine {

    const val AUTH_SAME_ORIGIN_HOST = "auth.ccsut.cn"
    const val SEND_SMS_RELATIVE_PATH = "/backstage/auth/verificationCode/sendCode"
    const val CAS_LOGIN_RELATIVE_PATH = "/backstage/cas/login"
    const val CAS_PHONE_MSG_PREFIX = "phone_msg###"

    const val DEFAULT_SMS_COOLDOWN_SECONDS = 60
    const val MAX_SMS_COOLDOWN_SECONDS = 600
    const val SEND_CODE_TIMEOUT_MS = 12_000L
    const val PREPARE_AUTH_TIMEOUT_MS = 15_000L
    const val SUBMIT_LOGIN_TIMEOUT_MS = 18_000L

    val ALLOWED_AUTH_RELATIVE_PATHS: Set<String> = setOf(
        SEND_SMS_RELATIVE_PATH,
        CAS_LOGIN_RELATIVE_PATH
    )

    private val MOBILE_11_REGEX = Regex("""^1[3-9]\d{9}$""")
    private val STUDENT_ID_12_REGEX = Regex("""^\d{12}$""")
    private val SMS_CODE_6_REGEX = Regex("""^\d{6}$""")

    fun validateAccount(raw: String): AccountValidationResult {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) {
            return AccountValidationResult.Invalid("请输入 12 位学号或 11 位手机号")
        }
        return when {
            MOBILE_11_REGEX.matches(cleaned) ->
                AccountValidationResult.Valid(cleaned, AccountKind.MOBILE_11)
            STUDENT_ID_12_REGEX.matches(cleaned) ->
                AccountValidationResult.Valid(cleaned, AccountKind.STUDENT_ID_12)
            !cleaned.all { it.isDigit() } ->
                AccountValidationResult.Invalid("账号仅支持纯数字（12 位学号或 11 位手机号）")
            else ->
                AccountValidationResult.Invalid("请输入正确的 12 位学号或 11 位中国大陆手机号")
        }
    }

    fun validateSmsCode(raw: String): SmsCodeValidationResult {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) {
            return SmsCodeValidationResult.Invalid("请输入 6 位短信验证码")
        }
        return if (SMS_CODE_6_REGEX.matches(cleaned)) {
            SmsCodeValidationResult.Valid(cleaned)
        } else {
            SmsCodeValidationResult.Invalid("短信验证码应为 6 位数字")
        }
    }

    fun maskAccountForDisplay(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.length < 7) return "****"
        return cleaned.take(3) + "****" + cleaned.takeLast(4)
    }

    /**
     * Strictly verifies that the current WebView page origin is `https://auth.ccsut.cn`.
     */
    fun isTrustedAuthOrigin(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return runCatching {
            val uri = URI(url.trim())
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals(AUTH_SAME_ORIGIN_HOST, ignoreCase = true)
        }.getOrDefault(false)
    }

    /**
     * Strictly restricts native auth requests to the allowlisted relative paths on `https://auth.ccsut.cn`.
     */
    fun isAllowedAuthRequestTarget(urlOrPath: String?): Boolean {
        if (urlOrPath.isNullOrBlank()) return false
        val trimmed = urlOrPath.trim()
        if (trimmed.contains("..") || trimmed.startsWith("//")) return false
        return runCatching {
            val pathOnly = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                val uri = URI(trimmed)
                if (!uri.scheme.equals("https", ignoreCase = true) ||
                    !uri.host.equals(AUTH_SAME_ORIGIN_HOST, ignoreCase = true)
                ) {
                    return false
                }
                uri.path.orEmpty()
            } else {
                if (!trimmed.startsWith("/")) return false
                trimmed.substringBefore('?').substringBefore('#')
            }
            ALLOWED_AUTH_RELATIVE_PATHS.any { it.equals(pathOnly, ignoreCase = true) }
        }.getOrDefault(false)
    }

    /**
     * Strict JS Bridge guard for native-auth callbacks:
     * Rejects ANY callback unless ALL 4 invariants hold:
     * 1) Current WebView page origin is strictly `https://auth.ccsut.cn`
     * 2) Presentation mode is `NATIVE_GLASS`
     * 3) Current native auth stage is in [allowedStages]
     * 4) Monotonic [callbackRequestId] matches [activeRequestId] (> 0)
     */
    fun validateNativeAuthBridgeCall(
        currentPageUrl: String?,
        presentationMode: AuthPresentationMode,
        currentStage: NativeAuthStage,
        allowedStages: Set<NativeAuthStage>,
        callbackRequestId: Int,
        activeRequestId: Int
    ): BridgeGuardResult {
        if (!isTrustedAuthOrigin(currentPageUrl)) {
            val safeHost = JwxtOnlineImportConfig.extractDisplayHost(currentPageUrl).ifEmpty { "unknown" }
            return BridgeGuardResult(false, "untrusted_origin(host=$safeHost)")
        }
        if (presentationMode != AuthPresentationMode.NATIVE_GLASS) {
            return BridgeGuardResult(false, "wrong_mode(mode=$presentationMode)")
        }
        if (currentStage !in allowedStages) {
            return BridgeGuardResult(false, "unexpected_stage(stage=$currentStage)")
        }
        if (callbackRequestId <= 0 || callbackRequestId != activeRequestId) {
            return BridgeGuardResult(false, "stale_request_id(cb=$callbackRequestId, active=$activeRequestId)")
        }
        return BridgeGuardResult(true)
    }

    /**
     * Strict JS Bridge guard for JWXT `https://tls.ccsut.cn` sync callbacks.
     */
    fun validateJwxtSyncBridgeCall(
        currentPageUrl: String?,
        callbackRunId: Int,
        activeRunId: Int
    ): BridgeGuardResult {
        if (!JwxtSyncStateMachine.isTrustedJwxtOrigin(currentPageUrl)) {
            val safeHost = JwxtOnlineImportConfig.extractDisplayHost(currentPageUrl).ifEmpty { "unknown" }
            return BridgeGuardResult(false, "untrusted_jwxt_origin(host=$safeHost)")
        }
        if (callbackRunId <= 0 || callbackRunId != activeRunId) {
            return BridgeGuardResult(false, "stale_sync_run(cb=$callbackRunId, active=$activeRunId)")
        }
        return BridgeGuardResult(true)
    }

    /**
     * Persistent cooldown calculation: remaining whole seconds (ceil), never negative.
     */
    fun computeRemainingCooldownSeconds(cooldownUntilEpochMs: Long, nowEpochMs: Long): Int {
        val diff = cooldownUntilEpochMs - nowEpochMs
        if (diff <= 0L) return 0
        return ((diff + 999L) / 1000L).toInt().coerceAtMost(MAX_SMS_COOLDOWN_SECONDS)
    }

    /**
     * Monotonically extends cooldown deadline so a shorter request or screen rebuild
     * can NEVER reset an active server-mandated cooldown.
     */
    fun computeNextCooldownUntilEpochMs(
        existingCooldownUntilMs: Long,
        nowEpochMs: Long,
        requestedSeconds: Int
    ): Long {
        val clamped = requestedSeconds.coerceIn(DEFAULT_SMS_COOLDOWN_SECONDS, MAX_SMS_COOLDOWN_SECONDS)
        val candidate = nowEpochMs + clamped * 1000L
        return maxOf(existingCooldownUntilMs, candidate)
    }

    fun extractRetryAfterSeconds(responseBody: String?, retryAfterHeaderSeconds: Int? = null): Int {
        if (retryAfterHeaderSeconds != null && retryAfterHeaderSeconds > 0) {
            return retryAfterHeaderSeconds.coerceIn(DEFAULT_SMS_COOLDOWN_SECONDS, MAX_SMS_COOLDOWN_SECONDS)
        }
        val body = responseBody.orEmpty()
        val secMatch = Regex("""(\d{1,3})\s*(?:秒|s\b|sec)""", RegexOption.IGNORE_CASE).find(body)
        if (secMatch != null) {
            val parsed = secMatch.groupValues[1].toIntOrNull()
            if (parsed != null && parsed > 0) {
                return parsed.coerceIn(DEFAULT_SMS_COOLDOWN_SECONDS, MAX_SMS_COOLDOWN_SECONDS)
            }
        }
        val minMatch = Regex("""(\d{1,2})\s*(?:分钟|分|min)""", RegexOption.IGNORE_CASE).find(body)
        if (minMatch != null) {
            val parsed = minMatch.groupValues[1].toIntOrNull()
            if (parsed != null && parsed > 0) {
                return (parsed * 60).coerceIn(DEFAULT_SMS_COOLDOWN_SECONDS, MAX_SMS_COOLDOWN_SECONDS)
            }
        }
        return DEFAULT_SMS_COOLDOWN_SECONDS
    }

    /**
     * Extracts CAS Spring WebFlow `flowExecutionKey` / `execution` token from HTML or script text.
     */
    fun extractFlowExecutionKey(html: String?): String? {
        if (html.isNullOrBlank()) return null
        val patterns = listOf(
            Regex("""flowExecutionKey\s*[:=]\s*["']([^"'\s<>]{6,})["']""", RegexOption.IGNORE_CASE),
            Regex("""name\s*=\s*["']execution["'][^>]*value\s*=\s*["']([^"'\s<>]{6,})["']""", RegexOption.IGNORE_CASE),
            Regex("""value\s*=\s*["']([^"'\s<>]{6,})["'][^>]*name\s*=\s*["']execution["']""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val found = p.find(html)?.groupValues?.get(1)?.trim()
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    /**
     * Classifies `POST /backstage/auth/verificationCode/sendCode` responses strictly and safely.
     */
    fun classifySendCodeResponse(
        httpStatus: Int,
        responseBody: String?,
        errorKind: String? = null,
        retryAfterHeaderSeconds: Int? = null
    ): SendCodeOutcome {
        val kind = errorKind?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val body = responseBody.orEmpty()
        val lower = body.lowercase(Locale.ROOT)
        val serverMsg = extractJsonMessage(body).orEmpty()
        val msgLower = serverMsg.lowercase(Locale.ROOT)
        val combinedLower = "$lower $msgLower"

        // 1. Origin/target blocked -> fallback safely
        if (kind == "origin_mismatch" || kind == "disallowed_target") {
            return SendCodeOutcome.NativeUnavailable(
                userMessage = "当前页面状态不支持快捷发送，请使用官方网页登录",
                diagReason = "guard_rejected($kind)"
            )
        }

        // 2. Network / abort timeout
        if (httpStatus <= 0 || kind == "timeout" || kind == "network") {
            val isTimeout = httpStatus == -2 || kind == "timeout"
            return SendCodeOutcome.NetworkError(
                userMessage = if (isTimeout) "验证码请求超时，请检查校园网/网络连接后重试，或切换官方网页登录" else "网络连接异常，请检查网络后重试",
                diagReason = "send_code_net(http=$httpStatus, kind=$kind)"
            )
        }

        // 3. Security challenge (slider / graphic captcha / TAC) -> NEVER bypass, hand off to official WebView!
        if (containsSecurityChallengeMarker(combinedLower)) {
            return SendCodeOutcome.SecurityChallengeRequired(
                userMessage = "学校认证要求完成人机/滑块安全验证，已为您切换至官方网页认证",
                diagReason = "send_code_challenge(http=$httpStatus)"
            )
        }

        // 4. Rate limit (HTTP 429 or server throttle message)
        if (httpStatus == 429 || containsRateLimitMarker(combinedLower)) {
            val retrySec = extractRetryAfterSeconds(serverMsg.ifBlank { body }, retryAfterHeaderSeconds)
            return SendCodeOutcome.RateLimited(
                retryAfterSeconds = retrySec,
                userMessage = serverMsg.ifBlank { "短信发送过于频繁，请遵守学校频控要求，约 ${retrySec} 秒后再试" },
                diagReason = "send_code_rate_limited(http=$httpStatus, retry=${retrySec}s)"
            )
        }

        // 5. Endpoint disallowed / changed (403/404/405/501) -> fall back to official WebView login
        if (httpStatus in setOf(401, 403, 404, 405, 501)) {
            return SendCodeOutcome.NativeUnavailable(
                userMessage = "学校认证接口当前不支持快捷发码（HTTP $httpStatus），请使用官方网页登录",
                diagReason = "send_code_unavailable(http=$httpStatus)"
            )
        }

        // 6. Server 5xx
        if (httpStatus >= 500) {
            return SendCodeOutcome.NetworkError(
                userMessage = "学校认证服务暂时繁忙（HTTP $httpStatus），请稍后重试或切换官方网页登录",
                diagReason = "send_code_5xx(http=$httpStatus)"
            )
        }

        // 7. Invalid / unregistered account
        if (containsAccountErrorMarker(combinedLower)) {
            return SendCodeOutcome.InvalidAccount(
                userMessage = serverMsg.ifBlank { "未找到该账号或未绑定手机号，请核对学号/手机号或改用官方网页登录" },
                diagReason = "send_code_invalid_account(http=$httpStatus)"
            )
        }

        // 8. HTTP 2xx: check explicit JSON failure flags even on HTTP 200
        if (httpStatus in 200..299) {
            val hasExplicitFailure = Regex(""""success"\s*:\s*false""", RegexOption.IGNORE_CASE).containsMatchIn(body) ||
                Regex(""""error"\s*:\s*\{""", RegexOption.IGNORE_CASE).containsMatchIn(body) ||
                (serverMsg.isNotBlank() && (
                    msgLower.contains("失败") ||
                        msgLower.contains("错误") ||
                        msgLower.contains("异常") ||
                        msgLower.contains("无效") ||
                        msgLower.contains("禁止")
                    ))
            if (hasExplicitFailure) {
                return SendCodeOutcome.NetworkError(
                    userMessage = serverMsg.ifBlank { "验证码发送失败，请稍后重试或切换官方网页登录" },
                    diagReason = "send_code_200_biz_err"
                )
            }
            return SendCodeOutcome.Sent(
                userMessage = serverMsg.ifBlank { "验证码已发送，请注意查收短信" },
                cooldownSeconds = DEFAULT_SMS_COOLDOWN_SECONDS
            )
        }

        // 9. Other 4xx
        return SendCodeOutcome.NetworkError(
            userMessage = serverMsg.ifBlank { "验证码发送失败（HTTP $httpStatus），请核对信息或切换官方网页登录" },
            diagReason = "send_code_4xx(http=$httpStatus)"
        )
    }

    /**
     * Classifies `auth.ccsut.cn` page state both during initial auth preparation AND after
     * submitting the CAS SMS login form.
     */
    fun classifyCasPageOrPostResult(
        currentUrl: String?,
        bodySnippet: String?,
        hasVisibleCaptchaOrSlider: Boolean,
        extractedExecutionKey: String?,
        wasAfterSubmit: Boolean
    ): CasPageInspectionOutcome {
        val urlCat = JwxtSyncStateMachine.classifyUrl(currentUrl)
        if (urlCat != JwxtPageCategory.AUTH_LOGIN && urlCat != JwxtPageCategory.OTHER) {
            return CasPageInspectionOutcome.RedirectingToGateway("left_auth(cat=$urlCat)")
        }

        val text = bodySnippet.orEmpty()
        val lower = text.lowercase(Locale.ROOT)

        // 1. Sangfor aTrust concurrent online protection (75500006)
        if (text.contains("75500006") || text.contains("当前账号已在线")) {
            return CasPageInspectionOutcome.AccountAlreadyOnline(
                userMessage = "账号可能刚在其他端登录或退出，请等待约 3 分钟后再试",
                diagReason = "atrust_75500006_online_conflict"
            )
        }

        // 2. Security challenge (visible slider/TAC/graphic captcha OR forced password change) -> NEVER bypass!
        if (hasVisibleCaptchaOrSlider ||
            containsSecurityChallengeMarker(lower) ||
            containsForcedPasswordChangeMarker(lower)
        ) {
            return CasPageInspectionOutcome.SecurityChallengeRequired(
                userMessage = "学校认证需要完成滑块/安全验证或密码修改，已为您切换至官方网页",
                diagReason = "cas_security_challenge(visible=$hasVisibleCaptchaOrSlider)"
            )
        }

        // 3. Rate limit / account locked
        if (containsRateLimitMarker(lower) || lower.contains("账号已锁定") || lower.contains("账户锁定") || lower.contains("冻结")) {
            val sec = extractRetryAfterSeconds(text)
            return CasPageInspectionOutcome.RateLimited(
                retryAfterSeconds = sec,
                userMessage = "尝试次数过多或触发安全保护，请稍后再试或使用官方网页登录",
                diagReason = "cas_rate_limited_or_locked"
            )
        }

        // 4. After submit: still on auth.ccsut.cn -> check wrong/expired SMS code
        if (wasAfterSubmit) {
            val matchedErr = Regex(
                """(?:短信)?验证码[^<\n\r]{0,16}(?:错误|失效|过期|不正确|无效)|动态码[^<\n\r]{0,12}(?:错误|失效)|登录失败|账号或验证码错误|已失效|已过期"""
            ).find(text)?.value?.trim()
            if (matchedErr != null || !extractedExecutionKey.isNullOrBlank()) {
                return CasPageInspectionOutcome.CodeInvalidOrExpired(
                    refreshedExecutionKey = extractedExecutionKey,
                    userMessage = matchedErr ?: "验证码不正确或已过期，请核对后重新输入",
                    diagReason = "cas_sms_code_invalid_or_expired(hasNewKey=${!extractedExecutionKey.isNullOrBlank()})"
                )
            }
            return CasPageInspectionOutcome.NativeUnavailable(
                userMessage = "未能完成快捷认证，已切换至官方网页登录",
                diagReason = "cas_post_unknown_state_no_key"
            )
        }

        // 5. Initial prepare: execution key present -> ready for native SMS input!
        if (!extractedExecutionKey.isNullOrBlank()) {
            return CasPageInspectionOutcome.Ready(extractedExecutionKey)
        }

        return CasPageInspectionOutcome.NativeUnavailable(
            userMessage = "当前认证页结构暂不支持快捷登录，已切换至官方网页登录",
            diagReason = "cas_prepare_missing_execution_key"
        )
    }

    private fun containsSecurityChallengeMarker(lower: String): Boolean {
        return lower.contains("滑块") ||
            lower.contains("拼图") ||
            lower.contains("人机验证") ||
            lower.contains("安全验证") ||
            lower.contains("图形验证码") ||
            lower.contains("图片验证码") ||
            lower.contains("请拖动") ||
            lower.contains("behavior") && lower.contains("verify") ||
            lower.contains("tac-captcha") ||
            lower.contains("tianai") ||
            lower.contains("geetest") ||
            lower.contains("needcaptcha") ||
            lower.contains("captcha required") ||
            lower.contains("slider") && lower.contains("verify")
    }

    private fun containsForcedPasswordChangeMarker(lower: String): Boolean {
        return lower.contains("强制修改") ||
            lower.contains("修改默认密码") ||
            lower.contains("修改初始密码") ||
            (lower.contains("密码") && lower.contains("强度不足"))
    }

    private fun containsRateLimitMarker(lower: String): Boolean {
        return lower.contains("过于频繁") ||
            lower.contains("发送频繁") ||
            lower.contains("请求频繁") ||
            lower.contains("稍后再试") ||
            lower.contains("稍后重试") ||
            lower.contains("频率限制") ||
            lower.contains("限流") ||
            lower.contains("次数已达上限") ||
            lower.contains("上限") && lower.contains("短信") ||
            lower.contains("too many") ||
            lower.contains("rate limit")
    }

    private fun containsAccountErrorMarker(lower: String): Boolean {
        return lower.contains("用户不存在") ||
            lower.contains("账号不存在") ||
            lower.contains("未找到用户") ||
            lower.contains("未绑定手机") ||
            lower.contains("手机号未绑定") ||
            lower.contains("手机号不正确") ||
            lower.contains("user not found")
    }

    private fun extractJsonMessage(body: String): String? {
        if (!body.trimStart().startsWith("{")) return null
        val nestedErr = Regex(""""error"\s*:\s*\{[^}]*?"message"\s*:\s*"((?:\\.|[^"\\])*)"""").find(body)
            ?.groupValues?.get(1)?.trim()
        if (!nestedErr.isNullOrEmpty()) return nestedErr
        val topMsg = Regex(""""(?:message|msg)"\s*:\s*"((?:\\.|[^"\\])*)"""").find(body)
            ?.groupValues?.get(1)?.trim()
        return topMsg?.takeIf { it.isNotEmpty() }
    }
}
