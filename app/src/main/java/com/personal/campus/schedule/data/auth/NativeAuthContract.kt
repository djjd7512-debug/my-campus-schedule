package com.personal.campus.schedule.data.auth

/**
 * Presentation mode for the unified V1.4.0 authentication & sync container.
 * Both modes share the exact same underlying Android WebView + CookieManager session
 * so switching to official WebView on security challenges or fallback never loses state.
 */
enum class AuthPresentationMode {
    /** Native Liquid Glass SMS login & sync card (WebView runs silently underneath). */
    NATIVE_GLASS,
    /** Visible official school WebView (for slider/captcha challenges, password login, or manual assist). */
    OFFICIAL_WEBVIEW
}

/**
 * High-level stages for the native authentication & auto-sync user experience.
 */
enum class NativeAuthStage {
    /** Probing whether existing local WebView session on tls.ccsut.cn is already valid. */
    CHECKING_EXISTING_SESSION,
    /** Navigating silently through official gateway to auth.ccsut.cn to prepare flowExecutionKey. */
    PREPARING_AUTH,
    /** Ready for user to enter account + SMS code on native Liquid Glass UI. */
    READY_FOR_INPUT,
    /** Sending SMS verification code via auth.ccsut.cn same-origin endpoint. */
    SENDING_CODE,
    /** Submitting standard CAS login form via top-level WebView POST navigation. */
    SUBMITTING_LOGIN,
    /** Completing official aTrust gateway / portal redirect and verifying JWXT session (getXlzc). */
    COMPLETING_GATEWAY_HANDOFF,
    /** Session verified; running V1.3.0 L1 JSON sync (or L2 Excel fallback) and parsing schedule. */
    SYNCING_SCHEDULE,
    /** Security challenge (slider / graphic captcha / forced password change) requires official WebView. */
    SECURITY_CHALLENGE_REQUIRED,
    /** Native SMS endpoint unavailable or disallowed -> fell back to official WebView login. */
    NATIVE_UNAVAILABLE_FALLBACK
}

enum class AccountKind {
    MOBILE_11,
    STUDENT_ID_12
}

sealed class AccountValidationResult {
    data class Valid(val normalized: String, val kind: AccountKind) : AccountValidationResult()
    data class Invalid(val message: String) : AccountValidationResult()
}

sealed class SmsCodeValidationResult {
    data class Valid(val normalized: String) : SmsCodeValidationResult()
    data class Invalid(val message: String) : SmsCodeValidationResult()
}

sealed class SendCodeOutcome {
    data class Sent(
        val userMessage: String,
        val cooldownSeconds: Int
    ) : SendCodeOutcome()

    data class RateLimited(
        val retryAfterSeconds: Int,
        val userMessage: String,
        val diagReason: String
    ) : SendCodeOutcome()

    data class SecurityChallengeRequired(
        val userMessage: String,
        val diagReason: String
    ) : SendCodeOutcome()

    data class NativeUnavailable(
        val userMessage: String,
        val diagReason: String
    ) : SendCodeOutcome()

    data class InvalidAccount(
        val userMessage: String,
        val diagReason: String
    ) : SendCodeOutcome()

    data class NetworkError(
        val userMessage: String,
        val diagReason: String
    ) : SendCodeOutcome()
}

sealed class CasPageInspectionOutcome {
    data class Ready(val executionKey: String) : CasPageInspectionOutcome()
    data class RedirectingToGateway(val diagReason: String) : CasPageInspectionOutcome()
    data class CodeInvalidOrExpired(
        val refreshedExecutionKey: String?,
        val userMessage: String,
        val diagReason: String
    ) : CasPageInspectionOutcome()

    data class AccountAlreadyOnline(
        val userMessage: String,
        val diagReason: String
    ) : CasPageInspectionOutcome()

    data class RateLimited(
        val retryAfterSeconds: Int,
        val userMessage: String,
        val diagReason: String
    ) : CasPageInspectionOutcome()

    data class SecurityChallengeRequired(
        val userMessage: String,
        val diagReason: String
    ) : CasPageInspectionOutcome()

    data class NativeUnavailable(
        val userMessage: String,
        val diagReason: String
    ) : CasPageInspectionOutcome()
}

data class BridgeGuardResult(
    val allowed: Boolean,
    val rejectReason: String = ""
)
