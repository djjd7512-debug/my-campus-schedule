package com.personal.campus.schedule.domain.care

import com.personal.campus.schedule.domain.calendar.FestivalCategory
import com.personal.campus.schedule.domain.calendar.FestivalItem
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.domain.usecase.DailyAgendaResult
import com.personal.campus.schedule.domain.usecase.ResolvedPersonalEvent
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

enum class CareScenario {
    EARLY_EIGHT,
    BUSY_TOMORROW,
    LIGHT_TOMORROW,
    LAST_CLASS_FINISHED,
    NO_CLASS_TOMORROW,
    WEEKEND_REST,
    HOLIDAY_START,
    HOLIDAY_ENDING,
    FESTIVAL_BLESSING,
    SOLAR_TERM_GREETING,
    SEMESTER_START,
    SEMESTER_END,
    PERSONAL_EVENT_UPCOMING
}

data class CareNotificationMessage(
    val title: String,
    val body: String,
    val scenario: CareScenario
)

/**
 * Pure-Kotlin local humanistic care & contextual notification copy engine.
 *
 * - Zero LLM APIs, zero remote calls, 100% deterministic-varied local templates.
 * - Multiple original variations per scenario rotated by date so daily messages stay fresh.
 * - Strictly solemn, respectful phrasing for solemn memorial days (国家公祭日 / 烈士纪念日 /
 *   九一八事变纪念日 / 清明节 / 中元节) — never playful or celebratory.
 * - Never falsely claims the user is on vacation solely from a weekend or festival date;
 *   checks actual courses, makeup workdays, confirmed holiday-off flags, and personal events.
 */
object CareMessageEngine {

    private fun <T> pick(date: LocalDate, salt: Int, variants: List<T>): T {
        val idx = abs((date.toEpochDay() * 31L + salt).toInt()) % variants.size
        return variants[idx]
    }

    /**
     * Generates a concise, warm contextual greeting for the top of the Today / Agenda screen.
     */
    fun buildTodayGreeting(
        agenda: DailyAgendaResult,
        now: LocalTime,
        careEnabled: Boolean
    ): String {
        val date = agenda.date
        val primaryFestival = agenda.festivals.firstOrNull { it.category != FestivalCategory.SOLAR_TERM }
        val solarTerm = agenda.festivals.firstOrNull { it.category == FestivalCategory.SOLAR_TERM }

        // Solemn memorial day always takes respectful precedence
        val solemn = agenda.festivals.firstOrNull { it.isSolemn }
        if (solemn != null) {
            return festivalMessage(solemn, date, careEnabled = true).body
        }

        if (!careEnabled) {
            return when {
                agenda.courses.isNotEmpty() && agenda.totalPersonalEventCount > 0 ->
                    "共 ${agenda.courses.size} 门课程、${agenda.totalPersonalEventCount} 项个人日程"
                agenda.courses.isNotEmpty() ->
                    "今日共 ${agenda.courses.size} 门课程安排"
                agenda.totalPersonalEventCount > 0 ->
                    "今日无课，有 ${agenda.totalPersonalEventCount} 项个人日程"
                else -> "今日暂无课程与日程安排"
            }
        }

        if (primaryFestival != null && primaryFestival.category != FestivalCategory.SYSTEM_HOLIDAY) {
            return festivalMessage(primaryFestival, date, careEnabled = true).body
        }

        if (agenda.weekStatus.state == SemesterTimeState.AFTER_END && agenda.courses.isEmpty()) {
            return pick(
                date, 11,
                listOf(
                    "学期已结束，好好放松充电，享受属于自己的假期时光吧。",
                    "一学期的奔波告一段落啦，慢慢调整节奏，做些自己喜欢的事。"
                )
            )
        }

        if (agenda.weekStatus.state == SemesterTimeState.BEFORE_START && agenda.courses.isEmpty()) {
            return pick(
                date, 12,
                listOf(
                    "新学期还没开始，趁着清闲好好蓄力，保持好心情。",
                    "开学前的时光很珍贵，安心享受这段自在的日子吧。"
                )
            )
        }

        if (agenda.courses.isNotEmpty() && agenda.courses.all { it.status == CourseTimeStatus.FINISHED }) {
            return pick(
                date, 13,
                listOf(
                    "今天的课程全部结束啦，辛苦了！剩下的时间就交给自己吧。",
                    "今日学习任务顺利收官，放松一下眼睛和肩膀，犒劳下自己。",
                    "今天所有的课都上完咯，把书包放下，好好享受傍晚和夜晚吧。"
                )
            )
        }

        if (agenda.courses.isEmpty()) {
            if (agenda.totalPersonalEventCount > 0) {
                return pick(
                    date, 14,
                    listOf(
                        "今天没有课，但还有 ${agenda.totalPersonalEventCount} 项个人安排，从容推进就好。",
                        "无课日也有自己的节奏，记得留意今天的个人日程哦。"
                    )
                )
            }
            if (solarTerm != null) {
                return solarTermMessage(solarTerm.name, date, true)
            }
            val isWeekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
            return if (isWeekend && !agenda.hasMakeupWorkday) {
                pick(
                    date, 15,
                    listOf(
                        "周末无课，睡到自然醒，把一周的疲惫都慢慢清空吧。",
                        "惬意的周末时光，没有课程打扰，好好陪陪自己。"
                    )
                )
            } else {
                pick(
                    date, 16,
                    listOf(
                        "今天没有课程安排，辛苦啦，好好放松一下或自由安排学习吧。",
                        "难得的无课日，放慢节奏，留一点空白给自己。"
                    )
                )
            }
        }

        val hasEarly8 = agenda.courses.first().startTime <= LocalTime.of(8, 30)
        return when {
            now.hour < 11 -> if (hasEarly8) {
                pick(
                    date, 21,
                    listOf(
                        "早安！今天有早八，记得吃点热乎的早餐，元气开启新一天。",
                        "早安，迎着早八出发啦，带好课本和水杯，慢慢进入状态。"
                    )
                )
            } else {
                pick(
                    date, 22,
                    listOf(
                        "上午好！今天有 ${agenda.courses.size} 门课，不紧不慢，按节奏来就好。",
                        "早安，祝今天每一节课都能听得轻松、收获满满。"
                    )
                )
            }
            now.hour < 14 -> pick(
                date, 23,
                listOf(
                    "中午好，记得好好吃饭、午休片刻，下午上课更有精神。",
                    "午间时光，先放空一会儿，补充能量再迎接下午的安排。"
                )
            )
            now.hour < 18 -> pick(
                date, 24,
                listOf(
                    "下午好，坚持一下，离今天的课程收尾越来越近啦。",
                    "午后容易犯困，喝口水活动一下，专注走完接下来的日程。"
                )
            )
            else -> pick(
                date, 25,
                listOf(
                    "晚上好，晚课也要照顾好自己，下课回寝注意安全。",
                    "夜色渐深，专注完成今晚的安排，结束后早点休息吧。"
                )
            )
        }
    }

    /**
     * Generates the evening next-day briefing (default 21:30) based on REAL resolved courses,
     * single/double weeks, overrides, makeup classes, personal events, conflicts, and confirmed holidays.
     */
    fun buildNextDayBriefing(
        todayAgenda: DailyAgendaResult,
        tomorrowAgenda: DailyAgendaResult,
        careEnabled: Boolean
    ): CareNotificationMessage {
        val tomorrow = tomorrowAgenda.date
        val courses = tomorrowAgenda.courses
        val personalCount = tomorrowAgenda.totalPersonalEventCount
        val conflicts = tomorrowAgenda.conflicts
        val firstPersonal = tomorrowAgenda.timedPersonalEvents.firstOrNull()
            ?: tomorrowAgenda.allDayEvents.firstOrNull()

        val tomorrowSolemn = tomorrowAgenda.festivals.firstOrNull { it.isSolemn }
        val tomorrowFestival = tomorrowAgenda.festivals.firstOrNull { it.category != FestivalCategory.SOLAR_TERM && !it.isSolemn }

        // 1. Check real semester boundaries
        val isSemesterStartingTomorrow =
            todayAgenda.weekStatus.state == SemesterTimeState.BEFORE_START &&
                tomorrowAgenda.weekStatus.state == SemesterTimeState.IN_PROGRESS
        val isSemesterEndingToday =
            todayAgenda.weekStatus.state == SemesterTimeState.IN_PROGRESS &&
                tomorrowAgenda.weekStatus.state == SemesterTimeState.AFTER_END

        // 2. Determine whether tomorrow has actual courses (NEVER assume weekend/festival = off if courses exist!)
        if (courses.isEmpty()) {
            // Semester ended today -> warm semester-end farewell
            if (isSemesterEndingToday && personalCount == 0) {
                val body = if (careEnabled) {
                    pick(
                        tomorrow, 31,
                        listOf(
                            "又一个学期结束了。一路走来辛苦啦，好好享受属于自己的假期吧。",
                            "本学期课程已圆满收官，这段时间真不容易，安心迎接假期吧！"
                        )
                    )
                } else {
                    "本学期课程已全部结束，明日无课。"
                }
                return CareNotificationMessage("学期收官提醒", body, CareScenario.SEMESTER_END)
            }

            // Confirmed holiday starting (confirmed off from system calendar, zero courses & zero makeup!)
            if (tomorrowAgenda.hasConfirmedHolidayOff && !todayAgenda.hasConfirmedHolidayOff && !tomorrowAgenda.hasMakeupWorkday) {
                val personalSuffix = buildPersonalSuffix(personalCount, firstPersonal)
                val body = if (careEnabled) {
                    pick(
                        tomorrow, 32,
                        listOf(
                            "终于放假了，暂时放下课本，享受属于自己的时间。$personalSuffix",
                            "假期正式开始啦！明天没有课，尽情放松身心吧。$personalSuffix"
                        )
                    ).trim()
                } else {
                    "明日放假无课。$personalSuffix".trim()
                }
                return CareNotificationMessage("假期开始啦", body, CareScenario.HOLIDAY_START)
            }

            // Genuine weekend rest (only if Sat/Sun, 0 courses, not makeup workday, and 0 personal events)
            val isWeekend = tomorrow.dayOfWeek == DayOfWeek.SATURDAY || tomorrow.dayOfWeek == DayOfWeek.SUNDAY
            if (isWeekend && !tomorrowAgenda.hasMakeupWorkday && personalCount == 0) {
                val body = if (careEnabled) {
                    pick(
                        tomorrow, 33,
                        listOf(
                            "明天是周末且没有课程安排，不用急着设早起闹钟，好好睡一觉吧。",
                            "周末无课，辛苦了一周，明天安心休息、充充电吧！"
                        )
                    )
                } else {
                    "明日为周末，无课程及个人日程安排。"
                }
                return CareNotificationMessage("明日周末无课", body, CareScenario.WEEKEND_REST)
            }

            // Ordinary no-class day (may still have personal events!)
            val personalSuffix = buildPersonalSuffix(personalCount, firstPersonal)
            val festivalNote = buildBriefFestivalNote(tomorrowSolemn, tomorrowFestival)
            val body = if (careEnabled) {
                if (personalCount > 0) {
                    "明天没有课程安排，但有 $personalCount 项个人日程（${firstPersonal?.event?.title ?: ""}）。记得按时出发，其余时间好好放松！$festivalNote"
                } else {
                    pick(
                        tomorrow, 34,
                        listOf(
                            "明天没有课程安排，辛苦啦，好好放松一下吧！$festivalNote",
                            "明天是轻松的无课日，可以睡个懒觉或自在安排自己的计划。$festivalNote"
                        )
                    ).trim()
                }
            } else {
                "明日无课程安排。$personalSuffix$festivalNote".trim()
            }
            return CareNotificationMessage(
                title = if (personalCount > 0) "明日无课 · 有 $personalCount 项日程" else "明日无课提醒",
                body = body,
                scenario = CareScenario.NO_CLASS_TOMORROW
            )
        }

        // Tomorrow HAS real courses (including any makeup classes or Saturday/Sunday classes!)
        val first = courses.first()
        val isEarly8 = first.startTime <= LocalTime.of(8, 30)
        val firstLoc = first.item.location.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""
        val firstLocInline = first.item.location.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
        val firstDesc = "第一节${first.item.name}将在${first.startTimeText}开始$firstLoc"
        val suppliesHint = buildSuppliesHint(courses)
        val conflictNote = if (conflicts.isNotEmpty()) {
            val c0 = conflicts.first()
            " 注意：${c0.course.item.name}与个人日程「${c0.personalEvent.event.title}」存在时间冲突。"
        } else ""
        val personalNote = if (personalCount > 0 && conflicts.isEmpty()) {
            " 另有 $personalCount 项个人日程（${firstPersonal?.event?.title ?: ""}）。"
        } else ""
        val festivalNote = buildBriefFestivalNote(tomorrowSolemn, tomorrowFestival)

        // Holiday ending tomorrow (today was confirmed holiday off with 0 courses, tomorrow resumes classes)
        val isHolidayEnding = todayAgenda.hasConfirmedHolidayOff && todayAgenda.courses.isEmpty()

        val scenario = when {
            isSemesterStartingTomorrow -> CareScenario.SEMESTER_START
            isHolidayEnding -> CareScenario.HOLIDAY_ENDING
            isEarly8 -> CareScenario.EARLY_EIGHT
            courses.size >= 4 -> CareScenario.BUSY_TOMORROW
            else -> CareScenario.LIGHT_TOMORROW
        }

        if (!careEnabled) {
            val title = "明日安排：${courses.size} 门课" + if (personalCount > 0) " · $personalCount 项日程" else ""
            val body = "明天有${courses.size}门课程，$firstDesc。$personalNote$conflictNote$festivalNote".trim()
            return CareNotificationMessage(title, body, scenario)
        }

        val (title, core) = when (scenario) {
            CareScenario.SEMESTER_START -> "新学期明日开启" to pick(
                tomorrow, 41,
                listOf(
                    "新学期明天正式开课啦！明天有${courses.size}门课程，$firstDesc。$suppliesHint，今晚早点休息。",
                    "明天就是新学期第一天，共有${courses.size}门课，$firstDesc。提前整理好书包，元气迎接新开始！"
                )
            )
            CareScenario.HOLIDAY_ENDING -> "假期即将结束" to pick(
                tomorrow, 42,
                listOf(
                    "假期即将结束，明天要上课啦！共有${courses.size}门课，$firstDesc。$suppliesHint，今晚早些调整作息。",
                    "收收心准备返场学习咯，明天有${courses.size}门课，$firstDesc。记得定好闹钟、准备好学习用品。"
                )
            )
            CareScenario.EARLY_EIGHT -> "明日早八提醒" to pick(
                tomorrow, 43,
                listOf(
                    "明天有${courses.size}门课程，$firstDesc。$suppliesHint，定好闹钟，今晚早点休息。",
                    "明天有早八哦！共${courses.size}门课，$firstDesc。提前把书本和校园卡放好，今晚别熬夜啦。",
                    "温馨提醒：明天早八由${first.item.name}（${first.startTimeText}$firstLocInline）开场，全天共${courses.size}门课。早点睡，明天精神满满！"
                )
            )
            CareScenario.BUSY_TOMORROW -> "明日课程较满（${courses.size} 门）" to pick(
                tomorrow, 44,
                listOf(
                    "明天有${courses.size}门课程，安排比较充实，$firstDesc。$suppliesHint，今晚睡个好觉养足精力！",
                    "明天是忙碌的一天（共${courses.size}门课），$firstDesc。提前理好明天的课本和物品，明天会顺顺利利的。"
                )
            )
            else -> "明日安排概览" to pick(
                tomorrow, 45,
                listOf(
                    "明天有${courses.size}门课程，节奏比较轻松，$firstDesc。$suppliesHint，祝晚安好梦。",
                    "明日共${courses.size}门课，$firstDesc。从容准备就好，今晚安心休息吧。"
                )
            )
        }

        return CareNotificationMessage(
            title = title,
            body = "$core$personalNote$conflictNote$festivalNote".trim(),
            scenario = scenario
        )
    }

    fun buildPreClassMessage(
        course: TodayCourseItem,
        leadMinutes: Int,
        careEnabled: Boolean
    ): CareNotificationMessage {
        val loc = course.item.location.takeIf { it.isNotBlank() } ?: "待定教室"
        val title = "课前提醒：${course.item.name}"
        val body = if (careEnabled) {
            "${leadMinutes}分钟后（${course.startTimeText}）上课，地点：$loc。记得带好课本和水杯，出发吧！"
        } else {
            "${course.startTimeText}–${course.endTimeText} · 地点：$loc（${leadMinutes}分钟后开始）"
        }
        return CareNotificationMessage(title, body, CareScenario.EARLY_EIGHT)
    }

    fun buildLastClassFinishedMessage(
        date: LocalDate,
        courseCount: Int,
        careEnabled: Boolean
    ): CareNotificationMessage {
        val body = if (careEnabled) {
            pick(
                date, 51,
                listOf(
                    "今天的课程全部结束啦，辛苦了！剩下的时间就交给自己吧。",
                    "今日 $courseCount 门课顺利结束，好好吃顿饭、放松一下吧！",
                    "放学啦！今天也认真坚持下来了，晚间时光属于你自己。"
                )
            )
        } else {
            "今日共 $courseCount 门课程已全部结束。"
        }
        return CareNotificationMessage("今日课程已结束", body, CareScenario.LAST_CLASS_FINISHED)
    }

    fun buildPersonalEventMessage(
        event: ResolvedPersonalEvent,
        leadMinutes: Int,
        careEnabled: Boolean
    ): CareNotificationMessage {
        val loc = event.event.location.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
        val title = "日程提醒：${event.event.title}"
        val body = if (careEnabled) {
            "个人日程将在${leadMinutes}分钟后（${event.timeRangeText}）开始$loc，别忘记时间哦。"
        } else {
            "${event.timeRangeText}$loc（来自${event.event.calendarName}）"
        }
        return CareNotificationMessage(title, body, CareScenario.PERSONAL_EVENT_UPCOMING)
    }

    /**
     * Generates festival or solar-term care copy.
     * Strictly uses solemn, respectful tone for solemn memorial days.
     */
    fun festivalMessage(
        festival: FestivalItem,
        date: LocalDate,
        careEnabled: Boolean
    ): CareNotificationMessage {
        if (festival.category == FestivalCategory.SOLAR_TERM) {
            return CareNotificationMessage(
                title = "今日节气 · ${festival.name}",
                body = solarTermMessage(festival.name, date, careEnabled),
                scenario = CareScenario.SOLAR_TERM_GREETING
            )
        }

        // Strict solemn & respectful tone — NEVER celebratory or playful
        if (festival.isSolemn) {
            val solemnBody = when {
                festival.name.contains("国家公祭日") ->
                    "今日是南京大屠杀死难者国家公祭日。铭记历史，缅怀同胞，珍爱和平。"
                festival.name.contains("烈士纪念日") ->
                    "今日是烈士纪念日。向所有为国家与人民献出生命的英烈致敬，铭记初心，砥砺前行。"
                festival.name.contains("九一八") ->
                    "今日是九一八事变纪念日。勿忘国耻，铭记历史，吾辈自强。"
                festival.name.contains("清明") ->
                    "今日清明，慎终追远，缅怀先人；春风拂过，也愿你保重身体、平安顺遂。"
                festival.name.contains("中元") ->
                    "今日中元节，寄托哀思、感恩先辈，愿岁月安稳，身边人皆安康。"
                else ->
                    "今日是${festival.name}，怀敬畏之心铭记历史，珍视当下。"
            }
            return CareNotificationMessage(
                title = festival.name,
                body = solemnBody,
                scenario = CareScenario.FESTIVAL_BLESSING
            )
        }

        if (!careEnabled) {
            return CareNotificationMessage(
                title = "今日节日 · ${festival.name}",
                body = "今天是${festival.name}。",
                scenario = CareScenario.FESTIVAL_BLESSING
            )
        }

        val body = when (festival.name) {
            "元旦" -> pick(date, 61, listOf(
                "元旦快乐！愿新的一年里，你所有的努力都有回响。",
                "新年第一天，愿你眼有星辰、步履从容，新岁万事胜意！"
            ))
            "除夕" -> "除夕安康！岁末团圆夜，愿灯火可亲，家人平安喜乐。"
            "春节" -> pick(date, 62, listOf(
                "春节快乐！祝你新岁平安顺遂，学业与生活皆如愿以偿。",
                "新春大吉！愿新的一年好运常伴，开心与收获同在。"
            ))
            "元宵节" -> "元宵节快乐！记得吃碗热腾腾的汤圆，愿月圆人安、万事圆满。"
            "龙抬头" -> "二月二龙抬头，愿你新的一年昂首向前、顺风顺水。"
            "端午节" -> "端午安康！吃颗香甜的粽子，愿夏日悠长、诸事顺遂。"
            "七夕节" -> "七夕快乐，愿生活温柔以待，所念皆有回响。"
            "中秋节" -> pick(date, 63, listOf(
                "中秋快乐！无论身在何处，别忘了抬头看看月亮，给家人发句问候。",
                "但愿人长久，千里共婵娟。中秋安康，记得吃块喜欢的月饼！"
            ))
            "重阳节" -> "重阳安康，秋高气爽，有空记得给家里长辈打个电话问候。"
            "腊八节" -> "腊八节安康，天冷记得喝碗热粥，年味也渐渐近啦。"
            "小年" -> "小年快乐！新年的脚步越来越近，愿归途平安、诸事顺心。"
            "劳动节" -> "劳动节快乐！致敬每一份默默付出的努力，也别忘了给自己放个轻轻松松的假。"
            "国庆节" -> "国庆节快乐！愿山河锦绣、国泰民安，也祝你度过愉快舒心的时光。"
            "妇女节" -> "妇女节快乐，愿每一位女性都能自在发光、从容坚定。"
            "青年节" -> "五四青年节快乐！愿你永葆热爱与好奇，奔赴属于自己的山海。"
            "儿童节" -> "儿童节快乐！长大很酷，也别忘了留住心底那份轻松和天真。"
            "建党节" -> "七一建党节，不忘初心、脚踏实地，以青春书写担当。"
            "建军节" -> "八一建军节，向守护家国安宁的人民子弟兵致以崇高敬意。"
            "教师节" -> "教师节快乐！有空不妨向认真授业的老师道一声感谢。"
            "情人节" -> "情人节快乐，愿爱与被爱都温柔而真诚，也记得好好爱自己。"
            "母亲节" -> "母亲节快乐，记得给妈妈打个电话或发条消息，说说心里话。"
            "父亲节" -> "父亲节快乐，别忘了向不善言辞却一直守护你的爸爸道声辛苦。"
            "万圣节" -> "万圣夜愉快，紧张学习之余也别忘了给生活加一点趣味。"
            "平安夜" -> "平安夜安康，愿冬夜温暖、平安喜乐常伴左右。"
            "圣诞节" -> "圣诞快乐！愿冬日里常有好消息和暖心的陪伴。"
            else -> "${festival.name}快乐！愿你今天心情明朗、一切顺利。"
        }
        return CareNotificationMessage(
            title = "今日节日 · ${festival.name}",
            body = body,
            scenario = CareScenario.FESTIVAL_BLESSING
        )
    }

    fun solarTermMessage(termName: String, date: LocalDate, careEnabled: Boolean): String {
        if (!careEnabled) return "今日节气：$termName。"
        return when (termName) {
            "立春" -> "今日立春，万物复苏，新的一轮好光景正在路上。"
            "雨水" -> "今日雨水，春雨润物，出门记得留意天气带把伞。"
            "惊蛰" -> "今日惊蛰，春雷初动，愿你精力充沛、焕发新状态。"
            "春分" -> "今日春分，昼夜均分，春色正好，适合出门散散步。"
            "清明" -> "今日清明，慎终追远，也愿春风拂去疲惫，平安顺遂。"
            "谷雨" -> "今日谷雨，暮春将尽，抓住春天的尾巴好好加油吧。"
            "立夏" -> "今日立夏，微风渐暖，注意补水防晒，保持清爽好心情。"
            "小满" -> "今日小满，小得盈满，不必事事苛求完美，稳步前进就好。"
            "芒种" -> "今日芒种，耕耘有时，愿你的每一次投入都能迎来收获。"
            "夏至" -> "今日夏至，白昼最长，天气炎热，记得多喝水注意防暑。"
            "小暑" -> "今日小暑，盛夏渐浓，课间多补充水分，小心中暑哦。"
            "大暑" -> "今日大暑，酷热正盛，尽量避开正午暴晒，照顾好自己。"
            "立秋" -> "今日立秋，暑气将消，愿秋风带来清爽与好消息。"
            "处暑" -> "今日处暑，早晚渐凉，记得根据温差适时添衣。"
            "白露" -> "今日白露，夜露生凉，晚上回寝别着凉啦。"
            "秋分" -> "今日秋分，秋色平分，天气宜人，很适合静心读书。"
            "寒露" -> "今日寒露，深秋露重，早八出门记得多披一件外套。"
            "霜降" -> "今日霜降，天气转冷，注意保暖防寒，喝杯热饮暖暖身。"
            "立冬" -> "今日立冬，冬日启程，记得添衣保暖、吃顿热乎饭。"
            "小雪" -> "今日小雪，寒意渐深，早晚温差大，出门多穿点哦。"
            "大雪" -> "今日大雪，天寒地冻，注意防滑保暖，照顾好自己。"
            "冬至" -> "今日冬至，冬至大如年，记得吃碗饺子或汤圆暖暖胃！"
            "小寒" -> "今日小寒，进入一年最冷的时节，一定要穿暖和些。"
            "大寒" -> "今日大寒，寒尽春生，熬过最冷的日子，春天就不远了。"
            else -> pick(date, 71, listOf("今日$termName，顺应时节，注意添衣与作息。"))
        }
    }

    private fun buildSuppliesHint(courses: List<TodayCourseItem>): String {
        val allNames = courses.joinToString(" ") { it.item.name }
        return when {
            allNames.contains("体育") -> "明天有体育课，记得备好运动服、运动鞋和课本"
            allNames.contains("实验") || allNames.contains("上机") -> "明天有实验/上机课，记得带好实验报告、课本和相关器材"
            allNames.contains("设计") || allNames.contains("编程") || allNames.contains("软件") ->
                "记得提前准备好课本、笔记和电脑充电器"
            else -> "记得提前准备好课本和学习用品"
        }
    }

    private fun buildPersonalSuffix(count: Int, first: ResolvedPersonalEvent?): String {
        if (count <= 0) return ""
        val firstName = first?.event?.title?.takeIf { it.isNotBlank() }?.let { "（如「$it」）" } ?: ""
        return "不过明天还有 $count 项个人日程$firstName，记得留意时间。"
    }

    private fun buildBriefFestivalNote(solemn: FestivalItem?, festive: FestivalItem?): String = when {
        solemn != null -> " 明日是${solemn.name}。"
        festive != null -> " 明天也是${festive.name}，提前祝你安康顺心！"
        else -> ""
    }
}
