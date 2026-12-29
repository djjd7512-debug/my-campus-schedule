# 测试与验收报告（TEST_REPORT.md）

> **测试原则**：严格区分**已执行的构建测试**、**JVM 单元测试**、**真实课表双样本自动化验证**与**尚未执行的真机/模拟器测试**，不虚报任何未经实际运行的验证项。

---

## 1. 构建与静态检查测试（已执行并全部通过）

| 检查项 | 命令 / 工具 | 结果 | 产物与指标 |
| --- | --- | --- | --- |
| Kotlin + Compose + KSP (Room) 编译 | `gradle compileDebugKotlin compileReleaseKotlin` | **PASS** | 0 编译错误，0 编译告警；自动导出 Room Schema `app/schemas/com.personal.campus.schedule.data.local.database.ScheduleDatabase/1.json` |
| Android Lint Vital 检查 | `:app:lintVitalRelease` | **PASS** | 0 Fatal/Error |
| Debug APK 构建 | `gradle assembleDebug` | **PASS** | `app/build/outputs/apk/debug/app-debug.apk`（18,068,824 B / 17.23 MB） |
| Release APK 构建（R8 + 资源裁剪） | `gradle assembleRelease` | **PASS** | `app/build/outputs/apk/release/app-release.apk`（1,732,661 B / **1.65 MB**，已使用 debug key 签名便于直接安装测试） |
| 安装包隐私与合规自检 | ZIP 条目扫描 | **PASS** | APK 共 101 个条目，**0 个**个人课表/Excel/`dataset.json` 文件被打包；`AndroidManifest.xml` 无 `INTERNET` 权限、无全盘存储权限 |
| 原始文件完整性核对 | 文件大小与时间戳核查 | **PASS** | 原始参考 APK、教务原始课表 Excel 与修改版课表 Excel 均保持只读未改动 |

---

## 2. JVM 单元测试结果（16/16 全部通过）

测试命令：
```bash
gradle testDebugUnitTest --rerun-tasks --console=plain \
  -DoriginalExcelPath="<教务原始课表路径>" \
  -DmodifiedExcelPath="<修改版兼容样本路径>"
```

| 测试套件 | 用例数 | 通过 | 失败 | 跳过 | 覆盖范围 |
| --- | --- | --- | --- | --- | --- |
| `WeekMaskUtilsTest` | 4 | 4 | 0 | 0 | 连续周、单周、双周（`1-15周(单)`/`2-16双周`）、不连续周（`6,10-16周`/`7-15,17-18周`/`5-8,10-16周`）解析、格式化及单周位增删 |
| `WeekCalculatorTest` | 2 | 2 | 0 | 0 | 未开学/学期中/已结课判定、跨周计算、非周一开学日期自动对齐周一 |
| `ResolveScheduleUseCaseTest` | 3 | 3 | 0 | 0 | 非破坏性单周修改/单周删除补丁叠加、部分重叠节次冲突检测与双列分配、今日课程状态（已结束/进行中/下一节/未开始）判定 |
| `CcsutExcelParserTest` | 4 | 4 | 0 | 0 | 合成 `.xlsx`（`inlineStr`）、合成 `.xlsx`（`sharedStrings.xml`）、合成 `.xls`（BIFF8）、垂直合并单元格、单格多课、备注行提取、损坏/非 Excel 文件异常拦截 |
| `RealExcelSampleVerificationTest` | 3 | 3 | 0 | 0 | 教务原始课表全量核验、AI 修改版兼容样本全量核验、两份样本差异精准比对（通过外部系统属性传入路径，不向源码或 APK 写入任何个人数据） |
| **合计** | **16** | **16** | **0** | **0** | **100% 通过** |

---

## 3. 长沙工业学院真实课表双样本核验详情

### 3.1 样本格式对比与适配验证

| 维度 | 样本 A：教务系统原始导出（标准依据） | 样本 B：修改版副本（兼容性测试） | 解析器实测结果 |
| --- | --- | --- | --- |
| 文件容器与编码 | `.xlsx`（OOXML，使用 `xl/sharedStrings.xml` `t="s"`，节次为浮点 `<v>1.0</v>`，工作表关系 `rId3`） | `.xlsx`（OOXML，无 `sharedStrings.xml`，使用 `t="inlineStr"`，节次为整型 `<v>1</v>`） | **两者均 100% 正常解析，0 告警** |
| 识别学期 | `2026-2027学年第1学期` | `2026-2027学年第1学期` | **一致** |
| 最大周次 | 第 18 周 | 第 18 周 | **一致** |
| 合并后排课条数 | **34 条**（自动合并连续 2 节及周二/周日 5-8 节 4 连堂） | **35 条**（原 34 条 + 周四 5-6 节第 17 周补课 1 条） | **逐条核对 100% 准确** |
| 备注行（第 15 行） | 空白换行符 → 识别为 `null`（不污染课表、不展示空备注） | 含元旦补课说明 → 正确提取至预览备注区 | **符合预期** |
| 多课程同格与不连续周次 | 含单格 2/3/4 门课、如 `6,10-16周`、`5-8,10-16周`、`7-15,17-18周` | 同左，额外增加周四 5-6 节双课同格 | **全部精准拆解与合并** |
| 去重语义指纹唯一性 | 34/34 唯一 | 35/35 唯一；与原表差集精准为周四 5-6 节第 17 周 1 条 | **重复导入保护验证通过** |

### 3.2 开发过程中发现并修复的问题

1. **`OverridePayload` 纯 JVM 兼容性问题**：初版使用了 Android SDK 的 `org.json.JSONObject`，在本地 JVM 单元测试时因 Android Stub 报错。已重构为无依赖的纯 Kotlin JSON 序列化/反序列化，实现领域层零 Android 依赖且单测 100% 通过。
2. **主题切换时课程卡片颜色跟随问题**：初版局部使用了 `isSystemInDarkTheme()`，在手动切换浅色/深色主题时会与系统主题冲突。已改为在 `MyCampusScheduleTheme` 中提供 `LocalIsDarkTheme`，确保课程色板与用户手动选择的主题模式完全一致。
3. **JExcelApi 配置与图标弃用告警**：修复 `WorkbookSettings.setSuppressWarnings(true)` 调用及 `Icons.AutoMirrored.Rounded.Notes` 弃用提示，达成 0 编译告警。

---

## 4. 尚未完成的真机专项验收项

以下依赖**物理真机与真实桌面环境**的交互项目尚未在实体手机上完成实测（注：APK 安装、冷启动、浅/深色渲染及 WebView 认证页展示已在本地 API 35 官方模拟器完成验证，详见第 6.2 节）：

- [ ] APK 在真实物理手机（Android 8.0–15，含厂商 ROM）上的安装、流畅度与手势导航适配；
- [ ] SAF 系统文件选择器在不同品牌手机（小米/华为/OPPO/vivo/原生 Android）上选择本地 `.xlsx`/`.xls` 文件的交互体验；
- [ ] Room 数据库在真机应用强杀退出、手机重启后的实际持久化表现；
- [ ] 课程编辑表单弹窗（实体输入法弹出避让、周次网格点选、单周/全周修改后界面刷新）的实际交互；
- [ ] 桌面小组件（小尺寸「下一节课」与中尺寸「今日课表」）在真实桌面启动器上的添加、缩放、深浅色外观、点击跳转以及跨日 `00:05` 自动刷新效果；
- [ ] 深色模式/浅色模式切换时各页面在实体屏幕上的视觉对比度检查。

---

## 5. 已知限制与后续 V1.1 规划

1. **导入后默认开学日期**：教务导出 Excel 中不包含学期第一周周一的具体日历日期，导入后会保留/提示用户在「设置 → 学期设置」或导入预览页中确认开学日期（2026-2027-1 学期如为 `2026-09-07` 可一键选定）。
2. **签名说明**：当前 `app-release.apk` 使用本地 debug keystore 签名以便直接安装与覆盖升级验证；正式长期个人使用或分发前建议配置独立 Release Keystore。

---

## 6. V1.1 在线同步验证版（预验证阶段）测试记录

> **重要声明**：V1.1 在线同步功能目前处于**模拟器渲染验证完成 + 真机账号联调待实测阶段**。在真实安卓手机完成学校统一身份认证（真实账号/密码/短信验证码/滑块）、aTrust 网关已登录会话跳转与真实课表导出联调前，**不将在线同步功能标记为完整测试通过**。

### 6.1 V1.1 已通过的自动化与构建验证

| 检查项 | 结果 | 详情 |
| --- | --- | --- |
| V1.0 基线 Git 标签 | **PASS** | 已在提交 `1992af8` 创建附注标签 `v1.0.0`，V1.1 保持包名 `com.personal.campus.schedule` 与签名一致、升级至 `versionCode=2 / versionName=1.1.0` |
| V1.0 回归单元测试（含两份真实课表样本） | **PASS** | 16/16 全部通过，V1.0 解析器、周次计算、非破坏性编辑与冲突处理零回归 |
| V1.1 新增单元测试（`JwxtSyncFlowTest`） | **PASS** | 9/9 全部通过（合计 **25/25 通过**）：覆盖脱敏日志防泄漏（含 JS Console 错误中的凭据/Cookie/Token/Query/xhid 脱敏）、标准移动端 UA 清洗（移除 `; wv)` 与 `Version/x.x`）、域名与快捷入口回退策略、`getXlzc` `ret==0` 严格校验、RFC 5987 文件名提取、`queryKbForXsd`/`getZclistByXnxq`/`sdpkkbList` 解析、下载返回登录 HTML 拦截与临时文件强制清理、首次同步/覆盖保护/冲突确认策略 |
| V1.1 Debug / Release APK 构建与 LintVital | **PASS** | `app-debug.apk`（18,339,683 B / 17.49 MB）、`app-release.apk`（1,822,285 B / 1.74 MB），`proguard-rules.pro` 已保留 `@JavascriptInterface` 桥接方法，仅新增 `android.permission.INTERNET` 权限，0 编译告警，`:app:lintVitalRelease` 通过 |

### 6.2 轻量化官方 Android Emulator + ADB 自动化验证（已执行并通过）

已在本机独立工具链目录配置轻量化官方 AOSP Android 15 虚拟设备（`campus_api35_lite`，WHPX 硬件加速，1536 MB 内存，无 Google Play 冗余镜像，未修改 BIOS 或系统权限），并通过 ADB 完成以下实测验证：

| 验证项 | 验证方式（ADB / 模拟器） | 结果 | 实测结论 |
| --- | --- | --- | --- |
| Release APK 安装与冷启动 | `adb install -r app-release.apk` + `adb shell am start` | **PASS** | 安装成功，冷启动直接进入周课表首页，无崩溃（Logcat 仅见常规模拟器 EGL/HWUI 提示） |
| 认证跳转链实测 | 自动点击「同步课表」观察 WebView 跳转与脱敏诊断日志 | **PASS** | 自动完成 `tls.ccsut.cn` → `zts.ccsut.cn` → `auth.ccsut.cn/backstage/cas/login` 跳转并准确进入 `AWAITING_USER_AUTH` 状态 |
| 登录表单空白修复验证（浅色 + 深色模式） | `cmd uimode night no/yes` + `screencap` 逐项视觉核对 | **PASS** | 修复 `WebView` `MATCH_PARENT` 布局参数、关闭 Android 13+ 算法强暗（`isAlgorithmicDarkeningAllowed = false`）、清洗 `; wv)` UA 标记、启用 `MIXED_CONTENT_COMPATIBILITY_MODE`（保持严格校验证书）及 `.navigationBarsPadding()` 后，学校徽标、背景图、`扫码登录 / 密码登录 / 验证码登录` 全部标签与输入框均清晰完整渲染，底部说明文字不再与导航栏重叠 |
| 脱敏诊断与渲染探针 | 点击顶部诊断图标与「采集渲染」按钮 | **PASS** | 正常捕获主页面与子资源网络/HTTP 错误、脱敏 JS 控制台错误（已捕获 `zts.ccsut.cn` 跳转前无害的 Promise rejection），且日志中零凭据/Cookie/Token/Query 泄漏 |

### 6.3 V1.1 ⏳ 待真机实测项目（尚未通过验证）

以下涉及真实学校账号与滑块验证的真机联调项**尚未验证**，需用户在真实安卓手机安装本次更新后的 APK 后手工验证；如遇异常可通过同步页右上角「脱敏诊断日志（虫子图标）」点击「采集渲染」并复制日志反馈：

- [ ] **⏳ 待真机验证**：在真实手机（含厂商定制 WebView 内核与手势导航）上确认 `auth.ccsut.cn` 登录表单渲染及滑块验证码（TianAiCaptcha）拖拽交互；
- [ ] **⏳ 待真机验证**：使用本人学校账号完成密码/短信验证码 + 滑块登录后，深信服 aTrust 网关（`zts.ccsut.cn`）在 WebView 内的跳转、设备校验及 Cookie 保持；
- [ ] **⏳ 待真机验证**：登录完成后从 `ehall.ccsut.cn` 自动跳转至 `tls.ccsut.cn` 并通过同源 `getXlzc (ret == 0)` 确认会话；
- [ ] **⏳ 待真机验证**：自动定位 `queryKbForXsd` 并触发官方 Excel 导出 / 同源 `fetch(..., { credentials: 'include' })` 下载衔接及导入预览；
- [ ] **⏳ 待真机验证**：会话复用（退出同步页后再次点击「同步课表」是否免重复登录直接同步）；
- [ ] **⏳ 待真机验证**：当学校页面限制自动导出时，降级至同源接口 / 手动导出 / 系统浏览器 / 本地 Excel 导入的可用性。

---

## 7. V1.1 液态玻璃视觉重构与两轮模拟器视觉迭代验收（已执行并通过）

> **说明**：用户已在真机验证通过学校身份认证、滑块验证、内置浏览器访问教务系统、手动导出 Excel 及客户端自动接管导入流程；本次视觉重构严格保持认证核心流程、Excel 解析器、Room 数据库 v1 结构、应用包名（`com.personal.campus.schedule`）与签名身份完全不变，支持直接覆盖安装并保留既有课表数据。

### 7.1 构建、回归单测与隐私合规检查

| 检查项 | 结果 | 实测指标 |
| --- | --- | --- |
| Kotlin + Compose + KSP 编译（Debug & Release） | **PASS** | 0 编译错误，**0 编译告警** |
| JVM 全量单元测试（含真实课表双样本与同步脱敏单测） | **PASS** | **25/25 全部通过**（零回归） |
| `:app:lintVitalRelease` 静态检查 | **PASS** | 0 Fatal / Error |
| Release APK 构建（R8 + 资源裁剪） | **PASS** | `app/build/outputs/apk/release/app-release.apk`（1,799,657 B / **1.72 MB**，支持直接覆盖安装，零新增三方依赖） |
| Debug APK 构建 | **PASS** | `app/build/outputs/apk/debug/app-debug.apk`（18,621,481 B / 17.76 MB） |
| APK 隐私合规检查 | **PASS** | 0 个个人课表/Excel/`dataset.json` 被打包；未新增任何非必要依赖或权限 |

### 7.2 模拟器两轮视觉实测与自主迭代记录（API 35 `campus_api35_lite`）

使用纯合成非个人测试课表（17 条排课，含 2 节/4 节连堂、单日 4 门课及周四 3-4 节双课冲突）在本地 Android 15 官方模拟器上完成**两轮完整浅色 + 深色视觉实测**：

- **第一轮实测发现的视觉与交互问题**：
  1. 深色模式下主按钮、今日高亮胶囊与「下一节课」标签使用浅冰蓝底色配纯白文字，对比度偏低；
  2. 课程编辑弹窗全屏展开时顶部标题距离状态栏过近，且「周一–周日」芯片折行导致「周日」孤立占第二行；
  3. 冲突课程详情弹窗在部分展开高度下底部操作按钮需滚动可见，且半透明弹窗底色透明度偏高导致背后未模糊课表文字轻微透出；
  4. 设置页滚动到底部时「关于与隐私」文字贴近三键系统导航栏图标；
  5. 系统深浅色切换重建 Activity 时底部标签重置回首页；
  6. 存在 1 条 Kotlin 冗余空判断编译告警（`LiquidGlass.kt:279`）。
- **第二轮修复与复测验证结果（全部 PASS）**：
  - [x] 覆盖安装新版 Release APK（`adb install -r`），验证 Room 数据库既有课程 100% 保留，Logcat 零崩溃；
  - [x] 引入深浅色独立高对比度按钮渐变 token（`accentFillStart`/`accentFillEnd`），深色模式主按钮、今日胶囊与状态徽章对比度清晰锐利；
  - [x] 课程编辑弹窗增加状态栏安全距，7 天星期选择器重构为对称单行胶囊栏；
  - [x] 冲突课程详情与周选择器弹窗启用完整展开、内部滚动与细腻高磨砂不透明度，底部按钮完整可见；
  - [x] 主容器新增底部平滑渐隐保护层并修正滚动内边距，悬浮液态玻璃导航栏实时背景模糊与系统三键导航栏和谐共存；
  - [x] 使用 `rememberSaveable` 保持当前标签页状态，深浅色切换不跳回首页；
  - [x] 周四 3-4 节冲突并排卡片优化内边距与行数，「形势与政策」「计算机网络」完整显示无省略截断；
  - [x] 内置浏览器仅重构客户端玻璃工具栏与快捷胶囊，验证 `auth.ccsut.cn` 官方认证页保持原样完整渲染；
  - [x] 桌面小组件（小尺寸「下一节课」与中尺寸「今日课表」）完成 Android `RemoteViews` 原生能力范围内的半透明磨砂渐变 + 亮边描边 + 浅/深色双主题适配。

### 7.3 待真机体验确认项

- [ ] 实体手机不同品牌桌面启动器上的双尺寸半透明磨砂小组件视觉表现；
- [ ] 真机长列表滑动及旧版 Android（Android 8–11 无硬件实时模糊自动降级路径）上的流畅度体验。
