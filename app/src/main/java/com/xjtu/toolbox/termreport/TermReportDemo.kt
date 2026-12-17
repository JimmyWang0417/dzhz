package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.MealReport
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.util.AppJson
import kotlinx.datetime.LocalDate

/** 调试版的示例总结：每一块都填满，用来看排版和文案。不落盘、不进往期回顾。 */
fun demoTermReport(): TermReport {
    fun tx(time: String, merchant: String, amount: Double) = Transaction(time = time, merchant = merchant, amount = amount)
    return TermReport(
        term = KnownTerm("2025-2026-1", "2025-2026学年第一学期", "2025-09-08", "2026-01-18", 19),
        courses = CourseStats(
            courses = 11, totalSections = 486, weeklyAvg = 25,
            perWeekday = listOf(112, 96, 128, 84, 66, 0, 0),
            earlyClasses = 47, latestSection = 11, busiestDay = 2 to 10,
            topTeacher = "王建国" to 64, topBuilding = "主楼A" to 188, customEvents = 23,
            topCourses = listOf("高等数学(II)" to 114, "大学物理" to 76, "程序设计基础" to 64, "线性代数" to 48),
            periods = listOf(268, 172, 46),
        ),
        attendance = AttendanceStats(
            total = 214, normal = 203, late = 7, absent = 1, leave = 3, rate = 0.995f,
            courses = 9, perfectCourses = 6, mostLate = "高等数学(II)" to 4, topPlace = "主楼A-201" to 38, longestStreak = 86,
            perfectNames = listOf("程序设计基础", "大学物理"), slipWeekday = 0 to 4,
        ),
        grades = GradeStats(
            count = 9, credits = 27.5, gpa = 3.72, average = 87.4,
            best = ScoreItem(courseName = "程序设计基础", score = "98", scoreValue = 98.0),
            failed = 0, top95 = 2,
            bands = listOf("90+" to 4, "80–89" to 3, "70–79" to 2, "60–69" to 0, "60 以下" to 0),
            previousGpa = 3.41,
            top = listOf(
                Triple("程序设计基础", "98", 98.0), Triple("线性代数", "A+ · 96", 96.0), Triple("大学物理", "93", 93.0),
                Triple("英语(III)", "A · 91", 91.0), Triple("高等数学(II)", "88", 88.0),
            ),
            history = listOf("24秋" to 3.28, "25春" to 3.41, "25秋" to 3.72),
            heaviest = ScoreItem(courseName = "高等数学(II)", score = "88", scoreValue = 88.0, coursePoint = 6.0),
        ),
        todos = TodoStats(
            created = 58, done = 49, overdue = 3, byAgent = 12,
            monthly = listOf("2025-09" to 9, "2025-10" to 14, "2025-11" to 17, "2025-12" to 13, "2026-01" to 5),
        ),
        card = CardStats(
            from = LocalDate(2025, 9, 8), spend = 4286.5, activeDays = 121,
            monthly = listOf("2025-09" to 892.0, "2025-10" to 1034.5, "2025-11" to 968.0, "2025-12" to 1012.0, "2026-01" to 380.0),
            categories = listOf("餐饮" to 3120.0, "超市" to 486.0, "饮品" to 312.5, "洗浴" to 198.0, "打印" to 70.0),
            meal = MealReport(
                from = LocalDate(2025, 9, 8), to = LocalDate(2026, 1, 18),
                meals = 312, mealSpend = 3120.0, totalSpend = 4286.5, days = 118,
                canteen = "康桥苑" to 141, stall = "康桥二楼牛肉面" to 37,
                earliest = tx("2025-10-14 06:48:12", "梧桐苑一楼早餐", -6.5),
                latest = tx("2025-12-21 23:41:05", "康桥苑夜宵档", -15.0),
                breakfastDays = 52, lateNights = 19, drinks = 41,
                priciest = tx("2025-12-24 18:32:40", "康桥三楼自助餐", -48.0),
                hourlyCounts = listOf(0, 0, 0, 0, 0, 0, 3, 28, 21, 4, 2, 46, 71, 9, 2, 1, 3, 38, 44, 7, 4, 6, 11, 12),
            ),
            priciest = tx("2025-11-11 14:02:33", "兴华超市", -126.8),
            priciestDay = LocalDate(2025, 11, 11) to 168.3,
            topWeekday = 4 to 1102.0,
            recharges = 14,
            longestMealDay = Triple(LocalDate(2025, 12, 23), "06:52", "23:18"),
            perWeekday = listOf(642.0, 588.0, 701.0, 615.0, 1102.0, 386.0, 252.5),
            quietStreak = LocalDate(2025, 10, 1) to 7,
        ),
        fitness = "82.6 分 · 良好",
        games = GameStats(
            minutes = 742, days = 38, favorite = "合成", longestDay = LocalDate(2026, 1, 10) to 5400L,
            records = listOf("合成西交大：最高 16384", "五子棋：23 胜 · 11 负 · 0 和", "跳一跳：最高 412"),
            perGame = listOf("合成" to 386L, "五子棋" to 214L, "跳一跳" to 142L),
        ),
        agent = AgentStats(
            messages = 386, chats = 47, tools = 512,
            topTools = listOf("查课表" to 128L, "查空教室" to 76L, "查通知" to 54L),
            days = 63, peakHour = 23, lateNight = 58,
            hourly = listOf(12, 6, 2, 0, 0, 0, 0, 3, 14, 11, 9, 13, 18, 10, 12, 15, 16, 14, 11, 19, 27, 31, 38, 52).map { it.toLong() },
        ),
        usage = UsageStats(
            launches = 1243, days = 129,
            topFeatures = listOf("校园卡" to 214L, "图书馆" to 167L, "空闲教室" to 98L),
            lateLaunches = 37, payCodeOpens = 286,
            hourly = listOf(9, 5, 2, 1, 0, 0, 4, 96, 88, 61, 54, 103, 142, 70, 52, 48, 57, 112, 98, 64, 61, 59, 46, 33).map { it.toLong() },
            features = 21, busiestDay = LocalDate(2026, 1, 12) to 31L,
            latestNight = LocalDate(2026, 1, 8) to 3, lateNightCount = 14,
        ),
        // 周末、国庆、元旦空着，期末那几周最满
        daily = List(133) { i ->
            when {
                i in 23..29 || i in 115..117 -> 0
                i % 7 >= 5 -> i * 7 % 5
                else -> 6 + (i * 13 % 9) + if (i > 110) 8 else 0
            }
        },
        project = runCatching { AppJson.decodeFromString<ProjectStory>(PROJECT_STORY_SNAPSHOT) }.getOrNull(),
        installedOn = LocalDate(2026, 3, 10),
        major = MajorChange("机械工程", "计算机科学与技术", "机械工程学院", "计算机科学与技术学院", LocalDate(2026, 3, 2)),
        library = LibraryStats(
            bookings = 46, days = 41, topArea = "主馆 北楼二层外文库（东）" to 23, topSeat = "北楼二层外文库（东） C08" to 9,
            missed = 2, cancelled = 5, perWeekday = listOf(8, 6, 9, 7, 5, 7, 4), earliestIn = "07:42", leaves = 18,
        ),
        study = StudyStats(
            submitted = 27, lastMinute = 6, topCourse = "大学物理" to 8, zyxfDownloads = 36,
            zyxfTop = "高等数学" to 21, roomQueries = 15, topRoomBuilding = "主楼" to 9, exams = 7,
            examPeak = LocalDate(2026, 6, 24) to 2, examSpan = LocalDate(2026, 6, 20) to LocalDate(2026, 7, 2),
        ),
        insights = listOf(
            CrossInsight("sunrise", "早八与早餐", "有早八的 36 天里，你在食堂吃了 25 次早饭（69%，比没早八的日子高 21%）"),
            CrossInsight("moon", "熬夜与次日出勤", "迟到或缺勤的 6 天里，有 4 天的前一晚过了 23 点还在活跃"),
            CrossInsight("flame", "期末冲刺期", "从考前一周到最后一门考完（6 月 13 日—7 月 2 日），你约了 11 次图书馆座位，吃了 6 顿夜宵"),
        ),
        birthday = BirthdayDay(LocalDate(2026, 4, 12), "这天是你 20 岁的生日（白羊座），你上了「大学物理」等 3 门课，在梧桐苑吃了晚饭。迟到的生日快乐"),
        zodiac = "白羊座",
        taste = com.xjtu.toolbox.card.TasteProfile("山东", "临沂炒鸡拌饭" to 23, 31, 64),
        // 每次预览换一个种子，方便看称号和文案的变化
    )
}

/** 年度总结的演示数据：调试入口和预览用，数字随手编的，但量级贴近一个普通本科生（大四、明年毕业）的一年。 */
fun demoYearReport(year: Int = 2026): YearReport {
    val t = demoTermReport()
    val d = { m: Int, day: Int -> LocalDate(year, m, day) }
    return YearReport(
        year = year,
        from = d(1, 1),
        until = d(12, 26),
        courses = YearCourses(
            courses = 19, sections = 812,
            perMonth = listOf(46, 12, 96, 104, 98, 88, 30, 0, 92, 108, 102, 36),
            early = 71,
            topTeacher = "王建国" to 96, topBuilding = "主楼A" to 288, topCourse = "高等数学(II)" to 114,
            firstClass = d(2, 23) to "大学物理",
        ),
        grades = YearGrades(count = 17, credits = 49.5, gpa = 3.68, best = ScoreItem(courseName = "程序设计基础", score = "98", scoreValue = 98.0), top95 = 3, failed = 0),
        card = YearCard(
            spend = 9168.0,
            monthly = listOf(612.0, 188.0, 902.0, 988.0, 1046.0, 876.0, 342.0, 96.0, 960.0, 1120.0, 1068.0, 970.0),
            activeDays = 241, meals = 612, topCanteen = "康桥苑" to 268,
            termDaily = 33.6, vacationDaily = 9.4,
            priciestDay = d(11, 11) to 186.0,
            longestAway = d(7, 12) to 46,
            firstTx = com.xjtu.toolbox.card.Transaction(time = "$year-01-02 07:42:10", merchant = "康桥苑一楼", amount = -6.5),
            isPartial = false,
            topWindow = "康桥苑二楼麻辣烫" to 96,
        ),
        usage = t.usage, agent = t.agent, games = t.games, todos = t.todos, library = t.library,
        fitness = "良好 · 82.6 分",
        festivals = listOf(
            FestivalDay("元宵", d(3, 3), "上了「大学物理」"),
            FestivalDay("端午", d(6, 19), "21:40 还在康桥苑吃夜宵"),
            FestivalDay("中秋", d(9, 25), "去了趟兴华超市"),
            FestivalDay("平安夜", d(12, 24), "在康桥苑吃了 2 顿"),
        ),
        seasons = listOf(
            Season(
                SeasonKey.WINTER_START, moment = null,
                items = listOf(
                    SeasonItem(d(1, 2), "今年第一笔", "", "7:42，在康桥苑"),
                    SeasonItem(d(2, 17), "春节", "", "凌晨 1 点还开着盒子"),
                ),
                sections = 58, meals = 74, topPlace = "康桥苑" to 31, away = d(1, 18) to 37,
            ),
            Season(
                SeasonKey.SPRING,
                moment = SeasonMoment(d(3, 28), d(4, 3), "第五届春见樱花节", "兴庆、雁塔、创新港的樱花一起开了", "樱花开的那周", "上了 22 节课"),
                items = listOf(
                    SeasonItem(d(2, 23), "今年第一节课", "", "「大学物理」"),
                    SeasonItem(d(4, 8), "交大 130 岁", "建校 130 周年，西迁 70 周年，你在交大赶上了这一年", "约了图书馆二楼南"),
                    SeasonItem(d(5, 1), "劳动节", "", "06:58 就刷了第一笔，天大概刚亮"),
                ),
                sections = 298, meals = 231, topPlace = "梧桐苑" to 64, away = null,
            ),
            Season(
                SeasonKey.SUMMER, moment = null,
                items = listOf(
                    SeasonItem(d(6, 13), "四六级", "早起去考场的那天，教学楼外排了老长的队", "上了「线性代数」"),
                    SeasonItem(d(6, 24), "毕业典礼", "4849 名本科同学毕业，往后食堂里熟面孔少一批，天南海北的朋友多一圈", "和小岱聊了 12 句"),
                    SeasonItem(d(7, 5), "春季学期结束", "", "那学期你是「泡馆」", priority = 4),
                    SeasonItem(d(7, 20), "世界杯决赛", "那晚半个地球都在等凌晨 3 点开球", "凌晨 3 点，你也还没睡"),
                ),
                sections = 118, meals = 120, topPlace = "康桥苑" to 42, away = d(7, 12) to 46,
            ),
            Season(
                SeasonKey.AUTUMN,
                moment = SeasonMoment(d(11, 23), d(11, 29), "第八届金色梧桐节", "彭康路上的梧桐叶，落了一地", "梧桐节那周", "往图书馆钻了 3 趟"),
                items = listOf(
                    SeasonItem(d(9, 13), "开学典礼", "2026 级的 7101 名新同学来了，你的学号又老了一届", "上了「操作系统」等 3 门课"),
                    SeasonItem(d(9, 25), "中秋", "", "去了趟兴华超市"),
                    SeasonItem(d(10, 21), "今年最满的一天", "", "一天 10 节课，从早坐到晚"),
                ),
                sections = 302, meals = 228, topPlace = "南洋餐厅" to 51, away = null,
            ),
            Season(
                SeasonKey.WINTER_END,
                moment = SeasonMoment(d(12, 7), d(12, 8), "今冬第一场雪", "大雪节气前后，西安下了今冬第一场雪", "下雪那两天", "上了 6 节课"),
                items = listOf(
                    SeasonItem(d(12, 12), "四六级", "年底这一场，考场外风挺凉", "约了图书馆三楼北"),
                    SeasonItem(d(12, 24), "平安夜", "", "21:30 还在康桥苑吃夜宵"),
                ),
                sections = 36, meals = 70, topPlace = "康桥苑" to 22, away = null,
            ),
        ),
        specialDays = listOf(
            d(10, 21) to "上了 10 节课，刷了 6 次卡，打开盒子 21 次",
            d(4, 15) to "上了 8 节课，刷了 7 次卡，打开盒子 18 次",
            d(6, 24) to "刷了 5 次卡，打开盒子 26 次",
        ),
        project = t.project,
        installedOn = d(3, 10),
        cohort = Cohort(enrollYear = 2023, postgraduate = false, enrolledThisFall = true, schoolingYears = 4),
        journey = Journey(
            terms = listOf("大一上" to 3.21, "大一下" to 3.38, "大二上" to 3.30, "大二下" to 3.52, "大三上" to 3.61, "大三下" to 3.68, "大四上" to 3.85),
            courses = 58, credits = 152.5, top95 = 7,
            best = ScoreItem(courseName = "程序设计基础", score = "98", scoreValue = 98.0),
            madeUp = 1,
        ),
        eventDays = listOf(
            EventDay(d(4, 8), "交大 130 岁", "建校 130 周年，西迁 70 周年，你在交大赶上了这一年", "上了 4 节课，在梧桐苑吃了 2 顿", true),
            EventDay(d(6, 13), "四六级", "早起去考场的那天，教学楼外排了老长的队", "在南洋餐厅吃了一顿", false),
            EventDay(d(7, 20), "世界杯决赛", "那晚半个地球都在等凌晨 3 点开球", "凌晨 3 点，你也还没睡", false),
            EventDay(d(9, 13), "开学典礼", "2026 级的 7101 名新同学来了，你的学号又老了一届", "上了 2 节课，在康桥苑吃了 3 顿", true),
            EventDay(d(12, 19), "考研", "十二月最冷的两天，校园里不少人在奔赴考场", "打开了 6 次盒子", false),
        ),
        lateNight = LateNight(d(6, 28), "3 点多", null, examWeek = true, nights = 23, isMeal = false),
        stays = listOf(StayDay("中秋", d(9, 25), "18:20，在梧桐苑吃了晚饭", ateAtCanteen = true)),
        trips = listOf(
            Trip("寒假", 37, d(1, 17), "7:40，在康桥苑", d(2, 23), "12:05，在梧桐苑", backMeal = true, backPlace = "梧桐苑"),
            Trip("暑假", 46, d(7, 11), "8:15，在兴华超市", d(8, 27), "11:48，在康桥苑", backMeal = true, backPlace = "康桥苑"),
        ),
        zodiac = "白羊座",
        taste = com.xjtu.toolbox.card.TasteProfile("山东", "临沂炒鸡拌饭" to 54, 47, 213),
        rareMoments = listOf(
            RareMoment(LocalDate(year, 4, 12), "生日", "这天是你 20 岁的生日（白羊座），你上了「大学物理」等 3 门课，在梧桐苑吃了晚饭。迟到的生日快乐"),
            RareMoment(d(4, 18), "最早的清晨", "6:24 在康桥苑刷了今年最早的一笔，那天比平时早起了好久"),
            RareMoment(d(6, 21), "最贵的一顿", "在南洋餐厅花了 ¥68，是今年最奢侈的一顿，那天在庆祝什么吗？"),
            RareMoment(d(10, 14), "只去过一次", "12:18 在朗园吃了顿饭，今年只去过这一回，那天是刚好路过，还是去找谁了？"),
        ),
    )
}
