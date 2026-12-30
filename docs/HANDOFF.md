# 「我的课表（MyCampusSchedule）」V1.5.1 开发交接文档（HANDOFF.md）

> 本文档以截至 **V1.5.1（`versionCode = 13`）** 的真实源码、Room v3 Schema、测试结果、真机验收记录与 GitHub 发布状态为唯一事实依据编写，供后续版本迭代无缝接手。文档不含任何账号、密码、短信验证码、Cookie、Token、签名私钥或个人课表数据。

---

## 1. 当前项目版本、Git 分支、最新提交及发布状态

| 项目属性 | 当前真实状态 |
| --- | --- |
| 应用名称 / 包名 | `我的课表` / `com.personal.campus.schedule`（Debug 变体后缀 `.debug`） |
| 当前版本 | `versionName = "1.5.1"` / `versionCode = 13` |
| SDK 配置 | `minSdk = 26`（Android 8.0）/ `targetSdk = 35` / `compileSdk = 35` |
| 本地工程路径 | `C:\Users\faker\.gemini\antigravity\scratch\my-campus-schedule` |
| GitHub 仓库 | `https://github.com/djjd7512-debug/my-campus-schedule`（公开仓库，用于无 Token 在线更新） |
| 当前检出分支 | `master`（与 `origin/master` 完全同步） |
| 最新提交（HEAD） | `5f7e712df5b12f99fec40da5ca50d9501ad7e81e`（短哈希 `5f7e712`）：`feat(update,nav): V1.4.1 multi-source update mirror resilience and 1:1 Liquid Glass nav drag` |
| 现有分支列表 | 本地：`master` (`5f7e712`)、`feat/v1.4.1-update-mirror-navigation` (`5f7e712`)、`feat/v1.4.0-native-auth` (`2617f46`)、`feat/v1.3.0-json-sync` (`93057e6`)；远程：`origin/master`、`origin/feat/v1.4.1-update-mirror-navigation` |
| 最新版本标签 | `v1.4.1`（指向 `5f7e712`，已推送至 `origin`） |
| GitHub Release 状态 | **已正式发布（Latest）**：`https://github.com/djjd7512-debug/my-campus-schedule/releases/tag/v1.4.1`（共 13 个历史 Release：`v1.0.0` ~ `v1.4.1`，其中 `v1.1.0-sync-preview` 为 Pre-release，其余均为正式版） |
| V1.4.1 Release APK 资产 | `my-campus-schedule-v1.4.1-release.apk`（`2,116,555` Bytes / `2.02 MB`） |
| V1.4.1 APK SHA-256 | `926177cf870965f38bdf43cd2453436f33a26392761746855d251a1dc6adcdcc` |
| 历史统一签名证书 SHA-256 | `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`（V1.0.0 至 V1.4.1 完全一致，支持直接覆盖升级与在线更新校验） |

---

## 2. V1.0 至 V1.4.1 主要开发历史

项目定位为**面向长沙工业学院学生的离线优先原生 Android 课表与校园生活助手**，在参考学长开源项目（`yi-san-spce/ccsut-kb`）思路的基础上完全独立重建，不复刻原版代码与资源、不内置全校数据集、不依赖外部自建服务器。

| 版本 | Tag / Commit | `versionCode` | 核心里程碑与演进要点 |
| --- | --- | :---: | --- |
| **V1.0.0** | `v1.0.0` / `1992af8` | 1 | 离线原生基线：Kotlin + Jetpack Compose + Material 3、Room v1（5 表）、64 位 `weekMask` 位掩码、周课表/今日课程/课程编辑/设置、非破坏性 `CourseOverrideEntity`、双格式本地 Excel（自研 `.xlsx` OOXML 读取器 + JExcelApi `.xls`）并经真实教务原表（34 条）与修改版（35 条）双样本核验、小/中尺寸桌面小组件 |
| **V1.1.0-preview** | `v1.1.0-sync-preview` / `91addef` | 2 | 最小可运行教务 WebView 半自动同步与脱敏诊断日志；搭建轻量化官方 Android 15 模拟器（`campus_api35_lite`）；根治 `auth.ccsut.cn` 登录表单空白渲染问题 |
| **V1.1.0** | `v1.1.0` / `6cfd6b3` | 3 | 原创 **Liquid Glass 液态玻璃** 全局视觉重构（卡片、胶囊栏、弹窗、小组件、浅/深色、硬件模糊分级降级）与两轮模拟器视觉迭代 |
| **V1.1.1** | `v1.1.1` / `65e8432` | 4 | 中性烟灰（深色）/ 乳白（浅色）液态玻璃精修，首版支持横向拖动与弹性形变的悬浮底部胶囊导航栏 |
| **V1.1.2 ~ V1.1.5** | `v1.1.2` (`0a54bda`) → `v1.1.5` (`b6924ac`) | 5 → 6 | 教务网页全自动导出链路完善：自动识别教务首页与「我的课表」iframe、`MutationObserver` 就绪等待、修复 `target=_blank` 打印子页观察器接续、适配润乾报表工具栏无文字绿色 Excel 图标、自动操作「导出Excel设置」弹窗（`xlsx` + `不分页` + 取消公式 + `确定`）并在确认后才启动下载超时计时器（真机验证通过） |
| **V1.2.0** | `v1.2.0` / `0e2f7cd` | 7 | **智慧日程与人文关怀**：Room 升级 v2（`MIGRATION_1_2` 新增 `calendar_event_mappings`）；`CalendarContract` 系统日历双向联动与幂等去重；「今日日程」融合课程/个人日程/冲突检测；1900–2100 本地农历、闰月、二十四节气与中外节日融合；13 类场景本地原创人文关怀文案（含庄重纪念日严肃语气）；AlarmManager + WorkManager 智能提醒调度与重启/跨日/时区恢复 |
| **V1.2.1** | `v1.2.1` / `5cc92e2` | 8 | **类微信顶部横幅通知**（版本化 `IMPORTANCE_HIGH` 渠道 `v2_*_b*_s*_v*`，零悬浮窗权限）、**GitHub Releases 在线更新**（6h WorkManager + Wi-Fi 预下载 + 五重 `ApkVerifier` + 用户确认安装）、**P0 首次登录后自动同步修复**（网关自动接续、阶梯重试、5s 探针看门狗、重复下载拦截） |
| **V1.3.0** | `v1.3.0` / `93057e6` | 9 | **L1 同源 JSON API 优先同步与校历作息自动校准**：解耦认证层与数据层，建立 L1 JSON → L2 网页 Excel → L3 手动/本地 Excel 三级容错；修复 `/xsd/` 接口路径并支持 404 兼容回退；精细区分 HTTP 403（网关/权限拒绝降级 L2）与 401/CAS 过期；自动写入官方开学日、总周数与作息时间并实施严格一致性校验与用户自定义保护（**本人真实手机账号验收通过**：35 条排课、`2026-09-07`、20 周、10 节作息、复用会话 `<1s`） |
| **V1.4.0** | `v1.4.0` / `2617f46` | 10 | **Liquid Glass 原生统一身份认证（方案 A 混合会话引擎）**：原生态短信登录界面 + 后台静默官方 WebView 会话承载（绝不伪造深信服非公开网关协议）；JS Bridge 四重安全校验；DataStore 持久化单调不减短信冷却；默认关闭的可选「记住账号」；明确区分本地清会话与服务端注销；滑块/安全挑战原地显露官方 WebView；认证后自动跳转 `/admin/caslogin` 衔接 L1 同步 |
| **V1.4.1** | `v1.4.1` / `5f7e712` | 11 | **GitHub 在线更新多源容错**（独立版本检测并发对冲 + API 403 → Atom 降级 + 独立 APK 下载池 + 24h 双路由缓存 + 设置页线路切换 + 严守本机签名信任锚）与 **Liquid Glass 底部导航栏 1:1 拖拽修复**（根治中段 `animateTo` 滞后与 `graphicsLayer` 坐标系畸变，新增 `LiquidNavDragMath`） |

---

## 3. 当前项目架构、技术栈、目录结构及核心模块职责

### 3.1 技术栈与关键依赖（实查 `build.gradle.kts` / `app/build.gradle.kts`）

- **构建工具**：Gradle `8.10.2`（Kotlin DSL）、AGP `8.7.3`、Kotlin `2.0.21`（Compose Compiler Plugin）、KSP `2.0.21-1.0.27`、JDK 17
- **UI & 架构**：单 Gradle 模块轻量化 MVVM（`ViewModel` + `StateFlow` + `Coroutines 1.9.0`）、Jetpack Compose BOM `2024.10.01`（Material 3 + Material Icons Extended + 自研 Liquid Glass 设计体系）
- **本地存储与后台调度**：Room `2.6.1`（KSP 导出 Schema 至 `app/schemas/`）、DataStore Preferences `1.1.1`、WorkManager `2.9.1`、`AlarmManager`、`AppWidgetProvider`、`CalendarContract`
- **文件解析**：`.xlsx` 使用自研零依赖 `ZipInputStream + XmlPullParser` 解析器（极小包体）；`.xls` 使用 `net.sourceforge.jexcelapi:jxl:2.6.12`
- **网络与在线同步**：原生 Android `WebView`（教务认证与同源请求）+ `java.net.HttpURLConnection`（公开 GitHub Releases 多源更新）；**无 Retrofit / OkHttp / 第三方统计 / 广告 / AI SDK**
- **测试框架**：JUnit `4.13.2`、`kotlinx-coroutines-test 1.9.0`、`androidx.test.ext:junit:1.2.1`、`androidx.test:runner:1.6.2`

### 3.2 目录结构与模块职责（共 72 个主源码 Kotlin 文件）

```text
app/src/main/java/com/personal/campus/schedule/
├── ScheduleApplication.kt              # 全局单例装配（Room、Repository、AppPreferences、AppUpdateManager）与启动调度
├── MainActivity.kt                     # 单 Activity 宿主、Edge-to-Edge 状态/导航栏配色、小组件/通知 Intent 路由
├── data/
│   ├── local/
│   │   ├── entity/                     # 6 张 Room v2 实体：Semester / Course / CourseSession / TimeSlot / CourseOverride / CalendarEventMapping
│   │   ├── dao/ScheduleDao.kt          # 全部 Flow 观察查询、快照读取与事务写操作
│   │   └── database/ScheduleDatabase.kt# Room v2 单例与 MIGRATION_1_2
│   ├── preferences/AppPreferences.kt   # DataStore（app_settings）全部用户偏好、冷却时间与更新路由缓存
│   ├── repository/ScheduleRepository.kt# 单事务课表写盘、去重导入、非破坏性编辑与官方校历/作息写前校验
│   ├── auth/                           # V1.4.0 原生统一身份认证层
│   │   ├── NativeAuthContract.kt       # AuthPresentationMode / NativeAuthStage / 结果密封类
│   │   ├── NativeAuthStateMachine.kt   # 账号校验、同源白名单、JS Bridge 四重守卫、持久化冷却计算、响应分类器
│   │   └── NativeAuthScripts.kt        # auth.ccsut.cn 同源页检、sendCode fetch 与标准顶层表单提交脚本
│   ├── importer/                       # 课表导入与教务同步核心层
│   │   ├── SpreadsheetModel.kt / XlsxWorkbookReader.kt / XlsWorkbookReader.kt / ScheduleImporter.kt
│   │   ├── CcsutScheduleExcelParser.kt # 长沙工业学院课表通用解析器（合并格、单格多课、多格式周次、连堂合并）
│   │   ├── JwxtOnlineImportConfig.kt   # 官方域名/入口常量、URL 脱敏、RFC5987 文件名提取、二进制魔数嗅探
│   │   ├── JwxtSyncStateMachine.kt     # URL 分类、会话重试、重复下载拦截、L1 403/401 分类、JSON 解析与校历一致性校验
│   │   ├── JwxtApiSyncScripts.kt       # L1 同源 JSON API 同步脚本与 L2 伴随校历补全脚本
│   │   ├── JwxtAutoSyncScripts.kt      # L2 教务首页定位、MutationObserver 就绪检测、打印→润乾报表→导出弹窗脚本
│   │   ├── JwxtExcelDownloader.kt      # Blob/Base64 与会话流下载接管及临时文件必清机制
│   │   └── SyncDiagnosticLog.kt        # 全量隐私脱敏诊断日志缓冲器（最多 180 条）
│   ├── calendar/                       # V1.2 系统日历双向联动
│   │   ├── SystemCalendarManager.kt    # CalendarContract 读写、本地「我的课表」日历创建与事件清理
│   │   └── CourseCalendarSyncPlanner.kt# 课程日历事件指纹比对与幂等增删改规划器
│   └── update/                         # V1.2.1 / V1.4.1 多源在线更新层
│       ├── AppUpdateModels.kt          # SemanticVersion / GitHubReleaseInfo / UpdatePhase / AppUpdateUiState
│       ├── UpdateSourceConfig.kt       # 镜像注册表、URL 白名单拼接、HTTPS/SSRF 校验、检测/下载独立路由规划器
│       ├── GitHubReleaseParser.kt      # 纯 Kotlin JSON（latest/list）与 releases.atom XML 解析器
│       ├── MultiSourceUpdateClient.kt  # 分波并发对冲检测、API 403→Atom 降级、多源容错下载与二进制早筛
│       ├── ApkVerifier.kt              # 五重 APK 完整性与本机数字签名一致性校验器
│       ├── AppUpdateManager.kt         # 状态流管理、并发去重、缓存清理、FileProvider 唤起系统安装器
│       └── UpdateCheckWorker.kt        # WorkManager 每 6 小时后台静默检查任务
├── domain/
│   ├── model/ScheduleModels.kt         # 领域模型（ResolvedCourseItem、DailyAgenda、ImportPreviewResult、OverridePayload 等）
│   ├── calendar/                       # ChineseLunarCalendar（1900-2100 农历/闰月/节气）& FestivalCatalog（节日去重融合）
│   ├── care/CareMessageEngine.kt       # 13 类场景本地多套原创人文关怀文案引擎（含庄重纪念日严肃模板）
│   └── usecase/                        # WeekCalculator / ResolveWeekScheduleUseCase / ResolveTodayScheduleUseCase / ResolveDailyAgendaUseCase
├── reminder/                           # V1.2 / V1.2.1 智能提醒与类微信顶部横幅
│   ├── ReminderSchedulePlanner.kt      # 次日概览/课前/个人日程/节日/末节课提醒计算、去重、勿扰、防过期
│   ├── ReminderNotificationHelper.kt   # 版本化 IMPORTANCE_HIGH 渠道（v2_*_b*_s*_v*）迁移与横幅发送
│   ├── ReminderScheduler.kt / ReminderReceiver.kt / ReminderSyncWorker.kt
├── ui/
│   ├── AppNavigation.kt                # 主页面容器（周课表/今日/设置）、实时模糊 Backdrop 捕获、更新弹窗挂载
│   ├── theme/Color.kt & Theme.kt       # LiquidGlassColors / LiquidGlassConfig / LocalIsDarkTheme / 12 套低饱和课表色板
│   ├── components/                     # LiquidGlass.kt（玻璃基元）、LiquidGlassNavBar.kt & LiquidNavDragMath.kt（1:1 拖拽胶囊栏）
│   ├── schedule/                       # WeekScheduleScreen.kt & WeekScheduleViewModel.kt
│   ├── today/                          # TodayScreen.kt & TodayViewModel.kt
│   ├── editor/CourseEditorSheet.kt     # 新增/编辑课程表单（支持单周/全周修改与非破坏性补丁）
│   ├── auth/NativeAuthPanel.kt         # V1.4.0 Liquid Glass 原生短信登录与同步进度面板
│   ├── importer/                       # ImportScreen.kt / ImportViewModel.kt / JwxtSyncScreen.kt
│   ├── settings/                       # SettingsScreen.kt & SettingsViewModel.kt
│   └── update/AppUpdateDialog.kt       # Liquid Glass 在线更新弹窗
├── widget/                             # NextCourseWidgetProvider / TodayCoursesWidgetProvider / WidgetDateChangeReceiver / WidgetUpdateHelper
└── util/                               # WeekMaskUtils.kt（64 位位掩码）& DateTimeUtils.kt
```

### 3.3 权限、组件与 ProGuard 约束

- **已声明权限（`AndroidManifest.xml`）**：`INTERNET`、`ACCESS_NETWORK_STATE`、`RECEIVE_BOOT_COMPLETED`、`READ_CALENDAR`、`WRITE_CALENDAR`、`POST_NOTIFICATIONS`、`SCHEDULE_EXACT_ALARM`、`REQUEST_INSTALL_PACKAGES`（全部按需使用，**严禁新增 `SYSTEM_ALERT_WINDOW` 或全盘存储权限**）。
- **注册组件**：`MainActivity`（`singleTop` + `adjustResize`）、2 个 AppWidgetProvider、`WidgetDateChangeReceiver`、`ReminderReceiver`、`FileProvider`（`${applicationId}.fileprovider`，仅暴露 `cacheDir/updates` 供已校验 APK 安装）。
- **ProGuard（`app/proguard-rules.pro`）**：保留 `data.local.entity.**`、`ui.importer.**` 中所有 `@JavascriptInterface` 方法、`*Annotation*` 与 `jxl.**`。**重要提醒**：若 V1.5.0 在其他包新增 `@JavascriptInterface` 类，必须同步补充 `-keepclassmembers` 规则，否则 R8 压缩后 Release 包回调会静默失效！

---

## 4. 已实现的全部功能及关键实现原理

1. **周课表（首页）与非破坏性课程管理**
   - 64 位 `Long` 位掩码 `weekMask`（`bit w-1` 表示第 `w` 周，支持 1–62 周任意单/双/不连续周次）；
   - `ResolveWeekScheduleUseCase` 将 `CourseSessionEntity` 与 `CourseOverrideEntity` 叠加解析，自动合并连续节次、为重叠冲突课程分配并排分列（`conflictColumnIndex` / `conflictColumnCount`）；
   - 导入课程与用户编辑分离存储：修改单周写入 `targetWeek = w` 补丁，修改全部周写入 `targetWeek = null` 补丁，支持还原导入原貌。
2. **本地 Excel（`.xlsx` / `.xls`）离线导入**
   - 通过 Android SAF 选择文件（零存储权限）；
   - `XlsxWorkbookReader` 解析 `xl/workbook.xml`、`xl/_rels/workbook.xml.rels`、`xl/sharedStrings.xml` 与工作表 XML（同时支持 `t="s"` 共享字符串与 `t="inlineStr"`，以及 `<mergeCells>`）；
   - `CcsutScheduleExcelParser` 兼容单格多课、多种周次写法（`1-16周`、`1-15周(单)`、`6,10-16周` 等）、连续节次合并与备注行过滤，先预览校验再单事务落盘。
3. **系统日历联动与今日统一日程**
   - 读取：`SystemCalendarManager` 通过 `CalendarContract.Instances` 展开普通、全天、重复（RRULE）与跨日事件，自动过滤本应用自身同步的事件 ID，并支持多日历源选择与内容变更刷新；
   - 写入：默认建立独立本地「我的课表」日历，也可选择其他可写日历（若为云同步账户弹出明确隐私提示），通过 `CourseCalendarSyncPlanner` 比对内容指纹实现幂等增删改，绝不修改/删除其他应用创建的个人日程；
   - 「今日日程」统一按时间轴展示课程 + 个人日程 + 冲突警告 + 农历/节日/节气 + 动态时间问候。
4. **智能提醒、文化日历与类微信顶部横幅通知**
   - `ChineseLunarCalendar` 内置 1900–2100 年离线天文查表算法（精准闰月、跨年与二十四节气）；`FestivalCatalog` 收录中国法定/传统/庄重纪念日与主流国际节日，并与系统日历假期去重合并（**绝不仅凭周末或节日擅自宣称放假**，严格结合真实课表、补课与个人日程）；
   - `CareMessageEngine` 内置 13 类场景多套本地原创文案（零外部大模型 API），对国家公祭日、清明节、烈士纪念日、九一八等庄重纪念日强制使用严肃尊重表达；
   - `ReminderNotificationHelper` 采用版本化渠道 ID（`v2_<category>_b<0|1>_s<0|1>_v<0|1>`），开启横幅时创建 `IMPORTANCE_HIGH` 渠道实现原生顶部弹出横幅，切换横幅/声音/振动开关时自动删除旧组合渠道防止系统设置页膨胀，并在升级时自动清理 V1.2.0 遗留渠道。
5. **桌面小组件（小尺寸下一节课 / 中尺寸今日课表）**
   - 直接读取同一 Room `ScheduleDatabase` 与 `AppPreferences`，任何课程编辑、导入、同步及午夜 `00:05` 闹钟/跨日/重启广播后自动调用 `WidgetUpdateHelper.refreshAllWidgets()` 刷新。
6. **GitHub 在线更新多源容错（V1.4.1）**
   - 版本检测与 APK 下载完全解耦，分别持久化 24h TTL 最近可用线路缓存（`last_working_check_route_id` / `last_working_download_route_id`）；
   - `AUTO` 模式下版本检测对前 3 条线路采用 `450ms` 错峰并发对冲（单路由 `3.5s` 连接 / `5s` 读取，总限 `18s`）；若 `api.github.com` 返回 HTTP 403/429 限流，自动请求同节点 `releases.atom` 并由 `GitHubReleaseParser.parseReleasesAtom()` 解析；
   - APK 下载支持 7 个实测节点（4 全能力镜像 `edgeone.gh-proxy.com`、`gh-proxy.com`、`gh-proxy.org`、`hk.gh-proxy.com` + 2 独立第三方下载镜像 `ghfile.geekertao.top`、`gh.dpik.top` + 官方直连），单路由 `5s` 连接 / `12s` 读取 / 总限 `90s`，首字节即拦截 HTML/非 `PK\x03\x04` 响应并自动切源；
   - 每次下载完成及启动系统安装器前均执行五重 `ApkVerifier.verifyApkForInstall()`：**文件大小 + ZIP/APK 结构（含 `AndroidManifest.xml` 与 `classes*.dex`）+ SHA-256 + 包名 + 严格高于当前 `versionCode` 防降级 + 本机已安装签名证书 SHA-256 一致性（最终信任锚）**。
7. **Liquid Glass 视觉体系与 1:1 实时跟手底部导航栏（V1.4.1）**
   - 全应用采用中性烟灰（深色）/ 乳白（浅色）液态玻璃语言，API 31+ 结合 `rememberGraphicsLayer()` + `BlurEffect` 实现真实背景色彩透出，支持「智能适配 / 通透模糊 / 轻盈省电」三档降级；
   - `InteractiveLiquidGlassNavBar` 将 `.pointerInput` 置于 `.graphicsLayer` 之前，拖动期间由 `LiquidNavDragMath` 驱动 Draw 阶段 `mutableFloatStateOf` 实现正常区间严格 1:1 跟手（零重组、零每帧协程），边界柔和 `tanh` 橡皮筋阻尼，松手/取消经 `try/finally` + `CoroutineStart.UNDISPATCHED` 无缝弹簧吸附。

---

## 5. 教务系统认证流程、JSON 接口及三级同步容错机制

### 5.1 涉及的学校官方域名与入口

- 融合门户：`https://ehall.ccsut.cn/`
- 统一身份认证：`https://auth.ccsut.cn/backstage/cas/login`
- 深信服 aTrust 校园零信任网关：`https://zts.ccsut.cn/`
- 教务管理系统：`https://tls.ccsut.cn/admin?sfjrxk=1`（CAS 登录后会话绑定入口：`https://tls.ccsut.cn/admin/caslogin`）

### 5.2 V1.4.0 混合式原生认证架构（方案 A）

1. **同一 WebView 静默承载**：进入同步页默认先探查 `https://tls.ccsut.cn/admin?sfjrxk=1` 现有会话；若未登录重定向至 `https://auth.ccsut.cn/backstage/cas/login`，在 `NATIVE_GLASS` 模式下原生 Liquid Glass 面板覆盖在前，底层官方 `WebView` 设为 `View.INVISIBLE`（保留真实布局尺寸，不窃取输入法焦点）。
2. **原生短信发码与登录流程**：
   - 页面就绪后执行 `NativeAuthScripts.buildInspectAuthPageScript()` 检测是否存在可见滑块（`TAC`）/ 图形验证码 / 告警文案并提取 `flowExecutionKey`；
   - 点击「获取验证码」：校验 12 位学号或 11 位手机号，持久化写入 DataStore 冷却截止时间（单调不减），发起 `auth.ccsut.cn` 同源 `POST /backstage/auth/verificationCode/sendCode`（12s `AbortController` 超时）；
   - 点击「登录并同步课表」：在 `auth.ccsut.cn` 构造标准顶层 `<form method="POST">`（保留当前 URL 的 `?service=` 查询参数，`password = phone_msg###<6位验证码>`），由 Chromium 原生执行跨域名 `302` 重定向与 `zts.ccsut.cn` 官方网关脚本，**绝不模拟或伪造非公开 `reportEnv`/`deviceId` 协议**；
   - **安全验证与降级**：遇滑块、图形验证码、强制改密、HTTP 403/404 原生发码受限、SSL 错误或用户点击「官方网页登录」时，原地将同一 `WebView` 切为 `View.VISIBLE` 交由用户完成官方认证，**绝不绕过任何验证**。
3. **认证后自动衔接与四重 JS Bridge 守卫**：
   - 离开 `auth.ccsut.cn` 后若停留在 `zts.ccsut.cn` 门户（`/portal`、`/app_center`、`/home`、`/`）或 `ehall.ccsut.cn`，受控重定向预算内自动跳转 `https://tls.ccsut.cn/admin/caslogin` 完成教务会话绑定；
   - Kotlin 侧 `validateNativeAuthBridgeCall()` 与 `validateJwxtSyncBridgeCall()` 对全部 `@JavascriptInterface` 回调强制校验：**可信来源（`https://auth.ccsut.cn` / `https://tls.ccsut.cn`）+ 当前展示模式 + 允许阶段集合 + 单调递增 `requestId`**，拦截任何非法或过期回调。

### 5.3 V1.3.0 L1 同源 JSON 接口与三级容错降级

认证会话通过同源 `GET /admin/api/getXlzc`（严格要求 `HTTP 200` 且 JSON `ret == 0`）核验后，按三级通道执行同步：

- **L1（优先通道 — 同源结构化 JSON，已本人真机验证通过）**：
  - 所有脚本在 `https://tls.ccsut.cn` 严格同源校验 + 相对路径白名单 + 12s `AbortController` 下执行：
    1. `GET /admin/xsd/pkgl/xskb/queryKbForXsd`（带 `?xnxq=` → 无参 → 遇 404 回退兼容路径 `/admin/pkgl/xskb/queryKbForXsd`），提取 `xnxq`、`xhid`（仅内存中用于当前请求，严禁日志输出）与可选 `jcsjszList`；
    2. 并发请求（`Promise.all`）：
       - `GET /admin/api/getZclistByXnxq?xnxq=<xnxq>` → 解析官方第一教学周周一开学日、总周数及每节作息时间；
       - `GET /admin/xsd/pkgl/xskb/sdpkkbList?xnxq=<xnxq>&xhid=<xhid>&xqdm=1`（404 兼容回退 `/admin/pkgl/xskb/sdpkkbList`）→ 解析 `kcmc`（课名）、`tmc`（教师）、`croommc`（教室）、`xingqi`（星期）、`djc`/`djs`（起止节次）、周次字段（含 HTML 实体解码、多格式周次转换与连续节次合并）；
  - **严格一致性校验（`JwxtSyncStateMachine.validateCalendarInfo` + 写前二次复检）**：开学日合法且落入对应学年窗口（自动对齐周一）、总周数 `10..30` 且不小于课表最大周次、作息 `4..20` 节且节次 `1..N` 严格连续、单节 `20..180` 分钟且严格递增无重叠——任意异常均拒绝写入并保留本地有效数据。
- **L2（自动降级 — 官方润乾报表网页 Excel 导出，已真机验证通过）**：
  - L1 异常分类规则：
    - `HTTP 403` 且命中 `zts`/aTrust/WAF → `GATEWAY_REJECTED` → **保留会话降级 L2**（绝不盲目判过期）；
    - `HTTP 403` 权限拒绝 → `PERMISSION_DENIED` → **保留会话降级 L2**；
    - `HTTP 404/5xx` / 超时 / JSON 格式异常 → **保留会话降级 L2**；
    - `HTTP 401` / 重定向至 CAS 登录页 / 登录 HTML / 明确过期报文 → `AUTH_EXPIRED` → **立即停止重试并提示重新登录**。
  - L2 自动定位「我的课表」iframe → 等待就绪 → 点击打印进入润乾报表 → 点击工具栏最左侧无文字绿色 Excel 图标 → 自动配置「导出Excel设置」弹窗（选 `xlsx`、`不分页`、取消公式、点 `确定`）→ 启动下载接管与 `CcsutScheduleExcelParser` 解析（并伴随尝试补全校历信息）。
- **L3（最终兜底）**：手动辅助模式（显露原样教务网页，用户手动点击导出仍自动接管下载）与 SAF 本地 `.xlsx`/`.xls` 导入。

---

## 6. 历史开发中遇到的问题、修复方案及不得重新引入的缺陷

**新对话开发 V1.5.0 时务必牢记以下 13 条防回归红线**：

| # | 历史缺陷现象 | 根本原因 | 已落地的修复方案（严禁破坏） |
| :---: | --- | --- | --- |
| 1 | `auth.ccsut.cn` 登录表单区域空白 | WebView 未设 `MATCH_PARENT`、Android 13+ 算法强暗、UA 含 `; wv)` 被站点识别异常、未启用混合内容兼容模式与导航栏安全边距 | `JwxtSyncScreen.kt` 中保留 `MATCH_PARENT`、`isAlgorithmicDarkeningAllowed = false`、清洗 `; wv)` / `Version/x.x` UA、`MIXED_CONTENT_COMPATIBILITY_MODE`（仍严格校验 SSL 证书）与 `.navigationBarsPadding()` |
| 2 | 打印入口触发 `target=_blank` 后新页面未继续自动导出 | 旧页面 `MutationObserver` 随主文档跳转失效，`EXPORTING_EXCEL` 未在 `onPageFinished` 重新注入 | `onCreateWindow` 同窗接管后，在 `onPageFinished` 重新检测报表 iframe 并注入第二阶段脚本 |
| 3 | 润乾报表绿色 Excel 图标无法靠文字匹配，点击后弹窗未确认就下载超时 | 图标无可见文本，点击后先弹「导出Excel设置」（默认 `xls`）而非立即下载 | 通过 `onclick`/图标特征定位按钮，等待「导出Excel设置」DOM 出现后依次勾选 `xlsx`、`不分页`、取消公式、点击「确定」，**确认后才启动下载超时计时器** |
| 4 | 首次统一身份认证后偶发卡在网关页或 `getXlzc` 首探 401 中断 | Cookie 尚未落盘、网关停在 `/portal/shortcut.html` 未自动跳教务、单次探针 401 即放弃 | 认证跳转时 `CookieManager.flush()`；网关门户自动跳 `/admin/caslogin`；单调 `probeToken` + 5s 看门狗 + 阶梯重试（600/1200/2500ms）+ 受控重载 + 10s 重复下载防抖 |
| 5 | HTTP 403 被误判为登录过期触发无限重登 | 403 可能是网关策略拦截或接口权限不足而非会话失效 | `classifyL1Failure()` 严格区分 `GATEWAY_REJECTED`/`PERMISSION_DENIED`（降级 L2）与 `AUTH_EXPIRED`（停止并提示重登） |
| 6 | 离线断网进入同步页时误判认证状态 | 主框架 `onReceivedError` 之后仍会触发错误页的 `onPageFinished` | 在 `WebViewClient` 追踪 `currentMainFrameFailed`，失败页直接跳过 `onPageFinished` 并展示清晰断网提示 |
| 7 | Liquid Glass 底部导航栏拖拽滑块位移远小于手指 | ①每帧取消并零初速重启 `Animatable.animateTo()`；②`.pointerInput` 位于 `.graphicsLayer` 之后造成坐标系反馈压缩；③每帧启动 7+ 协程且缺 `ACTION_CANCEL` 恢复 | `.pointerInput` 必须位于 `.graphicsLayer` **之前**；拖拽期间用 Draw 阶段 `mutableFloatStateOf` 直接驱动 1:1 位移（严禁在 `POINTER_MOVE` 中反复重启 `animateTo`）；`try/finally` + `UNDISPATCHED` 同步衔接松手/取消弹簧 |
| 8 | 部分 GitHub 镜像（如 `ghproxy.cfd`）对 API 和 APK 都返回 HTTP 200 HTML 落地页 | 仅凭 HTTP 200 无法判断响应是否为有效 JSON 或 APK | 文本解析严格验结构；APK 下载字节 0 拦截 `text/*`/`application/json` `Content-Type` 并校验 `PK\x03\x04` 魔数，不通过立即切源 |
| 9 | 镜像共享 IP 导致 `api.github.com` 触发 HTTP 403 限流 | GitHub 未认证 API 限制 60 次/小时/IP | 遇 403/429 自动降级至同镜像 `releases.atom` XML 解析（无限流），且独立 APK 镜像绝不放入版本检测列表 |
| 10 | `OverridePayload` 在纯 JVM 单测报 Android Stub 异常 | 初版依赖 `org.json.JSONObject` | 保持领域层纯 Kotlin JSON 实现，零 `android.*` / `org.json.*` 依赖 |
| 11 | 手动切换深/浅色主题时课表卡片颜色错乱 | 局部误用 `isSystemInDarkTheme()` | 所有主题分支必须读取 `LocalIsDarkTheme.current` 与 `LocalLiquidGlassColors.current` |
| 12 | Android 模拟器 `WebResourceResponse` 模拟 302 崩溃 | Android WebView 禁止 `WebResourceResponse` 状态码处于 `300..399` | 模拟器测试用 HTTP 200 HTML `<script>window.location.replace(...)</script>` 模拟跳转 |
| 13 | Android 15 模拟器仪器测试请求 `http://127.0.0.1` 被系统拦截 | 应用默认禁止明文 HTTP 流量（`usesCleartextTraffic=false`） | 保持生产 HTTPS 强约束不放宽，测试通过抽象 `UpdateHttpTransport` 与真实 `PackageManager` 校验组合验证 |

---

## 7. 数据库结构、迁移机制及用户数据保护要求

### 7.1 Room v2 Schema（`my_campus_schedule.db`，Schema 已导出至 `app/schemas/.../1.json` & `2.json`）

| 表名 | 实体类 | 主键 / 外键（全部 `CASCADE`） | 唯一/普通索引 | 核心字段说明 |
| --- | --- | --- | --- | --- |
| `semesters` | `SemesterEntity` | PK `id` | — | `name`、`startDate`（第一周周一 ISO `YYYY-MM-DD`）、`totalWeeks`（默认 20）、`isActive` |
| `courses` | `CourseEntity` | PK `id`，FK `semesterId -> semesters.id` | `(semesterId)`、`(semesterId, name)` | `name`、`teacher`、`color`（0..11 色板索引）、`note` |
| `course_sessions` | `CourseSessionEntity` | PK `id`，FK `courseId -> courses.id` | `(courseId)`、`(dayOfWeek, startSection)` | `dayOfWeek`（1..7）、`startSection`、`endSection`、`location`、`weekMask`（64 位 `Long`）、`source`（`MANUAL`/`IMPORTED`） |
| `time_slots` | `TimeSlotEntity` | PK `id`，FK `semesterId -> semesters.id` | UNIQUE `(semesterId, sectionNumber)` | `sectionNumber`、`startTime`（`HH:mm`）、`endTime`（`HH:mm`） |
| `course_overrides` | `CourseOverrideEntity` | PK `id`，FK `targetSessionId -> course_sessions.id` | `(targetSessionId)`、UNIQUE `(targetSessionId, targetWeek)` | `targetWeek`（`null`=全周 / `Int`=单周）、`operation`（`MODIFY`/`DELETE`）、`updatedData`（JSON）、`updatedAt` |
| `calendar_event_mappings` | `CalendarEventMappingEntity` | PK `id` | UNIQUE `(sessionId, weekNumber)`、`(semesterId)` | `semesterId`、`sessionId`、`weekNumber`、`calendarId`、`systemEventId`、`fingerprint`、`updatedAt` |

### 7.2 迁移与数据保护强约束

- **禁止破坏性迁移**：`ScheduleDatabase` 严禁调用 `fallbackToDestructiveMigration()`。目前仅注册 `MIGRATION_1_2`（增量建表 `calendar_event_mappings`）。**若 V1.5.0 需要改动表结构，必须递增至 `version = 3`、编写严格非破坏性 `MIGRATION_2_3`、导出 `3.json` Schema，并在模拟器实测旧版 v2 数据覆盖升级零丢失。**
- **DataStore（`app_settings`）向后兼容**：所有新增 Key 必须提供安全默认值，绝不重命名或改变既有 Key 的数据类型（涵盖主题/玻璃模式、日历读写开关与目标 ID、智能提醒/横幅/声音/振动开关、在线更新线路偏好与 24h 双路由缓存、用户自定义开学日/作息保护标记、默认关闭的记住账号与持久化短信冷却截止时间）。
- **用户数据保护不变量**：
  - 全部导入/同步操作必须在 Room 单事务中原子提交，失败立即回滚不损毁原课表；
  - 替换导入仅替换 `source == IMPORTED` 记录，保留手工 `MANUAL` 课程，并在首次同步、学期切换、存在手工补丁或存在用户自定义开学日/作息（`userCustomizedStartDate` / `userCustomizedTimeSlots`）时主动弹出预览确认，禁止静默覆盖；
  - 日历同步仅操作 `calendar_event_mappings` 中登记的本应用事件 ID，严禁修改或删除其他应用日程。

---

## 8. 构建环境、测试方法、APK 签名及 GitHub 发布流程

### 8.1 本机独立工具链与 Shell 约束

- **工具链根目录**：`C:\Users\faker\.gemini\antigravity\scratch\android-toolchain`
  - JDK 17：`jdk17\jdk-17.0.21.1+2`
  - Android SDK 35：`sdk`（含 `platform-tools\adb.exe`、`build-tools\35.0.0\aapt2.exe` & `apksigner.bat`、`emulator\emulator.exe`）
  - MinGit：`mingit\cmd\git.exe`
  - 轻量化 AVD：`avd\campus_api35_lite.avd`（AOSP Android 15 / API 35，WHPX 硬件加速，1536 MB 内存，无 Google Play 冗余镜像）
- **Windows PowerShell 5.1 注意事项**：
  - 禁止使用 bash 风格 `&&` / `||`（用 `;` 并显式检查 `$LASTEXITCODE`）；
  - 模拟器截屏禁止使用 `adb exec-out screencap -p > x.png`（PowerShell 文本管道会损坏 PNG 二进制），必须用 `adb shell screencap -p /sdcard/x.png` + `adb pull`；
  - 使用 GitHub 插件 CLI（`C:\Users\faker\.gemini\config\plugins\github\skills\github\scripts\gh.cmd`）时，**不得在同一条命令行中混用 `git.exe` 与 `gh.cmd`**，且先阅读 `github` 技能并调用 `list_plugin_accounts`。

### 8.2 常用构建、测试与验证命令

```powershell
# 1. 初始化环境变量
$proj = 'C:\Users\faker\.gemini\antigravity\scratch\my-campus-schedule'
$tc   = 'C:\Users\faker\.gemini\antigravity\scratch\android-toolchain'
$env:JAVA_HOME = "$tc\jdk17\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "$tc\sdk"
$env:ANDROID_SDK_ROOT = "$tc\sdk"
$env:ANDROID_AVD_HOME = "$tc\avd"
$env:Path = "$env:JAVA_HOME\bin;$tc\sdk\platform-tools;$env:Path"
Set-Location $proj

# 2. 运行全部 64 项 JVM 单元测试（可选传入外部只读双份 Excel 样本路径，不入库不打包）
.\gradlew.bat testDebugUnitTest --no-daemon
# 如需携带真实样本（路径按实际上传位置传入）：
# .\gradlew.bat testDebugUnitTest "-DoriginalExcelPath=<原表.xlsx>" "-DmodifiedExcelPath=<修改版.xlsx>" --no-daemon

# 3. 静态检查与 Release APK 构建（R8 + 资源裁剪）
.\gradlew.bat lintVitalRelease assembleRelease --no-daemon

# 4. 启动轻量化 Android 15 模拟器（后台常驻）并运行全部 26 项仪器化测试
& "$tc\sdk\emulator\emulator.exe" -avd campus_api35_lite -no-window -no-audio -no-boot-anim -no-snapshot-save -gpu swiftshader_indirect -memory 1536 -cores 4
.\gradlew.bat connectedDebugAndroidTest --no-daemon

# 5. 审计 APK 包信息、权限与数字签名指纹
& "$tc\sdk\build-tools\35.0.0\aapt2.exe" dump badging app\build\outputs\apk\release\app-release.apk
& "$tc\sdk\build-tools\35.0.0\apksigner.bat" verify --print-certs --verbose app\build\outputs\apk\release\app-release.apk
```

### 8.3 APK 签名兼容性红线与 GitHub 发布规范

- **签名一致性红线**：当前 `app/build.gradle.kts` 的 `release` 构建类型绑定了本机 `signingConfigs.getByName("debug")`（证书 SHA-256 为 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`），V1.0.0 至 V1.4.1 所有已发布 APK 均使用同一签名。**后续版本若希望支持旧版在线更新自动校验通过及无损覆盖安装，必须保持完全相同的签名证书，绝不可随意更换**（若未来决定切换独立 Release Keystore，须提前告知用户该版本需要卸载重装且会清空本地数据）。
- **标准发布流程**：
  1. 从最新 `master` 创建独立特性分支（如 `feat/v1.5.0-...`）；
  2. 递增 `versionCode`（`12`）与 `versionName`（`"1.5.0"`）；
  3. 跑通全量 JVM 单测 + Android 15 模拟器仪器化测试 + `lintVitalRelease` + 同签名 `V1.4.1 → V1.5.0` 覆盖安装验收 + 隐私扫描（`GitPrivacyBadCount=0`、`HasOverlayPerm=False`）；
  4. 更新 `README.md`、`docs/DEVELOPMENT.md`、`docs/TEST_REPORT.md`；
  5. 合并 `master`、创建附注标签 `v1.5.0`、`git push origin master <branch> v1.5.0`；
  6. 在独立命令中使用 `gh.cmd release create v1.5.0 <apk> -R djjd7512-debug/my-campus-schedule --title "..." --notes-file <notes> --latest` 发布（Release 说明中务必附带 `SHA-256: <64位小写十六进制>` 以兼容 `releases.atom` 解析），随后抽检公开 API 与镜像下载 SHA-256。

---

## 9. 当前已知缺陷、技术债务及尚未完成的真机验证项目

### 9.1 已知限制与技术债务

1. **签名配置现状**：`release` 沿用本地 debug keystore 以维持历史覆盖升级兼容，非正式长期托管 Release Keystore（切勿提交任何 `.jks`/`.keystore` 文件至 Git）。
2. **`JwxtSyncScreen.kt` 文件体量偏大**：承载了 WebView 宿主、V1.4.0 原生认证面板切换、L1/L2 状态机调度与诊断抽屉，后续若继续扩展同步逻辑建议拆分子组件或抽离控制器类，但切忌破坏现有 `@JavascriptInterface` 绑定与 ProGuard 规则。
3. **在线更新镜像边缘缓存与时效**：实测部分第三方镜像（如 `gh-proxy.com`）对 GitHub Releases API 存在数分钟级短时边缘缓存；且第三方公开镜像长期稳定性不可控，后续需定期复测注册表中的可用节点。
4. **开发宿主机代理局限**：宿主机配置了本地代理，无法在本地严格模拟纯中国大陆无代理校园网/移动网络，镜像直连表现以真机为准。
5. **V1.4.0 原生短信认证接口实网状态未定**：`/backstage/auth/verificationCode/sendCode` 与 `phone_msg###` 表单格式源于对既有 APK 的静态分析，开发期严守合规未向学校服务器发起未授权探测，真实线上兼容性与滑块触发策略尚未经实网验证。
6. **暂未实现的可选扩展能力**：ICS 日历导出、本地加密备份/恢复、多学期切换管理界面、课程表图片/分享卡片导出等（按需纳入 V1.5.0+ 规划）。

### 9.2 尚未完成的真机验收项目（严禁在未实测前标记为通过）

- [ ] **V1.4.0 原生短信认证实网验收**：真实手机使用本人 12 位学号 / 11 位手机号验证 `sendCode` 收码、频控、滑块 `TAC` 原地切回 WebView、以及提交后经 `zts.ccsut.cn` 自动衔接 `tls.ccsut.cn` L1 同步闭环。
- [ ] **V1.4.0 → V1.4.1 真机在线更新与无代理多源线路验收**：关闭代理在手机流量/校园网下测试旧版检测到 `v1.4.1` 并覆盖升级，以及在 V1.4.1 设置页测试「自动选择 / EdgeOne 镜像 / gh-proxy.com / 官方直连」的国内无代理实际连通率与速度。
- [ ] **真机高刷屏（90/120Hz）底部液态玻璃导航栏 1:1 拖拽验收**：核验慢速拖动 1:1 跟手度、快速反向拖动、边界弹性阻尼、系统边缘返回手势触发 `ACTION_CANCEL` 后的回弹恢复，以及浅/深色玻璃观感。
- [ ] **国产 ROM（ColorOS / HyperOS / MIUI / HarmonyOS）后台保活与顶部横幅验收**：核验长期定时课前/次日提醒可靠性、横幅系统开关默认行为，以及真机桌面小组件跨日 `00:05` 自动刷新。

---

## 10. 必须保留的设计风格、交互体验及隐私安全要求

### 10.1 视觉与交互体验红线

- **原创 Liquid Glass 设计语言**：
  - 深色模式保持**纯粹深黑/中性炭灰背景 + 半透明中性烟灰玻璃**；浅色模式保持**柔和珍珠白背景 + 通透乳白玻璃**；禁止退化为厚重纯色默认 Material 3 外观，减少扎眼纯色高亮块；
  - API 31+ 保持实时背景模糊（课程颜色柔和透出玻璃），同时保留三档性能降级（`AUTO` / `FULL` / `LIGHT`）；
  - 课表卡片保持 12 套低饱和度柔和色板，文字清晰可读、无遮挡裁切；周课表为默认首页，无开屏广告、冗余首页或无关营销装饰；
  - 悬浮式液态玻璃底部导航栏必须保持 **1:1 实时跟手拖动 + 仅边界橡皮筋阻尼 + 松手自然弹簧吸附 + 点击切换 + 取消回弹**，不得退化为普通 Tab 栏或重新引入中段弹簧滞后；
  - 尊重 Android 系统边缘返回手势、状态栏/导航栏安全边距（`navigationBarsPadding()`）与无障碍语义（`Role.Tab` / `contentDescription`）。

### 10.2 隐私、合规与安全红线

- **离线优先与零外部上报**：日常课表、日程、农历节气、人文关怀文案全本地运行，绝不上传用户课表/个人日程至第三方服务器，不接入广告、埋点统计或外部大模型 API。
- **凭据零留存与合法认证边界**：
  - 绝不保存明文密码与短信验证码；「记住账号」默认关闭、仅存学号/手机号、取消即立即清空；
  - 绝不绕过学校统一身份认证、滑块/图形验证码、aTrust 网关或 HTTPS 证书校验（严禁在 `onReceivedSslError` 中调用 `handler.proceed()`）；
  - 绝不伪造非公开网关协议，绝不对学校服务器进行高频探测或批量发码；
  - 所有脱敏诊断日志必须经过 `SyncDiagnosticLog` 脱敏，严禁打印账号、手机号、学号、`xhid`、密码、验证码、Cookie、Token、CAS `ticket` / `execution`；
  - 严禁向任何 GitHub 更新镜像发送教务账号、Cookie、Token 或个人标识信息，在线更新始终以**本机已安装数字签名一致性**为最终安装信任锚；
  - 严禁申请 `SYSTEM_ALERT_WINDOW` 悬浮窗权限或全盘文件存储权限；
  - 严禁将个人课表 `.xlsx`/`.xls`、真实账号/日志、私钥或签名文件提交至 Git 仓库或打包进 APK。


---

## 11. V1.5.0 完整开发与发布记录（差异同步、本地数据保护与独立多学期管理）

> **当前版本**：`versionName = "1.5.0"` / `versionCode = 12`（Room 数据库非破坏性升级至 `v3`，导出 `3.json`，注册 `MIGRATION_1_2` 与 `MIGRATION_2_3`）。
> **签名证书**：沿用历史统一证书 SHA-256 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`。
> **V1.5.0 Release APK**：`my-campus-schedule-v1.5.0-release.apk`（`2,165,707` Bytes / `2.07 MB`，SHA-256 `116ffbd75c4b140ceb8515eabc3514ec6339c2499ee6104c23cfe288937e0770`）。

### 11.1 已完成内容（第一阶段 + 第二阶段）

1. **结构化差异同步引擎（`ScheduleDiffEngine.kt` & `ScheduleFieldNormalizer`）**：
   - 精准识别 `UNCHANGED`、`LOCATION_CHANGED`、`TEACHER_CHANGED`、`TIME_CHANGED`、`WEEKS_CHANGED`、`MULTI_FIELD_UPDATED`、`SPLIT`（1→N 拆分）、`MERGED`（N→1 合并）、`ADDED`、`REMOVED`；
   - 未发生变化排课严格保留原有 `CourseSessionEntity.id` 与 `CourseEntity.id`（零写盘），保证重复同步 100% 幂等，且兼容 `calendar_event_mappings` 与 `course_overrides`；
   - 统一 JSON（`parseSdpkkbListJson`）与 Excel（`CcsutScheduleExcelParser`）文本归一化（`ScheduleFieldNormalizer`），消除空格、全半角括号差异导致的跨渠道重复课程；
   - 对同课程多节次歧义移动拒绝强行合并，安全降级为 `REMOVED + ADDED`；同步修复 `WeekMaskUtils` 对异常超范围周次（`99-120周`）的正则截断缺陷。
2. **本地数据保护、完整性守卫与冲突机制**：
   - 移除 `REPLACE_IMPORTED_KEEP_MANUAL` 中的全量 `deleteImportedSessionsForSemester`，改用 Room 单事务差异更新，彻底根治替换同步级联删除 `CourseOverrideEntity` 的问题，并严格隔离 `MANUAL` 与 `IMPORTED` 课程的 `CourseEntity` 所有权；
   - 摒弃单一 50% 阈值，综合检测空结果、解析告警、`>= 25%` 或 `>= 3` 条移除、独立课程缺失、活跃星期整天消失、最大周次骤降与校历周次连续性；即使仅缺失 1–2 条课程（`REQUIRES_REMOVAL_CONFIRMATION`），亦禁止自动破坏性删除并要求人工确认；
   - 官方变更与本地调课冲突提供 `ConflictResolutionPolicy`；官方取消课程但存在本地修改时，引入 `RemovedCourseConflictPolicy`（默认 `UNDECIDED` 拒绝静默转为仍触发提醒的手动课程，由用户显式选择 `ACCEPT_CANCELLATION` 或 `KEEP_AS_MANUAL`）；
   - 修复删除全部周次后单周修改残留问题。
3. **独立多学期架构与全模块联动（Room v3 非破坏性迁移）**：
   - `SemesterEntity` 新增 `semesterCode`、`userCustomizedStartDate`、`userCustomizedTimeSlots` 与 `isCurrentForReminder`，通过 `MIGRATION_2_3` 无损升级并在启动时一次性桥接旧版全局自定义保护标记；
   - `JwxtApiSyncScripts` 默认优先获取教务服务端官方 `xnxq`；同步新学期自动新建独立学期（含空新学期支持），绝不覆盖或混入旧学期；
   - 周课表顶部与设置页新增液态玻璃多学期切换与管理入口，明确区分「正在查看学期」与「当前提醒学期」，确保浏览历史学期不触发过期提醒，切换学期不误删历史系统日历事件或个人日程。

### 11.2 全量测试与构建结果

- **JVM 单元测试**：**71 项通过，0 失败，3 项跳过**（`RealExcelSampleVerificationTest` 因本机工作区未留存个人真实 `.xlsx` 文件按 `Assume` 跳过，已如实记录）。
- **Android 15 模拟器仪器化测试**：**36/36 全部通过**（含真实磁盘 V1.4.1 Room v2 脱敏库副本 → Room v3 非破坏性迁移验证、多学期隔离、冲突策略、事务回滚与全量历史回归）。
- **覆盖升级与安全审计**：真实 `v1.4.1 (vc=11)` → `v1.5.0 (vc=12)` 同签名覆盖安装通过（`UpgradeFatalCount=0`），`lintVitalRelease` 0 错误，`PrivacyBadCount=0`，`GitPrivacyBadCount=0`，`HasOverlayPerm=False`。

### 11.3 待真机验收与后续版本规划（V1.6.0+）

- **待真机验收**：真实校园网/流量下 V1.4.0 原生短信登录、V1.4.1/V1.5.0 无代理在线更新、以及 V1.5.0 真实多学期线上同步闭环。
- **留待后续版本（本版本未提前开发）**：跨周调课操作 UI、批量调课、快照撤销、调课通知、课程信息扩展及 ICS 日历导出。


---

## 12. V1.5.1 稳定性修复、节日氛围体验系统与发布记录

> **当前版本**：`versionName = "1.5.1"` / `versionCode = 13`（Room 数据库保持 `v3`，完全非破坏性兼容 `MIGRATION_1_2` 与 `MIGRATION_2_3`）。
> **签名证书**：沿用历史统一证书 SHA-256 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`。
> **V1.5.1 Release APK**：`my-campus-schedule-v1.5.1-release.apk`（`2,182,087` Bytes / `2.08 MB`，SHA-256 `18cf17f3a5bd4b1a58a2cc7ab6e1db01898e0ef79acf34d1ea29aea03b9f5864`）。

### 12.1 已完成内容

1. **课表稳定性与系统安全加固**：
   - 修复排课拆分（1→N）、合并（N→1）与单双周变更时本地 `ALL_WEEKS` / `SINGLE_WEEK` 调课丢失、幽灵周或遮盖新官方周次的问题（`ScheduleRepository.kt`）；
   - 新增实际教学周次级完整性检测（`ScheduleDiffEngine.kt`），并完成同步逻辑简化评估（详见 `docs/DEVELOPMENT.md` 第 16.1 节）；
   - 修复 `SystemCalendarManager` 写入/更新/删除失败静默报成功的问题，并统一为日历同步、提醒调度与小组件刷新加互斥锁；
   - 修复同时上课冲突课程提醒遗漏与临近上课调课提醒遗漏（`ReminderSchedulePlanner.kt`、`ReminderReceiver.kt`、`ReminderNotificationHelper.kt`）；
   - 加固 WebView 来源与导航白名单守卫（`JwxtOnlineImportConfig.kt`、`JwxtSyncScreen.kt`）及 `.xlsx`/`.xls` ZIP 炸弹/路径穿越/XXE/行列安全上限（`XlsxWorkbookReader.kt`、`XlsWorkbookReader.kt`）。
2. **原创本地轻量节日氛围系统**：
   - 新增纯 Kotlin `FestivalAmbianceResolver.kt`（复用 `ChineseLunarCalendar` 与 `FestivalCatalog`，绝不影响排课或放假判断）与非交互式矢量 `FestivalAmbianceOverlay.kt`；
   - 覆盖春节、元宵、端午、中秋、七夕、元旦、圣诞（轻柔飘雪/圣诞树/松枝/暖色灯串）、冬至、国庆 9 大节日及国家公祭日（12 月 13 日局部低饱和度黑白 + 庄重文案、绝不强制整应用变黑白）与清明等庄重纪念日；
   - 完整深/浅色适配、离屏暂停动画、省电降级，设置页新增总开关、动效开关与节日效果预览。
3. **设置页「关于应用」与开源入口**：
   - 展示版本/Build、开源与隐私说明（无个人数据收集服务器，登录经学校官方系统完成），并直链源码仓库、Issues 与历史 Releases。

### 12.2 测试结果与真机验收状态同步

- **自动化验收**：JVM 单测 **77 passed / 0 failed / 3 skipped**（`RealExcelSampleVerificationTest` 无本机个人样本跳过）；Android 15 模拟器仪器测试 **38/38 passed**；`v1.5.0 → v1.5.1` 同签名覆盖安装及深浅色启动 **`UpgradeFatalCount=0`**；`lintVitalRelease` 0 错误；`GitPrivacyBadFiles=0`、`SourceSecretHits=0`、`HasOverlayPerm=False`。
- **已保留的 2026-12-30 真机验收记录（`README.md` `be5ef33`/`1aeca03`）**：V1.5.0 更新安装、本人及另一名同学真机账号登录同步、原生短信认证、无代理镜像更新、V1.4.1 导航栏跟手拖动均已由真机验证通过。
- **待真机验证事项**：V1.5.0 → V1.5.1 真机在线更新与覆盖升级、真机深/浅色节日氛围预览观感、多学期真实跨学期同步及复杂官方拆并调课实测。
