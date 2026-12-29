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

## 2. 数据库模型设计（Room v1）

数据库文件：`my_campus_schedule.db`，包含 5 张核心表（均启用外键级联删除 `ON DELETE CASCADE` 与必要索引，并导出 schema 至 `app/schemas/`）：

| 实体 | 表名 | 关键字段与设计说明 |
| --- | --- | --- |
| `SemesterEntity` | `semesters` | `id`, `name`, `startDate`（第一周周一 ISO 日期）, `totalWeeks`, `isActive` |
| `CourseEntity` | `courses` | `id`, `semesterId` (FK), `name`, `teacher`, `color` (0..11 色板索引), `note` |
| `CourseSessionEntity` | `course_sessions` | `id`, `courseId` (FK), `dayOfWeek` (1..7), `startSection`, `endSection`, `location`, `weekMask` (`Long` 位掩码), `source` (`IMPORTED` / `MANUAL`) |
| `TimeSlotEntity` | `time_slots` | `id`, `semesterId` (FK), `sectionNumber` (唯一索引), `startTime`, `endTime` |
| `CourseOverrideEntity` | `course_overrides` | `id`, `targetSessionId` (FK), `targetWeek` (`Int?`, 唯一索引), `operation` (`MODIFY` / `DELETE`), `updatedData` (JSON 差量), `updatedAt` |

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
