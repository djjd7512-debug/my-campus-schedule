# 我的课表（MyCampusSchedule V1.0）

一款面向**长沙工业学院**学生的原生离线 Android 课表应用，采用 **Kotlin + Jetpack Compose + Material 3 + Room + DataStore** 独立构建。

## 项目起源与致谢

本项目受到长沙工业学院学长开发的「长工课表通」启发。

原项目地址：https://github.com/yi-san-spce/ccsut-kb

在开发过程中，我对原应用 APK 进行了技术分析，参考了其功能设计、课表数据处理方式及教务系统访问流程，并结合个人使用需求，在 AI 编程工具的辅助下重新构建了一套独立的 Android 应用。

本项目并非原项目的官方续作，也不代表长沙工业学院官方立场。

感谢原项目作者的开发工作，为本项目提供了宝贵的思路与参考。

## 核心特性（V1.0）

- **纯离线、零账号、零联网权限**：不依赖教务系统日常在线、无需注册登录、无第三方广告与统计 SDK，所有数据本地存储在 Room SQLite 数据库中。
- **周课表视图（默认首页）**：
  - 完整展示星期一至星期日及学校实际作息节次与上下课时间；
  - 自动合并连续多节课程；
  - 自动计算当前教学周，支持上一周/下一周/教学周网格快速跳转及一键「回到本周」；
  - 完整支持单周、双周、连续周次与任意不连续周次（64 位 `weekMask` 位掩码）；
  - 节次冲突与部分重叠课程自动分列展示并给出冲突标识，点击详情页可切换查看冲突课程。
- **非破坏性课程管理**：
  - 支持新增、编辑、删除课程（名称、教师、地点、星期、起止节次、周次可视化多选、12 套低饱和度配色、备注）；
  - 支持「仅修改/删除当前单周」或「修改/删除全部适用周次」；
  - 导入课程与用户编辑补丁（`CourseOverrideEntity`）分离存储，支持一键还原导入原值，重导 Excel 不会静默冲掉手工调整。
- **长沙工业学院教务 Excel 课表导入**：
  - 基于 Android Storage Access Framework (SAF) 选择本地 `.xlsx` 或 `.xls` 文件，无需全盘存储权限；
  - 适配长沙工业学院教务导出的 `xskb` 工作表（支持 `inlineStr` / `sharedStrings`、合并单元格、单格多门课程、连续节次自动合并、不连续与单双周表达式、备注行识别）；
  - 导入前展示完整预览、异常警告与重复排课识别，支持「增量合并（跳过重复）」或「替换历史导入（保留手动课程）」，事务一次性提交。
- **今日课程视图**：
  - 按时间顺序展示当天课程，自动区分「已结束 / 进行中 / 下一节 / 未开始」，顶部突出展示正在上课或下一节课程。
- **桌面小组件（小尺寸 & 中尺寸）**：
  - 「下一节课（小）」展示当前/下一节课程；
  - 「今日课表（中）」展示今日课程列表；
  - 与主应用共享同一 Room 数据库，课程编辑/导入及跨日后自动刷新，点击直达对应页面或课程详情。
- **个性化与深色模式**：
  - 支持浅色、深色及跟随系统主题；
  - 支持自定义学期名称、开学第一周周一日期、总周数及每节上下课时间。

## 目录结构

```text
app/
  src/main/java/com/personal/campus/schedule/
    data/
      local/
        entity/       # Room 实体：Semester / Course / CourseSession / TimeSlot / CourseOverride
        dao/          # ScheduleDao
        database/     # ScheduleDatabase
      importer/       # .xlsx / .xls 读取器与长沙工业学院课表解析器
      preferences/    # DataStore 设置存储
      repository/     # ScheduleRepository（事务写盘、非破坏性编辑、导入去重提交）
    domain/
      model/          # 领域模型与导入预览模型
      usecase/        # WeekCalculator / ResolveWeekScheduleUseCase / ResolveTodayScheduleUseCase
    ui/
      schedule/       # 周课表页与课程详情/周选择器
      today/          # 今日课程页
      editor/         # 课程新增/编辑表单
      importer/       # SAF 文件选择与导入预览页
      settings/       # 学期/作息/主题设置页
      theme/          # Material 3 原创配色与低饱和度课程色板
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
