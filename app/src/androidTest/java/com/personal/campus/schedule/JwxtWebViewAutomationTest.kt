package com.personal.campus.schedule

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.importer.JwxtAutoSyncScripts
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Real Android Chromium WebView instrumentation tests executed on the Emulator.
 *
 * Uses in-memory `shouldInterceptRequest` mock HTML on `https://tls.ccsut.cn/...` (zero real
 * network traffic, zero school credentials, never packaged into the Release APK) to prove that
 * [JwxtAutoSyncScripts] executes end-to-end across:
 * 1) Asynchronous JWXT Admin Home sidebar -> 「我的课表」 -> same-origin schedule `<iframe>`
 * 2) `MutationObserver` waiting for loader removal + semester selector + course grid + 「打印」
 * 3) 「打印」 -> dynamic dropdown/modal/radio/subpage -> Excel `blob:` download capture -> [ScheduleImporter]
 */
@RunWith(AndroidJUnit4::class)
class JwxtWebViewAutomationTest {

    @Test
    fun fullAutoFlowNavigatesIframeWaitsReadinessClicksPrintAndExportsExcel() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        val homeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>教务首页</title></head>
            <body>
              <div id="sidebar"></div>
              <div id="workspace" style="width:100%;height:600px;"></div>
              <script>
                // Simulate async menu load after onPageFinished
                setTimeout(function() {
                  var ul = document.createElement('ul');
                  ul.innerHTML = '<li><a href="javascript:void(0)" id="menuHome">首页</a></li>' +
                    '<li><a href="javascript:void(0)" id="menuMyKb">我的课表</a></li>';
                  document.getElementById('sidebar').appendChild(ul);
                  document.getElementById('menuMyKb').addEventListener('click', function() {
                    var ifr = document.createElement('iframe');
                    ifr.id = 'kbFrame';
                    ifr.style.width = '100%';
                    ifr.style.height = '500px';
                    ifr.src = 'https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd';
                    document.getElementById('workspace').appendChild(ifr);
                  });
                }, 200);
              </script>
            </body></html>
        """.trimIndent()

        val scheduleIframeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <div id="loader" class="layui-layer-loading" style="width:100px;height:40px;">加载中...</div>
              <div id="toolbar"></div>
              <div id="gridWrap"></div>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                // Simulate async AJAX course + semester + print toolbar load
                setTimeout(function() {
                  document.getElementById('loader').style.display = 'none';
                  document.getElementById('toolbar').innerHTML =
                    '<select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>' +
                    '<button id="btnPrint" type="button">打印</button>';
                  document.getElementById('gridWrap').innerHTML =
                    '<table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>' +
                    '<tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>';
                  document.getElementById('btnPrint').addEventListener('click', function() {
                    setTimeout(function() {
                      var menu = document.createElement('div');
                      menu.className = 'dropdown-menu';
                      menu.innerHTML =
                        '<a href="javascript:void(0)" id="optPdf">导出PDF</a>' +
                        '<a href="javascript:void(0)" id="optExcel">导出Excel</a>';
                      document.body.appendChild(menu);
                      document.getElementById('optPdf').addEventListener('click', function() {
                        window.__clickedWrongPdf = true;
                      });
                      document.getElementById('optExcel').addEventListener('click', function() {
                        var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                        var a = document.createElement('a');
                        a.href = url;
                        a.download = 'timetable-2026-2027-1.xlsx';
                        document.body.appendChild(a);
                        a.click();
                      });
                    }, 120);
                  });
                }, 300);
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin?sfjrxk=1",
            pages = mapOf(
                "/admin" to homeHtml,
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleIframeHtml
            ),
            startAtLocate = true
        )

        assertTrue("Expected locate outcome clicked_menu_iframe, got: ${result.events}", result.events.any { it.startsWith("LOCATE:clicked_menu_iframe") })
        assertTrue("Expected readiness true, got: ${result.events}", result.events.any { it.startsWith("READY:true") })
        assertTrue("Expected clicked_print step, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_print|") })
        assertTrue("Expected clicked_print_excel step, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_print_excel|") })
        val preview = result.preview
        assertNotNull("Expected parsed Excel preview, error=${result.error}, events=${result.events}", preview)
        assertEquals("2026-2027学年第1学期", preview!!.detectedSemesterName)
        assertEquals(1, preview.candidates.size)
        assertEquals("高等数学", preview.candidates[0].name)
        assertEquals("张老师", preview.candidates[0].teacher)
        assertEquals("7-北303", preview.candidates[0].location)
        assertEquals(3, preview.candidates[0].startSection)
        assertEquals(4, preview.candidates[0].endSection)
        assertEquals("1-16周", WeekMaskUtils.format(preview.candidates[0].weekMask))
    }

    @Test
    fun printModalWithFormatRadioAndConfirmAutomaticallySelectsExcel() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button id="btnPrint" type="button">打印课表</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                document.getElementById('btnPrint').addEventListener('click', function() {
                  setTimeout(function() {
                    var dlg = document.createElement('div');
                    dlg.className = 'layui-layer';
                    dlg.innerHTML =
                      '<label><input type="radio" name="fmt" value="pdf" checked>PDF</label>' +
                      '<label><input type="radio" name="fmt" value="excel">Excel表格</label>' +
                      '<button type="button" id="btnConfirm">确定</button>';
                    document.body.appendChild(dlg);
                    document.getElementById('btnConfirm').addEventListener('click', function() {
                      var checked = dlg.querySelector('input[name="fmt"]:checked');
                      if (checked && checked.value === 'excel') {
                        var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                        var a = document.createElement('a');
                        a.href = url;
                        a.download = 'modal_export.xlsx';
                        document.body.appendChild(a);
                        a.click();
                      }
                    });
                  }, 120);
                });
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf("/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml),
            startAtLocate = false
        )

        assertTrue("Expected clicked_print, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_print|") })
        assertTrue("Expected clicked_print_excel, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_print_excel|") })
        assertNotNull("Expected Excel export after selecting Excel radio & confirm: ${result.error}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun printButtonNavigatingToDedicatedPrintSubpageTriggersStage2ExcelExport() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <a id="btnPrint" href="https://tls.ccsut.cn/admin/pkgl/xskb/printKb">打印</a>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
            </body></html>
        """.trimIndent()

        val printSubpageHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>课表打印预览</title></head>
            <body>
              <div id="printToolbar"></div>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                setTimeout(function() {
                  document.getElementById('printToolbar').innerHTML =
                    '<button type="button" id="btnRealPrint">打印</button>' +
                    '<button type="button" id="btnSubExport">导出Excel</button>';
                  document.getElementById('btnSubExport').addEventListener('click', function() {
                    var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                    var a = document.createElement('a');
                    a.href = url;
                    a.download = 'subpage_export.xlsx';
                    document.body.appendChild(a);
                    a.click();
                  });
                }, 200);
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf(
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml,
                "/admin/pkgl/xskb/printKb" to printSubpageHtml
            ),
            startAtLocate = false
        )

        assertTrue("Expected clicked_subpage_excel, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_subpage_excel|") })
        assertNotNull("Expected parsed preview from print subpage: ${result.error}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun printModalContainingNestedIframeAutomaticallyClicksExcelExport() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button id="btnPrint" type="button">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                document.getElementById('btnPrint').addEventListener('click', function() {
                  var layer = document.createElement('div');
                  layer.className = 'layui-layer';
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '600px';
                  ifr.style.height = '400px';
                  ifr.src = 'https://tls.ccsut.cn/admin/pkgl/xskb/printDialogFrame';
                  layer.appendChild(ifr);
                  document.body.appendChild(layer);
                });
              </script>
            </body></html>
        """.trimIndent()

        val dialogIframeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>打印对话框</title></head>
            <body>
              <div id="dlgActions"></div>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                setTimeout(function() {
                  document.getElementById('dlgActions').innerHTML =
                    '<button type="button" id="btnDlgExcel">导出为Excel</button>';
                  document.getElementById('btnDlgExcel').addEventListener('click', function() {
                    var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                    var a = document.createElement('a');
                    a.href = url;
                    a.download = 'dialog_iframe_export.xlsx';
                    document.body.appendChild(a);
                    a.click();
                  });
                }, 180);
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf(
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml,
                "/admin/pkgl/xskb/printDialogFrame" to dialogIframeHtml
            ),
            startAtLocate = false
        )

        assertTrue("Expected clicked_print, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_print|") })
        assertTrue("Expected clicked_print_excel inside modal iframe, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_print_excel|") })
        assertNotNull("Expected parsed preview from modal iframe: ${result.error}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun dashboardWithMiniTimetableAndUnrelatedPrintLinkNavigatesToMyScheduleFirst() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        // Mirrors real /admin dashboard observed in phone log: mini weekly table (sem=false) + unrelated print link + 我的课表
        val dashboardHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>教务首页</title></head>
            <body>
              <div class="sidebar">
                <a target="_blank" href="https://tls.ccsut.cn/admin/indexMain/b3205e6900c846d1acfdc9f5bcb086ae">成绩单打印</a>
                <a target="_blank" href="https://tls.ccsut.cn/admin/indexMain/d8184de78b624cffb8abb3cad774121d">我的课表</a>
              </div>
              <div id="miniWidget">
                <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
                <tr><td>1-2</td><td>高等数学【18周】</td><td>大学英语【18周】</td></tr></table>
              </div>
            </body></html>
        """.trimIndent()

        val moduleShellHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>我的课表模块</title></head>
            <body>
              <div id="shellBody" style="width:100%;height:600px;"></div>
              <script>
                setTimeout(function() {
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '560px';
                  ifr.src = 'https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd';
                  document.getElementById('shellBody').appendChild(ifr);
                }, 150);
              </script>
            </body></html>
        """.trimIndent()

        val realScheduleIframeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>学生个人课表</title></head>
            <body>
              <div id="semWrap"></div>
              <button id="btnPrint" type="button">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                // Delay semester select load by 350ms to verify readiness waits for sem=true!
                setTimeout(function() {
                  document.getElementById('semWrap').innerHTML =
                    '<select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>';
                }, 350);
                document.getElementById('btnPrint').addEventListener('click', function() {
                  var menu = document.createElement('div');
                  menu.className = 'dropdown-menu';
                  menu.innerHTML = '<button type="button" id="btnExcel">导出Excel</button>';
                  document.body.appendChild(menu);
                  document.getElementById('btnExcel').addEventListener('click', function() {
                    var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                    var a = document.createElement('a');
                    a.href = url;
                    a.download = 'my_kb.xlsx';
                    document.body.appendChild(a);
                    a.click();
                  });
                });
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin",
            pages = mapOf(
                "/admin" to dashboardHtml,
                "/admin/indexMain/d8184de78b624cffb8abb3cad774121d" to moduleShellHtml,
                "/admin/pkgl/xskb/queryKbForXsd" to realScheduleIframeHtml
            ),
            startAtLocate = true
        )

        assertTrue("Expected menu click for 我的课表, got: ${result.events}", result.events.any { it.startsWith("LOCATE:clicked_menu_nav|kw=我的课表") })
        assertTrue("Must NOT falsely report already_in_frame on /admin dashboard, got: ${result.events}", result.events.none { it.startsWith("LOCATE:already_in_frame") })
        assertTrue("Must wait for sem=true before reporting ready, got: ${result.events}", result.events.any { it.startsWith("READY:true|ready ") && it.contains("sem=true") })
        assertNotNull("Expected parsed Excel preview, error=${result.error}, events=${result.events}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun targetBlankPrintRedirectToIndexMainReinjectsObserverIntoAsyncIframeAndDropdown() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        // Mirrors real-phone log: clicking Print triggers target=_blank -> /admin/indexMain/b3205e...
        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <a target="_blank" id="btnPrint" href="https://tls.ccsut.cn/admin/indexMain/b3205e6900c846d1acfdc9f5bcb086ae">课表打印</a>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
            </body></html>
        """.trimIndent()

        // New /admin/indexMain/<id> shell loads an async print iframe containing a FineReport-style [导出] dropdown -> [Excel(原样导出)]
        val printIndexMainHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>课表打印模块</title></head>
            <body>
              <div id="printShell" style="width:100%;height:600px;"></div>
              <script>
                setTimeout(function() {
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '560px';
                  ifr.src = 'https://tls.ccsut.cn/admin/report/kbPrintView';
                  document.getElementById('printShell').appendChild(ifr);
                }, 180);
              </script>
            </body></html>
        """.trimIndent()

        val printIframeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>打印视图</title></head>
            <body>
              <div id="frToolbar"></div>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                setTimeout(function() {
                  document.getElementById('frToolbar').innerHTML = '<button type="button" id="frExport">导出</button>';
                  document.getElementById('frExport').addEventListener('click', function() {
                    setTimeout(function() {
                      var dd = document.createElement('div');
                      dd.className = 'dropdown-menu';
                      dd.innerHTML =
                        '<a href="javascript:void(0)" id="frPdf">PDF</a>' +
                        '<a href="javascript:void(0)" id="frExcel">Excel(原样导出)</a>';
                      document.body.appendChild(dd);
                      document.getElementById('frExcel').addEventListener('click', function() {
                        var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                        var a = document.createElement('a');
                        a.href = url;
                        a.download = 'print_indexmain_export.xlsx';
                        document.body.appendChild(a);
                        a.click();
                      });
                    }, 120);
                  });
                }, 220);
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf(
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml,
                "/admin/indexMain/b3205e6900c846d1acfdc9f5bcb086ae" to printIndexMainHtml,
                "/admin/report/kbPrintView" to printIframeHtml
            ),
            startAtLocate = false
        )

        assertTrue("Expected target=_blank redirect to indexMain, got: ${result.events}", result.events.any { it.contains("TARGET_BLANK:https://tls.ccsut.cn/admin/indexMain/b3205e6900c846d1acfdc9f5bcb086ae") })
        assertTrue("Expected Stage2 reinjection clicking generic export menu, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_subpage_export_menu|") })
        assertTrue("Expected Stage2 clicking explicit Excel option, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_subpage_excel|") })
        assertNotNull("Expected parsed Excel preview after target=_blank print handoff: ${result.error}, events=${result.events}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun raqsoftReportModalOpenedByExportButtonAutomaticallyClicksIconOnlyGreenExcel() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        // Exact reproduction of real phone log + screenshot:
        // /admin -> clicks queryKbForXsd -> opens schedule iframe (frames=2)
        // -> Stage 1 clicks button(onclick="dckb()", score=88) -> opens Layui modal titled 「打印报表页面」
        // -> mounts Raqsoft iframe (/report/raqsoft/showReport.jsp) with icon-only toolbar [Excel, PDF, Word, Print]
        val adminHomeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>教务系统</title></head>
            <body>
              <a href="javascript:void(0)" data-url="/admin/pkgl/xskb/queryKbForXsd" id="navMyKb">我的课表</a>
              <div id="tabHost" style="width:100%;height:700px;"></div>
              <script>
                document.getElementById('navMyKb').addEventListener('click', function() {
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '660px';
                  ifr.src = 'https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd';
                  document.getElementById('tabHost').appendChild(ifr);
                });
              </script>
            </body></html>
        """.trimIndent()

        val scheduleIframeHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button type="button" id="btnPrintReport" onclick="dckb()">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                function dckb() {
                  // Open Layui modal on top-level window (just like parent.layer.open in real JWXT!)
                  var hostDoc = window.parent.document;
                  var layer = hostDoc.createElement('div');
                  layer.className = 'layui-layer layui-layer-iframe';
                  layer.innerHTML = '<div class="layui-layer-title">打印报表页面</div>';
                  var ifr = hostDoc.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '580px';
                  ifr.src = 'https://tls.ccsut.cn/report/raqsoft/showReport.jsp';
                  layer.appendChild(ifr);
                  hostDoc.body.appendChild(layer);
                }
              </script>
            </body></html>
        """.trimIndent()

        val raqsoftReportHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>润乾报表</title>
            <style>
              .tb a { display: inline-block; width: 28px; height: 28px; margin-right: 6px; }
              .ico_excel { display: inline-block; width: 24px; height: 24px; background: #217346; }
              .ico_pdf { display: inline-block; width: 24px; height: 24px; background: #d93025; }
              .ico_word { display: inline-block; width: 24px; height: 24px; background: #1a73e8; }
              .ico_print { display: inline-block; width: 24px; height: 24px; background: #666; }
            </style></head>
            <body>
              <div id="toolbar" class="tb">
                <!-- Icon-only toolbar with NO visible text labels, matching screenshot order: Excel, PDF, Word, Print -->
                <a href="#" onclick="report1_saveAsExcel();return false;"><span class="ico_excel" title="导出excel"></span></a>
                <a href="#" onclick="report1_saveAsPdf();return false;"><span class="ico_pdf" title="导出pdf"></span></a>
                <a href="#" onclick="report1_saveAsWord();return false;"><span class="ico_word" title="导出word"></span></a>
                <a href="#" onclick="report1_print();return false;"><span class="ico_print" title="打印"></span></a>
              </div>
              <div id="reportBody"></div>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                var reportRendered = false;
                // Simulate Raqsoft async report table rendering
                setTimeout(function() {
                  document.getElementById('reportBody').innerHTML =
                    '<table>' +
                    '<tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th></tr>' +
                    '<tr><td>1</td><td></td><td></td><td>高级语言程序设计</td></tr>' +
                    '<tr><td>2</td><td></td><td></td><td>高级语言程序设计</td></tr>' +
                    '<tr><td>3</td><td>高等数学1（上）</td><td>人工智能</td><td>大学英语A1</td></tr>' +
                    '<tr><td>4</td><td>高等数学1（上）</td><td>体育1</td><td>大学英语A1</td></tr>' +
                    '</table>';
                  reportRendered = true;
                }, 260);
                function report1_saveAsExcel() {
                  if (!reportRendered) return; // Must wait until timetable rendered!
                  var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                  var a = document.createElement('a');
                  a.href = url;
                  a.download = 'raqsoft_timetable.xlsx';
                  document.body.appendChild(a);
                  a.click();
                }
                function report1_saveAsPdf() { window.__wrongIconClicked = 'pdf'; }
                function report1_saveAsWord() { window.__wrongIconClicked = 'word'; }
                function report1_print() { window.__wrongIconClicked = 'print'; }
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin",
            pages = mapOf(
                "/admin" to adminHomeHtml,
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleIframeHtml,
                "/report/raqsoft/showReport.jsp" to raqsoftReportHtml
            ),
            startAtLocate = true
        )

        assertTrue("Expected report_iframe_detected, got: ${result.events}", result.events.any { it.startsWith("EXPORT:report_iframe_detected|") })
        assertTrue("Expected clicked_report_excel, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_report_excel|") })
        assertNotNull("Expected parsed Excel from Raqsoft toolbar icon: ${result.error}, events=${result.events}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun raqsoftReportWithCssOnlyFloatedExcelIconAndImageSrcClicksSuccessfully() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        // Tests icon-only <img src=".../excel.png"> with NO onclick attribute (jQuery-style addEventListener)
        // inside a Raqsoft iframe, sitting right next to pdf.png / word.png / print.png
        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button type="button" id="btnPrint" onclick="openPrint()">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                function openPrint() {
                  var layer = document.createElement('div');
                  layer.className = 'layui-layer';
                  layer.innerHTML = '<div class="layui-layer-title">打印报表页面</div>';
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '500px';
                  ifr.src = 'https://tls.ccsut.cn/report/raqsoft/viewer';
                  layer.appendChild(ifr);
                  document.body.appendChild(layer);
                }
              </script>
            </body></html>
        """.trimIndent()

        val raqsoftImgIconHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>报表</title></head>
            <body>
              <div id="bar">
                <img id="i1" src="/report/raqsoft/images/excel.png" width="24" height="24" style="display:inline-block;" />
                <img id="i2" src="/report/raqsoft/images/pdf.png" width="24" height="24" style="display:inline-block;" />
                <img id="i3" src="/report/raqsoft/images/word.png" width="24" height="24" style="display:inline-block;" />
                <img id="i4" src="/report/raqsoft/images/print.png" width="24" height="24" style="display:inline-block;" />
              </div>
              <table>
                <tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
                <tr><td>1</td><td>课程A</td><td></td></tr>
                <tr><td>2</td><td>课程A</td><td></td></tr>
                <tr><td>3</td><td>高等数学</td><td></td></tr>
                <tr><td>4</td><td>高等数学</td><td></td></tr>
              </table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                document.getElementById('i1').addEventListener('click', function() {
                  var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                  var a = document.createElement('a');
                  a.href = url;
                  a.download = 'raqsoft_img_icon.xlsx';
                  document.body.appendChild(a);
                  a.click();
                });
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf(
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml,
                "/report/raqsoft/viewer" to raqsoftImgIconHtml
            ),
            startAtLocate = false
        )

        assertTrue("Expected clicked_report_excel matched by img_src, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_report_excel|matchBy=img_src") })
        assertNotNull("Expected parsed Excel from img src icon: ${result.error}, events=${result.events}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun raqsoftExcelSettingsDialogSwitchesToXlsxKeepsUnpagedNoFormulaAndConfirms() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        // Exact reproduction of real phone screenshot:
        // Clicking green Excel icon opens EasyUI dialog 「导出Excel设置 -- 教务管理系统」 with:
        // - xls (default checked) vs xlsx
        // - 不分页 (default checked) vs 分页
        // - 是否导出公式 (unchecked)
        // - EasyUI .l-btn 「确定」 & 「取消」
        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button type="button" id="btnPrintReport" onclick="dckb()">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                function dckb() {
                  var layer = document.createElement('div');
                  layer.className = 'layui-layer layui-layer-iframe';
                  layer.innerHTML = '<div class="layui-layer-title">打印报表页面</div>';
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '580px';
                  ifr.src = 'https://tls.ccsut.cn/report/raqsoft/showReportWithSettings.jsp';
                  layer.appendChild(ifr);
                  document.body.appendChild(layer);
                }
              </script>
            </body></html>
        """.trimIndent()

        val raqsoftWithDialogHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>润乾报表</title>
            <style>
              .tb a { display: inline-block; width: 28px; height: 28px; }
              .ico_excel { display: inline-block; width: 24px; height: 24px; background: #217346; }
              .panel.window { width: 320px; border: 1px solid #99bce8; background: #fff; padding: 10px; }
              .l-btn { display: inline-block; padding: 4px 12px; border: 1px solid #ccc; margin-left: 8px; }
            </style></head>
            <body>
              <div id="toolbar" class="tb">
                <a href="#" onclick="report1_saveAsExcel();return false;"><span class="ico_excel"></span></a>
              </div>
              <table>
                <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th></tr>
                <tr><td>1</td><td></td><td></td><td>高级语言程序设计</td></tr>
                <tr><td>2</td><td></td><td></td><td>高级语言程序设计</td></tr>
                <tr><td>3</td><td>高等数学1（上）</td><td>人工智能</td><td>大学英语A1</td></tr>
                <tr><td>4</td><td>高等数学1（上）</td><td>体育1</td><td>大学英语A1</td></tr>
              </table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                function report1_saveAsExcel() {
                  setTimeout(function() {
                    var win = document.createElement('div');
                    win.className = 'panel window';
                    win.innerHTML =
                      '<div class="window-header"><div class="panel-title">导出Excel设置 -- 教务管理系统</div></div>' +
                      '<div class="window-body">' +
                        '<div>请选择导出格式：</div>' +
                        '<table><tr>' +
                          '<td><input type="radio" name="excelFormat" value="xls" checked />xls</td>' +
                          '<td><input type="radio" name="excelFormat" value="xlsx" />xlsx</td>' +
                        '</tr></table>' +
                        '<div>请选择分页方式：</div>' +
                        '<table><tr>' +
                          '<td><input type="radio" name="pageMode" value="0" checked />不分页</td>' +
                          '<td><input type="radio" name="pageMode" value="1" />分页</td>' +
                        '</tr></table>' +
                        '<div><input type="checkbox" id="expFormula" />是否导出公式</div>' +
                      '</div>' +
                      '<div class="dialog-button">' +
                        '<a href="javascript:void(0)" class="l-btn" id="btnOk"><span class="l-btn-left"><span class="l-btn-text">确定</span></span></a>' +
                        '<a href="javascript:void(0)" class="l-btn" id="btnCancel"><span class="l-btn-left"><span class="l-btn-text">取消</span></span></a>' +
                      '</div>';
                    document.body.appendChild(win);
                    document.getElementById('btnOk').addEventListener('click', function() {
                      var fmt = win.querySelector('input[name="excelFormat"]:checked');
                      var pg = win.querySelector('input[name="pageMode"]:checked');
                      var fm = document.getElementById('expFormula');
                      // STRICT assertion inside mock page: ONLY emit download when xlsx + 不分页 + formula unchecked!
                      if (fmt && fmt.value === 'xlsx' && pg && pg.value === '0' && fm && !fm.checked) {
                        var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                        var a = document.createElement('a');
                        a.href = url;
                        a.download = 'raqsoft_confirmed_xlsx.xlsx';
                        document.body.appendChild(a);
                        a.click();
                      }
                    });
                  }, 150);
                }
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf(
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml,
                "/report/raqsoft/showReportWithSettings.jsp" to raqsoftWithDialogHtml
            ),
            startAtLocate = false
        )

        assertTrue("Expected clicked_report_excel, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_report_excel|") })
        assertTrue("Expected excel_settings_dialog_detected, got: ${result.events}", result.events.any { it.startsWith("EXPORT:excel_settings_dialog_detected|") })
        assertTrue("Expected excel_settings_configured with xlsx + unpaged + formula unchecked, got: ${result.events}", result.events.any { it.contains("format=xlsx(ok=true) paging=unpaged(ok=true) formula=unchecked(ok=true)") })
        assertTrue("Expected clicked_excel_settings_confirm, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_excel_settings_confirm|") })
        assertNotNull("Expected parsed xlsx after confirming Excel Settings dialog: ${result.error}, events=${result.events}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    @Test
    fun raqsoftExcelSettingsDialogActivelyFixesPagedAndCheckedFormulaToRequiredDefaults() {
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        // Worst-case initial state: xls checked + 分页 checked + 是否导出公式 checked + separate <td> label cells
        val scheduleHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button type="button" id="btnPrintReport" onclick="dckb()">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>3-4</td><td>高等数学 张老师【1-16周】 7-北303</td><td></td></tr></table>
              <script>
                function dckb() {
                  var layer = document.createElement('div');
                  layer.className = 'layui-layer';
                  layer.innerHTML = '<div class="layui-layer-title">打印报表页面</div>';
                  var ifr = document.createElement('iframe');
                  ifr.style.width = '100%';
                  ifr.style.height = '580px';
                  ifr.src = 'https://tls.ccsut.cn/report/raqsoft/showReportResetTest.jsp';
                  layer.appendChild(ifr);
                  document.body.appendChild(layer);
                }
              </script>
            </body></html>
        """.trimIndent()

        val raqsoftResetHtml = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>润乾报表</title>
            <style>
              .tb a { display: inline-block; width: 28px; height: 28px; }
              .ico_excel { display: inline-block; width: 24px; height: 24px; background: #217346; }
              .easyui-dialog { width: 320px; border: 1px solid #99bce8; background: #fff; padding: 10px; }
            </style></head>
            <body>
              <div id="toolbar" class="tb">
                <a href="#" onclick="report1_saveAsExcel();return false;"><span class="ico_excel"></span></a>
              </div>
              <table>
                <tr><th>节次</th><th>星期一</th><th>星期二</th><th>星期三</th></tr>
                <tr><td>1</td><td>课程1</td><td></td><td></td></tr>
                <tr><td>2</td><td>课程1</td><td></td><td></td></tr>
                <tr><td>3</td><td>课程2</td><td></td><td></td></tr>
                <tr><td>4</td><td>课程2</td><td></td><td></td></tr>
              </table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                function report1_saveAsExcel() {
                  var dlg = document.createElement('div');
                  dlg.className = 'easyui-dialog';
                  dlg.innerHTML =
                    '<div>导出Excel设置</div>' +
                    '<table><tr><td><input type="radio" name="f" value="2003" checked></td><td>xls</td>' +
                    '<td><input type="radio" name="f" value="2007"></td><td>xlsx</td></tr>' +
                    '<tr><td><input type="radio" name="p" value="nopage"></td><td>不分页</td>' +
                    '<td><input type="radio" name="p" value="paged" checked></td><td>分页</td></tr>' +
                    '<tr><td><input type="checkbox" id="cbF" checked></td><td>是否导出公式</td></tr></table>' +
                    '<button type="button" id="okBtn">确定</button><button type="button" id="noBtn">取消</button>';
                  document.body.appendChild(dlg);
                  document.getElementById('okBtn').addEventListener('click', function() {
                    var fmt = dlg.querySelector('input[name="f"]:checked');
                    var pg = dlg.querySelector('input[name="p"]:checked');
                    var fm = document.getElementById('cbF');
                    if (fmt && fmt.value === '2007' && pg && pg.value === 'nopage' && fm && !fm.checked) {
                      var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                      var a = document.createElement('a');
                      a.href = url;
                      a.download = 'raqsoft_reset_xlsx.xlsx';
                      document.body.appendChild(a);
                      a.click();
                    }
                  });
                }
              </script>
            </body></html>
        """.trimIndent()

        val result = runWebViewScenario(
            startUrl = "https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd",
            pages = mapOf(
                "/admin/pkgl/xskb/queryKbForXsd" to scheduleHtml,
                "/report/raqsoft/showReportResetTest.jsp" to raqsoftResetHtml
            ),
            startAtLocate = false
        )

        assertTrue("Expected clicked_excel_settings_confirm, got: ${result.events}", result.events.any { it.startsWith("EXPORT:clicked_excel_settings_confirm|") })
        assertNotNull("Expected parsed xlsx after actively switching to xlsx + 不分页 + formula=false: ${result.error}, events=${result.events}", result.preview)
        assertEquals("高等数学", result.preview!!.candidates[0].name)
    }

    private data class ScenarioResult(
        val events: List<String>,
        val preview: ImportPreviewResult?,
        val error: String?
    )

    @SuppressLint("SetJavaScriptEnabled")
    private fun runWebViewScenario(
        startUrl: String,
        pages: Map<String, String>,
        startAtLocate: Boolean
    ): ScenarioResult {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mainHandler = Handler(Looper.getMainLooper())
        val events = CopyOnWriteArrayList<String>()
        val previewRef = AtomicReference<ImportPreviewResult?>(null)
        val errorRef = AtomicReference<String?>(null)
        val doneLatch = CountDownLatch(1)
        val webViewHolder = AtomicReference<WebView?>(null)

        mainHandler.post {
            val wv = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.setSupportMultipleWindows(true)
                // Give non-zero layout dimensions so getBoundingClientRect() / isElementVisible() works accurately
                measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
                )
                layout(0, 0, 1080, 1920)
            }
            webViewHolder.set(wv)

            var runId = 0
            var stage = if (startAtLocate) "LOCATE" else "WAIT_READY"
            var exportOriginUrl: String? = null
            var subpageAttempted = false

            wv.webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val temp = WebView(context)
                    temp.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                            val target = req?.url?.toString()
                            if (!target.isNullOrBlank()) {
                                events.add("TARGET_BLANK:$target")
                                wv.loadUrl(target)
                            }
                            temp.destroy()
                            return true
                        }
                    }
                    transport.webView = temp
                    resultMsg.sendToTarget()
                    return true
                }
            }

            val bridge = object {
                @JavascriptInterface
                fun reportScheduleLocated(id: Int, outcome: String, diag: String) {
                    mainHandler.post {
                        events.add("LOCATE:$outcome|$diag")
                        if (id == runId && (outcome == "already_in_frame" || outcome == "clicked_menu_iframe")) {
                            stage = "WAIT_READY"
                            runId++
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildWaitScheduleReadyScript(runId), null)
                        }
                    }
                }

                @JavascriptInterface
                fun reportScheduleReady(id: Int, ready: Boolean, diag: String) {
                    mainHandler.post {
                        events.add("READY:$ready|$diag")
                        if (id == runId && ready) {
                            stage = "EXPORT"
                            exportOriginUrl = wv.url
                            subpageAttempted = false
                            runId++
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildPrintAndExportScript(runId, printSubpageOnly = false), null)
                        } else if (id == runId) {
                            errorRef.set("Schedule readiness failed: $diag")
                            doneLatch.countDown()
                        }
                    }
                }

                @JavascriptInterface
                fun reportExportStep(id: Int, step: String, diag: String) {
                    mainHandler.post {
                        events.add("EXPORT:$step|$diag")
                        if (id == runId && (step == "no_print_or_export" || step == "print_submenu_not_found" || step == "subpage_excel_not_found" || step == "report_excel_not_found")) {
                            errorRef.set("Export step failed: $step ($diag)")
                            doneLatch.countDown()
                        }
                    }
                }

                @JavascriptInterface
                fun reportBinaryExport(dataUrl: String, fileName: String, originTag: String) {
                    events.add("BINARY:$originTag|$fileName")
                    try {
                        val parsed = JwxtExcelDownloader.parseFromBlobDataUrl(
                            dataUrl = dataUrl,
                            suggestedFileName = fileName,
                            cacheDir = context.cacheDir
                        )
                        previewRef.set(parsed)
                    } catch (t: Throwable) {
                        errorRef.set("Parse failed: ${t.message}")
                    } finally {
                        doneLatch.countDown()
                    }
                }

                @JavascriptInterface
                fun reportBinaryExportError(reason: String, fallbackHint: String) {
                    errorRef.set("Binary export error: $reason ($fallbackHint)")
                    doneLatch.countDown()
                }
            }
            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")

            wv.setDownloadListener { url, _, contentDisposition, mimetype, _ ->
                val safeName = JwxtOnlineImportConfig.extractFileNameFromDisposition(
                    contentDisposition = contentDisposition,
                    fallbackUrl = url,
                    mimeType = mimetype
                )
                events.add("DOWNLOAD:$safeName")
                val escapedUrl = url.replace("\\", "\\\\").replace("'", "\\'")
                val escapedName = safeName.replace("'", "")
                val js = """
                    (function() {
                        fetch('$escapedUrl', { credentials: 'include' })
                          .then(function(r) { return r.blob(); })
                          .then(function(b) {
                              var reader = new FileReader();
                              reader.onloadend = function() {
                                  JwxtSyncBridge.reportBinaryExport(String(reader.result), '$escapedName', 'test-blob');
                              };
                              reader.readAsDataURL(b);
                          })
                          .catch(function(e) {
                              JwxtSyncBridge.reportBinaryExportError(String(e), 'fetch');
                          });
                    })();
                """.trimIndent()
                wv.evaluateJavascript(js, null)
            }

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val path = request?.url?.path ?: return null
                    if (path.endsWith(".png")) {
                        val tinyPng = Base64.decode(
                            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                            Base64.DEFAULT
                        )
                        return WebResourceResponse("image/png", null, ByteArrayInputStream(tinyPng))
                    }
                    val html = pages[path] ?: return null
                    return WebResourceResponse(
                        "text/html",
                        "UTF-8",
                        ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
                    )
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (view == null || url == null) return
                    events.add("FINISHED:$url")
                    val cat = JwxtSyncStateMachine.classifyUrl(url)
                    if (stage == "EXPORT" && !subpageAttempted &&
                        (JwxtSyncStateMachine.isPrintSubpageUrl(url) || !url.equals(exportOriginUrl, ignoreCase = true))
                    ) {
                        subpageAttempted = true
                        runId++
                        view.evaluateJavascript(JwxtAutoSyncScripts.buildPrintAndExportScript(runId, printSubpageOnly = true), null)
                    } else if (stage == "LOCATE" && cat == JwxtPageCategory.JWXT_HOME) {
                        runId++
                        view.evaluateJavascript(JwxtAutoSyncScripts.buildLocateMyScheduleScript(runId), null)
                    } else if ((stage == "LOCATE" || stage == "WAIT_READY") &&
                        (cat == JwxtPageCategory.JWXT_MODULE_SHELL || cat == JwxtPageCategory.JWXT_SCHEDULE_PAGE)
                    ) {
                        stage = "WAIT_READY"
                        runId++
                        view.evaluateJavascript(JwxtAutoSyncScripts.buildWaitScheduleReadyScript(runId), null)
                    }
                }
            }

            wv.loadUrl(startUrl)
        }

        val completed = doneLatch.await(20, TimeUnit.SECONDS)
        val cleanupLatch = CountDownLatch(1)
        mainHandler.post {
            webViewHolder.get()?.apply {
                stopLoading()
                destroy()
            }
            cleanupLatch.countDown()
        }
        cleanupLatch.await(5, TimeUnit.SECONDS)

        assertTrue("WebView scenario timed out! events=$events error=${errorRef.get()}", completed)
        assertTrue(
            "Temp cache directory must remain empty after parse",
            JwxtExcelDownloader.getTempDir(context.cacheDir).listFiles().orEmpty().isEmpty()
        )
        return ScenarioResult(events.toList(), previewRef.get(), errorRef.get())
    }

    private fun buildSyntheticXlsx(): ByteArray {
        val sheetXml = """<?xml version="1.0" encoding="UTF-8"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="1"><c r="A1" t="inlineStr"><is><t>2026-2027学年第1学期 个人课表</t></is></c></row>
<row r="4"><c r="A4" t="inlineStr"><is><t>节次</t></is></c><c r="B4" t="inlineStr"><is><t>星期一</t></is></c><c r="C4" t="inlineStr"><is><t>星期二</t></is></c><c r="D4" t="inlineStr"><is><t>星期三</t></is></c></row>
<row r="7"><c r="A7" t="n"><v>3.0</v></c><c r="B7" t="inlineStr"><is><t>高等数学

张老师【1-16周】
7-北303</t></is></c></row>
<row r="8"><c r="A8" t="n"><v>4.0</v></c><c r="B8" t="inlineStr"><is><t>高等数学

张老师【1-16周】
7-北303</t></is></c></row>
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
