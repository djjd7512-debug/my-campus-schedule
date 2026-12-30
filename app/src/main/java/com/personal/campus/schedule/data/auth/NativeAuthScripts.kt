package com.personal.campus.schedule.data.auth

/**
 * Strictly scoped same-origin JavaScript builders executed ONLY inside an active
 * `https://auth.ccsut.cn` WebView document for V1.4.0 native SMS authentication.
 *
 * Security & privacy invariants:
 * - Verifies `window.location.protocol === 'https:' && window.location.hostname === 'auth.ccsut.cn'`
 * - Restricts `sendCode` strictly to allowlisted relative path `/backstage/auth/verificationCode/sendCode`
 * - Uses `AbortController` timeout on `fetch()` so requests never hang indefinitely
 * - NEVER reads `document.cookie`, `localStorage`, `sessionStorage`, or user input values
 * - NEVER bypasses slider (`TAC`), graphic captcha, or aTrust zero-trust gateway checks
 * - Submits CAS login via a standard top-level `<form method="POST">` so Chromium natively follows
 *   the real cross-origin `302` through `zts.ccsut.cn` -> `tls.ccsut.cn` without gateway spoofing
 */
object NativeAuthScripts {

    private const val DEFAULT_TIMEOUT_MS = 12_000

    /**
     * Inspects `https://auth.ccsut.cn/backstage/cas/login` to:
     * 1) Detect whether any visible slider (`TAC`) / graphic captcha challenge is currently active
     * 2) Extract the genuine Spring WebFlow `flowExecutionKey` / `execution` token (DOM first,
     *    or a single same-origin GET fallback if Angular stripped the inline token)
     * 3) Collect a short visible alert/status text snippet (NEVER reading `<input>` values!)
     */
    fun buildInspectAuthPageScript(
        requestId: Int,
        wasAfterSubmit: Boolean,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): String {
        val afterFlag = if (wasAfterSubmit) "true" else "false"
        return """
            (function() {
                var REQ_ID = $requestId;
                var AFTER_SUBMIT = $afterFlag;
                var TIMEOUT_MS = $timeoutMs;

                var host = (window.location.hostname || '').toLowerCase();
                if (window.location.protocol !== 'https:' || host !== 'auth.ccsut.cn') {
                    try {
                        JwxtSyncBridge.reportAuthPageInspected(REQ_ID, false, '', 'origin_mismatch', AFTER_SUBMIT);
                    } catch (e) {}
                    return;
                }

                function isVisible(el) {
                    if (!el || el.nodeType !== 1) return false;
                    try {
                        var style = window.getComputedStyle(el);
                        if (!style || style.display === 'none' || style.visibility === 'hidden') return false;
                        if (parseFloat(style.opacity || '1') <= 0.05) return false;
                        var rect = el.getBoundingClientRect();
                        return rect.width > 4 && rect.height > 4;
                    } catch (e) {
                        return false;
                    }
                }

                function detectVisibleChallenge() {
                    var selectors = [
                        '.tac-captcha', '.tac-container', '#tianai-captcha', '.tianai-captcha',
                        '.slider-captcha', '.slide-verify', '.geetest_panel', '.geetest_holder',
                        'img[src*="captcha"]', 'img[src*="kaptcha"]', 'img[alt*="图形"]', 'img[alt*="验证码"]',
                        'input[name="captcha"]', 'input[name="validateCode"]'
                    ];
                    for (var i = 0; i < selectors.length; i++) {
                        try {
                            var nodes = document.querySelectorAll(selectors[i]);
                            for (var j = 0; j < nodes.length; j++) {
                                if (isVisible(nodes[j])) return true;
                            }
                        } catch (e) {}
                    }
                    return false;
                }

                function extractExecutionFromHtml(html) {
                    if (!html) return '';
                    var patterns = [
                        /flowExecutionKey\s*[:=]\s*["']([^"'\s<>]{6,})["']/i,
                        /name\s*=\s*["']execution["'][^>]*value\s*=\s*["']([^"'\s<>]{6,})["']/i,
                        /value\s*=\s*["']([^"'\s<>]{6,})["'][^>]*name\s*=\s*["']execution["']/i
                    ];
                    for (var i = 0; i < patterns.length; i++) {
                        var m = html.match(patterns[i]);
                        if (m && m[1]) return m[1].trim();
                    }
                    return '';
                }

                function collectSafeVisibleText() {
                    try {
                        var parts = [];
                        var alertNodes = document.querySelectorAll('.ant-message, .ant-notification, .el-message, .alert, .error, .err-msg, .tips, [role="alert"]');
                        for (var i = 0; i < alertNodes.length; i++) {
                            if (isVisible(alertNodes[i])) {
                                var t = (alertNodes[i].innerText || '').trim();
                                if (t) parts.push(t);
                            }
                        }
                        var bodyTxt = (document.body && document.body.innerText) ? document.body.innerText.trim() : '';
                        var combined = (parts.join(' | ') + (parts.length && bodyTxt ? ' | ' : '') + bodyTxt)
                            .replace(/\s+/g, ' ')
                            .slice(0, 360);
                        return combined;
                    } catch (e) {
                        return '';
                    }
                }

                function finish(hasChallenge, execKey, snippet) {
                    try {
                        JwxtSyncBridge.reportAuthPageInspected(
                            REQ_ID,
                            !!hasChallenge,
                            String(execKey || ''),
                            String(snippet || '').slice(0, 360),
                            AFTER_SUBMIT
                        );
                    } catch (e) {}
                }

                var hasChallenge = detectVisibleChallenge();
                var snippet = collectSafeVisibleText();
                var execInput = document.querySelector('input[name="execution"]');
                var execKey = (execInput && execInput.value) ? String(execInput.value).trim() : '';
                if (!execKey) {
                    execKey = extractExecutionFromHtml(document.documentElement ? document.documentElement.innerHTML : '');
                }

                if (execKey || hasChallenge) {
                    finish(hasChallenge, execKey, snippet);
                    return;
                }

                // Fallback: single same-origin GET on current CAS login path if Angular stripped inline flowExecutionKey
                var target = (window.location.pathname || '/backstage/cas/login') + (window.location.search || '');
                if (target.toLowerCase().indexOf('/backstage/cas/login') !== 0) {
                    finish(false, '', snippet);
                    return;
                }
                var controller = (typeof AbortController !== 'undefined') ? new AbortController() : null;
                var timer = controller ? setTimeout(function() {
                    try { controller.abort(); } catch (e) {}
                }, TIMEOUT_MS) : null;
                var opts = { method: 'GET', credentials: 'include', cache: 'no-store' };
                if (controller) opts.signal = controller.signal;

                fetch(target, opts).then(function(resp) {
                    if (timer) clearTimeout(timer);
                    return resp.text().then(function(rawHtml) {
                        var found = extractExecutionFromHtml(rawHtml);
                        finish(hasChallenge, found, snippet || rawHtml.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 360));
                    });
                }).catch(function() {
                    if (timer) clearTimeout(timer);
                    finish(hasChallenge, '', snippet);
                });
            })();
        """.trimIndent()
    }

    /**
     * Triggers same-origin `POST /backstage/auth/verificationCode/sendCode` on `https://auth.ccsut.cn`.
     * Strictly enforces origin, relative-path allowlist, and `AbortController` timeout.
     */
    fun buildSendSmsCodeScript(
        requestId: Int,
        normalizedDigitsAccount: String,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): String {
        val safeDigits = normalizedDigitsAccount.filter { it.isDigit() }
        return """
            (function() {
                var REQ_ID = $requestId;
                var ACCOUNT = '$safeDigits';
                var TIMEOUT_MS = $timeoutMs;
                var ALLOWED_PATH = '/backstage/auth/verificationCode/sendCode';

                function report(httpStatus, retryAfterSec, snippet, kind) {
                    try {
                        JwxtSyncBridge.reportSendSmsResult(
                            REQ_ID,
                            Number(httpStatus || 0),
                            Number(retryAfterSec || 0),
                            String(snippet || '').slice(0, 360),
                            String(kind || '')
                        );
                    } catch (e) {}
                }

                var host = (window.location.hostname || '').toLowerCase();
                if (window.location.protocol !== 'https:' || host !== 'auth.ccsut.cn') {
                    report(0, 0, '', 'origin_mismatch');
                    return;
                }
                if (!ACCOUNT) {
                    report(400, 0, '账号为空', 'invalid_account');
                    return;
                }

                var target = ALLOWED_PATH + '?username=' + encodeURIComponent(ACCOUNT) + '&domain=auth.ccsut.cn';
                var controller = (typeof AbortController !== 'undefined') ? new AbortController() : null;
                var timer = controller ? setTimeout(function() {
                    try { controller.abort(); } catch (e) {}
                }, TIMEOUT_MS) : null;

                var opts = {
                    method: 'POST',
                    credentials: 'include',
                    cache: 'no-store',
                    headers: { 'Content-Type': 'application/json' },
                    body: '{}'
                };
                if (controller) opts.signal = controller.signal;

                fetch(target, opts).then(function(resp) {
                    if (timer) clearTimeout(timer);
                    var status = resp.status || 0;
                    var retryHdr = 0;
                    try {
                        var rawRa = resp.headers && resp.headers.get ? resp.headers.get('Retry-After') : null;
                        if (rawRa && /^\d+$/.test(rawRa.trim())) retryHdr = parseInt(rawRa.trim(), 10);
                    } catch (e) {}
                    return resp.text().then(function(txt) {
                        report(status, retryHdr, txt || '', 'http_response');
                    });
                }).catch(function(err) {
                    if (timer) clearTimeout(timer);
                    var isAbort = err && (err.name === 'AbortError' || String(err).indexOf('abort') >= 0);
                    report(isAbort ? -2 : -1, 0, '', isAbort ? 'timeout' : 'network');
                });
            })();
        """.trimIndent()
    }

    /**
     * Submits standard CAS SMS login form as a genuine top-level browser POST navigation so Chromium
     * natively follows cross-origin `302` redirects through `zts.ccsut.cn` -> `tls.ccsut.cn`
     * without CORS issues and without emulating or spoofing Sangfor aTrust gateway protocols.
     */
    fun buildSubmitSmsLoginFormScript(
        requestId: Int,
        normalizedDigitsAccount: String,
        normalizedDigitsSmsCode: String,
        executionKey: String
    ): String {
        val safeAccount = normalizedDigitsAccount.filter { it.isDigit() }
        val safeCode = normalizedDigitsSmsCode.filter { it.isDigit() }
        val safeExec = executionKey
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "")
            .replace("\r", "")
        return """
            (function() {
                var REQ_ID = $requestId;
                var host = (window.location.hostname || '').toLowerCase();
                if (window.location.protocol !== 'https:' || host !== 'auth.ccsut.cn') {
                    try { JwxtSyncBridge.reportLoginSubmitDispatched(REQ_ID, false, 'origin_mismatch'); } catch (e) {}
                    return;
                }
                var path = window.location.pathname || '';
                if (path.toLowerCase().indexOf('/backstage/cas/login') !== 0) {
                    try { JwxtSyncBridge.reportLoginSubmitDispatched(REQ_ID, false, 'disallowed_target'); } catch (e) {}
                    return;
                }
                var execKey = '$safeExec';
                if (!execKey) {
                    try { JwxtSyncBridge.reportLoginSubmitDispatched(REQ_ID, false, 'missing_execution'); } catch (e) {}
                    return;
                }

                try {
                    var form = document.createElement('form');
                    form.method = 'POST';
                    form.action = path + (window.location.search || '');
                    form.style.display = 'none';

                    var fields = {
                        username: '$safeAccount',
                        password: 'phone_msg###' + '$safeCode',
                        execution: execKey,
                        _eventId: 'submit',
                        geolocation: '',
                        captcha: '',
                        rememberMe: 'false',
                        domain: 'auth.ccsut.cn',
                        tenantId: '',
                        validateCode: ''
                    };
                    for (var k in fields) {
                        if (Object.prototype.hasOwnProperty.call(fields, k)) {
                            var inp = document.createElement('input');
                            inp.type = 'hidden';
                            inp.name = k;
                            inp.value = fields[k];
                            form.appendChild(inp);
                        }
                    }
                    document.body.appendChild(form);
                    try { JwxtSyncBridge.reportLoginSubmitDispatched(REQ_ID, true, 'submitted'); } catch (e) {}
                    form.submit();
                    setTimeout(function() {
                        try { if (form.parentNode) form.parentNode.removeChild(form); } catch (e) {}
                    }, 300);
                } catch (e) {
                    try { JwxtSyncBridge.reportLoginSubmitDispatched(REQ_ID, false, 'submit_exception'); } catch (ignored) {}
                }
            })();
        """.trimIndent()
    }
}
