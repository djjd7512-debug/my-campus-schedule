# 开发与架构说明（DEVELOPMENT.md）

## 1. 架构总览

「我的课表」采用**单模块、分包清晰、轻量化 MVVM** 架构，严格分离数据层、领域层与界面层：

```text
Compose UI (Screen)
   │ 订阅 StateFlow / 派发用户意图
   ▼
ViewModel (AndroidViewModel + viewModelScope)
   │ 调用 UseCase 与 Repository
   ▼
Domain UseCases (纯 Kotlin 逻辑，零 Android 依赖，可完整 JVM 单测)
   ├── WeekCalculator              # 开学日期对齐周一、当前周计算、每周 7 天日期生成
   ├── ResolveWeekScheduleUseCase  # 叠加 CourseOverride 补丁、周次过滤、冲突分列算法
   └── ResolveTodayScheduleUseCase # 结合作息时间判定已结束/进行中/下一节/未开始
   │
   ▼
Data Layer
   ├── ScheduleRepository          # Room 事务编排、非破坏性编辑、导入去重与原子提交
   ├── ScheduleDatabase (Room)     # SQLite 持久化（含外键级联与索引）
   ├── AppPreferences (DataStore)  # 主题模式与显示偏好
   └── Importer                    # XlsxWorkbookReader / XlsWorkbookReader / CcsutScheduleExcelParser
```

桌面小组件（`NextCourseWidgetProvider`、`TodayCoursesWidgetProvider`）直接通过 `ScheduleApplication.repository` 读取同一 Room 数据库，并复用 `ResolveTodayScheduleUseCase`，确保小组件与主应用数据强一致、无重复快照漂移。

---

## 2. 数据库模型设计（Room v2，含 `MIGRATION_1_2` 非破坏性升级）

数据库文件：`my_campus_schedule.db`，包含 6 张核心表（均启用外键级联删除 `ON DELETE CASCADE` 与必要索引，并导出 `1.json` / `2.json` schema 至 `app/schemas/`，禁止使用破坏性重建迁移）：

| 实体 | 表名 | 关键字段与设计说明 |
| --- | --- | --- |
| `SemesterEntity` | `semesters` | `id`, `name`, `startDate`（第一周周一 ISO 日期）, `totalWeeks`, `isActive` |
| `CourseEntity` | `courses` | `id`, `semesterId` (FK), `name`, `teacher`, `color` (0..11 色板索引), `note` |
| `CourseSessionEntity` | `course_sessions` | `id`, `courseId` (FK), `dayOfWeek` (1..7), `startSection`, `endSection`, `location`, `weekMask` (`Long` 位掩码), `source` (`IMPORTED` / `MANUAL`) |
| `TimeSlotEntity` | `time_slots` | `id`, `semesterId` (FK), `sectionNumber` (唯一索引), `startTime`, `endTime` |
| `CourseOverrideEntity` | `course_overrides` | `id`, `targetSessionId` (FK), `targetWeek` (`Int?`, 唯一索引), `operation` (`MODIFY` / `DELETE`), `updatedData` (JSON 差量), `updatedAt` |
| `CalendarEventMappingEntity` | `calendar_event_mappings` | `occurrenceKey` (PK：`semesterId:sessionId:yyyy-MM-dd`), `semesterId` (FK), `sessionId`, `occurrenceDate`, `calendarId`, `systemEventId`, `contentHash`, `updatedAt`（V1.2 新增，由 `MIGRATION_1_2` 创建） |

### 2.1 周次位掩码（`weekMask: Long`）

- 第 `w` 周（`1 <= w <= 60`）映射到第 `w - 1` 比特位（`1L shl (w - 1)`）。
- 相比只存储 `startWeek..endWeek`，位掩码天然以 $O(1)$ 复杂度支持单周、双周、不连续多段（如 `6,10-16周`、`7-15,17-18周`）以及单周精准增删。
- `WeekMaskUtils.parseExpression()` 支持中文/英文括号、顿号/逗号/分号、多种连字符（`-`、`~`、`至`、`—`）以及 `(单)` / `单周` / `(双)` / `双周` 修饰。

### 2.2 导入数据与个人编辑分离机制

- **手动课程（`MANUAL`）**：修改「全部适用周次」直接更新 `courses` / `course_sessions`；修改「仅本周」写入 `targetWeek = W` 的 `CourseOverrideEntity`；删除「仅本周」直接从 `weekMask` 清除第 `W` 位。
- **导入课程（`IMPORTED`）**：无论修改/删除「仅本周」还是「全部适用周次」，均写入 `CourseOverrideEntity`，不破坏原始导入记录，并支持详情页一键「还原」为导入原值。
- **重复导入保护**：以 `name|teacher|location|dayOfWeek|startSection|endSection|weekMask` 构建语义指纹，在「增量合并」模式下自动跳过重复排课；在「替换历史导入」模式下仅清理 `source = 'IMPORTED'` 的排课，保留全部 `MANUAL` 课程。

---

## 3. Excel 课表解析器设计

### 3.1 技术选型与兼容性考量

| 格式 | 解析实现 | 选择理由 |
| --- | --- | --- |
| `.xlsx`（OOXML） | 自研纯 Kotlin `XlsxWorkbookReader`（基于 JDK `ZipInputStream` + `DocumentBuilderFactory`） | 相比 `poi-ooxml` 节省约 15–20 MB APK 体积，无 AWT/StAX 兼容隐患，同时支持 `inlineStr`（含富文本 `<r><t>`）、`sharedStrings.xml`、`mergeCells` 及防 XXE 配置 |
| `.xls`（BIFF8） | `net.sourceforge.jexcelapi:jxl:2.6.12`（通过 `XlsWorkbookReader` 封装） | 纯 Java 轻量依赖（约 725 KB），支持 `GBK` 中文编码与合并单元格读取 |

`ScheduleImporter.parseStream()` 优先通过文件魔数（ZIP `50 4B` / OLE2 `D0 CF 11 E0`）判断格式，再回退文件扩展名，避免系统文件选择器重命名导致的误判。

### 3.2 长沙工业学院课表格式适配要点

根据真实教务系统导出样本（工作表 `xskb`）的特征，`CcsutScheduleExcelParser` 实现了通用规则：

1. **动态定位表头**：不硬编码固定行号，自动在前 15 行搜索包含至少 3 个星期名称（`星期一`~`星期日` / `周一`~`周日`）的表头行及 `节次` 列；同时从上方标题行提取学期名（如 `2026-2027学年第1学期`）。
2. **备注行识别**：当节次列出现「备注 / 说明」时，提取为 `sheetRemark` 在导入预览中展示，不作为课程行解析。
3. **单格多课程锚点解析**：真实导出中同一单元格内多门课程通过换行组织，且课程名与 `教师【周次】` 之间也存在空行，不能简单按 `\n\n` 拆分。解析器以 `教师【周次】`（兼容 `[...]` / `(...)` 及内嵌 `(单)`/`(双)`）作为结构锚点，结合相邻锚点之间的行数精准切分「课程名 / 教师 / 周次 / 教室」，并支持缺失教室或独立周次行的降级解析。
4. **连堂节次合并**：既处理垂直合并单元格（`MergedRegion` 跨行区间），也自动合并教务系统在相邻节次行（如第 1 节与第 2 节）重复写入的相同课程记录，统一生成 `startSection..endSection`。

---

## 4. 节次冲突处理算法

`ResolveWeekScheduleUseCase.assignConflictLanes()` 按天对课程排布进行区间连通分量划分，并对每个冲突簇执行贪心区间图着色：
- 无冲突课程：`conflictIndex = 0, conflictCount = 1`（占满整列宽）；
- 冲突/部分重叠课程（例如第 3-4 节与第 4-5 节重叠，或同周同时段两门课）：自动按 `conflictCount` 等分列宽并排展示，卡片显示冲突边框与「冲突」标签，点击详情页可一键切换查看该时段全部冲突课程。

---

## 5. 后续扩展指南（V1.1+）

当前架构已为后续演进预留清晰接口：
- **多学期切换**：`semesters` 表与 `ScheduleDao` 已支持多学期记录，后续仅需在设置页增加学期管理列表。
- **课前提醒与通知**：可基于 `ResolveTodayScheduleUseCase` 结合 `AlarmManager` + `BroadcastReceiver` 增加课前/早八提醒，无需修改核心表结构。
- **ICS 日历导出**：可直接遍历当前学期已解析的 `ScheduledCourseItem` 生成 RFC 5545 `VCALENDAR`。
- **教务系统合法导入扩展**：可作为新的 `ScheduleImportSource` 实现接入 `ImportPreviewResult` 预览与 `ScheduleRepository.commitImport()` 事务流程，保持核心 UI 与数据库层零侵入。

---

## 6. 教务系统全自动课表同步架构（V1.1.2）

在线同步严格限定为**用户主动完成官方身份认证 + 认证后同源自动导航与官方 Excel 导出接管**，绝不绕过认证或验证码，绝不接触账号密码与 Cookie：

1. **认证隔离（`JwxtSyncScreen.kt`）**：在 `auth.ccsut.cn` 与 `zts.ccsut.cn` 阶段保持原生 WebView 完全可见、零脚本注入；主窗口与 `onCreateWindow` 弹窗均强制拒绝 HTTPS 证书错误（`handler.cancel()`）。
2. **严格会话核验（`JwxtSyncStateMachine.kt`）**：离开登录页后不直接假定登录成功，必须通过同源 `GET /admin/api/getXlzc` 返回 JSON `ret === 0` 确认有效会话；若本地 WebView 会话仍有效则免重登直接同步。
3. **事件驱动 DOM / 同源 `iframe` 自动化（`JwxtAutoSyncScripts.kt`）**：
   - **定位「我的课表」**：使用 `MutationObserver` + 递归同源 `iframe` 遍历定位「我的课表」入口，无匹配时回退至官方 `/admin/pkgl/xskb/queryKbForXsd`；禁止固定屏幕坐标点击。
   - **就绪等待**：监听加载遮罩消失、学期选择器、课表网格与「打印」/导出控件均就绪后推进，不依赖盲目固定延迟。
   - **「打印」→ Excel 两阶段导出**：优先触发显式官方 Excel 导出或点击「打印」，再通过 `MutationObserver` + 新建 `iframe` `load` 监听识别下拉菜单、Layui/Bootstrap 弹窗、格式单选框或独立打印预览子页中的 Excel 导出项（自动排除 PDF/图片/取消按钮），由既有 `DownloadListener`（含弹窗 `tempWebView`）接管并交由 V1.0 `ScheduleImporter` 解析，临时文件 `finally` 强制清理。
4. **安全提交与冲突保护**：`JwxtSyncStateMachine.evaluateSyncConfirmation()` 对**首次导入、学期变更（含中英文格式归一比对）、本地编辑覆盖记录、手动课程时间重叠、解析告警及数据完整性异常（空表或课程数锐减超 50%）**强制要求进入预览页人工确认；常规无冲突同步在 Room 事务内原子更新、刷新桌面小组件并自动关闭 WebView 展示更新摘要；任意自动化异常均安全降级至手动辅助模式或本地 Excel 导入，永不破坏已有课表。
5. **润乾报表（Raqsoft）弹窗自动导出（V1.1.4–V1.1.5）**：在打开 Layui「打印报表页面」`/report/raqsoft/` 后等待课表渲染，自动定位无文字绿色 Excel 图标（`report1_saveAsExcel`），并在弹出的 EasyUI「导出Excel设置」弹窗中纯 DOM 切换 `xlsx` + `不分页` + 取消「是否导出公式」并点击「确定」，点击确认后才启动 12 秒下载超时保护。

---

## 7. V1.2 智慧日程、系统日历与人文关怀架构

### 7.1 系统日历双向联动（`data/calendar/`）

- **读取与全天时区校正（`SystemCalendarManager.queryEventsForDate`）**：查询 `CalendarContract.Instances` 时向前后各扩展 1 天窗口，并对 `allDay == 1` 事件统一按 `ZoneOffset.UTC` 午夜界线换算本地公历日期，避免 UTC+8 时区下全天事件跨日漂移；同时过滤掉 `calendar_event_mappings` 中本应用写入的事件及携带 `APP_EVENT_MARKER` 的事件，防止重复回显。
- **实时变更感知**：`TodayViewModel` 在授权且开启读取时于 `CalendarContract.Events.CONTENT_URI` 注册 `ContentObserver`，外部日历变更后自动刷新统一日程。
- **幂等写入与非破坏性隔离（`CourseCalendarSyncPlanner`）**：将学期内所有有效课程展开为单次出现记录并计算 `contentHash`，通过 diff 算法仅执行必要的 `INSERT / UPDATE / DELETE / MIGRATE_TARGET` 操作。写入优先在 `ACCOUNT_TYPE_LOCAL` 下创建独立「我的课表」本地日历；用户选择云同步账户日历时在 UI 明确提示账户同步风险；清除或同步过程**仅操作映射表记录的 `systemEventId`**，绝不触碰其他应用创建的日程。

### 7.2 文化日历与本地人文关怀引擎（`domain/calendar/`、`domain/care/`）

- **`ChineseLunarCalendar`**：内置 1900–2100 年农历大小月及闰月位表，支持公历↔农历精确互转（含闰月、除夕动态判断）与基于太阳黄经近似算法的二十四节气计算，支持未来多学年无硬编码持续运行。
- **`FestivalCatalog`**：整合公历/农历中国传统节日、法定节日、重要纪念日、6 个国际常用节日与 24 节气，并与系统日历中可访问的节日/放假调休订阅去重合并；明确区分**节日日期、`休`（已确认放假）与 `班/补班`（调休上班）**。
- **`CareMessageEngine`**：纯本地多套模板 + 按日期/场景确定性轮换（避免每日机械重复，零外部大模型 API），覆盖 13 类大学生活场景；对庄重纪念日（`isSolemn = true`，如国家公祭日、烈士纪念日、九一八事变纪念日、清明节、中元节）强制启用严肃、尊重文案并关闭娱乐化点缀；次日提醒严格以解析后的真实课程与调课/补课记录为准，永不仅凭周末或节日宣称放假。

### 7.3 后台提醒调度与可靠性（`reminder/`）

- **混合调度策略**：时间敏感提醒（课前、次日 21:30、个人定时日程、早间节日/节气合并问候、当日最后一节课结束）通过 `AlarmManager`（具备 `SCHEDULE_EXACT_ALARM` 时使用 `setExactAndAllowWhileIdle`，未授权时安全降级为 `setAndAllowWhileIdle`）；配合 `WorkManager`（`ReminderSyncWorker`，6 小时间隔周期对账）兜底，无常驻前台服务。
- **触发时动态核验与防骚扰**：`ReminderReceiver` 触发时重新查询当前 Room 课表与系统日历（课程取消/调课后自动跳过过期提醒），通过 `ReminderSchedulePlanner` 执行勿扰时间段检查、同一事件去重及超过 45 分钟的过期通知拦截；并监听 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED`、`DATE_CHANGED`、`TIME_CHANGED`、`TIMEZONE_CHANGED` 与精确闹钟权限变更广播自动重建提醒队列。
- **全链路联动**：在 `ScheduleApplication` 启动、`WeekScheduleViewModel` 增删改课及 `ImportViewModel` 导入提交后，统一刷新桌面小组件、重排提醒并在开启自动同步时异步同步系统日历。

---

## 8. V1.2.1 顶部横幅通知、GitHub 在线更新与首次登录同步加固

### 8.1 P0 首次登录后自动同步容错（`JwxtSyncStateMachine.kt`、`JwxtSyncScreen.kt`、`ImportViewModel.kt`）

- **根因定位**：旧版在首次完成统一身份认证后存在 4 类时序隐患：① 离开 `auth.ccsut.cn` 后停留在 `zts.ccsut.cn/portal/...` 网关页未继续跳转；② 抵达 `tls.ccsut.cn` 瞬间会话 Cookie 尚未落定导致首次 `getXlzc` 返回 401，状态机无重试直接跳回融合门户；③ 重定向打断在途 `fetch('/admin/api/getXlzc')` 时 `sessionProbeInFlight` 布尔锁永不复位；④ 未在 `DownloadListener` / `ImportViewModel` 施加单飞去重锁。
- **修复设计**：
  - 引入单调递增 `activeProbeToken` 与 5 秒看门狗取代不可复位的布尔锁；每次离开登录页/抵达门户/教务页主动调用 `CookieManager.getInstance().flush()`。
  - 纯 Kotlin 策略 `JwxtSyncStateMachine.evaluatePostAuthProbeFailure()` 对认证后未就绪会话执行最多 4 次阶梯重试（`600ms / 1200ms / 1800ms / 2500ms`）并在适当时机单次重载 `JWXT_ADMIN_URL`；针对认证后停留在 `zts.ccsut.cn/portal/...` 与 `tls.ccsut.cn/admin/caslogin` 分别增加受控接续跳转。
  - 全链路受 `MAX_AUTO_REDIRECT_BUDGET = 6` 防死循环预算约束；失败时降级至手动辅助模式且**不清除已有合法 Cookie**。
  - 通过 `shouldAcceptDownloadTrigger`（10 秒同指纹防重窗口）与 `ImportViewModel` 的 `AtomicBoolean` 单飞锁杜绝重复下载与重复入库。

### 8.2 类微信顶部横幅通知与旧渠道无缝升级（`ReminderNotificationHelper.kt`）

- Android 8+ 通知渠道一旦创建其重要级/声音/振动即不可变更。V1.2.1 采用版本化配置编码渠道 ID（`v2_<category>_b{0|1}_s{0|1}_v{0|1}`），在启动、同步及设置变更时自动删除 V1.2.0 遗留渠道（`channel_*`）与过期的历史档位渠道，系统通知设置始终仅保留 5 个整洁渠道（课前提醒、明日安排与人文关怀、个人日程提醒、节日与节气祝福、应用版本更新）。
- 开启横幅时配置 `NotificationManager.IMPORTANCE_HIGH` + `PRIORITY_HIGH` + `VISIBILITY_PUBLIC` + 声音/双脉冲振动独立控制；关闭横幅时自动回落至 `IMPORTANCE_DEFAULT`；绝不申请 `SYSTEM_ALERT_WINDOW` 悬浮窗权限。

### 8.3 公开 GitHub Releases 在线更新与 APK 安全校验（`data/update/`、`ui/update/`）

- **零 Token 公开检查**：`GitHubReleaseParser` 纯 Kotlin 解析 `releases/latest` 及 `releases?per_page=10`，严格过滤 `draft`、`prerelease` 与非稳定语义版本，支持跳过版本（手动检查自动忽略跳过标记）。
- **周期调度与网络感知**：启动延迟 1.5s 异步检查 + `WorkManager` 每 6 小时周期任务（`NetworkType.CONNECTED`），结合 `ConnectivityManager` 区分 Wi-Fi/不计费网络执行「仅在 Wi-Fi 下自动下载」。
- **五重安全校验（`ApkVerifier`）**：下载至 `cacheDir/updates/*.tmp` 并在原子重命名与唤起 `FileProvider` 安装前强制校验：① 非空与字节大小一致；② ZIP/APK 结构含 `AndroidManifest.xml` 与 `classes*.dex`；③ SHA-256 摘要与 GitHub 资产 `digest` 一致；④ `packageName == context.packageName` 且 `longVersionCode` 严格递增；⑤ APK 签名证书 SHA-256 与当前已安装应用完全一致，保证覆盖安装不丢课表、Room 数据库、日历映射及 DataStore 设置。安装动作始终交由系统安装器由用户显式确认。

---

## 12. V1.3.0 认证与同步解耦、L1 JSON 优先及校历作息自动同步架构

### 12.1 认证层与数据同步层解耦（L1 / L2 / L3 三级容错）

V1.3.0 将既有「官方 WebView 身份认证」与「课表数据获取」解耦，在完整保留 V1.2.1 身份认证流程、P0 首次登录恢复（Cookie flush、单调 `probeToken` + 5 秒看门狗、受控阶梯重试、网关门户自动接续与重定向预算）的前提下，建立三级容错管道：

1. **L1 主通道（`JwxtApiSyncScripts.buildL1JsonSyncScript` + `SyncStage.SYNCING_JSON_API`）**：
   - 仅在 `getXlzc` 返回 `ret == 0` 且 Kotlin 侧与 JS 侧双重校验 `window.location.origin === "https://tls.ccsut.cn"` 后执行；
   - 请求目标严格限定于白名单相对路径集合（`JwxtSyncStateMachine.ALLOWED_L1_RELATIVE_PATHS`）：优先请求修复后的 `/admin/xsd/pkgl/xskb/queryKbForXsd`（仅 HTTP 404 时兼容回退 `/admin/pkgl/xskb/queryKbForXsd`），随后通过 `Promise.all` 并发请求 `/admin/api/getZclistByXnxq` 与 `/admin/xsd/pkgl/xskb/sdpkkbList`（含 404 兼容回退），单请求 `AbortController` 超时 12s、全局看门狗 18s；
   - `parseSdpkkbListJson()` 支持 `kcmc`/`tmc`/`croommc`/`xingqi`/`djc`/可选 `djs` 跨节、`zcstr` 纯逗号与区间单双周表达式、完整 HTML 实体解码、合法范围校验与连续节次自动合并，输出与本地 Excel 解析器完全统一的 `ImportPreviewResult`。
2. **精细失败分类（`JwxtSyncStateMachine.classifyL1Failure`）**：
   - 严格区分 **HTTP 403** 与真实会话过期：网关/WAF/aTrust 403 归类为 `GATEWAY_REJECTED`，接口权限 403 归类为 `PERMISSION_DENIED`，两者均保留合法 Cookie 并自动降级至 L2（绝不盲目触发重登）；
   - 仅当出现 HTTP 401、跳转 `auth.ccsut.cn`、响应含 CAS 登录表单（`flowExecutionKey`/`统一身份认证`）或明确未登录/会话过期报文时归类为 `AUTH_EXPIRED`，立即停止自动重试并提示用户重新认证。
3. **L2 自动降级通道（`startL2ExcelFallback`）**：
   - 当 L1 遇到 403 权限/网关拒绝、404/5xx、超时或空数据/解析异常时，无缝衔接已通过真机验证的 V1.1.5 润乾报表 Excel 自动导出脚本（`JwxtAutoSyncScripts`），并异步触发非阻塞 `buildCalendarMetaEnrichScript()` 尝试伴随补全校历开学日期与作息时间表。
4. **L3 最终兜底通道**：
   - 永久保留 WebView 手动辅助模式与 SAF 本地 `.xlsx` / `.xls` 离线导入。

### 12.2 校历开学日期、总周数与作息时间严格校验与用户数据保护

- **Room v2 零迁移设计**：`SemesterEntity` 与 `TimeSlotEntity` 已具备所需字段，本次保持 `ScheduleDatabase(version = 2)` 不变，将「用户主动校准开学日（`userCustomizedStartDate`）」与「用户自定义作息（`userCustomizedTimeSlots`）」持久化至 DataStore，同时通过 `hasCustomizedTimeSlotsComparedToDefault()` 兼容升级前已修改过作息的老用户。
- **双重一致性校验（`validateCalendarInfo` + `ScheduleRepository.commitImport` 写前复检）**：
  - `startDate` 须为合法 ISO 日期、年份处于 `2020..2045` 且落入对应 `xnxq` 学年学期合理时间窗内，自动对齐至周一；
  - `totalWeeks` 须处于 `10..30` 周且不小于课表最大周次；
  - `timeSlots` 须满足 `4..20` 节、节次编号 `1..N` 严格连续无重复、单节时长 `20..180` 分钟且起止时间严格单调递增不重叠；任意项异常均拒绝写入并产生告警，确保本地有效数据零受损。
- **隐私与日志脱敏**：`SyncDiagnosticLog` 新增对 `xhid`、`xh`、`studentId`、`xm`、`phone`/`mobile`、`sid` 及裸 11–14 位数字编号的自动脱敏；L1 脚本不读取 `document.cookie`/`localStorage`/`sessionStorage`，不提取学生姓名。

### 12.3 静态分析假设与真机边界声明

- 本次所有接口路径与字段结构来源于对第三方 APK 静态分析报告的交叉核查（其中 `/admin/xsd/pkgl/xskb/queryKbForXsd` 已由本项目早期真机脱敏日志交叉印证），V1.3.0 的 L1 JSON 课程与校历/作息同步已由本人真实 Android 手机账号验收通过（35 条排课、`2026-09-07`、20 周、10 节作息、复用会话 <1s）。

---

## 13. V1.4.0 原生身份认证与登录体验优化架构

### 13.1 混合式原生认证架构（方案 A：Liquid Glass UI + 官方 WebView 静默会话引擎）

V1.4.0 在**零重写 V1.3.0 数据同步层**、**零修改 Room v2 数据库表结构**的前提下，将用户面向的身份认证交互升级为原生 Liquid Glass 表单，同时保持认证底层由官方 Android Chromium WebView 承载：

1. **核心模块职责**：
   - `data/auth/NativeAuthContract.kt`：定义双展示态 `AuthPresentationMode`（`NATIVE_GLASS` / `OFFICIAL_WEBVIEW`）、9 阶段 `NativeAuthStage` 及结构化结果密封类（`SendCodeOutcome`、`CasPageInspectionOutcome`、`BridgeGuardResult`）。
   - `data/auth/NativeAuthStateMachine.kt`：纯 Kotlin 规则与安全引擎（零 Android 运行时依赖）：
     - 12 位学号 / 11 位手机号及 6 位验证码校验、展示打码；
     - 严格 `https://auth.ccsut.cn` 同源校验与允许路径白名单（仅 `/backstage/auth/verificationCode/sendCode` 与 `/backstage/cas/login`）；
     - `validateNativeAuthBridgeCall()` 与 `validateJwxtSyncBridgeCall()` 对全部 JS Bridge 回调强制校验 **4 项不变量**：可信页面来源、展示模式、允许阶段集合与单调递增请求 ID；
     - `computeNextCooldownUntilEpochMs()` 保证短信冷却截止时间严格单调不减，结合 DataStore（`sms_cooldown_until_epoch_ms`）确保页面重建、旋转或进程重启均无法重置冷却或绕过服务端频控；
     - `classifySendCodeResponse()` 与 `classifyCasPageOrPostResult()` 精准识别成功、频控（HTTP 429 / 服务端秒数与分钟数文案）、验证码错误/过期、深信服 `75500006` 在线冲突、滑块/图形验证码/强制改密挑战及 403/404 原生不可用回退。
   - `data/auth/NativeAuthScripts.kt`：仅在 `https://auth.ccsut.cn` 执行的同源脚本：
     - `buildInspectAuthPageScript`：检测可见滑块/图形验证码容器与可见告警文本、提取 `flowExecutionKey`（绝不读取 `<input>` 用户输入与 Cookie）；
     - `buildSendSmsCodeScript`：携带 `AbortController` 12s 超时发起同源 `POST /backstage/auth/verificationCode/sendCode`；
     - `buildSubmitSmsLoginFormScript`：以**标准顶层 `<form method="POST">` 浏览器导航**提交 CAS 表单（保留原始 `?service=` 查询参数），使 Chromium 原生跟随跨域名 `302` 经 `zts.ccsut.cn` 官方网关脚本直达 `tls.ccsut.cn`——**零 CORS 拦截，且完全不伪造非公开 `reportEnv`/`deviceId` 网关协议**。
   - `ui/auth/NativeAuthPanel.kt` & `ui/importer/JwxtSyncScreen.kt`：
     - 同一 `AndroidView(WebView)` 在 `NATIVE_GLASS` 态下设为 `View.INVISIBLE` 保持真实布局尺寸（避免窃取键盘焦点），在遇到滑块/安全挑战、接口不可用、SSL 拦截、手动辅助或用户主动点击「网页登录」时**原地切回 `View.VISIBLE`**，不重建会话、不丢失上下文；
     - 认证通过离开 `auth.ccsut.cn` 后，若网关停留在 `zts.ccsut.cn` 门户（含 `/portal`、`/app_center`、`/home`、`/`）或融合门户 `ehall.ccsut.cn`，在受控预算内优先自动跳转至 `https://tls.ccsut.cn/admin/caslogin` 完成教务会话绑定并直接触发 V1.3.0 L1 JSON 同步，消除手动点击「教务系统」；
     - 拦截主框架断网错误（`onReceivedError` 屏蔽后续失败页的 `onPageFinished`），离线时准确提示网络异常与「重新连接学校认证服务」入口，绝不误报认证通过。

### 13.2 凭据零留存与会话边界设计

- **绝不保存明文密码与短信验证码**：短信验证码仅驻留于瞬时 Compose UI 状态，在提交、失败、切页或销毁时立即置空；
- **可选「记住账号」**：`AppPreferences` 新增 `remember_auth_account`（默认 `false`）与 `saved_auth_account`（仅学号/手机号）；取消勾选时立即从 DataStore 移除；
- **严格区分本地会话清除与学校服务端注销**：UI 明确文案为「清除本地登录会话」，仅清除本机 `CookieManager` Cookie，绝不删除本地 Room 课表与设置，并明确告知如需退出学校服务端登录须在官方网页手动注销；
- **扩展脱敏日志（`SyncDiagnosticLog`）**：新增对 `phone_msg###\S+`、`execution`、`flowExecutionKey`、`smsCode`、`verifyCode`、`validateCode`、`captcha`、`deviceId` 及 JSON 引号字段的自动 `[REDACTED]` 处理。

### 13.3 尚未实测确认的认证接口声明

- `POST https://auth.ccsut.cn/backstage/auth/verificationCode/sendCode` 与 `POST https://auth.ccsut.cn/backstage/cas/login`（`password=phone_msg###...`）的协议格式来自对既有 APK 的静态分析；开发阶段仅使用本地模拟数据与模拟器 WebView 拦截完成自动化验证，**未对学校服务器发起任何未授权请求**，真实可用性、风控/滑块触发条件以本人账号真机验收为准。

---

## 14. V1.4.1 多源更新容错与液态玻璃底部导航栏 1:1 拖拽架构

V1.4.1 严格聚焦两项核心稳定性与交互修复（`versionCode=11` / `versionName=1.4.1`，Room 数据库保持 v2 零迁移，不改动 V1.4.0 已验证的原生认证、L1/L2/L3 同步、日历联动、提醒横幅及小组件核心逻辑）。

### 14.1 GitHub 在线更新独立多源容错架构

1. **能力解耦注册表与线路规划器（`data/update/UpdateSourceConfig.kt`）**：
   - 将每个节点拆分为独立能力位：`supportsApiJson`、`supportsReleasesAtom`、`supportsApkDownload`；
   - 基于实测结果（2026-12-30）严格分级接入：
     - **全能力节点（版本检测 + APK 下载）**：`OFFICIAL`（直连）、`EDGEONE_GH_PROXY`（`https://edgeone.gh-proxy.com/`）、`GH_PROXY_COM`（`https://gh-proxy.com/`）、`GH_PROXY_ORG`（`https://gh-proxy.org/`）、`HK_GH_PROXY`（`https://hk.gh-proxy.com/`）；
     - **独立第三方 APK 下载节点（仅限下载，严禁用于 API 检测）**：`GHFILE_GEEKERTAO`（`https://ghfile.geekertao.top/`）、`GH_DPIK_TOP`（`https://gh.dpik.top/`）；
     - **实测淘汰节点**：`ghfast.top`（实测全部超时/连接异常）、`ghproxy.net`（API 返回 HTTP 403，完整 APK 下载 10s 超时）、`ghproxy.cfd` / `ghproxy.link`（HTTP 200 返回 HTML 落地页而非 JSON/APK）。
   - 统一拼接规则与白名单校验：`buildRequestUrl()` 强制目标规范 URL 必须属于 `https://api.github.com/repos/djjd7512-debug/my-campus-schedule/` 或 `https://github.com/djjd7512-debug/my-campus-schedule/`，拒绝其他仓库、明文 HTTP 或注入字符；
   - `isAllowedRedirectUrl()` 强制 HTTPS、拦截回环/RFC1918/链路本地私网 IP（防 SSRF），仅放行 GitHub CDN 域与当前镜像根域；
   - 版本检测与 APK 下载各自独立持久化 24h TTL 最近可用线路缓存（`last_working_check_route_id` / `last_working_download_route_id`），并在设置页提供 `UpdateRoutePreference` 线路切换芯片组。

2. **多源容错协调器与安全传输层（`data/update/MultiSourceUpdateClient.kt`）**：
   - **版本检测分波并发对冲（Hedged Race）**：在 `AUTO` 模式下，第一波取前 3 条规划路线以 `450ms` 阶梯错峰并发请求，任一线路率先返回有效 Release 即刻胜出并取消其余慢速请求，彻底消除国内网络等待官方直连超时后才切镜像的卡顿；单路由超时 `3.5s` 连接 / `5s` 读取，总任务超时上限 `18s`；
   - **API 403 限流降级 `releases.atom`**：当共享镜像 IP 触发 GitHub 未认证 `api.github.com` 60 次/小时限流（HTTP 403）时，自动请求同一镜像的 `releases.atom` 并由 `GitHubReleaseParser.parseReleasesAtom()` 解析最新稳定版标签、更新日志、APK 下载地址与可选 SHA-256；
   - **APK 下载早筛与加密签名锚定**：单路由超时 `5s` 连接 / `12s` 读取，总任务上限 `90s`；在字节 0 立即拦截 `text/html` / `application/json` 等非二进制 `Content-Type` 并校验首 4 字节 ZIP/APK 魔数（`PK\x03\x04`）；每次下载完成后强制执行五重 `ApkVerifier.verifyApkForInstall()`（**本机签名证书 SHA-256 一致性为最终安装信任锚，绝不单独轻信镜像提供的 SHA-256**），任意路线损坏或签名不符均立即删除临时文件并自动切换下一路线；
   - **隐私零泄漏**：全程 `useCaches = false`，不携带 Cookie、Authorization、Token 或任何教务/个人信息。

### 14.2 Liquid Glass 底部导航栏 1:1 实时跟手拖动重构

1. **三项实证根因**：
   - **主因（拖拽帧内零初速弹簧重启滞后）**：原实现在每个 `POINTER_MOVE` 帧取消 `lensPosJob` 并重启 `lensCenterX.animateTo(rawLensX, followSpring)`；因默认 `initialVelocity = 0f`，在 60/120Hz 仅 8–16ms 的单帧窗口内弹簧几乎始终停留在起步加速段就被下一帧取消重启，导致滑块实际位移远小于手指位移；
   - **次因（坐标系变换反馈畸变）**：原实现将 `.pointerInput(itemCount)` 链在 `.graphicsLayer { translationX; translationY; scaleX; scaleY }` 之后，容器发生平移与缩放后导致局部触控坐标随位移反向偏移；
   - **辅因（协程高频抖动与取消悬挂）**：原实现每帧创建 7+ 个动画协程，且在 `ACTION_CANCEL` 取消手势协程时缺少 `finally` 状态清理与恢复机制。
2. **修复方案（`ui/components/LiquidNavDragMath.kt` + `ui/components/LiquidGlassNavBar.kt`）**：
   - 将 `.pointerInput(itemCount)` 移至 `.graphicsLayer` **之前**，保证所有触控坐标始终处于稳定、未变换的布局坐标系中；
   - 抽离纯 Kotlin 几何与物理引擎 `LiquidNavDragMath`：正常标签中心区间 `[minCenterPx, maxCenterPx]` 内 `mapFingerXToLensCenterX()` 实现严格 **1:1 恒等映射（`Δlens == Δfinger`）** 且 `barTranslateX == 0f`；越过左右边界后方启柔和 `tanh` 橡皮筋阻尼与胶囊弹性拉伸；
   - 拖拽激活期间通过 Draw/GraphicsLayer 阶段读取的 `mutableFloatStateOf` 同步更新水滴坐标与轻量化帧率无关平滑形变（零重组、零每帧协程启动）；
   - 通过 `try / finally` 完整处理正常松手与 Android `ACTION_CANCEL`：松手前使用 `CoroutineStart.UNDISPATCHED` 先将 `Animatable` 同步至精确松手坐标再切回弹簧驱动（零 1 帧跳变），并结合速度投影自然吸附至目标标签或安全回滚至原标签。


---

## 15. V1.5.0 课表数据可靠性重构与独立多学期架构

V1.5.0 升级至 `versionCode = 12` / `versionName = "1.5.0"`，将 Room 数据库非破坏性升级至 `version = 3`（导出 `app/schemas/.../3.json`，注册 `MIGRATION_1_2` 与 `MIGRATION_2_3`，严禁破坏性迁移），同时完整保留 V1.4.1 已验证的原生认证、L1/L2/L3 同步、液态玻璃 1:1 导航栏、日历联动、节日/人文关怀提醒及多源更新镜像机制。

### 15.1 结构化差异同步与本地数据保护（`ScheduleDiffEngine.kt`、`ScheduleRepository.kt`）

1. **三阶段差异匹配引擎（`ScheduleDiffEngine.computeDiff`）**：
   - 统一通过 `ScheduleFieldNormalizer` 归一化空白符与全半角标点，确保 L1 JSON 与 L2/本地 Excel 跨渠道交替同步零重复；
   - **Pass 1（精确匹配）**：未发生变化排课直接标记 `UNCHANGED`，零写盘、100% 保留原有 `CourseSessionEntity.id` 与 `CourseEntity.id`；
   - **Pass 2（同槽变更/拆分/合并）**：精准识别教室调整（`LOCATION_CHANGED`）、教师变更（`TEACHER_CHANGED`）、周次变化（`WEEKS_CHANGED`）、多项变更（`MULTI_FIELD_UPDATED`）、1→N 拆分（`SPLIT`）与 N→1 合并（`MERGED`）；原地 `UPDATE` 避免触发 `course_overrides` 外键级联删除；
   - **Pass 3（时间/节次调整）**：仅在同课程、同教师、周次重叠且双向唯一最优时匹配为 `TIME_CHANGED`；歧义移动严格拒绝强行合并，安全拆为 `REMOVED + ADDED`。
2. **多维度数据完整性守卫（`DataCompletenessEvaluator`）**：
   - 摒弃单一 50% 课程数阈值，结合空数据、解析告警、`>= 25%` 或 `>= 3` 条移除、`>= 25%` 独立课程缺失、原有活跃星期整天消失、最大周次骤降及校历周次连续性校验判定完整性；
   - 即使仅缺失 1–2 条课程，因教务接口不提供服务端完整性证明，标记为 `REQUIRES_REMOVAL_CONFIRMATION`，强制人工确认且禁止自动破坏性删除（`allowAutoDelete = false`）。
3. **显式冲突处理与所有权隔离**：
   - 官方变更与本地调课冲突提供 `ConflictResolutionPolicy`（`KEEP_LOCAL_OVERRIDES` / `ACCEPT_OFFICIAL_OVERWRITE`）；
   - 官方取消课程但本地存在调课时，强制用户通过 `RemovedCourseConflictPolicy` 在 `ACCEPT_CANCELLATION`（移除且不再提醒）与 `KEEP_AS_MANUAL`（显式保留为手动课程）之间二选一，默认 `UNDECIDED` 拒绝静默转手动；
   - 严格隔离 `MANUAL` 与 `IMPORTED` 课程的 `CourseEntity` 归属，杜绝编辑手动课污染导入课或反向污染；
   - 修复删除全部周次后单周修改残留：`ScheduleRepository.deleteSession(ALL_WEEKS)` 清理单周补丁，`ResolveWeekScheduleUseCase` 在 `allOverride == DELETE` 时无条件跳过。

### 15.2 独立多学期管理与 Room v3 迁移（`SemesterEntity`、`MIGRATION_2_3`）

- **Room v2 → v3 增量列**：`semesters` 表新增 `semesterCode`（官方规范学期码，加索引）、`userCustomizedStartDate`、`userCustomizedTimeSlots`（按学期独立的自定义保护标记）与 `isCurrentForReminder`（明确区分「当前正在浏览的学期 `isActive`」与「实际驱动今日日程/桌面小组件/课前与明日提醒/系统日历自动同步的学期 `isCurrentForReminder`」）；
- **官方学期优先与零混入**：`JwxtApiSyncScripts.buildL1JsonSyncScript()` 默认不携带由本机月份猜测的 `?xnxq=` 参数，优先读取教务服务端当前官方 `xnxq`；导入/同步时优先按 `semesterCode` 路由至对应学期，遇到新学期时在单事务内新建独立 `SemesterEntity`（含空新学期支持），绝不覆盖、重命名或混入旧学期；
- **跨模块安全联动**：切换浏览历史学期时，周课表展示非当前提醒学期提示栏并支持一键返回；今日日程、桌面小组件、提醒调度/接收器与系统日历自动同步均读取 `currentReminderSemester`，历史学期过期课程零提醒，日历映射按 `semesterId` 独立增量同步不误删历史事件。


---

## 16. V1.5.1 稳定性修复、节日氛围系统与关于应用入口

V1.5.1 升级至 `versionCode = 13` / `versionName = "1.5.1"`，Room 数据库保持 `version = 3`（零破坏性迁移，完全兼容 V1.4.1 `MIGRATION_2_3` 与 V1.5.0 库文件），签名证书沿用历史统一指纹（`47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`）。

### 16.1 拆分/合并/单双周调课保护与实际教学周次级完整性检测

1. **修复 `ALL_WEEKS` / `SINGLE_WEEK` 补丁在周次演变中的丢失与幽灵周问题（`ScheduleRepository.kt`）**：
   - 根因：V1.5.0 中编辑「全部周次」时 `OverridePayload.weekMask` 写入了当时的官方周次掩码；当官方随后执行拆分（`1-16周` → `1-15单` + `2-16双`）、合并或单双周切换时，旧补丁上的 `weekMask` 会覆盖更新后的 `session.weekMask`，造成幽灵重复课或被锁死在旧周次；且拆分新增的子排课未继承 `ALL_WEEKS` 修改；
   - 修复：新增 `normalizeAllWeekOverrideForWeekChange()`，当检测到 `ALL_WEEKS` `MODIFY` 补丁中的 `weekMask` 仅是旧官方掩码的回显（并非用户主动修改）时，自动将其置空（`weekMask = null`）以跟随最新官方周次；在 `SPLIT` 时将 `ALL_WEEKS` 补丁克隆至所有新增子排课并按周次精准路由 `SINGLE_WEEK` 补丁；在 `MERGED` 时汇总迁移并保留原有 `ALL_WEEKS` 与 `SINGLE_WEEK` 补丁。
2. **实际教学周次级数据完整性检测（`ScheduleDiffEngine.kt`）**：
   - 在既有条数、课程覆盖率、星期完整性与最大周次检测之上，`DataCompletenessEvaluator.evaluate()` 新增三项周次频次维度：全学期实际授课总人次骤降 `>= 25%`（且减少 `>= 4` 次）、任一原有 `>= 3` 门课的繁忙教学周被清空至 `0` 节、以及单条已匹配排课丢失 `>= 50%`（且 `>= 4` 周）的教学周次——命中即标记 `SUSPECT_INCOMPLETE` 并禁止自动破坏性删除。
3. **同步逻辑简化可行性评估**：
   - 经逐项评估，**不能退回简单的「清空导入排课再全量重建」**：Room 外键 `course_overrides -> course_sessions (ON DELETE CASCADE)` 与 `calendar_event_mappings` 强依赖稳定 `sessionId`，全量删除会直接导致调课级联丢失、系统日历事件全量震荡及重复提醒。
   - 简化取舍原则：**以数据正确性与状态可推理性为绝对优先，不为减少少量写盘而增加复杂状态机**。保留清晰的三阶段 `ScheduleDiffEngine`（精确匹配 → 同槽更新/拆分/合并 → 唯一时间调整），同时通过 `normalizeAllWeekOverrideForWeekChange()` 消除补丁与官方周次耦合的隐性复杂度，使拆分/合并/单双周规则确定、可读且全覆盖单测与 SQLite 仪器测试。

### 16.2 系统日历准确报障、提醒补全与安全/并发加固

- **系统日历失败上报与并发保护（`SystemCalendarManager.kt`）**：新增 `calendarSyncMutex` 串行化同步；`CalendarSyncReport` 新增 `failedCount` 与纯 Kotlin `buildSyncReport()`；删除/更新/插入任一操作失败时累加失败计数且 `success = false`，删除失败时保留本地映射条目以便后续重试，杜绝失败静默报成功。
- **同时上课与临近上课调课提醒（`ReminderSchedulePlanner.kt`、`ReminderReceiver.kt`、`ReminderScheduler.kt`、`ReminderNotificationHelper.kt`）**：
  - `PlannedPreClassAlarm` 新增 `simultaneousCourses` 与 `isNearClassCatchUp`，同一开课时刻的冲突课程合并聚合在同一条课前提醒中，不再只提醒第一门而遗漏其余课程；
  - 课程若在提前提醒窗口内被临时调入（且距离开课 `> 60` 秒、对应 `dedupKey` 尚未投递），规划器立即安排补发闹钟；
  - `ReminderScheduler` 与 `WidgetUpdateHelper` 统一使用共享 `CoroutineScope` + `Mutex`（`rescheduleMutex` / `widgetRefreshMutex`），防止并发写盘或广播重入导致调度错乱。
- **WebView 来源校验与 Excel 安全上限（`JwxtOnlineImportConfig.kt`、`JwxtSyncScreen.kt`、`XlsxWorkbookReader.kt`、`XlsWorkbookReader.kt`）**：
  - 新增 `isAllowedWebViewNavigationUrl()`（仅放行校内可信域 HTTPS，拦截 `http://` 降级与 `javascript:`/`file:` 等危险 scheme）与 `isTrustedDownloadUrl()`，并在全部 JS Bridge 回调入口统一强制来源校验；
  - `.xlsx` 解析强制限制单条目 `12 MB`、总解压 `24 MB`、`<= 300` 条目、拦截 `..`/`\` 路径穿越、开启 `XMLConstants.FEATURE_SECURE_PROCESSING` 且禁用实体展开、限制 `20` 工作表 / `2000` 行 / `100` 列 / `30,000` 单元格；`.xls` 限制单文件 `15 MB` 与同等行列上限。

### 16.3 原创本地轻量节日氛围系统（`FestivalAmbianceResolver.kt`、`FestivalAmbianceOverlay.kt`）

- **复用引擎、纯本地、零干扰**：完全复用 `ChineseLunarCalendar` 与 `FestivalCatalog`，不重复编写农历/节气算法，不发起网络请求或引入第三方库，且与 `ResolveWeekScheduleUseCase` / `ResolveTodayScheduleUseCase` / `FestivalCatalog` 假期判定彻底隔离，**绝不改变实际排课、调课或放假判断**。
- **11 套原创轻量主题与庄重纪念日优先策略**：
  - 欢庆/传统主题：春节（红灯笼/梅花/金点）、元宵（花灯/汤圆）、端午（粽叶/小粽子）、中秋（圆月/玉兔/桂花）、七夕（星空/鹊桥）、元旦（星光/新年元素）、圣诞节（轻柔动态飘雪/小圣诞树/松枝/暖色灯串）、冬至（暖色/汤圆饺子）、国庆节（简洁庄重红金）；
  - **国家公祭日（12 月 13 日）**：最高优先级匹配，仅在顶部轻量氛围条应用**局部低饱和度黑白配色与庄重纪念文案**，自动关闭庆祝性动画与欢快问候，**绝不强制整应用灰度化**，完整保持课程色彩与文字可读性；清明节等庄重纪念日同样强制静态克制。
- **视觉、性能与可控性**：以非交互式矢量 `Canvas` 融入周课表与今日日程顶部（42–46dp，绝不遮挡课程卡片或拦截底部导航栏手势）；完整适配深/浅色模式；监听 `Lifecycle.State.RESUMED` 离屏自动暂停动画，检测 `PowerManager.isPowerSaveMode` 与轻盈省电玻璃模式自动关闭动画；设置页「外观与液态玻璃」提供「节日轻氛围装饰」总开关、「节日轻动效」开关及「节日效果预览」选择器（DataStore 持久化 `festivalAnimationEnabled` 与 `festivalPreviewThemeId`）。

### 16.4 设置页「关于应用」与开源入口（`SettingsScreen.kt`）

- 将原「关于与隐私」升级为「关于应用」，展示应用名、当前 `versionName` 与 `versionCode`、清晰透明的开源与隐私声明（无个人数据收集服务器，登录认证完全经学校官方系统完成），并提供一键打开浏览器跳转源码仓库、GitHub Issues 与历史 Releases 的入口。
