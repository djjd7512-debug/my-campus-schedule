# 我的课表（MyCampusSchedule V1.5.0 · 课表数据可靠性与独立多学期架构）

一款面向**长沙工业学院**学生的原生离线优先 Android 课表与校园生活助手应用，采用 **Kotlin + Jetpack Compose + 自研 Liquid Glass 设计系统 + Room + DataStore + CalendarContract + WorkManager** 独立构建。

## 项目起源与致谢

本项目受到长沙工业学院学长开发的「长工课表通」启发。

原项目地址：https://github.com/yi-san-spce/ccsut-kb

在开发过程中，我对原应用 APK 进行了技术分析，参考了其功能设计、课表数据处理方式及教务系统访问流程，并结合个人使用需求，在 AI 编程工具的辅助下重新构建了一套独立的 Android 应用。

本项目并非原项目的官方续作，也不代表长沙工业学院官方立场。

感谢原项目作者的开发工作，为本项目提供了宝贵的思路与参考。

## 核心特性（V1.5.0）

- **结构化差异同步与本地数据保护（V1.5.0 新增）**：
  - **精准差异识别与稳定 ID 保留**：新增 `ScheduleDiffEngine`，精准识别新增、取消、时间/节次调整、教室调整、教师变更、周次变化以及排课拆分（1→N）与合并（N→1）；未发生变化排课 100% 保留原有 Room 数据库 ID（零写盘），彻底摒弃全量删库重建式同步，保证重复同步幂等性及 `course_overrides` / `calendar_event_mappings` 长期稳定；
  - **JSON 与 Excel 跨渠道去重**：统一 `ScheduleFieldNormalizer` 归一化两渠道空白符与全半角符号，交替使用 L1 JSON 接口与 L2/本地 Excel 同步零重复；对歧义移动拒绝强行合并；
  - **防级联删除与显式冲突决策**：彻底修复替换旧排课时级联删除手动调课记录的问题，严格隔离 `MANUAL` 与 `IMPORTED` 课程的 `CourseEntity` 归属；当官方变更或取消课程与本地调课冲突时，显式提供冲突处理选择（官方取消课程含本地修改时**绝不默认静默转为仍触发提醒的手动课程**，须由用户明确选择「接受官方取消」或「保留为手动课程」）；修复删除全部周次后单周修改课程残留问题；
  - **多维度数据完整性守卫**：摒弃单一 50% 课程数阈值，综合检测空数据、解析告警、数量/比例下降、独立课程缺失、活跃星期消失及周次坍缩；即使仅缺失 1–2 条课程，缺少完整性证据时亦禁止自动破坏性删除并要求人工确认；全链路在 Room 单事务中原子提交/回滚。
- **独立多学期管理与跨模块联动（V1.5.0 新增，Room v3 非破坏性迁移）**：
  - **官方学期标识优先**：优先采用教务系统返回的官方学期标识建立独立 `SemesterEntity` 记录（`semesterCode`），不再仅凭设备当前月份猜测；同步新学期时自动新建独立学期，绝不覆盖、重命名或混入旧学期课表，并优雅支持尚未排课的空新学期；
  - **按学期完全独立保存**：各学期的课程、排课、开学日期、总周数、作息时间、手动调课及「用户自定义开学日/作息」保护标记均按学期独立持久化（Room `MIGRATION_2_3` 非破坏性升级，100% 保留 V1.4.1 历史数据）；
  - **区分「正在查看学期」与「当前提醒学期」**：周课表顶部与设置页提供液态玻璃风格多学期切换与管理入口；浏览历史学期时，今日课程、我的日程、桌面小组件、课前/明日提醒及系统日历自动同步始终遵循当前提醒学期，绝不触发过期课程提醒，切换学期亦不误删历史系统日历事件或个人日程。

- **GitHub 在线更新多源容错与线路选择（V1.4.1）**：
  - **版本检测与 APK 下载独立多源容错**：保留 GitHub 官方直连，并经实测接入 `edgeone.gh-proxy.com`、`gh-proxy.com`、`gh-proxy.org`、`hk.gh-proxy.com`（同时支持 API/Atom 检测与全量 APK SHA-256 一致下载）及独立第三方 APK 下载备用源 `ghfile.geekertao.top`、`gh.dpik.top`（仅用于 APK 下载，绝不误用于 GitHub API 检测）；
  - **自动择优、并发对冲与最近可用线路缓存**：默认「自动选择」零手动配置；版本检测采用分波并发对冲（Hedged Race）与紧凑超时（单路由连接 3.5s / 读取 5s / 总超时 18s），避免国内无代理环境下苦等官方直连长时间超时；API 遇共享 IP HTTP 403 限流时自动降级至 `releases.atom` 备用通道；下载遇 HTML 落地页陷阱或残缺包在首块即拦截并自动切换下一线路；
  - **安全信任边界不降级**：完整保留五重校验（体积 + ZIP/APK 结构 + SHA-256 + 包名 + 防降级版本号 + **本机已安装数字签名 SHA-256 一致性**），**绝不以镜像提供的 SHA-256 作为唯一信任依据**，严格校验 HTTPS 重定向、封禁回环/私网 SSRF 与 80MB 体积上限，且绝不向任何镜像发送教务账号、Cookie、Token 或个人信息；
  - 设置页新增「更新线路选择」（自动选择 / 官方直连 / EdgeOne 镜像 / gh-proxy.com / gh-proxy.org / HK 节点），并完整保留 Wi-Fi 自动预下载、每 6 小时周期检测、跳过版本与用户确认安装。
- **Liquid Glass 底部导航栏 1:1 实时跟手拖动修复（V1.4.1 新增）**：
  - 根治 V1.4.0 拖动水滴滑块明显落后于手指的两大核心原因：消除拖拽帧内反复取消并零初速重启 `Animatable.animateTo()` 造成的持续滞后，以及 `.pointerInput` 置于 `.graphicsLayer` 之后引起的坐标系平移/缩放反馈畸变；
  - 拖拽期间采用纯 Draw 阶段浮点状态（零重组、零每帧协程风暴）实现正常导航栏区间内严格 **1:1 像素级跟手**；仅在越过左右边界时触发柔和 `tanh` 橡皮筋阻尼与胶囊弹性拉伸；松手采用自然速度衔接弹簧吸附，支持快速拖动、反向拖动、手势取消（`ACTION_CANCEL`）回弹恢复与普通点击切换。

- **原生液态玻璃统一身份认证与登录体验优化（V1.4.0）**：
  - **原创 Liquid Glass 原生短信登录界面（完整深/浅色适配）**：展示学校身份认证说明、12 位学号/11 位手机号与 6 位短信验证码输入、持久化 60 秒获取验证码倒计时、「记住账号（仅学号/手机号，默认关闭，绝不保存密码和验证码）」复选框、「登录并同步课表」主操作及清晰的异常/频控状态提示；
  - **合规混合会话引擎（零网关协议伪造）**：后台由官方 Chromium WebView 静默承载标准 CAS/aTrust 跳转，在 `https://auth.ccsut.cn` 同源触发短信发码与标准顶层表单提交，**不模拟或伪造深信服 `reportEnv`/`deviceId` 非公开网关协议**；
  - **安全验证原地无缝衔接与备用回退**：遇到滑块（`TAC`）、图形验证码、强制改密或原生发码受限（HTTP 403/404）时，**绝不绕过安全验证**，立即原地平滑显露已加载好的官方 WebView 完成认证；永久保留「官方网页登录」与「本地 Excel 导入」备用入口；
  - **严格安全防护与会话区分**：Kotlin 侧对全部 JS Bridge 回调强制校验可信页面来源（`https://auth.ccsut.cn` / `https://tls.ccsut.cn`）、认证展示态、阶段与单调请求 ID；短信发送冷却截止时间持久化于 DataStore，页面重建或重启绝不重置且严格遵守服务端频控；明确区分「清除本地登录会话」（仅清本机 Cookie，不影响本地课表）与学校服务端注销；
  - **认证后自动衔接 V1.3.0 L1 极速同步**：认证通过后在 `zts.ccsut.cn` 网关与 `ehall.ccsut.cn` 融合门户自动衔接 `/admin/caslogin` 并完成 `getXlzc` 核验，消除手动点击「教务系统」的操作，无缝直达 V1.3.0 已真机验证的 L1 JSON 同步通道；
  - *注：V1.4.0 原生短信认证接口（`sendCode` / `cas/login` 表单提交）目前已完成全量本地模拟单元测试与 Android 15 模拟器 WebView 回归测试，尚未向真实学校服务器发起未授权请求，真实线上表现待本人账号真机验收；若学校不允许该接入方式，可直接使用内置官方网页登录。*

- **认证层与数据同步层解耦 + 三级容错在线同步架构（V1.3.0 已真机验证）**：
  - V1.3.0 L1 JSON 接口同步已通过本人真实 Android 手机账号实测：直连成功获取 35 条课程、自动识别 `2026-2027学年第1学期`、官方开学日 `2026-09-07`、总周数 20 周及 10 节官方作息，保留有效会话时同步耗时不到 1 秒；
  - **官方 WebView 身份认证不变**：继续在内置 WebView 中完成学校统一身份认证（密码 / 短信验证码 / 滑块验证 / aTrust 网关）与 `getXlzc` 同源会话核验，完整保留 V1.2.1 P0 首次登录阶梯重试、看门狗与重定向防护，绝不绕过任何认证或安全机制；
  - **L1（优先通道）同源结构化 JSON API 同步**：会话核验通过后，在严格校验页面来源为 `https://tls.ccsut.cn` 且请求目标仅限白名单相对路径的前提下，直连 `/admin/xsd/pkgl/xskb/queryKbForXsd`（404 兼容回退 `/admin/pkgl/xskb/queryKbForXsd`），并发请求 `/admin/api/getZclistByXnxq` 与 `/admin/xsd/pkgl/xskb/sdpkkbList`，减少冗余页面跳转、报表渲染与弹窗操作；
  - **L2（自动降级）官方网页 Excel 自动导出**：智能区分 HTTP 403 网关拦截（`GATEWAY_REJECTED`）、接口权限受限（`PERMISSION_DENIED`）、接口 404/5xx、超时与真实会话失效（`AUTH_EXPIRED`）——非会话过期异常自动保留登录态无缝降级至已验证的润乾报表 Excel 自动导出通道并伴随补全校历信息；真实会话过期则立即停止重试并提示重新认证；
  - **L3（最终兜底）手动辅助模式与本地 Excel 离线导入**：保留原样教务网页手动导出与 SAF 本地 `.xlsx` / `.xls` 离线导入。
- **学期信息、开学日期与作息时间自动同步及严格防错校验（V1.3.0 新增）**：
  - 自动从校历接口提取当前学年学期、第一教学周周一开学日期、学期总周数及每节课上下课时间表（`jcsjszList`），在 Room 单事务中原子写入 `SemesterEntity` 与 `TimeSlotEntity`（保持 Room v2 零表结构迁移）；
  - 实施严格的数据一致性校验（日期合法性、学年学期窗口校验、10–30 周范围、≥4 节且节次 `1..N` 严格连续、单节 20–180 分钟且无时间重叠），异常数据一律拒绝，绝不覆盖本地有效数据；
  - 结合 DataStore 标记与默认作息比对保护用户主动校准的开学日期与自定义作息时间，导入预览页支持一键「采用官方开学日」及独立勾选「同步更新作息时间表」。
  - *注：V1.3.0 的 L1 JSON 接口同步、开学日期与 10 节作息自动校准已通过本人真实 Android 手机账号验证通过。*

- **类微信系统顶部横幅通知（V1.2.1）**：
  - 覆盖课前提醒、明日上课、无课日、放假提醒、节日与节气祝福、个人日程、人文关怀及新版本发现通知；
  - 采用版本化原生 `IMPORTANCE_HIGH` 通知渠道（`v2_*_b*_s*_v*`），升级时自动清理旧版本 `IMPORTANCE_DEFAULT` 渠道，无需申请任何悬浮窗权限（`SYSTEM_ALERT_WINDOW`）；
  - 设置页提供独立的「顶部横幅弹出 / 通知提示音 / 通知振动」开关与顶部横幅测试入口，完整保留免打扰、去重与后台调度。
- **GitHub Releases 客户端在线更新（V1.2.1 新增）**：
  - 直连公开仓库 [djjd7512-debug/my-campus-schedule Releases](https://github.com/djjd7512-debug/my-campus-schedule/releases)，不内置任何 Token，网络异常不影响日常离线使用；
  - 支持启动自动检查与后台每 6 小时周期检查（`WorkManager`），设置页支持「检查更新」「自动检查更新」「仅在 Wi-Fi 下自动下载」；
  - 发现新稳定版时弹出顶部横幅通知与液态玻璃风格更新弹窗（展示版本号对比、更新日志、APK 大小与实时下载进度，支持立即更新 / 稍后更新 / 跳过此版本）；
  - 下载后强制校验文件大小、ZIP/APK 结构、SHA-256 摘要、包名、版本号及数字签名一致性，并由系统安装器交由用户显式确认安装，确保覆盖升级后完整保留课表、Room 数据库、日历映射与用户设置。
- **首次登录后自动同步稳定性加固（V1.2.1 P0 修复）**：
  - 针对首次统一身份认证后可能停留在网关页或会话尚未落定导致的偶发同步中断，新增 Cookie 及时刷新、单调递增核验令牌 + 5 秒看门狗、受控阶梯重试与网关认证后自动接续跳转；
  - 增加全局自动重定向预算与并发/窗口内重复下载及重复导入防护，保留合法登录态与手动辅助/本地 Excel 导入兜底。

- **原创 Liquid Glass 液态玻璃视觉体系与弹性手势导航**：
  - 中性乳白（浅色）与深黑烟灰（深色）液态玻璃主题、12 套低饱和度玻璃态课程配色；
  - 悬浮式液态玻璃胶囊底部导航栏支持普通点击与连续横向拖动、弹簧形变吸附及细腻触觉反馈；
  - 支持 Android 12+（API 31+）硬件实时背景模糊，低性能/省电场景支持「智能适配 / 通透模糊 / 轻盈省电」切换。
- **教务系统全自动在线课表同步（V1.1.5 已验证）与本地 Excel 离线导入**：
  - 日常完全离线、零账号注册、无广告与统计 SDK；
  - 内置 WebView 保留学校官方身份认证、短信验证码与滑块验证原样展示，认证成功后同源核验会话、自动进入「我的课表」→ 打开「打印报表页面」→ 自动点击绿色 Excel 图标并配置「导出Excel设置」（`xlsx` + `不分页` + 取消公式 + 确认），自动接管下载并解析更新；永久保留手动辅助模式与 SAF 本地 `.xlsx` / `.xls` 离线导入。
- **系统日历双向联动（V1.2 新增）**：
  - 基于 Android 原生 `CalendarContract` 按需读取本地/厂商/账户系统日历（完整支持普通定时、全天、重复 RRULE 与跨日日程，支持多日历源勾选与 `ContentObserver` 实时刷新）；
  - 支持将课程同步写入独立本地「我的课表」日历或用户指定日历（选择云同步账户日历时提供明确同步提示），依托 Room `calendar_event_mappings` 实现幂等增量更新与清理，绝不修改或删除其他应用创建的个人日程；
  - 「今日日程」页面融合展示课程与个人日程，支持今天/明天/任意日期切换及课程与个人日程的时间冲突自动检测，周课表页面保持纯净清爽。
- **智能提醒与文化日历（V1.2 新增）**：
  - **次日安排概览提醒**（默认每晚 21:30，支持自定义时间）：基于真实单双周、单周调课/补课、个人日程与冲突情况动态汇总，区分早八、满课、轻松日、无课日、周末休息及已确认假期，绝不凭空将有补课的周末或节日判定为放假；
  - **课前提醒**（默认提前 15 分钟，支持 5/10/15/20/30/45 分钟切换）、个人定时日程提醒与当日最后一节课结束关怀，课表修改/重导后自动重排，支持勿扰时间段、重复与过期通知防护及重启/跨日/时区变化自动恢复；
  - **本地农历与节气节日引擎**：内置 1900–2100 年离线农历（含闰月与跨年）与二十四节气天文算法，收录中国法定节假日、传统节日、重要纪念日、国际常用节日及系统日历假期去重融合；庄重纪念日（如国家公祭日、烈士纪念日、九一八事变纪念日、清明节等）严格采用严肃、尊重的表达；
  - **本地人文关怀文案系统**：覆盖 13 类大学生活场景的多套原创本地文案（零外部大模型 API、零网络依赖），支持一键切换为简洁事实风格，并提供可关闭的节日顶部轻氛围点缀。
- **周课表视图（默认首页）与非破坏性课程管理**：
  - 完整展示星期一至星期日及学校实际作息节次与上下课时间，自动合并连续多节课程；
  - 64 位 `weekMask` 位掩码完整支持单双周与任意不连续周次，节次冲突自动分列展示；
  - 支持单周/全部周次编辑与删除，导入课程与用户编辑补丁（`CourseOverrideEntity`）分离存储，支持一键还原。
- **桌面小组件（小尺寸 & 中尺寸）**：
  - 「下一节课（小）」与「今日课表（中）」共享同一 Room 数据库，课程编辑/导入及跨日后自动刷新。

## 权限与数据安全说明

所有新权限均为**按需触发、单项拒绝不影响核心课表使用**：

- `READ_CALENDAR` / `WRITE_CALENDAR`：仅在用户开启「读取系统日历日程」或「将课程写入系统日历」时申请；
- `POST_NOTIFICATIONS`（Android 13+）：仅在用户开启智能提醒或测试通知预览时申请；
- `SCHEDULE_EXACT_ALARM`（可选）：未授权时自动降级为节能闹钟模式；
- `RECEIVE_BOOT_COMPLETED`：用于系统重启后自动恢复提醒、更新检查周期任务与桌面小组件刷新；
- `ACCESS_NETWORK_STATE` / `REQUEST_INSTALL_PACKAGES`：仅用于判断 Wi-Fi 环境与唤起系统安装器完成用户确认的应用内更新（绝不申请 `SYSTEM_ALERT_WINDOW` 悬浮窗权限）。
- 所有课表、个人日程与人文关怀文案均在设备本地计算，不上传至任何第三方服务器，不接入广告、统计或外部 AI 服务。

## 目录结构

```text
app/
  src/main/java/com/personal/campus/schedule/
    data/
      local/
        entity/       # Room v3 实体：Semester（含 semesterCode/按学期自定义保护/提醒学期标记）/ Course / CourseSession / TimeSlot / CourseOverride / CalendarEventMapping
        dao/          # ScheduleDao
        database/     # ScheduleDatabase（含 MIGRATION_1_2 与 MIGRATION_2_3 非破坏性迁移）
      auth/         # V1.4.0 原生统一身份认证契约、状态机、同源脚本与严格 JS Bridge 安全守卫
      calendar/     # SystemCalendarManager & CourseCalendarSyncPlanner（CalendarContract 读写与映射去重）
      importer/       # .xlsx / .xls 读取器、长沙工业学院课表解析器、L1 同源 JSON 脚本与三级容错同步状态机
      preferences/    # DataStore 设置存储（主题、日历联动、智能提醒、横幅控制与在线更新配置）
      repository/     # ScheduleRepository（事务写盘、非破坏性编辑、导入去重提交、日历映射维护）
      update/         # UpdateSourceConfig / MultiSourceUpdateClient / GitHubReleaseParser / ApkVerifier / AppUpdateManager / UpdateCheckWorker
    domain/
      calendar/       # ChineseLunarCalendar（1900-2100 农历/闰月/二十四节气）& FestivalCatalog（节日目录与系统去重融合）
      care/           # CareMessageEngine（13 类场景多套本地原创人文关怀文案与庄重纪念日语气控制）
      model/          # 领域模型与导入预览模型
      usecase/        # WeekCalculator / ResolveWeekScheduleUseCase / ResolveTodayScheduleUseCase / ResolveDailyAgendaUseCase
    reminder/         # ReminderSchedulePlanner / ReminderScheduler / ReminderReceiver / ReminderSyncWorker / ReminderNotificationHelper
    ui/
      schedule/       # 周课表页与课程详情/周选择器
      today/          # 今日统一日程页（课程 + 个人日程 + 冲突检测 + 农历/节日/节气问候）
      editor/         # 课程新增/编辑表单
      auth/         # V1.4.0 Liquid Glass 原生短信登录与同步状态面板（NativeAuthPanel）
      importer/     # SAF 文件选择、导入预览页与教务在线同步 WebView 统一宿主
      settings/       # 学期/作息/系统日历/智能提醒/在线更新/液态玻璃设置页
      update/         # Liquid Glass 在线更新弹窗（版本对比、日志、进度、校验与确认安装）
      components/     # 统一 Liquid Glass 玻璃容器、胶囊按钮、1:1 直追弹性拖动导航栏（LiquidNavDragMath）与弹窗
      theme/          # Liquid Glass 浅/深色配色、硬件模糊分级策略与低饱和度色板
    widget/           # 小/中尺寸桌面小组件与跨日刷新接收器
    util/             # WeekMaskUtils / DateTimeUtils
    MainActivity.kt
    ScheduleApplication.kt
docs/
  DEVELOPMENT.md      # 技术架构、数据模型与扩展设计说明
  TEST_REPORT.md      # 单元测试、真实样本验证与构建测试报告
```

## 构建与测试方式

### 环境要求

- JDK 17（例如 Eclipse Temurin JDK 17）
- Android SDK Platform 35 与 Build-Tools 35.0.0
- 在项目根目录配置 `local.properties`（`sdk.dir=<你的 Android SDK 路径>`）

### 常用命令

```bash
# 运行全部 JVM 单元测试
./gradlew testDebugUnitTest

# （可选）使用本地真实教务导出 Excel 运行解析核验（不会将个人数据写入源码或 APK）
./gradlew testDebugUnitTest -DrealExcelPath="/absolute/path/to/schedule.xlsx"

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（已开启 R8 压缩与资源裁剪）
./gradlew assembleRelease
```

APK 输出路径：
- Debug：`app/build/outputs/apk/debug/app-debug.apk`
- Release：`app/build/outputs/apk/release/app-release.apk`
