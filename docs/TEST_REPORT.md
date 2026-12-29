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

## 4. 尚未验证的项目（受当前无真机/模拟器环境限制）

当前开发环境无连接的物理 Android 设备与 Android Emulator (AVD)，因此以下**运行时/UI 交互项目尚未完成真机实测**，需在将 APK 安装到 Android 手机后完成人工验收：

- [ ] APK 在真实 Android 设备（Android 8.0–15）上的安装、冷启动与页面滑动流畅度；
- [ ] SAF 系统文件选择器在不同品牌手机（小米/华为/OPPO/vivo/原生 Android）上选择本地 `.xlsx`/`.xls` 文件的交互体验；
- [ ] Room 数据库在应用强杀退出、手机重启后的实际持久化表现；
- [ ] 课程编辑表单弹窗（键盘弹出避让、周次网格点选、单周/全周修改后界面刷新）的实际交互；
- [ ] 桌面小组件（小尺寸「下一节课」与中尺寸「今日课表」）在真实桌面启动器上的添加、缩放、深浅色外观、点击跳转以及跨日 `00:05` 自动刷新效果；
- [ ] 深色模式/浅色模式切换时各页面在实体屏幕上的视觉对比度检查。

---

## 5. 已知限制与后续 V1.1 规划

1. **导入后默认开学日期**：教务导出 Excel 中不包含学期第一周周一的具体日历日期，导入后会保留/提示用户在「设置 → 学期设置」或导入预览页中确认开学日期（2026-2027-1 学期如为 `2026-09-07` 可一键选定）。
2. **签名说明**：当前 `app-release.apk` 使用本地 debug keystore 签名以便直接安装与覆盖升级验证；正式长期个人使用或分发前建议配置独立 Release Keystore。

---

## 6. V1.1 在线同步验证版（预验证阶段）测试记录

> **重要声明**：V1.1 在线同步功能目前处于**真机兼容预验证阶段**。在真实安卓手机完成学校统一身份认证、滑块验证、aTrust 网关跳转与真实课表导出联调前，**不将在线同步功能标记为测试通过**。

### 6.1 V1.1 已通过的自动化与构建验证

| 检查项 | 结果 | 详情 |
| --- | --- | --- |
| V1.0 基线 Git 标签 | **PASS** | 已在提交 `1992af8` 创建附注标签 `v1.0.0`，V1.1 保持包名 `com.personal.campus.schedule` 与签名一致、升级至 `versionCode=2 / versionName=1.1.0` |
| V1.0 回归单元测试（含两份真实课表样本） | **PASS** | 16/16 全部通过，V1.0 解析器、周次计算、非破坏性编辑与冲突处理零回归 |
| V1.1 新增单元测试（`JwxtSyncFlowTest`） | **PASS** | 7/7 全部通过（合计 **23/23 通过**）：覆盖脱敏日志防泄漏（验证密码/账号/Cookie/Token/Query/xhid 均被清除）、域名与快捷入口回退策略、`getXlzc` `ret==0` 严格校验、RFC 5987 文件名提取、`queryKbForXsd`/`getZclistByXnxq`/`sdpkkbList` 解析、下载返回登录 HTML 拦截与临时文件强制清理、首次同步/覆盖保护/冲突确认策略 |
| V1.1 Debug / Release APK 构建与 LintVital | **PASS** | `app-debug.apk`（18,199,928 B）、`app-release.apk`（1,822,285 B / 1.74 MB），`proguard-rules.pro` 已保留 `@JavascriptInterface` 桥接方法，仅新增 `android.permission.INTERNET` 权限 |

### 6.2 V1.1 ⏳ 待真机实测项目（尚未通过验证）

以下真机兼容与端到端联调项**尚未验证**，需用户在真实安卓手机安装本次测试 APK 后手工验证，并通过同步页右上角「脱敏诊断日志（虫子图标）」一键复制日志反馈：

- [ ] **⏳ 待真机验证**：`auth.ccsut.cn` 统一身份认证（账号密码 / 短信验证码 / 滑块验证）在 Android WebView 中的渲染与交互兼容性；
- [ ] **⏳ 待真机验证**：深信服 aTrust 网关（`zts.ccsut.cn`）在 WebView 内的跳转、设备/环境校验及 Cookie 保持；
- [ ] **⏳ 待真机验证**：登录完成后从 `ehall.ccsut.cn` 自动跳转至 `tls.ccsut.cn` 并通过同源 `getXlzc (ret == 0)` 确认会话；
- [ ] **⏳ 待真机验证**：自动定位 `queryKbForXsd` 并触发官方 Excel 导出 / 同源 `fetch(..., { credentials: 'include' })` 下载衔接；
- [ ] **⏳ 待真机验证**：会话复用（退出同步页后再次点击「同步课表」是否免重复登录直接同步）；
- [ ] **⏳ 待真机验证**：当学校页面限制自动导出时，降级至同源接口 / 手动导出 / 系统浏览器 / 本地 Excel 导入的可用性。
