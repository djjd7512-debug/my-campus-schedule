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

---

## 8. V1.1 液态玻璃交互与中性烟灰/乳白材质精修验收（已执行并通过）

参考现代流体玻璃交互规范与中性烟灰/乳白材质方向，完成全局配色克制化、实心/线性图标高对比度升级与悬浮底部导航栏弹性手势引擎重构（`InteractiveLiquidGlassNavBar`），并在 Android 15 模拟器上完成**动态触控录屏 + 多场景交互验证**：

### 8.1 动态手势与材质实测项（全部 PASS）

| 验证场景 | 模拟器实测方法 | 结果 | 实测结论 |
| --- | --- | --- | --- |
| 连续横向拖动 + 边缘过拉形变 | `input motionevent DOWN/MOVE/UP` + `screenrecord` 6Mbps 录屏逐帧核验 | **PASS** | 悬浮烟灰/乳白玻璃胶囊实时跟随手指产生弹性位移与保面积果冻拉伸；透明凸面晶态透镜居中锁定触点，边缘过拉具备自然阻尼 |
| 快速变向与零提前切换页面 | 单次连续手势内执行 `周课表 → 设置 → 边缘过拉 → 快速回拉至周课表 → 滑回今日松手` | **PASS** | 拖动全程仅图标在「高对比实心 ↔ 低对比线性」间动态响应并触发细微触觉反馈，背景页面保持完全静止无闪烁；松手瞬间以自然弹簧回弹并唯一一次提交目标页面 |
| 普通点击切换与防误触穿透 | 常规 `input tap` 切换「设置」「周课表」「今日」 | **PASS** | 响应即时、弹性微缩自然，且消费触控事件避免点击穿透至底层课表卡片 |
| 中性烟灰（深色）与乳白（浅色）玻璃材质 | 深色纯黑 `#000000` + 中性烟灰玻璃；浅色珍珠白 `#F5F5F7` + 乳白玻璃，无固定蓝绿填充与纯色块 | **PASS** | 顶部高光、底部反光与自然阴影层次清晰，硬件实时模糊下背景卡片色彩可柔和透出 |
| 低性能「轻盈省电」降级模式 | 设置页切换「轻盈省电」关闭硬件模糊并实测横向拖动 | **PASS** | 弹性位移、拉伸与透镜交互 100% 流畅保留；经实测发现无模糊状态下底层文字略微透字后，已将降级底色不透明度微调至高可读磨砂层 |
| 全量回归测试与构建检查 | `testDebugUnitTest` + `assembleRelease` + `lintVitalRelease` | **PASS** | **25/25 单元测试通过**，0 编译警告，0 Lint 错误，支持保留包名与签名直接覆盖安装 |

---

## 9. V1.1.2 教务系统全自动课表同步优化验收记录

> **重要声明**：本次更新仅优化教务在线同步自动化链路，完整保留既有的液态玻璃 UI、已验证的身份认证流程、Room 数据库 v1 结构、应用包名（`com.personal.campus.schedule`）与签名身份（升级至 `versionCode=3 / versionName=1.1.2`）。涉及真实学校账号密码、滑块验证与线上教务页面的端到端完整链路**尚未在真机实测**，明确留待用户在真实安卓手机上验证，不虚报通过。

### 9.1 已执行的构建、静态检查与单元测试（全部 PASS）

| 检查项 | 执行方式 | 结果 | 实测结论 |
| --- | --- | --- | --- |
| JVM 全量单元测试 | `gradlew testDebugUnitTest`（含外部原始/修改版双份真实 `.xlsx` 样本） | **PASS** | **27/27 全部通过**（原 V1.0 16 项 + V1.1 同步模块 11 项）：覆盖教务首页/课表页/打印子页 URL 分类、学期格式归一与学期变更检测、首次导入/学期变更/覆盖记录/手动课冲突/空表及课程锐减完整性确认策略、脱敏日志、自动化 JS 零坐标/零凭据/同源 iframe/`MutationObserver` 契约校验 |
| Android LintVital 与 Release R8 构建 | `gradlew lintVitalRelease assembleRelease assembleDebug` | **PASS** | 0 编译告警，0 Lint 错误；Release APK **1,832,421 B（1.75 MB）**，Debug APK **18,348,943 B（17.50 MB）** |
| Release APK 隐私与合规审计 | ZIP 全条目扫描 | **PASS** | 共 131 个条目，**0 个**个人课表、Excel、`dataset.json` 或 `androidTest` 模拟 HTML 被打包；保留严格 SSL 校验（主窗口及弹窗均拒绝证书错误） |

### 9.2 模拟器真实 Android Chromium WebView 自动化测试与回归验证（4/4 + 覆盖安装全部 PASS）

在官方 Android 15 模拟器（`campus_api35_lite`，真实 Android Chromium WebView 内核）通过 `connectedDebugAndroidTest`（纯 `androidTest` 内存拦截 `https://tls.ccsut.cn/...` 模拟 DOM，不联网、不触碰真实学校账号、不进入 Release APK）完成以下端到端执行验证：

| 场景 | 实测结果 | 验证内容 |
| --- | --- | --- |
| 1. 异步菜单 → 同源 `iframe` → 课表就绪 → 「打印」下拉 → Excel 导出解析 | **PASS** | 真实 WebView 通过 `MutationObserver` 等待教务首页异步侧栏加载 → 自动点击「我的课表」→ 监听动态插入的同源 `iframe` 加载完成 → 等待加载遮罩消失且学期 `<select>`/课表网格/「打印」按钮就绪 → 点击「打印」后跳过 `导出PDF`、精准点击 `导出Excel` → `DownloadListener` 同源接管 `blob:` 并经 V1.0 `ScheduleImporter` 解析出全部课程且清空临时缓存 |
| 2. 「打印」弹窗含格式单选（PDF / Excel）+ 确定按钮 | **PASS** | 自动识别并勾选 `Excel` 格式单选框，随后点击「确定」触发导出并完成解析 |
| 3. 「打印」跳转独立打印预览子页（`printKb`） | **PASS** | 自动识别打印子页并执行 Stage 2 仅导出逻辑（避免重复点击「打印」死循环），成功触发 `导出Excel` 并解析 |
| 4. 「打印」打开 Layui 模态框内嵌同源打印 `iframe` | **PASS** | 自动捕获弹窗内新挂载的 `iframe` `load` 事件并点击内部「导出为Excel」按钮完成解析 |
| 5. 开发期实测捕获并修复的缺陷 | **FIXED** | 首轮真内核测试捕获到 `attachObservers` 在父文档已挂观察器后 `continue` 跳过后续动态插入 `iframe` 的 `load` 监听问题，已在三段自动化脚本全部修复并通过 4/4 复测 |
| 6. Release APK 覆盖安装与认证页回归 | **PASS** | `adb install -r app-release.apk` 覆盖安装成功，既有 Room 课表与液态玻璃首页 100% 保留；点击「同步课表」正常跳转至 `auth.ccsut.cn` 并完整渲染官方认证表单，Logcat 零崩溃（`Fatal=0`） |

### 9.3 ⏳ 待真机实测项（真实学校账号全自动链路）

- [ ] **⏳ 待真机验证**：使用本人学校账号在真机完成 `auth.ccsut.cn` 身份认证与滑块验证后，验证 `tls.ccsut.cn` 教务首页自动进入「我的课表」的实际 DOM 匹配情况；
- [ ] **⏳ 待真机验证**：验证真实教务个人课表页的课程网格、学期选择器及「打印」→ Excel 导出入口自动操作与下载接管；
- [ ] **⏳ 待真机验证**：验证已登录会话复用免重登直连同步、同课表无冲突自动更新并自动关闭 WebView、以及跨学期/存在手动修改记录时自动弹出确认预览页的真实体验；
- [ ] **⏳ 待真机验证**：若真实线上页面结构超出预设选择器，验证自动降级至手动辅助模式（停留在课表页保留一键手动点击导出）及脱敏诊断日志记录的可用性。

---

## 10. V1.1.3 真机日志定位修复与打印页面接续回归验收（已执行并通过）

根据真机首次实测脱敏诊断日志（`https://tls.ccsut.cn/admin` → `getXlzc http=200 retZero=true` → `sem=false` 误判课表就绪 → 点击打印后 `target=_blank` 跳转 `https://tls.ccsut.cn/admin/indexMain/b3205e6900c846d1acfdc9f5bcb086ae` 后原 `MutationObserver` 失效并沉默至 22s 超时），逐项完成以下根因修复与回归验证（升级至 `versionCode=4 / versionName=1.1.3`，包名、签名与液态玻璃 UI 保持不变）：

### 10.1 根因修复清单

1. **教务首页（`/admin`）迷你课表防误判**：区分 `JWXT_HOME`（`/admin`）与 `JWXT_MODULE_SHELL`（`/admin/indexMain/...`），禁止将不含学期控件（`sem=false`）的 `/admin` 首页迷你课表识别为个人课表页，确保先点击「我的课表」进入真实个人课表模块；同时记录白名单关键词命中日志（`clicked_menu_nav|kw=我的课表`）。
2. **`sem=false` 课表就绪检测收紧**：`stronglyReady` 必须同时满足无加载遮罩、`hasSemesterControl`（兼容原生 `<select>` 与 Layui/ElementUI/AntD 自定义学期控件）、课程网格数据与打印/导出按钮可见；仅在已确认的非首页课表文档经历静默等待后才允许 `settled-without-sem` 降级并明示日志。
3. **打印入口范围约束**：`scorePrintElement` 屏蔽全局侧栏/导航菜单与无关打印模块（成绩单/学籍证明/准考证/考表等），优先在已确认课表文档/同源 `iframe` 内定位打印与导出入口。
4. **`target=_blank` 跳转新页面接续注入 Stage 2 观察器**：在 `EXPORTING_EXCEL` 状态下，`JWXT_MODULE_SHELL` / `JWXT_SCHEDULE_PAGE` / `JWXT_APP` 的 `onPageFinished` 检测到页面跳转（`clickedPrintOnSchedulePage || url != exportOriginUrl`，消除点击回调与加载完成的竞态）后，立即重新注入 `printSubpageOnly=true` 的 `MutationObserver` 与递归同源 `iframe` `load` 监听器，支持直接 `导出Excel`、`id/class` 图标按钮、格式单选弹窗以及 FineReport 式「导出」下拉→「Excel」二级菜单，并在跳转 `loadUrl` 时保留 `tls.ccsut.cn` `Referer` 请求头；未命中时输出脱敏控件计数与特征标志。

### 10.2 自动化与构建验证结果

| 检查项 | 结果 | 实测详情 |
| --- | --- | --- |
| JVM 全量单元测试 | **PASS (27/27)** | 含 `JWXT_HOME` / `JWXT_MODULE_SHELL` 分类、双份真实 `.xlsx` 回归、学期变更/完整性保护、零坐标与脱敏契约校验 |
| 模拟器真内核 Chromium WebView 自动化测试（`connectedDebugAndroidTest`） | **PASS (6/6)** | 原有 4 项全部通过 + 新增 2 项真实日志复现回归测试：① `/admin` 首页含迷你课表（`sem=false`）与无关「成绩单打印」链接时准确跳过首页并点击「我的课表」进入 `indexMain` 异步 `iframe`、等待 `#xnxq` 加载后完成打印导出；② `EXPORTING_EXCEL` 阶段点击 `target=_blank` 跳转 `indexMain/b3205e...` 后自动重注 Stage 2 观察器，捕获异步打印 `iframe` 内「导出」下拉→「Excel(原样导出)」并完成解析 |
| Release 构建、LintVital 与隐私审计 | **PASS** | `app-release.apk` **1,832,421 B（1.75 MB）**，0 编译告警，0 Lint 错误，131 个条目，`PrivacyBadCount=0` |
| 模拟器覆盖安装烟雾测试 | **PASS** | `adb install -r` 覆盖安装成功，冷启动无崩溃（`FatalLogcatLength=0`） |
| 真实学校线上账号全自动导出闭环 | **⏳ 待真机实测** | 需用户在真实手机上覆盖安装 `v1.1.3` Release APK 验证线上打印页面实际导出效果 |

---

## 11. V1.1.4 润乾报表（Raqsoft）打印弹窗绿色 Excel 图标自动适配验收（已执行并通过）

基于真机实测截图与日志（已于 1.7 秒内全自动完成会话核验 → 点击 `queryKbForXsd` → 等待课表 25 格及学期控件就绪 → 自动打开 Layui「打印报表页面」并渲染 `/report/raqsoft/` 润乾报表），针对工具栏最左侧**无文字绿色 Excel 图标**完成精准适配（升级至 `versionCode=5 / versionName=1.1.4`，登录、自动导航、下载接管与液态玻璃 UI 均保持不变）：

### 11.1 修复与适配要点

1. **Stage 1 后保持观察器接续**：点击课表页导出/打印按钮后不再立即注销 `MutationObserver`，同时自动检测直接下载与新弹出的 Layui「打印报表页面」润乾报表 `iframe`（防重复点击 Stage 1 元素）。
2. **等待报表 `iframe` 初始化及课表渲染**：通过 `isReportFrameMeta` 与 `isReportDocRendered` 识别 `/report/raqsoft/` 或标题含「打印/报表」的模态 `iframe`（兼容单层与外栏+内表双层 `iframe`），等待 `readyState === 'complete'`、无加载遮罩且报表课表行渲染完毕后触发点击。
3. **无文字绿色 Excel 图标精准定位**：支持 `onclick`/`href`（`report1_saveAsExcel` 等）、`title`/`alt`/`aria-label`、`img[src]` 文件名、`class`/`id`（`ico_excel` 等）与计算样式 `background-image`，同时继承父级 `<a>`/`<li>`/`<td>` 的 `onclick`（兼容浮动图标子元素），并严格排除相邻 PDF、Word、打印及翻页图标。
4. **保底不跳离已打开报表页**：若报表页未定位到图标，停留在当前「打印报表页面」降级手动辅助并输出脱敏控件结构诊断，用户可一键手动点击。

### 11.2 验证结果

| 检查项 | 结果 | 详情 |
| --- | --- | --- |
| JVM 全量单元测试 | **PASS (27/27)** | 含双份真实 `.xlsx` 样本回归与润乾报表脚本契约校验 |
| 模拟器真内核 Chromium WebView 测试（`connectedDebugAndroidTest`） | **PASS (8/8)** | 原有 6 项全部通过 + 新增 2 项润乾报表复现测试：① `/admin` → `queryKbForXsd` iframe → `dckb()` 弹出「打印报表页面」`/report/raqsoft/showReport.jsp`（无文字图标栏 Excel/PDF/Word/Print）等待课表渲染后点击 `report1_saveAsExcel()` 完成下载解析；② 纯 `<img src="/report/raqsoft/images/excel.png">` + `addEventListener` 无 `onclick` 场景通过 `matchBy=img_src` 自动点击并解析 |
| Release 构建、LintVital 与隐私审计 | **PASS** | `app-release.apk` **1,848,809 B（1.76 MB）**，0 编译告警，0 Lint 错误，131 条目，`PrivacyBadCount=0` |
| 模拟器覆盖安装烟雾测试 | **PASS** | `adb install -r` 覆盖安装成功，冷启动正常（`FatalLogcatLength=0`） |
| 真机线上润乾报表自动点击下载闭环 | **⏳ 待真机实测** | 请在真机覆盖安装 `v1.1.4` Release APK 验证最后一次自动点击绿色 Excel 图标并回写本地课表的完整闭环 |

---

## 12. V1.1.5 润乾报表「导出Excel设置」弹窗全自动配置与确认验收（已执行并通过）

基于真机实测截图与日志（已于 2.27 秒内全自动完成会话核验 → 点击 `queryKbForXsd` → 课表就绪 → 弹出「打印报表页面」→ 自动点击绿色 Excel 图标 `matchBy=onclick tag=a score=150` → 弹出「导出Excel设置」弹窗），新增 Stage 3 弹窗自动化并升级至 `versionCode=6 / versionName=1.1.5`（登录、导航、下载解析与液态玻璃 UI 均保持不变）：

### 12.1 弹窗自动配置要点

1. **接续监听「导出Excel设置」弹窗**：点击润乾报表绿色 Excel 图标后不再提前启动 12s 下载超时计时器，继续通过 `MutationObserver` 与递归同源 `iframe`（深度上限扩至 6）定位标题含「导出Excel设置」的 EasyUI/模态弹窗容器。
2. **纯 DOM 精准操控单选框、复选框与确认按钮（零固定坐标）**：
   - 导出格式：主动从默认 `xls` 切换至 `xlsx`（兼容 `label[for]`、包裹 `<label>`、紧邻文本节点及分格 `<td>` 布局，匹配 `xlsx` / `2007`）。
   - 分页方式：确认选中「不分页」（若初始为「分页」则主动切回）。
   - 是否导出公式：确保保持未勾选（若被勾选则主动取消）。
   - 确定按钮：匹配弹窗内「确定」（含 EasyUI `.l-btn` / `span.l-btn-text`），严格排除「取消」。
3. **精准计时与全阶段脱敏日志**：记录 `excel_settings_dialog_detected` → `excel_settings_configured` → `clicked_excel_settings_confirm`，**仅在点击「确定」后**才将 `exportDownloadPending` 置为 `true` 启动 12 秒下载超时计时器。

### 12.2 验证结果

| 检查项 | 结果 | 详情 |
| --- | --- | --- |
| JVM 全量单元测试 | **PASS (27/27)** | 含双份真实 `.xlsx` 样本回归与「导出Excel设置」脚本契约校验 |
| 模拟器真内核 Chromium WebView 测试（`connectedDebugAndroidTest`） | **PASS (10/10)** | 原有 8 项全部通过 + 新增 2 项「导出Excel设置」弹窗测试：① 复现真机截图 EasyUI `.panel.window` + `.l-btn`（默认 `xls` + `不分页` + 公式未勾选），断言切至 `xlsx` 并点击「确定」后成功导出解析；② 极端初态（`xls` + `分页` + 公式已勾选 + 分格 `<td>` 标签），断言全部纠正为 `xlsx` + `不分页` + 公式未勾选后成功导出解析 |
| Release 构建、LintVital 与隐私审计 | **PASS** | `app-release.apk` **1,848,809 B（1.76 MB）**，0 编译告警，0 Lint 错误，131 条目，`PrivacyBadCount=0` |
| 模拟器覆盖安装烟雾测试 | **PASS** | `adb install -r` 覆盖安装成功，冷启动正常（`FatalLogcatLength=0`） |
| 真机线上弹窗确认到回写完整闭环 | **⏳ 待真机实测** | 请在真机覆盖安装 `v1.1.5` Release APK 验证「导出Excel设置」自动确认及本地课表自动更新闭环 |

---

## 13. V1.2.0 智慧日程、系统日历联动、智能提醒与人文关怀验收（已执行并通过）

在完整保留 V1.1.5 全自动教务同步、Liquid Glass 液态玻璃界面与弹性拖动导航栏、Excel 解析器、桌面小组件及现有 Room 数据库数据的基础上，升级至 `versionCode=7 / versionName=1.2.0`（Room 数据库 `v1 → v2` 非破坏性迁移 `MIGRATION_1_2`）。

### 13.1 自动化与模拟器实测验证矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | 中国传统节日、农历闰月与跨年公历转换（2024–2030） | **PASS** | `V12SmartAgendaAndCareTest` 验证 2024–2030 春节、2025 闰六月、2028 闰五月、大小月除夕（腊廿九/腊三十）及公农历往返互转全精确 |
| JVM 单元测试 | 二十四节气、移动节日、系统日历去重融合与庄重纪念日语气 | **PASS** | 验证 2025–2029 清明/夏至/冬至/立春、母亲节/父亲节移动日期、系统日历「休/补班」合并去重，以及国家公祭日/烈士纪念日/九一八事变纪念日/清明节严格禁用娱乐化祝福 |
| JVM 单元测试 | 单双周、单周调课/删除与补课对次日提醒的影响 | **PASS** | 验证单周补课覆盖周六时绝不误判为周末放假，验证单周停课后次日提醒切换为无课关怀，验证已确认放假无课日触发假期提醒 |
| JVM 单元测试 | 课程与个人日程冲突检测 | **PASS** | `ResolveDailyAgendaUseCase` 精准检出 timed 个人事件与课程重叠区间，正确隔离不冲突事件与全天事件 |
| JVM 单元测试 | 系统日历写入幂等去重与目标日历迁移 | **PASS** | `CourseCalendarSyncPlanner` 相同课表二次同步 `inserts=0, updates=0, deletes=0`；修改教室仅精准更新对应事件；切换目标日历生成迁移任务且仅操作本应用映射记录 |
| JVM 单元测试 | 提醒勿扰时段、去重、过期拦截与取消重排 | **PASS** | `ReminderSchedulePlanner` 验证跨午夜勿扰窗口（23:00–07:00）、相同 `dedupKey` 去重、超过 45 分钟过期通知拦截及课程删除后下一次提醒取消 |
| JVM 单元测试 | V1.0 / V1.1.5 原有核心功能全量回归 | **PASS (33/33)** | 27 项原有测试（含双份真实 `.xlsx` 样本 34/35 节排课与教务全自动导出契约）+ 6 项 V1.2 测试全部通过 |
| 模拟器仪器测试 | 系统 `CalendarContract` 真实读写、RRULE 重复事件、全天时区与外应用日程隔离 | **PASS** | `V12CalendarAndReminderInstrumentedTest` 在 Android 15 模拟器验证本地日历创建、重复事件展开、全天 UTC 边界、课程写入幂等性（二次同步 `inserted=0, updated=0`）及清除课程后外部日程零损伤 |
| 模拟器仪器测试 | 真实通知渠道创建、通知派发、去重防重与闹钟重排 | **PASS** | 在模拟器验证 4 个通知渠道、`NotificationManagerCompat` 派发与同键去重及 `AlarmManager` + `WorkManager` 重排 |
| 模拟器仪器测试 | V1.1.5 教务 WebView 全自动同步全量回归 | **PASS (12/12)** | 全部 10 项 `JwxtWebViewAutomationTest` + 2 项 V1.2 仪器测试零失败、零跳过 |
| 覆盖安装与迁移 | `v1.1.5 (Room v1)` 直接覆盖安装 `v1.2.0 (Room v2)` | **PASS** | `adb install -r` 覆盖安装成功，签名指纹一致，17 门已有课程经 `MIGRATION_1_2` 完整保留，`FatalErrorCount=0` |
| 后台调度验证 | 闹钟注册、周期对账与重启恢复配置 | **PASS** | `dumpsys alarm` 确认已注册 `ACTION_REMINDER_PRE_CLASS`、`ACTION_REMINDER_LAST_CLASS`、`ACTION_REMINDER_NEXT_DAY`、`ACTION_REMINDER_FESTIVAL`；`dumpsys jobscheduler` 确认 `WorkManager` 周期任务在线；Manifest 已注册 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `DATE_CHANGED` / `TIME_CHANGED` / `TIMEZONE_CHANGED` |
| 权限拒绝与撤销降级 | 撤销 `POST_NOTIFICATIONS`、`READ_CALENDAR`、`WRITE_CALENDAR` 后冷启与全页切换 | **PASS** | 三项权限全部撤销后冷启动并切换周课表/今日日程/设置页，`PermRevokedFatalCount=0`，周课表与核心课程展示完全不受影响 |
| 视觉与主题实测 | 浅色模式 / 深色模式 / 节日氛围 / 冲突高亮 / 真实系统通知栏 | **PASS** | 在 `emulator-5554` 实拍验证今日统一日程（问候、农历、冲突卡片、全天与定时个人日程）、2027-01-01 元旦轻氛围卡片、分组式设置页及下拉系统通知栏（浅/深色清晰可读，无文字重叠与截断） |
| Release 构建与隐私审计 | `lintVitalRelease` + `assembleRelease` + APK 条目审计 | **PASS** | `app-release.apk` **2,001,423 B（1.91 MB）**，137 个 ZIP 条目，0 编译告警，0 LintVital 错误，`PrivacyBadCount=0` |

### 13.2 待真机验证项目（模拟器无法充分覆盖）

以下能力受模拟器环境限制，需在真实 Android 手机上进一步观察确认，本报告明确不虚报通过：

- [ ] **⏳ 待真机实测 — 国产 ROM 后台保活与省电策略**：ColorOS / HyperOS / MIUI / OriginOS / HarmonyOS / MagicOS 等厂商系统的电池优化、自启动白名单与锁屏冻结机制下，跨夜 21:30 次日提醒、早八课前提醒及重启恢复的实际准时率。
- [ ] **⏳ 待真机实测 — 厂商系统日历与云同步账户兼容性**：真实手机上厂商自带日历（含内置中国法定节假日/调休订阅源、本地日历及 Google/小米/OPPO/华为/CalDAV 云同步日历）的读写兼容性与节日订阅字段差异。
- [ ] **⏳ 待真机实测 — 多日连续真实运行稳定性**：跨越工作日、补课周末、法定节假日及系统时区/日期变更后的长期提醒准时率与电量消耗表现。
- [ ] **⏳ 待真机实测 — 真实教务账号线上同步回归**：在真实手机使用本人学校账号验证 `v1.2.0` 覆盖安装后教务全自动同步及同步后自动触发提醒重排/系统日历增量更新闭环。

---

## 14. V1.2.1 顶部横幅通知、GitHub 在线更新与 P0 首次登录同步修复验收（已执行并通过）

在 V1.2.0 稳定版本基础上升级至 `versionCode=8 / versionName=1.2.1`（签名指纹 `47a5fe21...7da7311` 与包名 `com.personal.campus.schedule` 完全不变，支持覆盖安装无损保留 Room v2 数据、日历映射与 DataStore 设置）。

### 14.1 自动化与模拟器实测验证矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | P0 首次登录后会话阶梯重试、重载、预算防循环与重复下载防护 | **PASS** | `V121UpdatesBannersAndFirstLoginTest` 验证 4 次阶梯退避（600/1200/1800/2500ms）、`caslogin`/第 3 次单次重载、冷启 401 直引登录、6 次全局重定向上限、网关门户识别及 10s 重复下载屏蔽 |
| JVM 单元测试 | 顶部横幅/声音/振动独立渠道 ID 编码与旧渠道映射 | **PASS** | 验证 5 类渠道由 V1.2.0 键名准确映射至 `v2_*_b{0|1}_s{0|1}_v{0|1}` |
| JVM 单元测试 | GitHub Releases 解析、SemVer 比较、预发布/草稿过滤与跳过版本 | **PASS** | 验证真实 GitHub API JSON（含 `digest: sha256:...`、转义 Markdown 更新日志、多资产优选 `*release*.apk`）及 `prerelease`/`draft`/`skippedTag` 过滤 |
| JVM 单元测试 | APK 文件完整性、SHA-256、包名、版本降级与签名一致性校验 | **PASS** | 验证正常 ZIP/APK + SHA-256 放行，异常大小、篡改哈希、HTML 伪包、错误包名、同版本/降级及签名不匹配全部拒绝 |
| JVM 单元测试 | V1.0 / V1.1.5 / V1.2.0 全量回归 | **PASS (41/41)** | 全部 33 项原有单测（含双份真实 `.xlsx` 样本）+ 8 项 V1.2.1 新增单测全部通过 |
| 模拟器仪器测试 | P0 真实 Chromium WebView 首次登录故障复现与自动恢复 | **PASS** | `V121EmulatorRegressionTest` 实测 `auth.ccsut.cn` → 停滞的 `zts.ccsut.cn/portal/shortcut.html`（自动接续跳转）→ 连续 2 次 `getXlzc` HTTP 401（自动阶梯重试成功）→ `queryKbForXsd` iframe 导出 → 双重下载触发屏蔽（`acceptedDownloads=1`）并完整解析课表 |
| 模拟器仪器测试 | 真实 Android 15 通知渠道旧版迁移、三开关独立切换与零悬浮窗审计 | **PASS** | 预置 V1.2.0 `IMPORTANCE_DEFAULT` 渠道后验证自动删除旧渠道、5 个 `v2_*_b1_s1_v1` 渠道均达 `IMPORTANCE_HIGH`、切换声音/横幅无冗余渠道残留，且 Manifest 未申请 `SYSTEM_ALERT_WINDOW` |
| 模拟器仪器测试 | 真实 Android 15 `PackageManager` 签名/包名/版本号校验与 `FileProvider` | **PASS** | 使用已安装 APK 验证真实证书匹配放行、生产模式拦截同版本非升级，并验证 `content://...fileprovider` URI 生成 |
| 模拟器仪器测试 | 全量历史仪器测试回归 | **PASS (15/15)** | 10 项 `JwxtWebViewAutomationTest` + 2 项 V1.2 日历/提醒测试 + 3 项 V1.2.1 仪器测试全部通过（0 失败，0 跳过） |
| 升级兼容与数据留存 | `v1.2.0 (versionCode=7)` 直接覆盖安装 `v1.2.1 (versionCode=8)` | **PASS** | `adb install -r` 覆盖安装成功，签名指纹一致，原有 17 门课程与设置无损保留，`UpgradeFatalCount=0` |
| 渠道迁移与周期任务 | `dumpsys notification` & `dumpsys jobscheduler` 实时核验 | **PASS** | 确认旧 `channel_*` 标记 `mDeleted=true`，5 个 `v2_*_b1_s1_v1` 均处于 `mImportance=4 (IMPORTANCE_HIGH)`、`mVibrationPattern=[0,140,80,140]`；确认 2 个 WorkManager 周期任务（提醒对账 + 每 6 小时 GitHub 更新检查）在线 |
| 真实横幅与公开更新实测 | 顶部横幅实拍（浅/深色）+ 真实公开 GitHub API 在线检查 | **PASS** | 实拍捕获浅色与深色模式下屏幕顶部弹出的类微信系统横幅；点击「检查更新」匿名直连 `api.github.com/repos/djjd7512-debug/my-campus-schedule/releases/latest` 成功返回「当前已是最新稳定版本（v1.2.1）」 |
| Release 构建与安全审计 | `lintVitalRelease` + `assembleRelease` + `aapt2` 权限与隐私审计 | **PASS** | `app-release.apk` **2,051,015 B（1.96 MB）**，138 个 ZIP 条目，0 编译告警，0 LintVital 错误，`PrivacyBadCount=0`，`HasOverlayPerm=False` |

### 14.2 待真机验证项目

- [ ] **⏳ 待真机实测 — 首次清除会话后的真实教务账号首次登录全自动同步**：请在真机清除同步会话（点击「重新登录」）后完成一次真实统一身份认证与滑块验证，观察是否无需退出重进即可自动完成跳转、会话重试核验与课表同步。
- [ ] **⏳ 待真机实测 — 国产 ROM 顶部横幅默认策略**：ColorOS / HyperOS / MIUI / HarmonyOS 等系统对新装应用可能默认关闭「横幅通知/悬浮通知」开关，如未弹出顶部横幅，可在设置页点击「通知渠道」直达系统管理页开启。
- [ ] **⏳ 待真机实测 — 真实手机网络下跨版本在线下载与系统安装器覆盖升级**：待后续发布高于 `v1.2.1` 的稳定版时，在真机验证 Wi-Fi 自动预下载、液态玻璃更新弹窗进度展示及系统安装器确认覆盖升级全链路。

---

## 15. V1.3.0 同源 JSON API 优先同步、三级容错降级与校历作息自动同步验收（本地与模拟器已执行并通过）

在独立开发分支 `feat/v1.3.0-json-sync` 上基于 V1.2.1（`master @ 5cc92e2`）升级至 `versionCode=9 / versionName=1.3.0`（Room 数据库维持 v2 零迁移；签名证书指纹 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311` 与 V1.2.1 完全一致）。**本次构建的 Release APK 仅用于本地签名与覆盖安装测试，不代表正式对外发布。**

### 15.1 本地单元测试、模拟器回归与升级验证矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | `/xsd/` 主路径修复、404 兼容路径、同源校验与相对路径白名单 | **PASS** | `V130JsonSyncAndCalendarMetaTest` 验证 `isTrustedJwxtOrigin`（仅放行 `https://tls.ccsut.cn`）与 `isAllowedL1RequestTarget`（拦截外部域、HTTP、`..` 路径遍历与非白名单接口） |
| JVM 单元测试 | HTTP 403 精细分类（区分网关/权限拒绝与真实会话过期） | **PASS** | 明确验证 aTrust/zts/WAF 403 → `GATEWAY_REJECTED + DEGRADE_TO_L2_EXCEL`、接口权限 403 → `PERMISSION_DENIED + DEGRADE_TO_L2_EXCEL`（绝不盲目触发重登）；仅 401/CAS 登录跳转/登录表单/明确过期报文 → `AUTH_EXPIRED + PROMPT_RELOGIN` |
| JVM 单元测试 | 开学日期、总周数与作息时间严格一致性校验 | **PASS** | 验证乱序 `zclist`/`jcsjszList` 排序、周一对齐与正常 20 周/8 节通过；验证非法日期、跨学期错配日期、异常周数（3 周/42 周）、少于 4 节、节次不连续、起止倒置、5 分钟异常时长与时间重叠均被拦截并保留本地数据 |
| JVM 单元测试 | `sdpkkbList` 全字段模拟数据解析与周次规则 | **PASS** | 覆盖 `kcmc`/`tmc`/`croommc`/`xingqi`/`djc`/`djs`、全量 HTML 实体解码、纯逗号/区间/单双周/不连续周次、连续节次合并、非连续节次拆分、同槽单双周并存、异常行跳过告警及 `ret != 0` 鉴权/业务分离 |
| JVM 单元测试 | 用户自定义开学日/作息时间保护与脚本/日志隐私脱敏 | **PASS** | 验证手动校准日期或自定义作息（含兼容老版本默认作息对比）触发确认提示；验证 JS 脚本同源/白名单/超时/零凭据契约及 `SyncDiagnosticLog` 对 `xhid`/`xh`/`xm`/`mobile`/12 位学号脱敏 |
| JVM 单元测试 | V1.0–V1.2.1 全量回归（含双份真实 `.xlsx` 样本） | **PASS (47/47)** | 全部 41 项历史单测（含 34/35 条真实 `.xlsx` 解析核验）+ 6 项 V1.3.0 新增单测全部通过 |
| 模拟器仪器测试 | L1 主通道 `/xsd/` 同源 JSON 同步全流程（真实 Chromium WebView） | **PASS** | `V130JsonSyncEmulatorTest` 验证登录态 `https://tls.ccsut.cn/admin` 直接经 `/admin/xsd/pkgl/xskb/queryKbForXsd` + 并发 `getZclistByXnxq` & `/admin/xsd/pkgl/xskb/sdpkkbList` 同步 3 门模拟课程、2026-09-07 开学日、20 周与 10 节作息，零菜单/iframe/报表跳转 |
| 模拟器仪器测试 | `/xsd/` 404 兼容回退 → HTTP 403 权限拒绝 → 自动降级 L2 Excel 导出 | **PASS** | 验证 `/xsd/` 404 回退至 `/admin/pkgl/...` 后遇 403 归类为 `PERMISSION_DENIED + DEGRADE_TO_L2_EXCEL`（未清空会话、未触发重登），无缝降级至 L2 网页导出并伴随补全校历信息 |
| 模拟器仪器测试 | L1 HTTP 401 真实会话过期终止重试与重登提示 | **PASS** | 验证遇 401 立即归类 `AUTH_EXPIRED + PROMPT_RELOGIN` 且仅请求 1 次（`l1Hits=1`），无无限重试或错误降级 |
| 模拟器仪器测试 | Room v2 事务写入开学日/作息、教学周计算、异常作息拦截与手动课保护 | **PASS** | 验证 `commitImport` 原子写入 `SemesterEntity`（`2026-09-07` / 20 周）与 10 节 `TimeSlotEntity`、`WeekCalculator` 准确算出第 3 周、手工课程在替换导入中零受损，且传入异常重叠作息时数据库原有 10 节作息保持完好 |
| 模拟器仪器测试 | V1.1.5 / V1.2.0 / V1.2.1 历史仪器测试全量回归 | **PASS (19/19)** | 10 项 WebView 自动化测试 + 2 项日历/提醒测试 + 3 项 V1.2.1（首登恢复/横幅渠道/APK 校验）测试 + 4 项 V1.3.0 测试全部通过（0 失败，0 跳过） |
| 本地测试包覆盖安装与兼容性 | `v1.2.1 (versionCode=8)` 直接覆盖安装本地测试 `v1.3.0 (versionCode=9)` | **PASS** | `apksigner` 确认签名指纹 `47a5fe21...7da7311` 与 `v1.2.1` 完全一致；`adb install -r` 覆盖安装成功，原有 17 条课表数据、并排冲突视图、5 个 `v2_*_b1_s1_v1` 顶部横幅渠道、2 个桌面小组件提供器与 WorkManager 周期任务完好保留，`UpgradeFatalCount=0` |
| 本地测试包构建与安全审计 | `lintVitalRelease` + `assembleRelease` + `aapt2` / ZIP 隐私审计 | **PASS** | 本地测试包 `app-release.apk` **2,067,403 B（1.97 MB）**，SHA-256 `149d6db89b9146988a14d4f6827d59b36fc6ab28a2dbaf409fd28b4f3f961d82`，0 编译告警，0 LintVital 错误，`PrivacyBadCount=0`，`HasOverlayPerm=False` |

### 15.2 待授权本人账号真机验证项目（未将未经授权的真实接口行为视为已验证）

以下真实线上行为未在开发阶段向学校服务器发起探测，须待取得授权后通过本人正常登录账号在真机实测确认：

- [x] **✅ 已通过本人真机验收（V1.3.0）**：在真实 Android 手机使用本人账号实测 L1 JSON 接口直连成功，完整获取 35 条排课、自动识别 `2026-2027学年第1学期`、官方开学日 `2026-09-07`、20 周与 10 节官方作息，保留有效登录态时课表同步耗时 < 1 秒。

---

## 16. V1.4.0 原生身份认证与登录体验优化验收（本地模拟测试、模拟器回归与升级验证已通过）

在独立开发分支 `feat/v1.4.0-native-auth` 上基于 V1.3.0（`master @ 93057e6`）升级至 `versionCode=10 / versionName=1.4.0`（Room 数据库维持 v2 零迁移；签名证书指纹 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311` 与 V1.3.0 完全一致）。**本次构建的 Release APK 仅用于本地测试与本人真机验收，尚未合并 `master` 或发布正式 GitHub Release。**

### 16.1 自动化测试、模拟器实测与同签名升级矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | 学号/手机号与 6 位验证码校验及展示打码 | **PASS** | `V140NativeAuthUnitTest` 验证 11 位手机号、12 位学号、非法格式拦截及 `138****5678` / `202****0304` 打码 |
| JVM 单元测试 | 短信发码响应分类（正常 / 频控 / 滑块挑战 / 403-404 不可用 / 账号异常 / 超时 5xx） | **PASS** | 验证 HTTP 200 成功、HTTP 429 + `Retry-After` / 中文秒数与分钟数频控、滑块挑战切换 WebView、403/404/405 自动回退官方网页、未绑定账号及超时/503 错误 |
| JVM 单元测试 | CAS 登录页检测与表单提交结果分类（正常 / 错码过期 / `75500006` / 滑块与强制改密） | **PASS** | 验证 `flowExecutionKey` 提取、跳离 `auth.ccsut.cn` 识别、验证码错误/过期并刷新令牌、`75500006` 在线冲突、可见滑块与强制修改默认密码自动切换 WebView |
| JVM 单元测试 | 持久化短信冷却单调不减（防页面重建重置、防缩短服务端频控） | **PASS** | 验证 15s 后重建仍保留 45s 剩余冷却、180s 服务端频控绝不被 60s 请求缩短、过期后自然归零 |
| JVM 单元测试 | 严格 JS Bridge 四重安全校验（来源 / 模式 / 阶段 / 请求 ID） | **PASS** | 验证 `https://auth.ccsut.cn` 与 `https://tls.ccsut.cn` 可信回调放行；拦截外部域、明文 HTTP、非目标模式、错误阶段与过期/伪造请求 ID |
| JVM 单元测试 | 认证后网关门户识别（`/portal` / `/app_center` / `/home` / `/`）与白名单校验 | **PASS** | 验证认证后各网关落点均可自动衔接教务 `caslogin`，前置认证路径不误判 |
| JVM 单元测试 | 原生认证 JS 脚本安全契约与脱敏日志全量打码 | **PASS** | 验证脚本同源校验、`AbortController`、零读取 Cookie/Storage；验证 `SyncDiagnosticLog` 对 `phone_msg###`、`password=`、`execution`、`flowExecutionKey`、手机号、学号、Cookie、Token 全量 `[REDACTED]` |
| JVM 单元测试 | V1.0–V1.3.0 全量回归（含双份真实 `.xlsx` 样本） | **PASS (54/54)** | 全部 47 项历史单测 + 7 项 V1.4.0 新增单测全部通过 |
| 模拟器仪器测试 | 端到端原生短信认证 → 网关跳转 → 自动 `caslogin` → V1.3.0 L1 JSON 同步（真实 Chromium WebView） | **PASS** | `V140NativeAuthEmulatorTest` 模拟完整闭环：无会话进入 `tls` → 跳转 `auth.ccsut.cn` → 提取 `flowExecutionKey` → `sendCode` 200 → 顶层表单 POST 提交 → `zts.ccsut.cn` 自动衔接 `caslogin` → L1 同步 2 门模拟课、2026-09-07 开学日与 10 节作息（零手动点击「教务系统」） |
| 模拟器仪器测试 | 验证码错误自动刷新 `flowExecutionKey` 并原地重试成功 | **PASS** | 首轮提交模拟返回「短信验证码错误或已过期」+ 新令牌 `e1s2_refreshed_key`，二次提交直接认证通过 |
| 模拟器仪器测试 | 滑块安全验证、HTTP 403 不可用回退官方网页 + 拦截非可信域名伪造回调 | **PASS** | 验证滑块响应归类 `SecurityChallengeRequired`、HTTP 403 归类 `NativeUnavailable`，且来自 `https://untrusted.example` 的伪造 `reportSendSmsResult` 回调被 Bridge Guard 严格拦截 |
| 模拟器仪器测试 | DataStore 持久化冷却、可选「记住账号」关闭即清空、本地清 Cookie 保留 Room 课表 | **PASS** | 验证默认关闭记住账号、开启持久化/关闭立清、90s 冷却跨快照保留且拒绝缩短、清理本机 Cookie 后 Room 课表完好留存 |
| 模拟器仪器测试 | V1.1.5–V1.3.0 全量历史仪器测试回归 | **PASS (23/23)** | 19 项历史仪器测试 + 4 项 V1.4.0 新增仪器测试全部通过（0 失败，0 跳过） |
| 视觉与异常复测 | 浅色/深色 Liquid Glass 原生登录页与设置页实拍 + 离线主框架错误修复验证 | **PASS** | 复拍验证断网场景下准确展示红软错误横幅与「重新连接学校认证服务」入口，浅/深色卡片层级清晰、无遮挡溢出；设置页「清除本地教务登录会话」清晰区分本地清会话与服务端注销 |
| 同签名覆盖安装与安全审计 | `v1.3.0 (vc=9)` → 本地测试 `v1.4.0 (vc=10)` 覆盖安装 + `lintVitalRelease` + 隐私审计 | **PASS** | `app-release.apk` **2,100,171 B（2.00 MB）**，SHA-256 `13d962e6b987a2ee7316c412ccc276f357b3946326ae01de70a0bf715e068184`，签名指纹与 V1.3.0 完全一致，`UpgradeFatalCount=0`，`PrivacyBadCount=0`，`HasOverlayPerm=False`，0 编译告警，0 LintVital 错误 |

### 16.2 待授权本人账号真机验收项目（未将模拟测试通过描述为真实认证成功）

开发阶段未对学校认证服务器发起任何真实请求，以下真机行为待您本人使用自己账号实测验收：

- [ ] **⏳ 待真机验收 — 真实 `sendCode` 短信验证码发送与频控表现**：验证本人 12 位学号与 11 位手机号在 `auth.ccsut.cn` 下是否可正常收到短信、频控倒计时是否准确，以及若现网触发滑块 `TAC` 时是否平滑原地切出官方 WebView。
- [ ] **⏳ 待真机验收 — 真实短信验证码提交与免手动点「教务系统」闭环**：验证原生表单提交 `phone_msg###` 后是否经 `zts.ccsut.cn` 自动衔接 `tls.ccsut.cn` 并直达 V1.3.0 L1 JSON 课表同步（不需手动点击「教务系统」）。
- [ ] **⏳ 待真机验收 — 异常/回退场景实测**：测试故意输错验证码的原地错误提示与重试、点击「官方网页登录」备用流程、以及清除本机登录会话后断网离线查看课表与小组件。
- [ ] **⏳ 待真机验收 — 真实手机 V1.3.0 → V1.4.0 同签名覆盖安装**：确认覆盖安装后已有 35 门课程、开学日、作息表、日历映射、提醒设置与横幅渠道无损保留。

---

## 17. V1.4.1 多源更新容错与液态玻璃底部导航栏 1:1 拖拽验收（已执行并通过）

在独立分支 `feat/v1.4.1-update-mirror-navigation` 上基于 V1.4.0（`master @ 2617f46`）升级至 `versionCode=11 / versionName=1.4.1`（Room 数据库维持 v2 零迁移；签名证书指纹 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311` 与历史版本完全一致）。

### 17.1 候选镜像实测结果与网络验证局限声明

> **网络环境与局限性声明（重要）**：本次镜像探测执行于 Windows 开发宿主机，检查发现系统存在本地代理配置（`WinINET ProxyEnable=1, ProxyServer=127.0.0.1:7897`），且在 `UseProxy=False` 下直连 `api.github.com` 仍返回 HTTP 200（可能受本机透明/TUN 代理路由影响）。因此**当前开发环境无法严格模拟纯中国大陆无代理直连网络环境**；下表仅证实各候选镜像的真实 URL 拼接规则、GitHub API 支持差异、HTML 陷阱识别以及 2,100,171 B 完整 APK SHA-256 逐字节一致性，**纯国内无代理移动/校园网下的实际连通率与下载速度仍需真机验收确认**。

| 候选更新源 | URL 拼接规则 | GitHub API (`latest`/`list`) | `releases.atom` | 全量 APK（2,100,171 B）与 SHA-256 校验 | V1.4.1 接入决策 |
| --- | --- | --- | --- | --- | --- |
| **GitHub 官方直连** | 原规范 URL | ✅ HTTP 200（567ms / 493ms） | ✅ HTTP 200 | ✅ HTTP 200（1752ms，SHA-256 匹配） | **保留（版本检测 + 下载）** |
| **`https://edgeone.gh-proxy.com/`** | `<prefix><canonicalUrl>` | ✅ HTTP 200（1410ms / 400ms） | ✅ HTTP 200 | ✅ HTTP 200（851ms，SHA-256 匹配） | **接入（版本检测 + 下载，AUTO 默认首选镜像）** |
| **`https://gh-proxy.com/`** | `<prefix><canonicalUrl>` | ✅ HTTP 200（656ms / 565ms） | ✅ HTTP 200（453ms） | ✅ HTTP 200（960ms，SHA-256 匹配） | **接入（版本检测 + 下载）** |
| **`https://gh-proxy.org/`** | `<prefix><canonicalUrl>` | ✅ HTTP 200（594ms / 278ms） | ✅ HTTP 200 | ✅ HTTP 200（551ms，SHA-256 匹配） | **接入（版本检测 + 下载）** |
| **`https://hk.gh-proxy.com/`** | `<prefix><canonicalUrl>` | ✅ HTTP 200（1186ms / 392ms） | ✅ HTTP 200 | ✅ HTTP 200（824ms，SHA-256 匹配） | **接入（版本检测 + 下载）** |
| **`https://ghfile.geekertao.top/`** | `<prefix><canonicalUrl>` | ❌ HTTP 403（拒绝 API） | ❌ HTTP 404/530 | ✅ HTTP 200（1415ms，SHA-256 匹配） | **仅接入独立 APK 下载池（排除出检测）** |
| **`https://gh.dpik.top/`** | `<prefix><canonicalUrl>` | ❌ HTTP 403（拒绝 API） | 未启用 | ✅ HTTP 200（4936ms，SHA-256 匹配） | **仅接入独立 APK 下载池（排除出检测）** |
| `https://ghfast.top/` | `<prefix><canonicalUrl>` | ❌ 10s 超时 / 连接异常 | ❌ 超时 | ❌ 连接异常 | **淘汰（未接入）** |
| `https://ghproxy.net/` | `<prefix><canonicalUrl>` | ❌ HTTP 403（屏蔽 API） | ❌ HTTP 403 | ❌ 全量下载 10s 超时 | **淘汰（未接入）** |
| `ghproxy.cfd` / `ghproxy.link` | `<prefix><canonicalUrl>` | ❌ HTTP 200 返回 HTML 落地页 | ❌ 返回 HTML | ❌ HTTP 200 返回 HTML（非 ZIP） | **淘汰，并纳入防 HTML 陷阱单测样例** |

### 17.2 自动化测试、模拟器实测与同签名升级矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | 镜像 URL 拼接白名单与重定向 SSRF / HTTPS 防护 | **PASS** | `V141UpdateMirrorAndNavDragTest` 验证规范仓库 URL 拼接、非仓库/明文 HTTP/换行注入拦截、GitHub CDN 与镜像域 HTTPS 放行、`http://`/`127.0.0.1`/`10.*`/`192.168.*`/`169.254.*`/第三方恶意域拦截 |
| JVM 单元测试 | 独立检测/下载线路规划与 24h 路由缓存 TTL | **PASS** | 验证仅支持下载的镜像绝不进入检测规划、检测与下载独立缓存命中优先及过期失效恢复默认、手动线路偏好严格生效 |
| JVM 单元测试 | 并发对冲快切、API 403 → Atom 降级、HTML 陷阱/过期版本拦截 | **PASS** | 模拟官方直连挂起 4s 时对冲镜像 <1.5s 即刻胜出；模拟 API 403 限流无缝切换 `releases.atom` 解析；验证 HTML 落地页、畸形 JSON 与低于当前版本的旧版被拒绝 |
| JVM 单元测试 | APK 多源容错下载（HTML 陷阱 → 伪造签名/篡改包 → 合法签名源） | **PASS** | 验证路线 1 HTML 拦截、路线 2 即使伪造匹配 SHA-256 但签名不符仍被拒（证明本机签名证书为最终信任锚）、路线 3 自动切源成功并清理临时文件 |
| JVM 单元测试 | 底部导航栏 1:1 拖拽坐标映射、边界阻尼、快速变向与手势取消 | **PASS** | 覆盖 320dp@2x / 360dp@3x / 412dp@3.5x 多屏宽密度：区间内 `Δlens == Δfinger`（误差 `<0.01px`）且 `barTranslateX == 0`；越界柔和 `tanh` 阻尼；快速反向拖动、边界惯性吸附、点击切换与 `committed=false` 取消回滚 |
| JVM 单元测试 | V1.0–V1.4.0 全量回归（含双份真实 `.xlsx` 样本） | **PASS (64/64)** | 54 项历史单测 + 10 项 V1.4.1 新增单测全部通过（0 失败，0 跳过） |
| 模拟器仪器测试 | DataStore 线路偏好与独立检测/下载路由缓存持久化 | **PASS** | `V141EmulatorVerificationTest` 验证 `UpdateRoutePreference` 与双路由时间戳在真实 Android 15 DataStore 完整读写与规划命中 |
| 模拟器仪器测试 | 生产传输层明文 HTTP/回环拦截 + Android 15 真实 `PackageManager` 签名容错 | **PASS** | 验证生产传输拦截明文 HTTP 与回环 SSRF；验证 3 路容错中路线 1 HTML 拦截、路线 2 损坏 ZIP 被真实 `PackageManager` 拒绝、路线 3 真实签名 APK 通过完整校验 |
| 模拟器仪器测试 | `MainActivity` 实机触控流连续拖动、快速反向、`ACTION_CANCEL` 与点击 | **PASS** | 真实派发 `ACTION_DOWN/MOVE/UP/CANCEL` 触控序列驱动 `InteractiveLiquidGlassNavBar`，全程零崩溃、零状态卡死 |
| 模拟器仪器测试 | V1.1.5–V1.4.0 全量历史仪器测试回归 | **PASS (26/26)** | 23 项历史仪器测试 + 3 项 V1.4.1 新增仪器测试全部通过（0 失败，0 跳过） |
| 同签名覆盖安装与视觉实拍 | `v1.4.0 (vc=10)` → `v1.4.1 (vc=11)` 覆盖安装 + 浅/深色更新线路与拖拽中段实拍 | **PASS** | `adb install -r` 同签名直接覆盖升级成功（`UpgradeFatalCount=0`）；实拍确认深/浅色「应用更新（多源容错）」线路芯片清晰换行无遮挡、拖动中段水滴精确居中于触控点下方（1:1 跟手） |
| Release 构建与安全审计 | `lintVitalRelease` + `assembleRelease` + `aapt2` / `apksigner` 审计 | **PASS** | `my-campus-schedule-v1.4.1-release.apk` **2,116,555 B（2.02 MB）**，SHA-256 `926177cf870965f38bdf43cd2453436f33a26392761746855d251a1dc6adcdcc`，签名指纹与 V1.4.0 完全一致（`47a5fe21...7da7311`），`HasOverlayPerm=False`，0 编译告警，0 LintVital 错误 |

### 17.3 待真机验收清单

- [ ] **⏳ 待真机验收 — 中国大陆纯无代理网络下的在线更新体验**：请在关闭代理的手机流量或校园网下，从已安装的 V1.4.0/V1.4.1 客户端测试「检查更新」、切换「自动选择 / EdgeOne 镜像 / gh-proxy.com / 官方直连」及 APK 下载速度与安装确认流程。
- [ ] **⏳ 待真机验收 — 旧版 V1.4.0 客户端检测并下载安装 V1.4.1**：在已安装 V1.4.0 的真机上确认收到 V1.4.1 稳定版提示、通过五重签名校验并由系统安装器覆盖升级，升级后原有课表、开学日、作息、日历映射与设置完好留存。
- [ ] **⏳ 待真机验收 — 真机高刷屏（90/120Hz）底部液态玻璃导航栏 1:1 拖拽手感**：慢速横向拖动观察水滴是否与手指 1:1 同步、快速来回变向、拉至左右边界弹性阻尼与松手回弹、系统边缘返回手势打断拖动（`ACTION_CANCEL`）后是否正确回原页，以及浅/深色模式玻璃通透质感。


---

## 18. V1.5.0 课表数据可靠性与独立多学期架构验收（已执行并通过）

在独立开发分支 `feat/v1.5.0-diff-sync-data-protection` 上基于 V1.4.1（`master @ 5f7e712`）完成第一阶段（差异同步与数据保护）与第二阶段（独立多学期、Room v3 迁移与全模块联动）开发，升级至 `versionCode = 12` / `versionName = "1.5.0"`，签名证书指纹保持历史一致（`47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`）。

### 18.1 自动化测试、数据迁移与覆盖升级验证矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | 重复同步幂等、未变课程 ID 保留、教室/教师/时间/周次变化识别 | **PASS** | `V150DiffSyncAndDataProtectionUnitTest` 验证零变更精确匹配保留原 ID，精准识别 4 类变更且零误改 |
| JVM 单元测试 | 排课拆分、合并、单双周、混合/异常周次与歧义移动拒强行合并 | **PASS** | 验证 1→N 拆分、N→1 合并、同课双时段歧义移动拆为 `REMOVED+ADDED`；同步捕获并修复 `WeekMaskUtils` 对超范围周次（`99-120周`）的 `\d{1,2}` 截断缺陷 |
| JVM 单元测试 | JSON 与 Excel 跨渠道归一化去重 | **PASS** | 验证含全半角括号与多余空白符的 JSON/Excel 同课归一化至同一 `semanticKey()`，交替同步 0 重复 |
| JVM 单元测试 | 多维度数据完整性守卫（含仅缺 1–2 条阻断自动删除）与校历连续性校验 | **PASS** | 验证 40% 缺失、星期整天消失、解析告警阻断删除；验证仅缺 1 条（10%）标记 `REQUIRES_REMOVAL_CONFIRMATION` 禁止自动删除；验证不连续 `zclist` 拒绝写入且缺失 `jcsjszList` 保留本地作息 |
| JVM 单元测试 | 删全周清残留、官方学期优先与历史学期零过期提醒 | **PASS** | 验证 `allOverride == DELETE` 无条件隐藏残留单周修改；验证 L1 脚本默认优先取服务端官方 `xnxq`；验证过期历史学期 `findNextPreClassAlarm` 返回 `null` |
| JVM 单元测试 | V1.0–V1.4.1 全量回归 | **PASS (71 passed, 3 skipped)** | 61 项历史单测 + 10 项 V1.5.0 新增单测全部通过（0 失败）；3 项 `RealExcelSampleVerificationTest` 跳过原因详见第 18.2 节 |
| 模拟器仪器测试 | Room SQLite 差异同步、ID 保留、JSON/Excel 交替、防级联删除与备注保留 | **PASS** | `V150DiffSyncAndDataProtectionInstrumentedTest` 验证 2 条单周调课与手动课程、课程备注在交替同步与教室更新后 100% 留存，ID 完整不变 |
| 模拟器仪器测试 | 官方取消冲突禁静默转手动、部分数据拦删、删全周清残留、事务失败回滚 | **PASS** | 验证 `RemovedCourseConflictPolicy.UNDECIDED` 拒绝静默转手动，显式选择 `KEEP_AS_MANUAL` 才保留；验证部分数据 `blockedDeleteCount=3`；验证删全周后第 5 周为空；验证 Room 事务异常后完整回滚 |
| 模拟器仪器测试 | **真实 V1.4.1 Room v2 脱敏库副本 → Room v3 非破坏性迁移（`MIGRATION_2_3`）** | **PASS** | `V150MultiSemesterAndMigrationInstrumentedTest` 构造真实磁盘 V1.4.1 v2 SQLite 脱敏库（含 2 课程/3 排课/手动课/2 条调课/备注与颜色/自定义作息/2 条系统日历映射），升级至 v3 后全部 ID、数据、映射及旧版自定义保护标记 100% 零损保留 |
| 模拟器仪器测试 | 独立多学期创建/隔离/空新学期、MANUAL 与 IMPORTED 归属隔离、多轮拆分调课不串课 | **PASS** | 验证同步新学期自动新建独立记录不覆盖旧学期、按学期独立保护开学日与作息、支持空新学期；验证同名同师手动课与导入课分属不同 `CourseEntity` 互不污染；验证拆分后第 6 周调课准确归属原课程 |
| 模拟器仪器测试 | 浏览历史学期与提醒学期分离、零过期提醒、历史日历映射零误删 | **PASS** | 验证切换浏览历史学期后 `getCurrentReminderSemesterSnapshot()` 保持当前学期不变、历史学期零课前提醒、历史 `calendar_event_mappings` 完好留存 |
| 模拟器仪器测试 | V1.1.5–V1.4.1 全量历史仪器测试回归 | **PASS (36/36)** | 26 项历史仪器测试 + 10 项 V1.5.0 新增仪器测试全部通过（0 失败，0 跳过） |
| 同签名覆盖安装 | **真实 V1.4.1 (`vc=11`) → V1.5.0 (`vc=12`) 模拟器覆盖安装** | **PASS** | `adb install -r` 覆盖升级成功，签名指纹一致，`MainActivity` 冷/热启动正常，`UpgradeFatalCount=0` |
| Release 构建与安全审计 | `lintVitalRelease` + `assembleRelease` + `aapt2` / `apksigner` / 隐私审计 | **PASS** | `app-release.apk` **2,165,707 B（2.07 MB）**，SHA-256 `116ffbd75c4b140ceb8515eabc3514ec6339c2499ee6104c23cfe288937e0770`，签名指纹 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`，138 条目，`PrivacyBadCount=0`，`GitPrivacyBadCount=0`，`HasOverlayPerm=False`，0 LintVital 错误 |

### 18.2 未执行/跳过的验证项及真实原因声明（严禁虚报通过）

1. **`RealExcelSampleVerificationTest`（3 项 SKIPPED）**：本机工作区与项目目录严格遵守隐私红线，未保存任何个人真实教务 `.xlsx` 样本文件（全盘工作区检索 0 个 `.xlsx`/`.xls` 文件），因此该 3 项外部样本测试在未传入 `-DoriginalExcelPath` / `-DmodifiedExcelPath` 时按 `Assume` 机制跳过；所有核心解析器路径已由合成 `.xlsx`/`.xls` 单测（`CcsutExcelParserTest` 4/4）与 JSON/Excel 归一化互操作测试完整覆盖。
2. **⏳ 待真机实测 — 真实校园网/线上教务接口与原生短信登录**：开发阶段未向学校服务器发起任何未授权请求，V1.4.0 原生短信登录、V1.4.1 中国大陆纯无代理网络下的在线更新多源切换，以及 V1.5.0 真实多学期跨学年在线同步均需本人使用真机账号在真实网络环境下最终验收。


---

## 19. V1.5.1 稳定性修复、节日氛围与覆盖升级验收（已执行并通过）

在独立开发分支 `feat/v1.5.1-stability-festival-about` 上基于最新 `master`（含真机验收文档提交 `be5ef33`、`1aeca03`）完成 V1.5.1 稳定性修复、节日氛围体验系统与设置页「关于应用」开发，升级至 `versionCode = 13` / `versionName = "1.5.1"`，Room 数据库保持 `version = 3` 非破坏性兼容，签名证书指纹保持历史一致（`47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`）。

### 19.1 自动化测试、覆盖安装与安全审计矩阵

| 类别 | 检查项 | 结果 | 实测详情 |
| --- | --- | --- | --- |
| JVM 单元测试 | 实际教学周次级完整性检测（条数与最大周不变但中间周被截断） | **PASS** | `V151StabilityAndFestivalUnitTest` 验证 `SUSPECT_INCOMPLETE` 阻断自动破坏性删除并提示周次缺失 |
| JVM 单元测试 | 系统日历写入/更新/删除失败准确上报 | **PASS** | 验证 `SystemCalendarManager.buildSyncReport()` 在任意写入/更新/删除失败时 `success = false` 且准确统计 `failedCount` |
| JVM 单元测试 | 同时上课合并提醒 + 临近上课调课补发 + 去重防重发 | **PASS** | 验证同开课时刻 2 门冲突课程全部纳入 `simultaneousCourses`；验证开课前 10 分钟调入立即触发 `isNearClassCatchUp = true`；验证投递后携带 `dedupKey` 自动推进至下周不重发 |
| JVM 单元测试 | WebView HTTPS/域白名单守卫 + `.xlsx` 路径穿越/ZIP 炸弹上限拦截 | **PASS** | 验证拦截 `http://` 降级、`javascript:`、`file://` 及非校内下载域；验证拦截 `../evil.xml` 路径穿越与超 300 条目 ZIP 炸弹 |
| JVM 单元测试 | 全部 11 套节日/纪念日日期边界、国家公祭日与清明庄重优先、开关/省电/预览与排课独立性 | **PASS** | 完整覆盖元旦、除夕/春节、元宵、清明、端午、七夕、中秋、国庆、国家公祭日（12 月 13 日强制 `isSolemn=true, animate=false`）、冬至、平安夜/圣诞节（飘雪 `animate=true`）与普通日（`NONE`）；验证总开关、动效开关、省电模式、轻盈玻璃模式与全 11 项预览，且不改变 `ResolveWeekScheduleUseCase` 排课结果 |
| JVM 单元测试 | V1.0–V1.5.0 全量回归 | **PASS (77 passed, 3 skipped, 0 failed)** | 71 项历史单测 + 6 项 V1.5.1 新增单测全部通过（0 失败）；3 项 `RealExcelSampleVerificationTest` 跳过原因同第 18.2 节（未留存个人真实 Excel） |
| Android 15 模拟器仪器测试 | 拆分（1-16 → 单/双周）、合并（单/双周 → 1-16）与单双周变更保留 `ALL_WEEKS` 及 `SINGLE_WEEK` 补丁无幽灵周 | **PASS** | `V151StabilityAndFestivalInstrumentedTest` 在真实 Room SQLite 验证拆分后单周不出现双周幽灵课、第 4 周单周调课精准保留、双周继承全周修改、合并回 1-16 周全部保留、官方改为双周后单周准确消失且双周保留本地修改 |
| Android 15 模拟器仪器测试 | DataStore 节日装饰、动效与预览主题持久化 | **PASS** | 验证 `festivalDecorationEnabled`、`festivalAnimationEnabled` 与 `festivalPreviewThemeId` 真实读写与恢复默认 |
| Android 15 模拟器仪器测试 | Room v2 → v3 非破坏性迁移、多学期隔离及 V1.1.5–V1.5.0 全量历史回归 | **PASS (38/38)** | 36 项历史仪器测试 + 2 项 V1.5.1 新增仪器测试全部通过（0 失败，0 跳过） |
| 同签名覆盖安装与深浅色启动 | **真实 V1.5.0 (`vc=12`) → V1.5.1 (`vc=13`) 模拟器覆盖安装 + 浅/深色切换** | **PASS** | `adb install -r` 同签名直接覆盖升级成功（`INSTALL_EXIT=0`），浅色/深色模式启动 `MainActivity` 正常，`UpgradeFatalCount=0` |
| Release 构建与安全隐私审计 | `lintVitalRelease` + `assembleRelease` + `aapt2` / `apksigner` / 源码隐私审计 | **PASS** | `app-release.apk` **2,182,087 B（2.08 MB）**，SHA-256 `18cf17f3a5bd4b1a58a2cc7ab6e1db01898e0ef79acf34d1ea29aea03b9f5864`，签名指纹 `47a5fe21543acd9e2800f0d0e89399ffca6ad8d752955c1bdb84b8d1f7da7311`，`minSdk=26` / `targetSdk=35`，`HasOverlayPerm=False`，`GitPrivacyBadFiles=0`，`SourceSecretHits=0`，0 编译警告，0 LintVital 错误 |

### 19.2 真机验收记录同步与待真机确认边界

- **已于 2026-12-30 完成的 V1.5.0 真机验收（详见 `README.md`）**：项目作者已完成 V1.5.0 更新安装、本人账号登录同步、原生短信认证、无代理镜像更新及 V1.4.1 导航栏跟手拖动验收，另有一名同学完成新版登录与课表同步并正常展示。
- **仍需真机进一步确认的范围（严禁将模拟器测试冒充真实线上测试）**：
  1. V1.5.0 → V1.5.1 真机在线更新检测、镜像下载及同签名覆盖升级实测；
  2. 真机深/浅色模式下节日效果预览（含圣诞飘雪、春节灯笼与国家公祭日局部黑白克制视觉）观感与帧率流畅度；
  3. 真实跨学期教务同步、复杂官方拆并调课及极端冲突场景的线上真机表现。
