package com.personal.campus.schedule.data.importer

/**
 * Pure-Kotlin JavaScript builders for post-authentication JWXT (`tls.ccsut.cn`) schedule
 * automation inside the authenticated Android WebView.
 *
 * Design & security invariants:
 * - Invoked ONLY on authenticated `tls.ccsut.cn` pages after verified `getXlzc` (`ret === 0`).
 * - NEVER touches `auth.ccsut.cn` / `zts.ccsut.cn` login forms, credentials, or CAPTCHAs.
 * - NEVER reads `document.cookie`, `localStorage`, `sessionStorage`, password inputs, or personal
 *   text into diagnostics — diagnostic payloads contain strictly structural counts & whitelisted tags.
 * - ZERO hardcoded screen coordinates; uses semantic DOM/attribute matching across top-level
 *   document + nested same-origin `<iframe>`s.
 * - ZERO blind fixed-delay assumptions; uses `MutationObserver` + iframe `load` listeners with
 *   explicit `runId` cancellation tokens.
 */
object JwxtAutoSyncScripts {

    /**
     * Common same-origin DOM walker, visibility checker, semantic clicker, and run-cancellation
     * helpers embedded into each automation step.
     */
    private const val COMMON_DOM_HELPERS = """
        function isActiveRun(runId) {
            return window.__ccsutSyncRunId === runId;
        }
        function registerCleanup(runId, fn) {
            if (!window.__ccsutSyncCleanups) window.__ccsutSyncCleanups = [];
            window.__ccsutSyncCleanups.push(fn);
        }
        function cancelPreviousRuns(nextRunId) {
            window.__ccsutSyncRunId = nextRunId;
            if (window.__ccsutSyncCleanups && window.__ccsutSyncCleanups.length) {
                var list = window.__ccsutSyncCleanups.slice();
                window.__ccsutSyncCleanups = [];
                for (var i = 0; i < list.length; i++) {
                    try { list[i](); } catch (e) {}
                }
            }
        }
        function collectSameOriginDocsWithMeta(rootDoc) {
            var list = [];
            var visited = [];
            function walk(doc, iframeEl, depth) {
                if (!doc || depth > 6) return;
                if (visited.indexOf(doc) !== -1) return;
                visited.push(doc);
                list.push({ doc: doc, iframeEl: iframeEl || null, depth: depth });
                try {
                    var frames = doc.querySelectorAll('iframe, frame');
                    for (var i = 0; i < frames.length; i++) {
                        try {
                            var childDoc = frames[i].contentDocument ||
                                (frames[i].contentWindow && frames[i].contentWindow.document);
                            if (childDoc && childDoc.readyState) {
                                walk(childDoc, frames[i], depth + 1);
                            }
                        } catch (crossErr) {}
                    }
                } catch (e) {}
            }
            walk(rootDoc || document, null, 0);
            return list;
        }
        function collectSameOriginDocs(rootDoc) {
            return collectSameOriginDocsWithMeta(rootDoc).map(function(item) { return item.doc; });
        }
        function normText(s) {
            return String(s || '').replace(/\s+/g, ' ').trim();
        }
        function getElementLabel(el) {
            if (!el) return '';
            var t = normText(el.innerText || el.textContent || '');
            var v = normText(el.value || '');
            var title = normText(el.getAttribute && (el.getAttribute('title') || el.getAttribute('aria-label') || el.getAttribute('data-title')) || '');
            return normText([t, v, title].filter(Boolean).join(' ')).slice(0, 80);
        }
        function isElementVisible(el) {
            if (!el || el.nodeType !== 1) return false;
            if (el.disabled || (el.getAttribute && el.getAttribute('aria-disabled') === 'true')) return false;
            try {
                var win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                var style = win.getComputedStyle(el);
                if (!style || style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') <= 0.02) {
                    return false;
                }
                var rects = el.getClientRects();
                if (!rects || rects.length === 0) return false;
                var r = el.getBoundingClientRect();
                return r.width > 1 && r.height > 1;
            } catch (e) {
                return false;
            }
        }
        function findClickableTarget(el) {
            if (!el) return null;
            var tag = (el.tagName || '').toLowerCase();
            if ((tag === 'li' || tag === 'div') &&
                !(el.getAttribute && (el.getAttribute('onclick') || el.getAttribute('data-url') || el.getAttribute('lay-href')))) {
                var innerLinks = el.querySelectorAll('a, button');
                if (innerLinks.length === 1 && isElementVisible(innerLinks[0])) {
                    return innerLinks[0];
                }
            }
            if (el.closest) {
                var c = el.closest('a, button, input[type="button"], input[type="submit"], [role="button"], [role="menuitem"], [role="option"], [onclick], .layui-btn, .el-button, .ant-btn, .dropdown-item, .el-dropdown-menu__item, li');
                if (c && isElementVisible(c)) return c;
            }
            return el;
        }
        function activateElement(el) {
            var target = findClickableTarget(el);
            if (!target) return false;
            try {
                if (typeof target.scrollIntoView === 'function') {
                    target.scrollIntoView({ block: 'center', inline: 'center' });
                }
            } catch (e) {}
            try {
                target.click();
                return true;
            } catch (e) {
                try {
                    var doc = target.ownerDocument || document;
                    var evt = doc.createEvent('MouseEvents');
                    evt.initMouseEvent('click', true, true, doc.defaultView || window, 1, 0, 0, 0, 0, false, false, false, false, 0, null);
                    target.dispatchEvent(evt);
                    return true;
                } catch (e2) {
                    return false;
                }
            }
        }
        function hasBlockingLoader(docs) {
            var sel = '.layui-layer-loading, .el-loading-mask, .ant-spin-spinning, .loading-mask, .blockUI, .page-loading';
            for (var i = 0; i < docs.length; i++) {
                try {
                    var loaders = docs[i].querySelectorAll(sel);
                    for (var j = 0; j < loaders.length; j++) {
                        if (isElementVisible(loaders[j])) return true;
                    }
                } catch (e) {}
            }
            return false;
        }
        function isDashboardHomeDoc(doc) {
            if (!doc) return false;
            try {
                var p = String((doc.location && doc.location.pathname) || '').toLowerCase();
                return p === '/admin' || p === '/admin/' || p === '/admin/index' || p === '/admin/home';
            } catch (e) {
                return false;
            }
        }
        function isInsideGlobalNavigation(el) {
            if (!el || !el.closest) return false;
            return Boolean(el.closest(
                'nav, aside, .sidebar, .side-menu, #side-menu, .left-menu, .nav-menu, .el-menu, .ant-menu, .layui-side, .layui-nav, .header-nav, .top-menu, .portal-menu'
            ));
        }
        function hasSemesterControlInDoc(doc) {
            if (!doc) return false;
            try {
                var semInputs = doc.querySelectorAll(
                    '#xnxq, select[name*="xnxq" i], select[id*="xnxq" i], input[id*="xnxq" i], input[name*="xnxq" i], ' +
                    '.layui-select-title input, .el-select input, .ant-select-selection-item, select'
                );
                for (var s = 0; s < semInputs.length; s++) {
                    var el = semInputs[s];
                    var tag = (el.tagName || '').toLowerCase();
                    if (tag === 'select') {
                        var opts = el.options ? el.options.length : 0;
                        var idName = ((el.id || '') + ' ' + (el.name || '')).toLowerCase();
                        var selectedText = (opts > 0 && el.selectedIndex >= 0 && el.options[el.selectedIndex])
                            ? normText(el.options[el.selectedIndex].text || el.options[el.selectedIndex].value || '')
                            : '';
                        if (opts > 0 && (idName.indexOf('xnxq') !== -1 || /\d{4}-\d{4}/.test(selectedText) || selectedText.indexOf('学期') !== -1)) {
                            return true;
                        }
                    } else {
                        var val = normText(el.value || el.innerText || '');
                        var idN = ((el.id || '') + ' ' + (el.name || '')).toLowerCase();
                        if ((idN.indexOf('xnxq') !== -1 && val.length >= 4) ||
                            (/\d{4}-\d{4}/.test(val) && (val.indexOf('学期') !== -1 || /\d{4}-\d{4}-[12]/.test(val)))) {
                            return true;
                        }
                    }
                }
            } catch (e) {}
            return false;
        }
        function isScheduleDoc(doc) {
            if (!doc) return false;
            try {
                var href = String((doc.location && doc.location.href) || '').toLowerCase();
                if (href.indexOf('querykbforxsd') !== -1 || href.indexOf('/xskb') !== -1 || href.indexOf('grkb') !== -1 || href.indexOf('wdkb') !== -1) {
                    return true;
                }
            } catch (e) {}
            var hasSem = hasSemesterControlInDoc(doc);
            // The /admin dashboard home hosts a mini weekly timetable widget without a semester selector;
            // NEVER mistake the /admin dashboard itself for the full Personal Schedule page.
            if (isDashboardHomeDoc(doc)) {
                return Boolean(doc.querySelector('input[id="xhid"], input[name="xhid"]') && hasSem);
            }
            try {
                if (doc.querySelector('#xnxq, select[name*="xnxq" i], input[id="xhid"], input[name="xhid"]') || hasSem) {
                    return true;
                }
                var tables = doc.querySelectorAll('table');
                for (var i = 0; i < tables.length; i++) {
                    var txt = normText(tables[i].innerText || '').slice(0, 600);
                    if ((txt.indexOf('星期一') !== -1 && txt.indexOf('星期二') !== -1) ||
                        (txt.indexOf('周一') !== -1 && txt.indexOf('周二') !== -1)) {
                        return true;
                    }
                }
            } catch (e) {}
            return false;
        }
        function inspectScheduleSignals(docs) {
            var hasScheduleFrame = false;
            var schedInIframe = false;
            var hasSemesterControl = false;
            var hasCourseGrid = false;
            var populatedCells = 0;
            var hasEmptyNotice = false;
            var hasPrintBtn = false;
            var hasDirectExcelBtn = false;
            var hasLoading = hasBlockingLoader(docs);

            for (var d = 0; d < docs.length; d++) {
                var doc = docs[d];
                var isSched = isScheduleDoc(doc);
                if (isSched) {
                    hasScheduleFrame = true;
                    if (d > 0) schedInIframe = true;
                }
                // Ignore the /admin dashboard's own mini-timetable and global portal links
                if (isDashboardHomeDoc(doc) && !isSched) {
                    continue;
                }
                if (hasSemesterControlInDoc(doc)) {
                    hasSemesterControl = true;
                }
                try {
                    var tables = doc.querySelectorAll('table');
                    for (var t = 0; t < tables.length; t++) {
                        var tbl = tables[t];
                        var headerSample = normText(tbl.innerText || '').slice(0, 800);
                        var isTimetable = (headerSample.indexOf('星期一') !== -1 && headerSample.indexOf('星期二') !== -1) ||
                            (headerSample.indexOf('周一') !== -1 && headerSample.indexOf('周二') !== -1);
                        if (!isTimetable) continue;
                        hasCourseGrid = true;
                        var cells = tbl.querySelectorAll('td');
                        for (var c = 0; c < cells.length; c++) {
                            var ct = normText(cells[c].innerText || '');
                            if (ct.length >= 6 && (ct.indexOf('周') !== -1 || ct.indexOf('【') !== -1 || ct.indexOf('[') !== -1 || ct.indexOf('节') !== -1)) {
                                populatedCells++;
                            }
                        }
                    }
                    if (!hasCourseGrid) {
                        var bodyGridSample = normText((doc.body && doc.body.innerText) || '').slice(0, 1600);
                        if (((bodyGridSample.indexOf('星期一') !== -1 && bodyGridSample.indexOf('星期二') !== -1) ||
                             (bodyGridSample.indexOf('周一') !== -1 && bodyGridSample.indexOf('周二') !== -1)) &&
                            (bodyGridSample.indexOf('节') !== -1 || doc.querySelector('#kbtable, .kb-table, .timetable, .schedule-table, [class*="kb"], [class*="timetable"]'))) {
                            hasCourseGrid = true;
                            var courseBlocks = doc.querySelectorAll('.kbcontent, .course-item, .timetable-item, [class*="course"], td');
                            for (var cb = 0; cb < courseBlocks.length; cb++) {
                                var cbt = normText(courseBlocks[cb].innerText || '');
                                if (cbt.length >= 6 && cbt.length <= 240 && (cbt.indexOf('周') !== -1 || cbt.indexOf('【') !== -1 || cbt.indexOf('[') !== -1)) {
                                    populatedCells++;
                                }
                            }
                        }
                    }
                    var bodySample = normText((doc.body && doc.body.innerText) || '').slice(0, 1200);
                    if (/暂无课表|暂无排课|没有课程|无排课数据/.test(bodySample)) {
                        hasEmptyNotice = true;
                    }
                } catch (e) {}

                var directCand = findBestDirectExcelCandidate(doc);
                if (directCand) hasDirectExcelBtn = true;
                var printCand = findBestPrintCandidate(doc);
                if (printCand) hasPrintBtn = true;
            }
            return {
                frames: docs.length,
                schedInIframe: schedInIframe,
                hasScheduleFrame: hasScheduleFrame,
                hasSemesterControl: hasSemesterControl,
                hasCourseGrid: hasCourseGrid,
                populatedCells: populatedCells,
                hasEmptyNotice: hasEmptyNotice,
                hasPrintBtn: hasPrintBtn,
                hasDirectExcelBtn: hasDirectExcelBtn,
                hasLoading: hasLoading
            };
        }
        function isExcludedExportLabel(label, attr) {
            var low = (label + ' ' + attr).toLowerCase();
            if (/pdf|word|\.doc\b|\.png|\.jpg|\.jpeg|图片|截图|取消|关闭|返回|重置|模板/.test(low)) {
                return true;
            }
            return false;
        }
        function scoreDirectExcelElement(el) {
            if (!isElementVisible(el)) return -1;
            if (isInsideGlobalNavigation(el)) return -1;
            var label = getElementLabel(el);
            var onclickAttr = String((el.getAttribute && el.getAttribute('onclick')) || '');
            var hrefAttr = String((el.getAttribute && el.getAttribute('href')) || '');
            var dataAttr = String((el.getAttribute && (el.getAttribute('data-url') || el.getAttribute('data-type') || el.getAttribute('data-action'))) || '');
            var idCls = String((el.id || '') + ' ' + (el.className || ''));
            var attrBlob = onclickAttr + ' ' + hrefAttr + ' ' + dataAttr + ' ' + idCls;
            if (!label && !attrBlob.trim()) return -1;
            if (isExcludedExportLabel(label, attrBlob)) return -1;
            var lowLabel = label.toLowerCase();
            var score = -1;
            if ((lowLabel.indexOf('excel') !== -1 || lowLabel.indexOf('.xls') !== -1 || lowLabel.indexOf('表格') !== -1) &&
                (lowLabel.indexOf('导出') !== -1 || lowLabel.indexOf('下载') !== -1 || lowLabel.indexOf('输出') !== -1 || lowLabel === 'excel' || lowLabel === 'xls' || lowLabel === 'xlsx')) {
                score = 100;
            } else if (/导出课表|课表导出|导出个人课表|导出excel|excel导出/.test(lowLabel)) {
                score = 95;
            } else if (/export.*excel|excel.*export|dckb|kbdc|exportkb|kbexport|down.*xls|\.xlsx?\b|file-excel|icon-excel|btn-excel/i.test(attrBlob)) {
                score = 88;
            }
            if (score > 0 && label.length > 24) score -= 25;
            return score;
        }
        function findBestDirectExcelCandidate(doc) {
            var best = null;
            var bestScore = 0;
            try {
                var nodes = doc.querySelectorAll('a, button, input[type="button"], input[type="submit"], [role="button"], [role="menuitem"], .dropdown-item, .el-dropdown-menu__item, li, span');
                for (var i = 0; i < nodes.length; i++) {
                    var s = scoreDirectExcelElement(nodes[i]);
                    if (s > bestScore) {
                        bestScore = s;
                        best = { el: nodes[i], score: s, tag: (nodes[i].tagName || '').toLowerCase() };
                    }
                }
            } catch (e) {}
            return best;
        }
        function scorePrintElement(el) {
            if (!isElementVisible(el)) return -1;
            if (isInsideGlobalNavigation(el)) return -1;
            var label = getElementLabel(el);
            var onclickAttr = String((el.getAttribute && el.getAttribute('onclick')) || '');
            var hrefAttr = String((el.getAttribute && (el.getAttribute('href') || el.getAttribute('data-url') || el.getAttribute('lay-href'))) || '').toLowerCase();
            var idCls = String((el.id || '') + ' ' + (el.className || ''));
            var lowLabel = label.toLowerCase();
            if (!label && !/print|dykb/i.test(onclickAttr + ' ' + idCls)) return -1;
            // Reject portal module navigation links (/admin/indexMain/...) unless explicitly schedule-related inside a schedule doc,
            // and always reject unrelated print entries (grades, certificates, exams, etc.)
            if (hrefAttr.indexOf('/admin/indexmain/') !== -1 && lowLabel.indexOf('课表') === -1) return -1;
            if (/成绩|证明|学籍|准考证|报名|登记|申请|考表|考试|发票|收费|通知|报告|培养|计划|打印设置|打印说明|打印中心|取消|关闭/.test(lowLabel)) return -1;
            if (label.length > 24) return -1;
            var score = -1;
            if (lowLabel.indexOf('打印') !== -1 && lowLabel.indexOf('导出') !== -1) {
                score = 100;
            } else if (lowLabel === '打印' || lowLabel === '打印课表' || lowLabel === '课表打印' || lowLabel === '打印预览') {
                score = 92;
            } else if (lowLabel.indexOf('打印') !== -1) {
                score = 78;
            } else if (/printkb|kbprint|dykb|kcdy/i.test(onclickAttr + ' ' + idCls)) {
                score = 70;
            }
            if (score > 0) {
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'button' || tag === 'a' || tag === 'input') score += 8;
                if (onclickAttr.replace(/\s+/g, '').toLowerCase() === 'window.print();' ||
                    onclickAttr.replace(/\s+/g, '').toLowerCase() === 'window.print()') {
                    score -= 30;
                }
            }
            return score;
        }
        function findBestPrintCandidate(doc) {
            var best = null;
            var bestScore = 0;
            try {
                var nodes = doc.querySelectorAll('a, button, input[type="button"], input[type="submit"], [role="button"], [role="menuitem"], .layui-btn, .el-button, .ant-btn, li, span');
                for (var i = 0; i < nodes.length; i++) {
                    var s = scorePrintElement(nodes[i]);
                    if (s > bestScore) {
                        bestScore = s;
                        best = { el: nodes[i], score: s, tag: (nodes[i].tagName || '').toLowerCase() };
                    }
                }
            } catch (e) {}
            return best;
        }
        function formatSignalsDiag(sig) {
            return 'frames=' + sig.frames +
                ' iframeSched=' + Boolean(sig.schedInIframe) +
                ' schedDoc=' + sig.hasScheduleFrame +
                ' sem=' + sig.hasSemesterControl +
                ' grid=' + sig.hasCourseGrid +
                ' cells=' + sig.populatedCells +
                ' empty=' + sig.hasEmptyNotice +
                ' print=' + sig.hasPrintBtn +
                ' directExcel=' + sig.hasDirectExcelBtn +
                ' loading=' + sig.hasLoading;
        }
    """

    /**
     * Cancels any running MutationObserver / timers belonging to an older automation run.
     */
    fun buildCancelScript(nextRunId: Int): String = """
        (function() {
            $COMMON_DOM_HELPERS
            cancelPreviousRuns($nextRunId);
        })();
    """.trimIndent()

    /**
     * Step 1 on JWXT Home (`/admin`, `/admin/indexMain/...`):
     * - Detects if the personal schedule is already rendered in-page or inside an iframe.
     * - Otherwise watches DOM mutations via `MutationObserver` (up to [timeoutMs]) to locate
     *   and click the stable 「我的课表」 menu/card entry (or expand a parent menu group once).
     * - If clicking opens a same-origin iframe containing the schedule, detects it immediately.
     * - Never uses fixed screen coordinates.
     */
    fun buildLocateMyScheduleScript(runId: Int, timeoutMs: Int = 6500): String = """
        (function() {
            $COMMON_DOM_HELPERS
            cancelPreviousRuns($runId);
            var finished = false;
            var clickedMenu = false;
            var expandedParent = false;
            var observers = [];
            var deadlineTimer = null;

            function cleanup() {
                for (var i = 0; i < observers.length; i++) {
                    try { observers[i].disconnect(); } catch (e) {}
                }
                observers = [];
                if (deadlineTimer) {
                    clearTimeout(deadlineTimer);
                    deadlineTimer = null;
                }
            }
            registerCleanup($runId, cleanup);

            function finish(outcome, detail) {
                if (finished || !isActiveRun($runId)) return;
                finished = true;
                cleanup();
                if (window.JwxtSyncBridge && JwxtSyncBridge.reportScheduleLocated) {
                    JwxtSyncBridge.reportScheduleLocated($runId, outcome, detail);
                }
            }

            function scoreScheduleMenuEntry(el) {
                var label = getElementLabel(el);
                var href = String((el.getAttribute && (el.getAttribute('href') || el.getAttribute('data-url') || el.getAttribute('lay-href') || el.getAttribute('data-href'))) || '');
                var onclickAttr = String((el.getAttribute && el.getAttribute('onclick')) || '');
                var urlBlob = (href + ' ' + onclickAttr).toLowerCase();
                if (label.length > 26 && !/querykbforxsd|\/xskb/.test(urlBlob)) return null;

                var visible = isElementVisible(el);
                var score = -1;
                var kw = '';
                if (label === '我的课表') { score = 140; kw = '我的课表'; }
                else if (label === '个人课表' || label === '学生个人课表' || label === '学期理论课表' || label === '本学期课表') { score = 125; kw = '个人课表'; }
                else if (label === '学生课表' || label === '学期课表') { score = 110; kw = '学生课表'; }
                else if (label.indexOf('我的课表') !== -1 || label.indexOf('个人课表') !== -1) { score = 105; kw = '含个人课表'; }
                else if (/querykbforxsd/.test(urlBlob)) { score = 130; kw = 'queryKbForXsd'; }
                else if (/\/pkgl\/xskb/.test(urlBlob) && label.indexOf('班级') === -1 && label.indexOf('全校') === -1) { score = 95; kw = 'xskb'; }
                else if (label === '课表查询' || label === '查看课表' || label === '完整课表') { score = 75; kw = '课表查询'; }

                if (score <= 0) return null;
                if (visible) score += 20;
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'a' || tag === 'button') score += 12;
                else if (tag === 'li') score += 4;
                return { score: score, kw: kw };
            }

            function findBestMenu(docs) {
                var best = null;
                var bestScore = 0;
                for (var d = 0; d < docs.length; d++) {
                    try {
                        var nodes = docs[d].querySelectorAll('a, button, li, [role="menuitem"], [role="treeitem"], [data-url], [lay-href], [onclick], div.menu-item, span');
                        for (var i = 0; i < nodes.length; i++) {
                            var m = scoreScheduleMenuEntry(nodes[i]);
                            if (m && m.score > bestScore) {
                                bestScore = m.score;
                                best = { el: nodes[i], score: m.score, kw: m.kw, visible: isElementVisible(nodes[i]), tag: (nodes[i].tagName || '').toLowerCase() };
                            }
                        }
                    } catch (e) {}
                }
                return best;
            }

            function tryExpandScheduleParentGroup(docs) {
                if (expandedParent) return false;
                var parentKeywords = ['我的桌面', '课表查询', '排课管理', '选课管理', '培养管理', '教学服务', '学习中心', '个人服务'];
                for (var d = 0; d < docs.length; d++) {
                    try {
                        var nodes = docs[d].querySelectorAll('a, button, li, .el-submenu__title, .ant-menu-submenu-title, .layui-nav-item > a, span');
                        for (var i = 0; i < nodes.length; i++) {
                            if (!isElementVisible(nodes[i])) continue;
                            var lbl = getElementLabel(nodes[i]);
                            for (var k = 0; k < parentKeywords.length; k++) {
                                if (lbl === parentKeywords[k]) {
                                    expandedParent = true;
                                    activateElement(nodes[i]);
                                    return true;
                                }
                            }
                        }
                    } catch (e) {}
                }
                return false;
            }

            function attachObservers(docs) {
                for (var i = 0; i < docs.length; i++) {
                    var target = docs[i].body || docs[i].documentElement;
                    if (target && target.__ccsutLocObs !== $runId) {
                        target.__ccsutLocObs = $runId;
                        try {
                            var obs = new MutationObserver(function() {
                                if (isActiveRun($runId) && !finished) evaluate();
                            });
                            obs.observe(target, { childList: true, subtree: true, attributes: true, attributeFilter: ['src', 'class', 'style'] });
                            observers.push(obs);
                        } catch (e) {}
                    }
                    try {
                        var frames = docs[i].querySelectorAll('iframe, frame');
                        for (var f = 0; f < frames.length; f++) {
                            if (frames[f].__ccsutLoadHook === $runId) continue;
                            frames[f].__ccsutLoadHook = $runId;
                            frames[f].addEventListener('load', function() {
                                if (isActiveRun($runId) && !finished) evaluate();
                            });
                        }
                    } catch (e) {}
                }
            }

            function evaluate() {
                if (finished || !isActiveRun($runId)) return;
                var docs = collectSameOriginDocs(document);
                attachObservers(docs);
                var sig = inspectScheduleSignals(docs);

                if (sig.hasScheduleFrame || (sig.hasCourseGrid && (sig.hasPrintBtn || sig.hasDirectExcelBtn))) {
                    finish(clickedMenu ? 'clicked_menu_iframe' : 'already_in_frame', formatSignalsDiag(sig));
                    return;
                }

                if (!clickedMenu) {
                    var best = findBestMenu(docs);
                    if (best && best.visible) {
                        clickedMenu = true;
                        if (window.JwxtSyncBridge && JwxtSyncBridge.reportScheduleLocated) {
                            JwxtSyncBridge.reportScheduleLocated($runId, 'clicked_menu_nav', 'kw=' + best.kw + ' tag=' + best.tag + ' score=' + best.score);
                        }
                        activateElement(best.el);
                        // Immediately attach load listeners to any synchronously inserted iframe
                        attachObservers(collectSameOriginDocs(document));
                        return;
                    }
                    if (!expandedParent) {
                        if (tryExpandScheduleParentGroup(docs)) {
                            return;
                        }
                    }
                    if (best && !best.visible) {
                        // Hidden link with direct href/data-url (e.g. collapsed mobile drawer)
                        var directHref = best.el.getAttribute && (best.el.getAttribute('href') || best.el.getAttribute('data-url') || best.el.getAttribute('lay-href'));
                        if (directHref && directHref.indexOf('javascript:') !== 0 && directHref !== '#' && directHref.indexOf('/') === 0) {
                            clickedMenu = true;
                            window.location.href = directHref;
                            return;
                        }
                    }
                }
            }

            deadlineTimer = setTimeout(function() {
                if (!finished && isActiveRun($runId)) {
                    var sig = inspectScheduleSignals(collectSameOriginDocs(document));
                    if (sig.hasScheduleFrame || (sig.hasCourseGrid && (sig.hasPrintBtn || sig.hasDirectExcelBtn))) {
                        finish(clickedMenu ? 'clicked_menu_iframe' : 'already_in_frame', formatSignalsDiag(sig));
                    } else {
                        finish(clickedMenu ? 'clicked_menu_timeout' : 'menu_not_found', formatSignalsDiag(sig));
                    }
                }
            }, $timeoutMs);

            evaluate();
        })();
    """.trimIndent()

    /**
     * Step 2 on Personal Schedule page (top-level or inside an iframe):
     * Uses `MutationObserver` + iframe `load` listeners to wait until:
     * 1) Blocking loading masks disappear,
     * 2) Semester control & schedule table/course cells finish loading,
     * 3) Print or direct Excel export entry is visibly rendered,
     * 4) DOM mutations settle briefly (quiet debounce after actual readiness, never blind fixed sleep).
     */
    fun buildWaitScheduleReadyScript(runId: Int, timeoutMs: Int = 15000): String = """
        (function() {
            $COMMON_DOM_HELPERS
            cancelPreviousRuns($runId);
            var finished = false;
            var observers = [];
            var settleTimer = null;
            var deadlineTimer = null;
            var quietEmptyTimer = null;

            function cleanup() {
                for (var i = 0; i < observers.length; i++) {
                    try { observers[i].disconnect(); } catch (e) {}
                }
                observers = [];
                if (settleTimer) { clearTimeout(settleTimer); settleTimer = null; }
                if (quietEmptyTimer) { clearTimeout(quietEmptyTimer); quietEmptyTimer = null; }
                if (deadlineTimer) { clearTimeout(deadlineTimer); deadlineTimer = null; }
            }
            registerCleanup($runId, cleanup);

            function finish(ready, detail) {
                if (finished || !isActiveRun($runId)) return;
                finished = true;
                cleanup();
                if (window.JwxtSyncBridge && JwxtSyncBridge.reportScheduleReady) {
                    JwxtSyncBridge.reportScheduleReady($runId, ready, detail);
                }
            }

            function attachObservers(docs) {
                for (var i = 0; i < docs.length; i++) {
                    var target = docs[i].body || docs[i].documentElement;
                    if (target && target.__ccsutReadyObs !== $runId) {
                        target.__ccsutReadyObs = $runId;
                        try {
                            var obs = new MutationObserver(function() {
                                if (!isActiveRun($runId) || finished) return;
                                if (quietEmptyTimer) { clearTimeout(quietEmptyTimer); quietEmptyTimer = null; }
                                evaluate();
                            });
                            obs.observe(target, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style', 'disabled', 'src'] });
                            observers.push(obs);
                        } catch (e) {}
                    }
                    try {
                        var frames = docs[i].querySelectorAll('iframe, frame');
                        for (var f = 0; f < frames.length; f++) {
                            if (frames[f].__ccsutReadyLoad === $runId) continue;
                            frames[f].__ccsutReadyLoad = $runId;
                            frames[f].addEventListener('load', function() {
                                if (isActiveRun($runId) && !finished) evaluate();
                            });
                        }
                    } catch (e) {}
                }
            }

            function evaluate() {
                if (finished || !isActiveRun($runId)) return;
                var docs = collectSameOriginDocs(document);
                attachObservers(docs);
                var sig = inspectScheduleSignals(docs);
                var hasAction = sig.hasPrintBtn || sig.hasDirectExcelBtn;

                // Full readiness: semester selector + course data (or explicit empty notice) + Print/Export action + no loader
                var stronglyReady = !sig.hasLoading && hasAction &&
                    sig.hasSemesterControl &&
                    (sig.populatedCells > 0 || sig.hasEmptyNotice) &&
                    (sig.hasCourseGrid || sig.hasScheduleFrame);

                if (stronglyReady) {
                    if (quietEmptyTimer) { clearTimeout(quietEmptyTimer); quietEmptyTimer = null; }
                    if (settleTimer) clearTimeout(settleTimer);
                    settleTimer = setTimeout(function() {
                        if (!finished && isActiveRun($runId)) {
                            var finalSig = inspectScheduleSignals(collectSameOriginDocs(document));
                            if (!finalSig.hasLoading && finalSig.hasSemesterControl && (finalSig.hasPrintBtn || finalSig.hasDirectExcelBtn)) {
                                finish(true, 'ready ' + formatSignalsDiag(finalSig));
                            }
                        }
                    }, 300);
                    return;
                }

                // Grid + semester + action exist, no loader, waiting for async rows or empty confirmation
                var structuralReady = !sig.hasLoading && hasAction && sig.hasCourseGrid && sig.hasSemesterControl;
                if (structuralReady && !quietEmptyTimer) {
                    quietEmptyTimer = setTimeout(function() {
                        if (!finished && isActiveRun($runId)) {
                            var finalSig = inspectScheduleSignals(collectSameOriginDocs(document));
                            if (!finalSig.hasLoading && finalSig.hasSemesterControl && (finalSig.hasPrintBtn || finalSig.hasDirectExcelBtn)) {
                                finish(true, 'settled ' + formatSignalsDiag(finalSig));
                            }
                        }
                    }, 1200);
                    return;
                }

                // If we are on a verified non-dashboard schedule doc with loaded course cells & action,
                // wait patiently (2500ms of DOM quietness) for a late semester selector before proceeding without sem
                var dataReadyWithoutSem = !sig.hasLoading && hasAction && sig.hasScheduleFrame &&
                    sig.hasCourseGrid && (sig.populatedCells > 0 || sig.hasEmptyNotice) && !sig.hasSemesterControl;
                if (dataReadyWithoutSem && !quietEmptyTimer) {
                    quietEmptyTimer = setTimeout(function() {
                        if (!finished && isActiveRun($runId)) {
                            var finalSig = inspectScheduleSignals(collectSameOriginDocs(document));
                            if (!finalSig.hasLoading && (finalSig.hasPrintBtn || finalSig.hasDirectExcelBtn)) {
                                finish(true, (finalSig.hasSemesterControl ? 'ready ' : 'settled-without-sem ') + formatSignalsDiag(finalSig));
                            }
                        }
                    }, 2500);
                }
            }

            deadlineTimer = setTimeout(function() {
                if (!finished && isActiveRun($runId)) {
                    var finalSig = inspectScheduleSignals(collectSameOriginDocs(document));
                    if (!finalSig.hasLoading && finalSig.hasScheduleFrame && (finalSig.hasPrintBtn || finalSig.hasDirectExcelBtn)) {
                        finish(true, 'action-ready-at-deadline ' + formatSignalsDiag(finalSig));
                    } else {
                        finish(false, 'timeout ' + formatSignalsDiag(finalSig));
                    }
                }
            }, $timeoutMs);

            evaluate();
        })();
    """.trimIndent()

    /**
     * Step 3: Print-to-Excel two-stage export automation.
     *
     * When [printSubpageOnly] is false:
     * 1) If an unambiguous official Excel export button is already visible, clicks it directly.
     * 2) Otherwise locates & clicks the 「打印」 entry, then attaches `MutationObserver` across
     *    top-level doc + all same-origin iframes (and watches newly inserted modal/dropdown/iframe
     *    nodes) to automatically locate & operate the subsequent Excel export entry (including
     *    format radio/select + confirm button dialogs!).
     *
     * When [printSubpageOnly] is true (after 「打印」 opened a separate print preview page):
     * - Watches DOM via `MutationObserver` for the Excel export button on the print preview page
     *   and clicks it without clicking 「打印」 again.
     */
    fun buildPrintAndExportScript(
        runId: Int,
        printSubpageOnly: Boolean = false,
        submenuTimeoutMs: Int = if (printSubpageOnly) 12000 else 12000
    ): String = """
        (function() {
            $COMMON_DOM_HELPERS
            cancelPreviousRuns($runId);
            var finished = false;
            var observers = [];
            var deadlineTimer = null;
            var hoverRetryTimer = null;
            var genericExportSettleTimer = null;
            var reportSettleTimer = null;
            var settingsDialogTimer = null;
            var preClickNodes = [];
            var preClickDocs = [];
            var stage1ClickedEl = null;
            var stage1WasDirectExcel = false;
            var reportFrameReported = false;
            var waitingExcelSettingsDialog = false;
            var excelSettingsDialogReported = false;
            var clickedGenericExportEl = null;
            var selectedFormatAlready = false;

            function cleanup() {
                for (var i = 0; i < observers.length; i++) {
                    try { observers[i].disconnect(); } catch (e) {}
                }
                observers = [];
                if (deadlineTimer) { clearTimeout(deadlineTimer); deadlineTimer = null; }
                if (hoverRetryTimer) { clearTimeout(hoverRetryTimer); hoverRetryTimer = null; }
                if (genericExportSettleTimer) { clearTimeout(genericExportSettleTimer); genericExportSettleTimer = null; }
                if (reportSettleTimer) { clearTimeout(reportSettleTimer); reportSettleTimer = null; }
                if (settingsDialogTimer) { clearTimeout(settingsDialogTimer); settingsDialogTimer = null; }
            }
            registerCleanup($runId, cleanup);

            function reportStep(step, detail) {
                if (!isActiveRun($runId)) return;
                if (window.JwxtSyncBridge && JwxtSyncBridge.reportExportStep) {
                    JwxtSyncBridge.reportExportStep($runId, step, detail);
                }
            }

            function finishStep(step, detail) {
                if (finished || !isActiveRun($runId)) return;
                finished = true;
                cleanup();
                reportStep(step, detail);
            }

            function isSameOrRelatedToStage1(el) {
                if (!el || !stage1ClickedEl) return false;
                try {
                    return el === stage1ClickedEl ||
                        (stage1ClickedEl.contains && stage1ClickedEl.contains(el)) ||
                        (el.contains && el.contains(stage1ClickedEl));
                } catch (e) {
                    return el === stage1ClickedEl;
                }
            }

            function isReportFrameMeta(meta) {
                if (!meta || !meta.doc) return false;
                var doc = meta.doc;
                var ifr = meta.iframeEl;
                try {
                    var href = String((doc.location && doc.location.href) || '').toLowerCase();
                    var src = String((ifr && ifr.getAttribute && ifr.getAttribute('src')) || '').toLowerCase();
                    if (/\/report\/|raqsoft|showreport|reportjsp|printreport|ureport|finereport/.test(href + ' ' + src)) {
                        return true;
                    }
                    if (ifr && ifr.closest) {
                        var layer = ifr.closest('.layui-layer, .modal, .el-dialog, .ant-modal, [role="dialog"]');
                        if (layer) {
                            var titleEl = layer.querySelector('.layui-layer-title, .modal-title, .el-dialog__title, .ant-modal-title');
                            var titleTxt = titleEl ? normText(titleEl.innerText || '') : '';
                            if (/打印|报表|导出|预览/.test(titleTxt)) return true;
                        }
                    }
                    if (preClickDocs.indexOf(doc) === -1 && doc.querySelector &&
                        doc.querySelector('[onclick*="saveAsExcel" i], [onclick*="exportExcel" i], [class*="ico_excel" i], [class*="excel" i], img[src*="excel" i]')) {
                        return true;
                    }
                } catch (e) {}
                return false;
            }

            function isReportDocRendered(doc) {
                if (!doc) return false;
                try {
                    if (doc.readyState !== 'complete') return false;
                    if (hasBlockingLoader([doc])) return false;
                    var tables = doc.querySelectorAll('table');
                    for (var i = 0; i < tables.length; i++) {
                        var rows = tables[i].querySelectorAll('tr');
                        if (rows.length >= 4) {
                            var sample = normText(tables[i].innerText || '').slice(0, 900);
                            if ((sample.indexOf('星期一') !== -1 && sample.indexOf('星期二') !== -1) ||
                                (sample.indexOf('周一') !== -1 && sample.indexOf('周二') !== -1) ||
                                sample.indexOf('节次') !== -1 ||
                                rows.length >= 8) {
                                return true;
                            }
                        }
                    }
                } catch (e) {}
                return false;
            }

            function getFileNameToken(urlStr) {
                var clean = String(urlStr || '').split('?')[0].split('#')[0];
                var idx = clean.lastIndexOf('/');
                return (idx >= 0 ? clean.slice(idx + 1) : clean).toLowerCase();
            }

            function scoreReportIconExcelElement(el) {
                if (!isElementVisible(el)) return null;
                if (isSameOrRelatedToStage1(el)) return null;
                try {
                    var rect = el.getBoundingClientRect();
                    if (rect.width > 240 || rect.height > 120) return null;
                } catch (e) {}

                var tag = (el.tagName || '').toLowerCase();
                var label = getElementLabel(el);
                var titleAttr = normText((el.getAttribute && (el.getAttribute('title') || el.getAttribute('alt') || el.getAttribute('aria-label') || el.getAttribute('data-title'))) || '');
                var onclickAttr = String((el.getAttribute && el.getAttribute('onclick')) || '');
                var hrefAttr = String((el.getAttribute && el.getAttribute('href')) || '');
                if (!onclickAttr && !hrefAttr && (tag === 'span' || tag === 'i' || tag === 'img') && el.parentElement) {
                    // Inherit onclick/href/title from immediate parent <a>/<li>/<td> when floated icon child has dimensions while inline parent is 0x0
                    var p = el.parentElement;
                    onclickAttr = String((p.getAttribute && p.getAttribute('onclick')) || '');
                    hrefAttr = String((p.getAttribute && p.getAttribute('href')) || '');
                    if (!titleAttr) titleAttr = normText((p.getAttribute && (p.getAttribute('title') || p.getAttribute('aria-label'))) || '');
                }
                var idCls = String((el.id || '') + ' ' + (el.className || ''));
                var srcToken = tag === 'img' ? getFileNameToken(el.getAttribute && el.getAttribute('src')) : '';

                var childImg = null;
                if (tag !== 'img' && el.querySelector) {
                    var imgs = el.querySelectorAll('img');
                    if (imgs.length === 1) {
                        childImg = imgs[0];
                        if (!srcToken) srcToken = getFileNameToken(childImg.getAttribute && childImg.getAttribute('src'));
                        if (!titleAttr) titleAttr = normText((childImg.getAttribute && (childImg.getAttribute('title') || childImg.getAttribute('alt'))) || '');
                    }
                }

                var bgToken = '';
                try {
                    var win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                    var bg = win.getComputedStyle(el).backgroundImage || '';
                    if (bg && bg !== 'none') {
                        var mBg = bg.match(/url\(["']?([^"')]+)["']?\)/i);
                        if (mBg && mBg[1]) bgToken = getFileNameToken(mBg[1]);
                    }
                } catch (e) {}

                // Strict exclusion of PDF, Word, Print, Pagination, Close icons
                var checkStr = (label + ' ' + titleAttr + ' ' + onclickAttr + ' ' + hrefAttr + ' ' + idCls + ' ' + srcToken + ' ' + bgToken).toLowerCase();
                var hasExcelWord = /excel|xls|saveasexcel|dckb|kbdc/.test(checkStr);
                if (/pdf|word|\.doc\b|ppt|上一页|下一页|首页|末页|关闭|取消/.test(checkStr)) return null;
                if (!hasExcelWord && /print|打印|first|prev|next|last/.test(checkStr)) return null;

                var score = -1;
                var matchBy = '';
                if (/saveasexcel|_saveasexcel|export.*excel|excel.*export|toexcel|saveexcel|down.*excel|toxls|dckb|kbdc|exportkb/i.test(onclickAttr + ' ' + hrefAttr)) {
                    score = 140;
                    matchBy = 'onclick';
                } else if (/excel|xls|导出表格|导出课表/i.test(titleAttr)) {
                    score = 130;
                    matchBy = 'title_alt';
                } else if (/excel|xls/i.test(srcToken)) {
                    score = 126;
                    matchBy = 'img_src';
                } else if (/ico_excel|icon[-_]?excel|btn[-_]?excel|excel[-_]?icon|excel[-_]?btn|fa-file-excel|\bexcel\b|\bxls\b/i.test(idCls)) {
                    score = 122;
                    matchBy = 'class_id';
                } else if (/excel|xls/i.test(bgToken)) {
                    score = 118;
                    matchBy = 'bg_img';
                } else if (label && label.length <= 20 && /excel|xls|导出表格|导出课表/i.test(label)) {
                    score = 115;
                    matchBy = 'text';
                }

                if (score <= 0) return null;
                if (tag === 'a' || tag === 'button' || onclickAttr) score += 10;
                else if (tag === 'img' || tag === 'span' || tag === 'i') score += 4;
                return {
                    el: el,
                    score: score,
                    tag: tag,
                    matchBy: matchBy,
                    hasTitle: Boolean(titleAttr),
                    hasImg: Boolean(srcToken)
                };
            }

            function findReportExcelIcon(doc) {
                var best = null;
                var bestScore = 0;
                try {
                    var nodes = doc.querySelectorAll('a, button, input[type="button"], input[type="submit"], [role="button"], [onclick], img, span, i, td, li, div');
                    for (var i = 0; i < nodes.length; i++) {
                        var cand = scoreReportIconExcelElement(nodes[i]);
                        if (cand && cand.score > bestScore) {
                            bestScore = cand.score;
                            best = cand;
                        }
                    }
                } catch (e) {}
                return best;
            }

            function clickReportIconElement(cand) {
                if (!cand || !cand.el) return false;
                var target = cand.el;
                try {
                    if (typeof target.scrollIntoView === 'function') {
                        target.scrollIntoView({ block: 'center', inline: 'center' });
                    }
                } catch (e) {}
                // For icon-only <img>/<span>/<i> inside Raqsoft <a onclick="...">, clicking the element itself
                // triggers any jQuery listener bound directly on the icon AND bubbles cleanly up to the parent <a>/<td onclick>!
                try {
                    target.click();
                    return true;
                } catch (e) {
                    return activateElement(target);
                }
            }

            function collectReportDiag(reportMetas, allDocs) {
                var totalBtns = 0;
                var totalImgs = 0;
                var hasExcelOnclick = false;
                var hasExcelSrc = false;
                var hasExcelCls = false;
                var renderedCount = 0;
                for (var r = 0; r < reportMetas.length; r++) {
                    var d = reportMetas[r].doc;
                    if (isReportDocRendered(d)) renderedCount++;
                    try {
                        var ctrls = d.querySelectorAll('a, button, [onclick], span, i, img');
                        for (var c = 0; c < ctrls.length; c++) {
                            if (!isElementVisible(ctrls[c])) continue;
                            var tg = (ctrls[c].tagName || '').toLowerCase();
                            if (tg === 'img') totalImgs++; else totalBtns++;
                            var oc = String((ctrls[c].getAttribute && ctrls[c].getAttribute('onclick')) || '').toLowerCase();
                            var sc = String((ctrls[c].getAttribute && ctrls[c].getAttribute('src')) || '').toLowerCase();
                            var cl = String((ctrls[c].id || '') + ' ' + (ctrls[c].className || '')).toLowerCase();
                            if (/excel|xls/.test(oc)) hasExcelOnclick = true;
                            if (/excel|xls/.test(sc)) hasExcelSrc = true;
                            if (/excel|xls/.test(cl)) hasExcelCls = true;
                        }
                    } catch (e) {}
                }
                return 'frames=' + allDocs.length +
                    ' reportFrames=' + reportMetas.length +
                    ' reportRendered=' + renderedCount +
                    ' rCtrls=' + totalBtns +
                    ' rImgs=' + totalImgs +
                    ' exOnclick=' + hasExcelOnclick +
                    ' exSrc=' + hasExcelSrc +
                    ' exCls=' + hasExcelCls;
            }

            function getInputAdjacentLabel(inp, scopeRoot) {
                if (!inp) return '';
                try {
                    if (inp.labels && inp.labels.length > 0) {
                        var lt = normText(inp.labels[0].innerText || inp.labels[0].textContent || '');
                        if (lt) return lt;
                    }
                } catch (e) {}
                try {
                    if (inp.id && scopeRoot && scopeRoot.querySelector) {
                        var escapedId = String(inp.id).replace(/"/g, '\\"');
                        var lblFor = scopeRoot.querySelector('label[for="' + escapedId + '"]');
                        if (lblFor) {
                            var ft = normText(lblFor.innerText || lblFor.textContent || '');
                            if (ft) return ft;
                        }
                    }
                } catch (e) {}
                try {
                    if (inp.closest) {
                        var wrapLbl = inp.closest('label');
                        if (wrapLbl) {
                            var wt = normText(wrapLbl.innerText || wrapLbl.textContent || '');
                            if (wt) return wt;
                        }
                    }
                } catch (e) {}
                try {
                    var sib = inp.nextSibling;
                    var guard = 0;
                    while (sib && guard < 4) {
                        guard++;
                        if (sib.nodeType === 3) {
                            var nt = normText(sib.nodeValue || '');
                            if (nt) return nt;
                        } else if (sib.nodeType === 1) {
                            var st = normText(sib.innerText || sib.textContent || '');
                            if (st && st.length <= 24) return st;
                            break;
                        }
                        sib = sib.nextSibling;
                    }
                } catch (e) {}
                try {
                    var p = inp.parentElement;
                    if (p && p.querySelectorAll && p.querySelectorAll('input').length === 1) {
                        var pt = normText(p.innerText || p.textContent || '');
                        if (pt && pt.length <= 30) return pt;
                        if (!pt && p.nextElementSibling && (!p.nextElementSibling.querySelector || !p.nextElementSibling.querySelector('input'))) {
                            var pnt = normText(p.nextElementSibling.innerText || p.nextElementSibling.textContent || '');
                            if (pnt && pnt.length <= 24) return pnt;
                        }
                    }
                } catch (e) {}
                return '';
            }

            function setToggleInputState(inp, desiredChecked) {
                if (!inp) return false;
                try {
                    if (Boolean(inp.checked) !== Boolean(desiredChecked)) {
                        try { inp.click(); } catch (e) {}
                        if (Boolean(inp.checked) !== Boolean(desiredChecked)) {
                            inp.checked = Boolean(desiredChecked);
                            try { inp.dispatchEvent(new Event('input', { bubbles: true })); } catch (e) {}
                            try { inp.dispatchEvent(new Event('change', { bubbles: true })); } catch (e) {}
                        }
                    }
                } catch (e) {}
                return Boolean(inp.checked) === Boolean(desiredChecked);
            }

            function findRaqsoftExcelSettingsDialog(docs) {
                var bestDialog = null;
                var bestArea = Number.MAX_SAFE_INTEGER;
                var selectors = '.window, .panel.window, .messager-window, .easyui-dialog, .dialog, .layui-layer, .aui_outer, .modal, [role="dialog"], div';
                for (var d = 0; d < docs.length; d++) {
                    var doc = docs[d];
                    try {
                        var candidates = doc.querySelectorAll(selectors);
                        for (var i = 0; i < candidates.length; i++) {
                            var el = candidates[i];
                            if (!isElementVisible(el)) continue;
                            var txt = normText(el.innerText || '');
                            if (!txt || txt.length > 600) continue;
                            var hasTitle = txt.indexOf('导出Excel设置') !== -1 || txt.indexOf('导出excel设置') !== -1;
                            var hasCoreOptions = (txt.indexOf('请选择导出格式') !== -1 || txt.indexOf('xlsx') !== -1) &&
                                (txt.indexOf('不分页') !== -1 || txt.indexOf('请选择分页方式') !== -1) &&
                                txt.indexOf('确定') !== -1;
                            if (!hasTitle && !hasCoreOptions) continue;
                            var radios = el.querySelectorAll('input[type="radio"]');
                            if (radios.length < 2) continue;
                            var r = el.getBoundingClientRect();
                            var area = r.width * r.height;
                            if (area > 0 && area < bestArea) {
                                bestArea = area;
                                bestDialog = el;
                            }
                        }
                    } catch (e) {}
                }
                return bestDialog;
            }

            function findDialogConfirmButton(dialog) {
                if (!dialog) return null;
                var best = null;
                var bestScore = 0;
                try {
                    var nodes = dialog.querySelectorAll(
                        'a.l-btn, .dialog-button a, .messager-button a, .layui-layer-btn0, button, a, input[type="button"], input[type="submit"], [role="button"], span.l-btn-text, span[onclick], div[onclick]'
                    );
                    for (var i = 0; i < nodes.length; i++) {
                        var el = nodes[i];
                        if (!isElementVisible(el)) continue;
                        var lbl = getElementLabel(el);
                        if (!lbl || lbl.length > 10) continue;
                        if (/取消|关闭|返回/.test(lbl)) continue;
                        if (!/^(确定|确认|确定导出|确认导出)$/.test(lbl)) continue;
                        var target = el;
                        if (el.closest) {
                            var btnWrap = el.closest('a.l-btn, button, a, [role="button"]');
                            if (btnWrap && dialog.contains(btnWrap) && isElementVisible(btnWrap)) {
                                target = btnWrap;
                            }
                        }
                        var tag = (target.tagName || '').toLowerCase();
                        var sc = (lbl === '确定' ? 100 : 90) + ((tag === 'a' || tag === 'button' || tag === 'input') ? 10 : 0);
                        if (sc > bestScore) {
                            bestScore = sc;
                            best = target;
                        }
                    }
                } catch (e) {}
                return best;
            }

            function processExcelSettingsDialog(docs) {
                var dialog = findRaqsoftExcelSettingsDialog(docs);
                if (!dialog) return false;

                var radios = dialog.querySelectorAll('input[type="radio"]');
                var checkboxes = dialog.querySelectorAll('input[type="checkbox"]');
                var xlsxRadio = null;
                var unpagedRadio = null;
                var formulaCheckbox = null;

                for (var i = 0; i < radios.length; i++) {
                    var r = radios[i];
                    if (!isElementVisible(r)) continue;
                    var lbl = getInputAdjacentLabel(r, dialog).toLowerCase();
                    var valId = (String(r.value || '') + ' ' + String(r.id || '')).toLowerCase();
                    if (!xlsxRadio && (lbl === 'xlsx' || /(?:^|\s)xlsx(?:\s|$)|\.xlsx|2007/.test(lbl) || /xlsx|2007/.test(valId))) {
                        xlsxRadio = r;
                    }
                    if (!unpagedRadio && (lbl === '不分页' || lbl.indexOf('不分页') !== -1)) {
                        unpagedRadio = r;
                    }
                }

                for (var c = 0; c < checkboxes.length; c++) {
                    var cb = checkboxes[c];
                    if (!isElementVisible(cb)) continue;
                    var cbLbl = getInputAdjacentLabel(cb, dialog).toLowerCase();
                    var cbValId = (String(cb.value || '') + ' ' + String(cb.id || '') + ' ' + String(cb.name || '')).toLowerCase();
                    if (cbLbl.indexOf('公式') !== -1 || cbValId.indexOf('formula') !== -1 || cbValId.indexOf('gs') !== -1) {
                        formulaCheckbox = cb;
                        break;
                    }
                }

                var confirmBtn = findDialogConfirmButton(dialog);
                if (!excelSettingsDialogReported) {
                    excelSettingsDialogReported = true;
                    reportStep(
                        'excel_settings_dialog_detected',
                        'radios=' + radios.length +
                            ' xlsx=' + Boolean(xlsxRadio) +
                            ' unpaged=' + Boolean(unpagedRadio) +
                            ' formula=' + Boolean(formulaCheckbox) +
                            ' confirm=' + Boolean(confirmBtn)
                    );
                }

                if (!xlsxRadio || !unpagedRadio || !confirmBtn) {
                    return false;
                }

                var xlsxOk = setToggleInputState(xlsxRadio, true);
                var unpagedOk = setToggleInputState(unpagedRadio, true);
                var formulaUncheckedOk = formulaCheckbox ? setToggleInputState(formulaCheckbox, false) : true;

                reportStep(
                    'excel_settings_configured',
                    'format=xlsx(ok=' + xlsxOk + ') paging=unpaged(ok=' + unpagedOk + ') formula=unchecked(ok=' + formulaUncheckedOk + ')'
                );

                activateElement(confirmBtn);
                finishStep(
                    'clicked_excel_settings_confirm',
                    'tag=' + (confirmBtn.tagName || '').toLowerCase() +
                        ' xlsx=' + xlsxOk +
                        ' unpaged=' + unpagedOk +
                        ' formulaUnchecked=' + formulaUncheckedOk +
                        ' frames=' + docs.length
                );
                return true;
            }

            function startExcelSettingsDialogWatcher(timeoutMs) {
                waitingExcelSettingsDialog = true;
                if (deadlineTimer) { clearTimeout(deadlineTimer); deadlineTimer = null; }
                if (hoverRetryTimer) { clearTimeout(hoverRetryTimer); hoverRetryTimer = null; }
                settingsDialogTimer = setTimeout(function() {
                    if (!finished && isActiveRun($runId)) {
                        var docs = collectSameOriginDocs(document);
                        if (!processExcelSettingsDialog(docs)) {
                            finishStep('excel_settings_not_found', 'frames=' + docs.length + ' detected=' + excelSettingsDialogReported);
                        }
                    }
                }, timeoutMs);
                // Scan immediately and keep MutationObserver watching all docs/iframes
                scanStage2();
            }

            function isInsideOverlayContainer(el) {
                if (!el || !el.closest) return false;
                return Boolean(el.closest(
                    '.dropdown-menu, .el-dropdown-menu, .ant-dropdown, .layui-layer, .layui-layer-content, ' +
                    '.modal, .el-dialog, .ant-modal, .popover, .el-popover, [role="menu"], [role="dialog"], [role="listbox"], .print-menu, .export-menu'
                ));
            }

            function snapshotVisibleNodes(docs) {
                var arr = [];
                for (var d = 0; d < docs.length; d++) {
                    try {
                        var nodes = docs[d].querySelectorAll('a, button, input, li, [role="menuitem"], [role="button"], span');
                        for (var i = 0; i < nodes.length; i++) {
                            if (isElementVisible(nodes[i])) arr.push(nodes[i]);
                        }
                    } catch (e) {}
                }
                return arr;
            }

            function scoreStage2ExcelElement(el, preferNewOrOverlay) {
                if (!isElementVisible(el)) return -1;
                if (isInsideGlobalNavigation(el)) return -1;
                var label = getElementLabel(el);
                var onclickAttr = String((el.getAttribute && el.getAttribute('onclick')) || '');
                var hrefAttr = String((el.getAttribute && el.getAttribute('href')) || '');
                var dataAttr = String((el.getAttribute && (el.getAttribute('data-url') || el.getAttribute('data-type') || el.getAttribute('data-format'))) || '');
                var idCls = String((el.id || '') + ' ' + (el.className || ''));
                var attrBlob = onclickAttr + ' ' + hrefAttr + ' ' + dataAttr + ' ' + idCls;
                if (!label && !attrBlob.trim()) return -1;
                if (isExcludedExportLabel(label, attrBlob)) return -1;
                if (label.length > 28) return -1;

                var low = label.toLowerCase();
                var isNew = preClickNodes.indexOf(el) === -1;
                var inOverlay = isInsideOverlayContainer(el);
                var score = -1;
                var explicitExcel = false;

                if ((low.indexOf('excel') !== -1 || low.indexOf('.xls') !== -1 || low.indexOf('表格') !== -1) &&
                    (low.indexOf('导出') !== -1 || low.indexOf('下载') !== -1 || low.indexOf('保存') !== -1 || low.indexOf('输出') !== -1 ||
                     low.indexOf('原样') !== -1 || low.indexOf('分页') !== -1 ||
                     low === 'excel' || low === 'xls' || low === 'xlsx' || low === 'excel表格')) {
                    score = 110;
                    explicitExcel = true;
                } else if (/导出课表|课表导出|导出excel|excel导出|导出xls|导出xlsx/.test(low)) {
                    score = 105;
                    explicitExcel = true;
                } else if (/export.*excel|excel.*export|dckb|kbdc|exportkb|kbexport|down.*xls|\.xlsx?\b|file-excel|icon-excel|btn-excel/i.test(attrBlob)) {
                    score = 96;
                    explicitExcel = true;
                } else if ((isNew || inOverlay || $printSubpageOnly) &&
                    (low === '导出' || low === '输出' || low === '下载' || low === '确认导出' || low === '确定导出' || low === '下载课表')) {
                    score = 84;
                }

                if (score <= 0) return -1;
                if (preferNewOrOverlay && isNew) score += 20;
                if (preferNewOrOverlay && inOverlay) score += 15;
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'button' || tag === 'a') score += 10;
                else if (tag === 'li') score += 4;
                return { score: score, explicitExcel: explicitExcel };
            }

            function trySelectExcelFormatAndConfirm(docs) {
                // Handle modal dialogs with format radio/select ('Excel' / 'xls') + confirm ('确定' / '导出')
                for (var d = 0; d < docs.length; d++) {
                    var doc = docs[d];
                    try {
                        var formatSelected = selectedFormatAlready;
                        if (!formatSelected) {
                            // 1) Radio / checkbox for Excel
                            var radios = doc.querySelectorAll('input[type="radio"], input[type="checkbox"]');
                            for (var r = 0; r < radios.length; r++) {
                                var inp = radios[r];
                                var wrapText = '';
                                if (inp.labels && inp.labels.length > 0) wrapText = getElementLabel(inp.labels[0]);
                                else if (inp.parentElement) wrapText = getElementLabel(inp.parentElement);
                                var val = String(inp.value || '').toLowerCase();
                                if (/excel|xls/i.test(wrapText + ' ' + val) && !/pdf/i.test(wrapText + ' ' + val)) {
                                    if (!inp.checked) {
                                        inp.checked = true;
                                        try { inp.click(); } catch (e) {}
                                        try { inp.dispatchEvent(new Event('change', { bubbles: true })); } catch (e) {}
                                    }
                                    selectedFormatAlready = true;
                                    formatSelected = true;
                                    break;
                                }
                            }
                        }
                        if (!formatSelected) {
                            // 2) Select dropdown for export format
                            var selects = doc.querySelectorAll('select');
                            for (var s = 0; s < selects.length; s++) {
                                var sel = selects[s];
                                if (!isElementVisible(sel) || !sel.options) continue;
                                for (var o = 0; o < sel.options.length; o++) {
                                    var opt = sel.options[o];
                                    var ot = (opt.text + ' ' + opt.value).toLowerCase();
                                    if (/excel|xls/.test(ot) && !/pdf/.test(ot)) {
                                        sel.selectedIndex = o;
                                        try { sel.dispatchEvent(new Event('change', { bubbles: true })); } catch (e) {}
                                        selectedFormatAlready = true;
                                        formatSelected = true;
                                        break;
                                    }
                                }
                                if (formatSelected) break;
                            }
                        }
                        if (formatSelected) {
                            var btns = doc.querySelectorAll('button, a, input[type="button"], input[type="submit"], .layui-layer-btn0');
                            for (var b = 0; b < btns.length; b++) {
                                if (!isElementVisible(btns[b])) continue;
                                var bl = getElementLabel(btns[b]);
                                if (/^(确定|确认|导出|下载|开始导出|确认导出)$/.test(bl)) {
                                    activateElement(btns[b]);
                                    return 'format_confirm';
                                }
                            }
                        }
                    } catch (e) {}
                }
                return null;
            }

            function findStage2Excel(docs, preferNewOrOverlay, requireExplicitExcel) {
                var best = null;
                var bestScore = 0;
                for (var d = 0; d < docs.length; d++) {
                    try {
                        var nodes = docs[d].querySelectorAll(
                            'a, button, input[type="button"], input[type="submit"], [role="button"], [role="menuitem"], ' +
                            '[role="option"], .dropdown-item, .el-dropdown-menu__item, .ant-dropdown-menu-item, li, span, div[onclick]'
                        );
                        for (var i = 0; i < nodes.length; i++) {
                            if (clickedGenericExportEl && nodes[i] === clickedGenericExportEl) continue;
                            var res = scoreStage2ExcelElement(nodes[i], preferNewOrOverlay);
                            if (res && typeof res === 'object') {
                                if (requireExplicitExcel && !res.explicitExcel) continue;
                                if (res.score > bestScore) {
                                    bestScore = res.score;
                                    best = {
                                        el: nodes[i],
                                        score: res.score,
                                        explicitExcel: res.explicitExcel,
                                        tag: (nodes[i].tagName || '').toLowerCase()
                                    };
                                }
                            }
                        }
                    } catch (e) {}
                }
                return best;
            }

            function collectSubpageDiag(docs) {
                var sig = inspectScheduleSignals(docs);
                var btnCount = 0;
                var hasExportWord = false;
                var hasExcelMarker = false;
                for (var d = 0; d < docs.length; d++) {
                    try {
                        var controls = docs[d].querySelectorAll('a, button, input[type="button"], input[type="submit"], [role="button"]');
                        for (var i = 0; i < controls.length; i++) {
                            if (!isElementVisible(controls[i])) continue;
                            btnCount++;
                            var lbl = getElementLabel(controls[i]).toLowerCase();
                            var cls = String((controls[i].id || '') + ' ' + (controls[i].className || '') + ' ' + ((controls[i].getAttribute && controls[i].getAttribute('onclick')) || '')).toLowerCase();
                            if (lbl.indexOf('导出') !== -1 || cls.indexOf('export') !== -1) hasExportWord = true;
                            if (lbl.indexOf('excel') !== -1 || lbl.indexOf('xls') !== -1 || cls.indexOf('excel') !== -1 || cls.indexOf('xls') !== -1) hasExcelMarker = true;
                        }
                    } catch (e) {}
                }
                return formatSignalsDiag(sig) + ' visCtrls=' + btnCount + ' hasExportWord=' + hasExportWord + ' hasExcelMarker=' + hasExcelMarker;
            }

            function attachStage2Observers(docs) {
                for (var i = 0; i < docs.length; i++) {
                    var target = docs[i].body || docs[i].documentElement;
                    if (target && target.__ccsutExpObs !== $runId) {
                        target.__ccsutExpObs = $runId;
                        try {
                            var obs = new MutationObserver(function() {
                                if (isActiveRun($runId) && !finished) scanStage2();
                            });
                            obs.observe(target, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style', 'src', 'aria-hidden'] });
                            observers.push(obs);
                        } catch (e) {}
                    }
                    try {
                        var frames = docs[i].querySelectorAll('iframe, frame');
                        for (var f = 0; f < frames.length; f++) {
                            if (frames[f].__ccsutExpLoad === $runId) continue;
                            frames[f].__ccsutExpLoad = $runId;
                            frames[f].addEventListener('load', function() {
                                if (isActiveRun($runId) && !finished) scanStage2();
                            });
                        }
                    } catch (e) {}
                }
            }

            function scanStage2() {
                if (finished || !isActiveRun($runId)) return;
                var docMetas = collectSameOriginDocsWithMeta(document);
                var docs = docMetas.map(function(m) { return m.doc; });
                attachStage2Observers(docs);
                if (hasBlockingLoader(docs)) return;

                // Stage 3: After clicking Raqsoft green Excel icon, wait for 「导出Excel设置」 dialog,
                // configure xlsx + 不分页 + formula unchecked, and click 「确定」
                if (waitingExcelSettingsDialog) {
                    processExcelSettingsDialog(docs);
                    return;
                }

                // Priority 1: Check for Raqsoft / Print Report iframe (e.g. 「打印报表页面」 modal hosting /report/raqsoft/...)
                var reportMetas = [];
                for (var m = 0; m < docMetas.length; m++) {
                    if (isReportFrameMeta(docMetas[m])) reportMetas.push(docMetas[m]);
                }
                if (reportMetas.length > 0 && !clickedGenericExportEl) {
                    if (!reportFrameReported) {
                        reportFrameReported = true;
                        reportStep('report_iframe_detected', 'reportFrames=' + reportMetas.length + ' frames=' + docs.length);
                    }
                    // Check readiness across the entire report frame cluster (supports both single-iframe Raqsoft
                    // and outer toolbar iframe + inner table child iframe)
                    var anyReportRendered = false;
                    var allReportsLoaded = true;
                    var bestReportIcon = null;
                    for (var r = 0; r < reportMetas.length; r++) {
                        var rDoc = reportMetas[r].doc;
                        if (rDoc.readyState !== 'complete') allReportsLoaded = false;
                        if (isReportDocRendered(rDoc)) anyReportRendered = true;
                        if (rDoc.readyState === 'complete') {
                            var ic = findReportExcelIcon(rDoc);
                            if (ic && (!bestReportIcon || ic.score > bestReportIcon.score)) {
                                bestReportIcon = ic;
                            }
                        }
                    }
                    if (anyReportRendered && bestReportIcon) {
                        if (reportSettleTimer) clearTimeout(reportSettleTimer);
                        reportSettleTimer = setTimeout(function() {
                            if (finished || waitingExcelSettingsDialog || !isActiveRun($runId)) return;
                            var latestMetas = collectSameOriginDocsWithMeta(document).filter(isReportFrameMeta);
                            var latestRendered = false;
                            var finalIcon = null;
                            for (var lr = 0; lr < latestMetas.length; lr++) {
                                if (isReportDocRendered(latestMetas[lr].doc)) latestRendered = true;
                                if (latestMetas[lr].doc.readyState === 'complete') {
                                    var lic = findReportExcelIcon(latestMetas[lr].doc);
                                    if (lic && (!finalIcon || lic.score > finalIcon.score)) {
                                        finalIcon = lic;
                                    }
                                }
                            }
                            if (latestRendered && finalIcon) {
                                clickReportIconElement(finalIcon);
                                reportStep(
                                    'clicked_report_excel',
                                    'matchBy=' + finalIcon.matchBy +
                                        ' tag=' + finalIcon.tag +
                                        ' score=' + finalIcon.score +
                                        ' hasTitle=' + finalIcon.hasTitle +
                                        ' hasImg=' + finalIcon.hasImg +
                                        ' frames=' + collectSameOriginDocs(document).length
                                );
                                // Keep observers alive for Stage 3: Raqsoft opens 「导出Excel设置」 dialog
                                // (if it triggers a direct download instead, Android DownloadListener cancels us immediately)
                                startExcelSettingsDialogWatcher(8000);
                            }
                        }, 280);
                        return;
                    }
                    // If report iframe is still loading OR has an Excel icon waiting for timetable rows to finish rendering, keep waiting!
                    if (!allReportsLoaded || bestReportIcon) {
                        return;
                    }
                    // Otherwise (loaded report iframe without a direct icon, e.g. FineReport generic [导出] dropdown), fall through cleanly to Stage 2 menu detection
                }

                // If Stage 1 clicked a directExcel candidate (e.g. score=88) and no report iframe/modal opened yet,
                // ONLY accept genuinely NEW overlay/dropdown elements (never re-click existing buttons on queryKbForXsd!)
                var requireExplicit = Boolean(clickedGenericExportEl);
                var cand = findStage2Excel(docs, !$printSubpageOnly || requireExplicit, requireExplicit);
                if (cand && !isSameOrRelatedToStage1(cand.el)) {
                    var isNewlyRevealed = preClickNodes.indexOf(cand.el) === -1 || isInsideOverlayContainer(cand.el);
                    if (!stage1WasDirectExcel || isNewlyRevealed) {
                        if ($printSubpageOnly && !cand.explicitExcel && !clickedGenericExportEl) {
                            // On print preview subpages (e.g. FineReport), a generic 「导出」 button may either download directly
                            // OR open an [Excel / PDF / Word] submenu. Click it and keep observing briefly for an explicit Excel option!
                            clickedGenericExportEl = cand.el;
                            preClickNodes = snapshotVisibleNodes(docs);
                            activateElement(cand.el);
                            reportStep('clicked_subpage_export_menu', 'tag=' + cand.tag + ' score=' + cand.score + ' frames=' + docs.length);
                            genericExportSettleTimer = setTimeout(function() {
                                if (!finished && isActiveRun($runId)) {
                                    finishStep('clicked_subpage_excel', 'mode=generic-direct tag=' + cand.tag + ' frames=' + collectSameOriginDocs(document).length);
                                }
                            }, 2800);
                            return;
                        }
                        activateElement(cand.el);
                        finishStep(
                            $printSubpageOnly ? 'clicked_subpage_excel' : 'clicked_print_excel',
                            'tag=' + cand.tag + ' score=' + cand.score + ' explicit=' + cand.explicitExcel + ' frames=' + docs.length
                        );
                        return;
                    }
                }

                var formatMode = trySelectExcelFormatAndConfirm(docs);
                if (formatMode) {
                    finishStep($printSubpageOnly ? 'clicked_subpage_excel' : 'clicked_print_excel', 'mode=' + formatMode + ' frames=' + docs.length);
                    return;
                }
            }

            function startStage2Watcher(timeoutMs, timeoutOutcome) {
                deadlineTimer = setTimeout(function() {
                    if (!finished && isActiveRun($runId)) {
                        var docMetas = collectSameOriginDocsWithMeta(document);
                        var allDocs = docMetas.map(function(m) { return m.doc; });
                        var reportMetas = docMetas.filter(isReportFrameMeta);
                        if (reportMetas.length > 0 && !clickedGenericExportEl) {
                            // Last-chance check on report iframe toolbar in case table row heuristic differed
                            for (var r = 0; r < reportMetas.length; r++) {
                                var lastIcon = findReportExcelIcon(reportMetas[r].doc);
                                if (lastIcon) {
                                    clickReportIconElement(lastIcon);
                                    reportStep('clicked_report_excel', 'mode=deadline-icon matchBy=' + lastIcon.matchBy + ' tag=' + lastIcon.tag + ' frames=' + allDocs.length);
                                    startExcelSettingsDialogWatcher(8000);
                                    return;
                                }
                            }
                            finishStep('report_excel_not_found', collectReportDiag(reportMetas, allDocs));
                        } else {
                            var diagStr = collectSubpageDiag(allDocs);
                            finishStep(timeoutOutcome, diagStr);
                        }
                    }
                }, timeoutMs);
                scanStage2();
            }

            var initialDocs = collectSameOriginDocs(document);

            if ($printSubpageOnly) {
                startStage2Watcher($submenuTimeoutMs, 'subpage_excel_not_found');
                return;
            }

            // Prefer searching inside verified schedule document/iframe(s) first so we NEVER click
            // unrelated portal-level navigation links on an outer shell page.
            var scheduleDocs = [];
            for (var sd = 0; sd < initialDocs.length; sd++) {
                if (isScheduleDoc(initialDocs[sd])) scheduleDocs.push(initialDocs[sd]);
            }
            var stage1Docs = scheduleDocs.length > 0 ? scheduleDocs : initialDocs.filter(function(doc) { return !isDashboardHomeDoc(doc); });

            // Stage 1A: Click explicit Excel/Export button if visible, then KEEP observing in case it opens a Raqsoft report modal/iframe!
            var directBest = null;
            for (var d1 = 0; d1 < stage1Docs.length; d1++) {
                var dc = findBestDirectExcelCandidate(stage1Docs[d1]);
                if (dc && (!directBest || dc.score > directBest.score)) {
                    directBest = dc;
                }
            }
            if (directBest) {
                preClickNodes = snapshotVisibleNodes(initialDocs);
                preClickDocs = initialDocs.slice();
                stage1ClickedEl = directBest.el;
                stage1WasDirectExcel = true;
                activateElement(directBest.el);
                reportStep('clicked_direct_excel', 'tag=' + directBest.tag + ' score=' + directBest.score + ' schedDocs=' + scheduleDocs.length + ' frames=' + initialDocs.length);
                // Keep MutationObserver alive: if this button directly triggers a download, Android DownloadListener cancels us;
                // if it opens a 「打印报表页面」 Raqsoft iframe modal, Stage 2 will wait for render and click the green Excel icon!
                startStage2Watcher($submenuTimeoutMs, 'direct_excel_no_modal');
                return;
            }

            // Stage 1B: Locate and click the 「打印」 entry inside the schedule doc, then watch ALL docs/iframes for the Excel export entry!
            var printBest = null;
            for (var d2 = 0; d2 < stage1Docs.length; d2++) {
                var pc = findBestPrintCandidate(stage1Docs[d2]);
                if (pc && (!printBest || pc.score > printBest.score)) {
                    printBest = pc;
                }
            }
            if (!printBest) {
                var sigNone = inspectScheduleSignals(initialDocs);
                finishStep('no_print_or_export', formatSignalsDiag(sigNone));
                return;
            }

            preClickNodes = snapshotVisibleNodes(initialDocs);
            preClickDocs = initialDocs.slice();
            stage1ClickedEl = printBest.el;
            stage1WasDirectExcel = false;
            activateElement(printBest.el);
            reportStep('clicked_print', 'tag=' + printBest.tag + ' score=' + printBest.score + ' schedDocs=' + scheduleDocs.length + ' frames=' + initialDocs.length);

            // If a desktop-style hover dropdown did not open on click alone, dispatch mouseenter/mouseover once
            hoverRetryTimer = setTimeout(function() {
                if (!finished && isActiveRun($runId) && printBest && printBest.el) {
                    try {
                        var hoverTarget = findClickableTarget(printBest.el);
                        if (hoverTarget) {
                            hoverTarget.dispatchEvent(new MouseEvent('mouseenter', { bubbles: true }));
                            hoverTarget.dispatchEvent(new MouseEvent('mouseover', { bubbles: true }));
                            scanStage2();
                        }
                    } catch (e) {}
                }
            }, 1800);

            // Immediately attach MutationObserver across doc + iframes to catch Print menu / modal / iframe Excel option
            startStage2Watcher($submenuTimeoutMs, 'print_submenu_not_found');
        })();
    """.trimIndent()
}
