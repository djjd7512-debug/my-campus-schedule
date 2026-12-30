package com.personal.campus.schedule.data.importer

/**
 * Same-origin L1 JSON API & L2 calendar-metadata JavaScript builders executed strictly
 * inside an authenticated `https://tls.ccsut.cn` WebView context.
 *
 * Security & privacy invariants:
 * - Verifies `window.location.protocol === 'https:' && window.location.hostname === 'tls.ccsut.cn'`
 * - Restricts every `fetch()` target to an explicit relative JWXT path allowlist
 * - Verifies final response URL stays on `https://tls.ccsut.cn` (reports redirect origin cleanly on mismatch)
 * - Uses `AbortController` per-request timeout so no fetch can hang indefinitely
 * - NEVER reads student name, NEVER logs `xhid`, cookies, or tokens, and strips query strings from errors
 * - NEVER touches `auth.ccsut.cn` or bypasses authentication / CAPTCHA / gateway checks
 */
object JwxtApiSyncScripts {

    private const val DEFAULT_REQUEST_TIMEOUT_MS = 12_000

    /**
     * Builds the L1 primary structured JSON sync script:
     * 1) Verify page origin === `https://tls.ccsut.cn`
     * 2) Fetch `/admin/xsd/pkgl/xskb/queryKbForXsd` (with `?xnxq=` -> no-param -> compat `/admin/pkgl/xskb/queryKbForXsd` on 404)
     * 3) Concurrently (`Promise.all`) fetch `/admin/api/getZclistByXnxq` and `/admin/xsd/pkgl/xskb/sdpkkbList` (404 compat fallback)
     * 4) Report result via `JwxtSyncBridge.reportL1SyncSuccess(...)` or `reportL1SyncFailure(...)`
     */
    fun buildL1JsonSyncScript(
        runId: Int,
        preferredXnxq: String = "",
        requestTimeoutMs: Int = DEFAULT_REQUEST_TIMEOUT_MS,
        fallbackXnxq: String = JwxtSyncStateMachine.inferCurrentXnxq()
    ): String {
        val safePreferred = preferredXnxq.replace(Regex("""[^0-9A-Za-z_-]"""), "")
        val safeFallback = fallbackXnxq.replace(Regex("""[^0-9A-Za-z_-]"""), "")
        return """
            (function() {
                var RUN_ID = $runId;
                var PREFERRED_XNXQ = '$safePreferred';
                var FALLBACK_XNXQ = '$safeFallback';
                var REQ_TIMEOUT_MS = $requestTimeoutMs;
                var ALLOWED_PATHS = {
                    '/admin/xsd/pkgl/xskb/queryKbForXsd': true,
                    '/admin/pkgl/xskb/queryKbForXsd': true,
                    '/admin/api/getZclistByXnxq': true,
                    '/admin/xsd/pkgl/xskb/sdpkkbList': true,
                    '/admin/pkgl/xskb/sdpkkbList': true
                };

                function isActive() {
                    return window.__jwxtSyncRunId === RUN_ID;
                }
                window.__jwxtSyncRunId = RUN_ID;

                function sanitizeUrl(u) {
                    if (!u) return '';
                    try {
                        var parsed = new URL(String(u), window.location.origin);
                        return parsed.protocol + '//' + parsed.hostname + parsed.pathname;
                    } catch (e) {
                        return '';
                    }
                }

                function fail(kind, httpStatus, finalUrl, snippet) {
                    if (!isActive()) return;
                    try {
                        var safeSnippet = String(snippet || '').slice(0, 320);
                        JwxtSyncBridge.reportL1SyncFailure(
                            RUN_ID,
                            String(kind || 'error'),
                            Number(httpStatus || 0),
                            sanitizeUrl(finalUrl || window.location.href),
                            safeSnippet
                        );
                    } catch (e) {}
                }

                // 1. Strict same-origin guard
                var host = (window.location.hostname || '').toLowerCase();
                if (window.location.protocol !== 'https:' || host !== 'tls.ccsut.cn') {
                    fail('origin_mismatch', 0, window.location.href, 'non-tls-origin');
                    return;
                }

                function safeFetchText(path, queryStr) {
                    if (!ALLOWED_PATHS[path]) {
                        return Promise.reject({ kind: 'disallowed_target', status: 0, url: '', snippet: 'blocked-path' });
                    }
                    var target = queryStr ? (path + '?' + queryStr) : path;
                    var controller = (typeof AbortController !== 'undefined') ? new AbortController() : null;
                    var timer = controller ? setTimeout(function() {
                        try { controller.abort(); } catch (e) {}
                    }, REQ_TIMEOUT_MS) : null;

                    var opts = { method: 'GET', credentials: 'include', cache: 'no-store' };
                    if (controller) opts.signal = controller.signal;

                    return fetch(target, opts).then(function(resp) {
                        if (timer) clearTimeout(timer);
                        var finalUrl = resp.url || (window.location.origin + path);
                        var status = resp.status || 0;
                        return resp.text().then(function(text) {
                            return { status: status, ok: resp.ok, url: finalUrl, text: text || '' };
                        });
                    }).catch(function(err) {
                        if (timer) clearTimeout(timer);
                        var isAbort = err && (err.name === 'AbortError' || String(err).indexOf('abort') >= 0);
                        throw {
                            kind: isAbort ? 'timeout' : 'network',
                            status: isAbort ? -2 : -1,
                            url: window.location.origin + path,
                            snippet: isAbort ? 'request-timeout' : 'network-error'
                        };
                    });
                }

                function isCrossOriginOrLoginResp(res) {
                    if (!res) return true;
                    var cleanUrl = sanitizeUrl(res.url).toLowerCase();
                    if (cleanUrl && cleanUrl.indexOf('https://tls.ccsut.cn/') !== 0) {
                        return true;
                    }
                    if (res.status === 401 || res.status === 403) {
                        return true;
                    }
                    var head = (res.text || '').slice(0, 600).toLowerCase();
                    if (head.indexOf('flowexecutionkey') >= 0 || head.indexOf('统一身份认证') >= 0) {
                        return true;
                    }
                    return false;
                }

                function extractInputVal(html, idOrName) {
                    if (!html) return '';
                    var patterns = [
                        new RegExp('id=["\']' + idOrName + '["\'][^>]*value=["\']([^"\']*)["\']', 'i'),
                        new RegExp('value=["\']([^"\']*)["\'][^>]*id=["\']' + idOrName + '["\']', 'i'),
                        new RegExp('name=["\']' + idOrName + '["\'][^>]*value=["\']([^"\']*)["\']', 'i'),
                        new RegExp('value=["\']([^"\']*)["\'][^>]*name=["\']' + idOrName + '["\']', 'i')
                    ];
                    for (var i = 0; i < patterns.length; i++) {
                        var m = html.match(patterns[i]);
                        if (m && m[1] && m[1].trim()) return m[1].trim();
                    }
                    return '';
                }

                function parseMeta(html) {
                    return {
                        xhid: extractInputVal(html, 'xhid'),
                        xnxq: extractInputVal(html, 'xnxq'),
                        xqdm: extractInputVal(html, 'xqdm') || '01'
                    };
                }

                function probeQueryKbPath(basePath) {
                    // Prefer official server-selected semester (no ?xnxq=) unless caller explicitly requested a specific term
                    var firstQuery = PREFERRED_XNXQ ? ('xnxq=' + encodeURIComponent(PREFERRED_XNXQ)) : '';
                    var secondQuery = PREFERRED_XNXQ ? '' : (FALLBACK_XNXQ ? ('xnxq=' + encodeURIComponent(FALLBACK_XNXQ)) : '');
                    return safeFetchText(basePath, firstQuery).then(function(r1) {
                        if (isCrossOriginOrLoginResp(r1)) {
                            throw { kind: 'http_status', status: r1.status, url: r1.url, snippet: r1.text.slice(0, 320) };
                        }
                        if (!r1.ok) {
                            return { notFound: r1.status === 404, res: r1, meta: null };
                        }
                        var m1 = parseMeta(r1.text);
                        if (m1.xhid && m1.xnxq) {
                            return { notFound: false, res: r1, meta: m1, path: basePath };
                        }
                        if (secondQuery === firstQuery) {
                            return { notFound: false, res: r1, meta: null, path: basePath };
                        }
                        return safeFetchText(basePath, secondQuery).then(function(r2) {
                            if (isCrossOriginOrLoginResp(r2)) {
                                throw { kind: 'http_status', status: r2.status, url: r2.url, snippet: r2.text.slice(0, 320) };
                            }
                            if (!r2.ok) {
                                return { notFound: r2.status === 404, res: r2, meta: null };
                            }
                            var m2 = parseMeta(r2.text);
                            return { notFound: false, res: r2, meta: (m2.xhid && m2.xnxq) ? m2 : null, path: basePath };
                        });
                    });
                }

                function fetchScheduleJson(basePath, meta) {
                    var kbQuery = 'xnxq=' + encodeURIComponent(meta.xnxq)
                        + '&xhid=' + encodeURIComponent(meta.xhid)
                        + '&xqdm=' + encodeURIComponent(meta.xqdm)
                        + '&zxzc=&zdzc=&xskbxslx=0';
                    return safeFetchText(basePath, kbQuery);
                }

                // Step 1: Resolve metadata via primary `/admin/xsd/pkgl/xskb/queryKbForXsd` (404 compat fallback)
                probeQueryKbPath('/admin/xsd/pkgl/xskb/queryKbForXsd').then(function(primary) {
                    if (primary.meta) return primary;
                    if (primary.notFound) {
                        return probeQueryKbPath('/admin/pkgl/xskb/queryKbForXsd');
                    }
                    return primary;
                }).then(function(resolved) {
                    if (!isActive()) return;
                    if (!resolved || !resolved.meta) {
                        var status = (resolved && resolved.res) ? resolved.res.status : 0;
                        var url = (resolved && resolved.res) ? resolved.res.url : window.location.href;
                        var snip = (resolved && resolved.res) ? resolved.res.text.slice(0, 320) : 'missing-meta';
                        throw { kind: status === 404 ? 'endpoint_unavailable' : 'missing_meta', status: status, url: url, snippet: snip };
                    }
                    var meta = resolved.meta;
                    var useXsd = (resolved.path || '').indexOf('/xsd/') >= 0;
                    var primaryKbPath = useXsd ? '/admin/xsd/pkgl/xskb/sdpkkbList' : '/admin/pkgl/xskb/sdpkkbList';
                    var compatKbPath = useXsd ? '/admin/pkgl/xskb/sdpkkbList' : '/admin/xsd/pkgl/xskb/sdpkkbList';
                    var zcQuery = 'xnxq=' + encodeURIComponent(meta.xnxq) + '&xqid=' + encodeURIComponent(meta.xqdm);

                    // Step 2: Concurrent calendar + schedule fetch
                    var zcPromise = safeFetchText('/admin/api/getZclistByXnxq', zcQuery).catch(function() {
                        return { status: -1, ok: false, url: '', text: '' };
                    });
                    var kbPromise = fetchScheduleJson(primaryKbPath, meta).then(function(kbRes) {
                        if (kbRes.status === 404) {
                            return fetchScheduleJson(compatKbPath, meta).then(function(compatRes) {
                                return { res: compatRes, path: compatKbPath };
                            });
                        }
                        return { res: kbRes, path: primaryKbPath };
                    });

                    return Promise.all([zcPromise, kbPromise]).then(function(arr) {
                        if (!isActive()) return;
                        var zcRes = arr[0];
                        var kbWrap = arr[1];
                        var kbRes = kbWrap.res;

                        if (isCrossOriginOrLoginResp(kbRes) || !kbRes.ok) {
                            throw {
                                kind: kbRes.status === 404 ? 'endpoint_unavailable' : 'http_status',
                                status: kbRes.status,
                                url: kbRes.url,
                                snippet: (kbRes.text || '').slice(0, 320)
                            };
                        }
                        var zcText = (zcRes && zcRes.ok && !isCrossOriginOrLoginResp(zcRes)) ? (zcRes.text || '') : '';
                        JwxtSyncBridge.reportL1SyncSuccess(
                            RUN_ID,
                            meta.xnxq,
                            zcText,
                            kbRes.text || '',
                            kbWrap.path
                        );
                    });
                }).catch(function(err) {
                    if (!isActive()) return;
                    if (err && typeof err === 'object' && ('status' in err || 'kind' in err)) {
                        fail(err.kind || 'error', err.status || 0, err.url || window.location.href, err.snippet || '');
                    } else {
                        fail('error', 0, window.location.href, String(err && err.message ? err.message : err));
                    }
                });
            })();
        """.trimIndent()
    }

    /**
     * Lightweight same-origin calendar metadata fetcher for L2 Excel fallback enrichment
     * (fetches `getZclistByXnxq` only; failures are silently ignored so Excel import is never blocked).
     */
    fun buildCalendarMetaEnrichScript(
        runId: Int,
        preferredXnxq: String = JwxtSyncStateMachine.inferCurrentXnxq(),
        requestTimeoutMs: Int = 8_000
    ): String {
        val safeXnxq = preferredXnxq.replace(Regex("""[^0-9A-Za-z_-]"""), "")
        return """
            (function() {
                var RUN_ID = $runId;
                var XNXQ = '$safeXnxq';
                var host = (window.location.hostname || '').toLowerCase();
                if (window.location.protocol !== 'https:' || host !== 'tls.ccsut.cn' || !XNXQ) return;

                var controller = (typeof AbortController !== 'undefined') ? new AbortController() : null;
                var timer = controller ? setTimeout(function() {
                    try { controller.abort(); } catch (e) {}
                }, $requestTimeoutMs) : null;
                var opts = { method: 'GET', credentials: 'include', cache: 'no-store' };
                if (controller) opts.signal = controller.signal;

                var url = '/admin/api/getZclistByXnxq?xnxq=' + encodeURIComponent(XNXQ) + '&xqid=01';
                fetch(url, opts).then(function(resp) {
                    if (timer) clearTimeout(timer);
                    if (!resp.ok) return;
                    var clean = '';
                    try {
                        var u = new URL(resp.url || window.location.href, window.location.origin);
                        clean = u.protocol + '//' + u.hostname;
                    } catch (e) {}
                    if (clean && clean.toLowerCase() !== 'https://tls.ccsut.cn') return;
                    return resp.text().then(function(txt) {
                        if (txt && txt.trim().charAt(0) === '{') {
                            JwxtSyncBridge.reportCalendarMetaEnriched(RUN_ID, XNXQ, txt);
                        }
                    });
                }).catch(function() {
                    if (timer) clearTimeout(timer);
                });
            })();
        """.trimIndent()
    }
}
