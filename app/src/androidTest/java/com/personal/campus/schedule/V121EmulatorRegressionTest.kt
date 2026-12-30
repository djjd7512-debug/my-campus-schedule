package com.personal.campus.schedule

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.importer.JwxtAutoSyncScripts
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.PostAuthProbeAction
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.data.update.ApkVerifier
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.reminder.NotificationCategory
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Real Android 15 Emulator instrumentation tests for V1.2.1:
 * 1) P0 First-login post-auth recovery: simulates real auth.ccsut.cn -> parked zts.ccsut.cn/portal
 *    -> transient 401 getXlzc race -> automatic bounded retry -> schedule export + duplicate download guard
 * 2) WeChat-style heads-up notification channel migration (legacy IMPORTANCE_DEFAULT -> v2 IMPORTANCE_HIGH),
 *    independent banner/sound/vibration profile switching without channel bloat, and zero overlay permission
 * 3) Real PackageManager APK signature/package/version verifier & FileProvider URI generation
 */
@RunWith(AndroidJUnit4::class)
class V121EmulatorRegressionTest {

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun firstLoginPostAuthGatewayStallAndTransient401RecoverAutomaticallyWithoutDuplicateDownload() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val xlsxBase64 = Base64.encodeToString(buildSyntheticXlsx(), Base64.NO_WRAP)

        val authHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>统一身份认证</title></head>
            <body>
              <form id="loginForm"><button id="btnLogin" type="button">登录</button></form>
              <script>
                // Simulate user completing unified auth + slider captcha after 150ms -> lands on aTrust gateway portal
                setTimeout(function() {
                  window.location.href = 'https://zts.ccsut.cn/portal/shortcut.html';
                }, 150);
              </script>
            </body></html>
        """.trimIndent()

        // Gateway post-auth portal that FAILS to auto-redirect (reproducing real-device first-login hang!)
        val gatewayPortalHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>校园网关</title></head>
            <body><div id="serviceCenter">校园应用门户</div></body></html>
        """.trimIndent()

        val jwxtHomeHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>教务首页</title></head>
            <body>
              <a href="javascript:void(0)" id="menuMyKb">我的课表</a>
              <div id="workspace" style="width:100%;height:500px;"></div>
              <script>
                document.getElementById('menuMyKb').addEventListener('click', function() {
                  var ifr = document.createElement('iframe');
                  ifr.id = 'kbFrame';
                  ifr.style.width = '100%';
                  ifr.style.height = '500px';
                  ifr.src = 'https://tls.ccsut.cn/admin/pkgl/xskb/queryKbForXsd';
                  document.getElementById('workspace').appendChild(ifr);
                });
              </script>
            </body></html>
        """.trimIndent()

        val scheduleIframeHtml = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><title>个人课表</title></head>
            <body>
              <select id="xnxq"><option value="2026-2027-1">2026-2027学年第1学期</option></select>
              <button id="btnPrint" type="button">打印</button>
              <table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr><tr><td>1-2</td><td>线性代数 王老师【1-16周】 3-东108</td><td></td></tr></table>
              <script>
                function b64ToBlob(b64) {
                  var bin = atob(b64);
                  var bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  return new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
                }
                document.getElementById('btnPrint').addEventListener('click', function() {
                  var menu = document.createElement('div');
                  menu.className = 'dropdown-menu';
                  menu.innerHTML = '<a href="javascript:void(0)" id="optExcel">导出Excel</a>';
                  document.body.appendChild(menu);
                  document.getElementById('optExcel').addEventListener('click', function() {
                    var url = URL.createObjectURL(b64ToBlob('$xlsxBase64'));
                    // Intentionally fire TWO identical download triggers rapidly to prove duplicate guard!
                    for (var k = 0; k < 2; k++) {
                      var a = document.createElement('a');
                      a.href = url;
                      a.download = 'first-login-schedule.xlsx';
                      document.body.appendChild(a);
                      a.click();
                    }
                  });
                });
              </script>
            </body></html>
        """.trimIndent()

        val events = CopyOnWriteArrayList<String>()
        val probeCalls = AtomicInteger(0)
        val acceptedDownloads = AtomicInteger(0)
        val previewRef = AtomicReference<ImportPreviewResult?>(null)
        val latch = CountDownLatch(1)
        val mainHandler = Handler(Looper.getMainLooper())
        val webViewHolder = AtomicReference<WebView?>(null)

        inst.runOnMainSync {
            var hasVisitedAuth = false
            var probeToken = 0
            var probeRetry = 0
            var adminReloads = 0
            var totalRedirects = 0
            var gatewayHops = 0
            var sessionVerified = false
            var runId = 0
            var downloadInFlight = false
            var lastDlMs = 0L
            var lastDlFp: String? = null

            val wv = WebView(context)
            webViewHolder.set(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true

            fun probeSession() {
                probeToken += 1
                val token = probeToken
                events.add("PROBE_START:$token:retry=$probeRetry")
                val js = """
                    (function() {
                        fetch('/admin/api/getXlzc', { method: 'GET', credentials: 'include' })
                          .then(function(r) {
                              var code = r.status;
                              return r.text().then(function(t) {
                                  var ok = false;
                                  try { ok = JSON.parse(t).ret === 0; } catch(e) {}
                                  JwxtSyncBridge.reportSessionProbe($token, code, ok);
                              });
                          })
                          .catch(function() { JwxtSyncBridge.reportSessionProbe($token, -1, false); });
                    })();
                """.trimIndent()
                wv.evaluateJavascript(js, null)
            }

            val bridge = object {
                @JavascriptInterface
                fun reportSessionProbe(token: Int, http: Int, retZero: Boolean) {
                    mainHandler.post {
                        if (token != probeToken) return@post
                        events.add("PROBE_RES:$http:$retZero")
                        if (retZero) {
                            sessionVerified = true
                            runId += 1
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildLocateMyScheduleScript(runId), null)
                        } else {
                            val dec = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
                                hasVisitedAuthLogin = hasVisitedAuth,
                                httpCode = http,
                                retryCount = probeRetry,
                                postAuthAdminReloadCount = adminReloads,
                                totalAutoRedirects = totalRedirects,
                                currentUrl = wv.url
                            )
                            events.add("DECISION:${dec.action}")
                            when (dec.action) {
                                PostAuthProbeAction.RETRY_PROBE -> {
                                    probeRetry += 1
                                    mainHandler.postDelayed({ probeSession() }, 150L)
                                }
                                PostAuthProbeAction.RELOAD_JWXT_ADMIN -> {
                                    adminReloads += 1
                                    totalRedirects += 1
                                    probeRetry += 1
                                    wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                                }
                                else -> latch.countDown()
                            }
                        }
                    }
                }

                @JavascriptInterface
                fun reportScheduleLocated(id: Int, outcome: String, diag: String) {
                    mainHandler.post {
                        events.add("LOCATE:$outcome")
                        if (outcome == "already_in_frame" || outcome == "clicked_menu_iframe") {
                            runId += 1
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildWaitScheduleReadyScript(runId), null)
                        }
                    }
                }

                @JavascriptInterface
                fun reportScheduleReady(id: Int, ready: Boolean, diag: String) {
                    mainHandler.post {
                        events.add("READY:$ready")
                        if (ready) {
                            runId += 1
                            wv.evaluateJavascript(JwxtAutoSyncScripts.buildPrintAndExportScript(runId, false), null)
                        }
                    }
                }

                @JavascriptInterface
                fun reportExportStep(id: Int, step: String, diag: String) {
                    events.add("EXPORT:$step")
                }

                @JavascriptInterface
                fun reportBinaryExport(dataUrl: String, fileName: String, originTag: String) {
                    try {
                        val parsed = JwxtExcelDownloader.parseFromBlobDataUrl(dataUrl, fileName, context.cacheDir)
                        previewRef.set(parsed)
                        events.add("PARSED:${parsed.candidates.size}")
                    } finally {
                        latch.countDown()
                    }
                }

                @JavascriptInterface
                fun reportBinaryExportError(reason: String, hint: String) {
                    events.add("BIN_ERR:$reason")
                    latch.countDown()
                }
            }

            wv.addJavascriptInterface(bridge, "JwxtSyncBridge")
            wv.setDownloadListener { url, _, disp, mime, len ->
                val name = JwxtOnlineImportConfig.extractFileNameFromDisposition(disp, url, mime)
                val fp = "${JwxtOnlineImportConfig.sanitizeUrlForDisplay(url)}|$name|$len"
                val now = System.currentTimeMillis()
                val ok = JwxtSyncStateMachine.shouldAcceptDownloadTrigger(downloadInFlight, lastDlMs, now, lastDlFp, fp)
                if (!ok) {
                    events.add("DUP_DOWNLOAD_BLOCKED")
                    return@setDownloadListener
                }
                downloadInFlight = true
                lastDlMs = now
                lastDlFp = fp
                acceptedDownloads.incrementAndGet()
                val escaped = url.replace("'", "\\'")
                val js = """
                    (function(){
                      fetch('$escaped').then(function(r){return r.blob();}).then(function(b){
                        var fr = new FileReader();
                        fr.onloadend = function(){ JwxtSyncBridge.reportBinaryExport(String(fr.result), '$name', 'test'); };
                        fr.readAsDataURL(b);
                      });
                    })();
                """.trimIndent()
                wv.evaluateJavascript(js, null)
            }

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val host = uri.host.orEmpty()
                    val path = uri.path.orEmpty()
                    return when {
                        host == "auth.ccsut.cn" -> htmlResp(authHtml)
                        host == "zts.ccsut.cn" -> htmlResp(gatewayPortalHtml)
                        host == "tls.ccsut.cn" && path == "/admin/api/getXlzc" -> {
                            val attempt = probeCalls.incrementAndGet()
                            if (attempt <= 2) {
                                // First 2 probes fail with HTTP 401 (transient first-login cookie settle race!)
                                jsonResp(401, "Unauthorized", """{"ret":-1,"msg":"not ready"}""")
                            } else {
                                jsonResp(200, "OK", """{"ret":0,"data":{"zc":18}}""")
                            }
                        }
                        host == "tls.ccsut.cn" && path.contains("queryKbForXsd") -> htmlResp(scheduleIframeHtml)
                        host == "tls.ccsut.cn" && path.startsWith("/admin") -> htmlResp(jwxtHomeHtml)
                        else -> null
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    val cur = url ?: return
                    val cat = JwxtSyncStateMachine.classifyUrl(cur)
                    events.add("PAGE_FIN:$cat")
                    when (cat) {
                        JwxtPageCategory.AUTH_LOGIN -> hasVisitedAuth = true
                        JwxtPageCategory.GATEWAY -> {
                            if (hasVisitedAuth && JwxtSyncStateMachine.isGatewayPostAuthLandingUrl(cur) && gatewayHops < 2) {
                                gatewayHops += 1
                                totalRedirects += 1
                                mainHandler.postDelayed({
                                    events.add("GATEWAY_AUTO_HOP")
                                    wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                                }, 250L)
                            }
                        }
                        JwxtPageCategory.JWXT_HOME -> {
                            if (!sessionVerified) probeSession()
                        }
                        else -> Unit
                    }
                }
            }

            wv.loadUrl("https://auth.ccsut.cn/backstage/cas/login")
        }

        val done = latch.await(20, TimeUnit.SECONDS)
        inst.runOnMainSync { webViewHolder.get()?.destroy() }

        assertTrue("First-login post-auth recovery should complete cleanly; events=$events", done)
        assertTrue("Must auto-hop from stalled gateway portal; events=$events", events.contains("GATEWAY_AUTO_HOP"))
        assertTrue("Must retry transient 401 getXlzc probes automatically; calls=${probeCalls.get()}, events=$events", probeCalls.get() >= 3)
        assertEquals("Duplicate download must be suppressed to exactly 1", 1, acceptedDownloads.get())
        val preview = previewRef.get()
        assertNotNull("Expected parsed schedule after first-login recovery; events=$events", preview)
        assertEquals(1, preview!!.candidates.size)
        assertEquals("线性代数", preview.candidates[0].name)
    }

    @Test
    fun headsUpChannelsMigrateFromLegacyRespectControlsAndNeedZeroOverlayPermission() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // 1. Verify SYSTEM_ALERT_WINDOW is NEVER declared in manifest
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requestedPerms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(
            "App must NEVER request SYSTEM_ALERT_WINDOW overlay permission",
            requestedPerms.contains(Manifest.permission.SYSTEM_ALERT_WINDOW)
        )

        // 2. Seed legacy V1.2.0 IMPORTANCE_DEFAULT channels to simulate real upgrade from V1.2.0
        nm.createNotificationChannel(
            NotificationChannel(ReminderNotificationHelper.CHANNEL_NEXT_DAY, "旧次日提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
        nm.createNotificationChannel(
            NotificationChannel(ReminderNotificationHelper.CHANNEL_FESTIVAL, "旧节日问候", NotificationManager.IMPORTANCE_DEFAULT)
        )

        // 3. Migrate with heads-up banner ON + sound ON + vibration ON
        val fullSettings = UserSettings(
            notificationBannerEnabled = true,
            notificationSoundEnabled = true,
            notificationVibrationEnabled = true
        )
        ReminderNotificationHelper.syncChannelsForSettings(context, fullSettings)

        // Old V1.2.0 channels must be removed cleanly
        assertNull(nm.getNotificationChannel(ReminderNotificationHelper.CHANNEL_NEXT_DAY))
        assertNull(nm.getNotificationChannel(ReminderNotificationHelper.CHANNEL_FESTIVAL))

        // All 5 V1.2.1 categories must exist at IMPORTANCE_HIGH with sound + vibration
        for (cat in NotificationCategory.entries) {
            val ch = nm.getNotificationChannel(ReminderNotificationHelper.resolveChannelId(cat, fullSettings))
            assertNotNull("Channel for $cat must exist", ch)
            assertEquals("Heads-up banner channel $cat must be IMPORTANCE_HIGH", NotificationManager.IMPORTANCE_HIGH, ch!!.importance)
            assertNotNull("Sound URI must be enabled for $cat", ch.sound)
            assertTrue("Vibration must be enabled for $cat", ch.shouldVibrate())
        }

        // 4. Toggle sound OFF while keeping banner ON & vibration ON -> old profile deleted, new active
        val silentBanner = fullSettings.copy(notificationSoundEnabled = false)
        ReminderNotificationHelper.syncChannelsForSettings(context, silentBanner)
        assertNull(
            "Old b1_s1_v1 channel must be cleaned up when toggling sound OFF",
            nm.getNotificationChannel(ReminderNotificationHelper.resolveChannelId(NotificationCategory.NEXT_DAY, fullSettings))
        )
        val chSilentBanner = nm.getNotificationChannel(
            ReminderNotificationHelper.resolveChannelId(NotificationCategory.NEXT_DAY, silentBanner)
        )
        assertNotNull(chSilentBanner)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, chSilentBanner!!.importance)
        assertNull("Sound must be null when sound toggle is OFF", chSilentBanner.sound)
        assertTrue("Vibration must remain ON", chSilentBanner.shouldVibrate())

        // 5. Toggle banner OFF, sound OFF, vibration OFF -> drops cleanly to IMPORTANCE_DEFAULT
        val quietMode = UserSettings(
            notificationBannerEnabled = false,
            notificationSoundEnabled = false,
            notificationVibrationEnabled = false
        )
        ReminderNotificationHelper.syncChannelsForSettings(context, quietMode)
        val chQuiet = nm.getNotificationChannel(
            ReminderNotificationHelper.resolveChannelId(NotificationCategory.PRE_CLASS, quietMode)
        )
        assertNotNull(chQuiet)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, chQuiet!!.importance)
        assertNull(chQuiet.sound)
        assertFalse(chQuiet.shouldVibrate())

        // Restore default full heads-up channels
        ReminderNotificationHelper.syncChannelsForSettings(context, fullSettings)
    }

    @Test
    fun apkVerifierAndFileProviderValidateRealSignedApkOnEmulator() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val app = context.applicationContext as ScheduleApplication

        val installedApk = File(context.applicationInfo.sourceDir)
        assertTrue("Installed APK path must be readable", installedApk.exists() && installedApk.length() > 0L)

        val testCopy = File(app.updateManager.getUpdatesDir(), "verifier_self_test.apk")
        installedApk.copyTo(testCopy, overwrite = true)
        try {
            val sha = ApkVerifier.computeFileSha256(testCopy)

            // Same-version test mode proves real PackageManager signature + packageName match!
            val ok = ApkVerifier.verifyApkForInstall(
                context = context,
                apkFile = testCopy,
                expectedSizeBytes = testCopy.length(),
                expectedSha256 = sha,
                allowSameOrHigherVersionForTest = true
            )
            assertTrue("Self APK must pass real PackageManager signature & package check: ${ok.errorMessage}", ok.isValid)
            assertEquals(context.packageName, ok.archivePackageName)

            // Production mode (allowSameOrHigherVersionForTest = false) MUST reject same-version non-upgrade!
            val sameVersionBlocked = ApkVerifier.verifyApkForInstall(
                context = context,
                apkFile = testCopy,
                expectedSizeBytes = testCopy.length(),
                expectedSha256 = sha,
                allowSameOrHigherVersionForTest = false
            )
            assertFalse("Same version must be blocked as non-upgrade in production mode", sameVersionBlocked.isValid)

            // FileProvider must generate a scoped content:// URI for user-confirmed PackageInstaller launch
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", testCopy)
            assertEquals("content", uri.scheme)
            assertEquals("${context.packageName}.fileprovider", uri.authority)
        } finally {
            testCopy.delete()
        }
    }

    private fun htmlResp(html: String): WebResourceResponse =
        WebResourceResponse("text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(html.toByteArray()))

    private fun jsonResp(code: Int, reason: String, json: String): WebResourceResponse =
        WebResourceResponse("application/json", "UTF-8", code, reason, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(json.toByteArray()))

    private fun buildSyntheticXlsx(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                </Types>""".trimIndent()
            )
            put(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>""".trimIndent()
            )
            put(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="xskb" sheetId="1" r:id="rId1"/></sheets>
                </workbook>""".trimIndent()
            )
            put(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>""".trimIndent()
            )
            put(
                "xl/worksheets/sheet1.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>2026-2027学年第1学期个人课表</t></is></c></row>
                    <row r="2">
                      <c r="A2" t="inlineStr"><is><t>节次</t></is></c>
                      <c r="B2" t="inlineStr"><is><t>星期一</t></is></c>
                      <c r="C2" t="inlineStr"><is><t>星期二</t></is></c>
                      <c r="D2" t="inlineStr"><is><t>星期三</t></is></c>
                    </row>
                    <row r="3">
                      <c r="A3" t="inlineStr"><is><t>1</t></is></c>
                      <c r="B3" t="inlineStr"><is><t>线性代数&#10;王老师【1-16周】&#10;3-东108</t></is></c>
                    </row>
                    <row r="4">
                      <c r="A4" t="inlineStr"><is><t>2</t></is></c>
                    </row>
                  </sheetData>
                  <mergeCells count="1"><mergeCell ref="B3:B4"/></mergeCells>
                </worksheet>""".trimIndent()
            )
        }
        return baos.toByteArray()
    }
}
