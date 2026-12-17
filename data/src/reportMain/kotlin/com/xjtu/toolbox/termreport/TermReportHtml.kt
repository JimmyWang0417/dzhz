package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

/**
 * 把学期总结排成一份自包含的 HTML（年终总结那样的整屏竖滑页）。
 * 不引外部资源，存下来以后用任何 WebView 打开都一样；插画、图标都是内联 SVG。
 */
/**
 * 和上一个正常学期按周比：「每周花销比 25 秋多 12%（¥186 → ¥208）」。
 * 差不到 5% 说「差不多」；上学期是 0 或没有可比的就不说。
 */
internal fun TermReport.compareNote(label: String, now: Number, before: Number, unit: String, noise: Double = 0.10): String? {
    val p = previous ?: return null
    val a = now.toDouble() / term.weeks.coerceAtLeast(1)
    val b = p.perWeek(before)
    if (b <= 0.0 || a <= 0.0) return null
    fun fmt(v: Double) = if (unit == "元") "¥%.0f".formatReportFields(v) else if (v >= 10) "%.0f $unit".formatReportFields(v) else "%.1f $unit".formatReportFields(v)
    val ratio = a / b - 1
    return when {
        // 差得不多就是差不多：花钱、吃饭本来就一周多一周少，门槛更高（[noise]）
        kotlin.math.abs(ratio) < noise -> "${label}和 ${p.name}差不多（每周 ${fmt(a)}）"
        ratio > 0 -> "${label}比 ${p.name}多 ${(ratio * 100).toInt()}%（${fmt(b)} → ${fmt(a)}）"
        else -> "${label}比 ${p.name}少 ${(-ratio * 100).toInt()}%（${fmt(b)} → ${fmt(a)}）"
    }
}

/** [logoDataUri]：应用图标（`data:image/png;base64,…`），放在海报二维码中间；平台给不了就传 null。 */
fun TermReport.toHtml(topInsetPx: Int = 84, bottomInsetPx: Int = 52, logoDataUri: String? = null): String {
    val title = mainTitle()
    val weeks = term.weeks.coerceAtLeast(1)
    val slides = buildList {
        // 封面：像一本书的扉页——品牌落款、大大的学期名、这学期每一周你留下的记录、盒子陪你的第几个学期。
        // 不放「这学期一共 N 天」：人人都一样，开场动画也已经数过一遍
        add(slide("封面", "#131736", "#262056", "#A5B4FC", null) {
            raw(coverTitle())
            raw(weekStrip(weeks))
            small("${start.year} 年 ${start.md()} — ${if (end.year != start.year) "${end.year} 年 " else ""}${end.md()} · $weeks 个教学周")
            raw("<div class=\"tc-with hand\">${esc(companionLine())}</div>")
            quote(when {
                term.code.endsWith("-1") -> "忙完这学期，总算能喘口气过个寒假了"
                term.code.endsWith("-2") && farewell != null -> "这一程走完了，坐下来翻翻最后一学期"
                term.code.endsWith("-2") -> "忙完这学期，漫长的夏天就来了"
                else -> "这学期的日子，都收在这几页里"
            })
        })

        if (daily.count { it > 0 } >= 7) add(slide("学期日历", "#101B33", "#1E3563", "#93C5FD", null) {
            lead("calendar", "你的学期日历")
            val active = daily.count { it > 0 }
            count(active.toLong(), 64, suf = "天有动静")
            heatmap(daily, start.dayOfWeek.ordinal)
            small("综合考勤、考试、图书馆、交作业、消费与盒子使用，颜色越深那天越忙")
            val byWeek = daily.withIndex().groupBy { (i, _) -> (i + start.dayOfWeek.ordinal) / 7 }.mapValues { (_, l) -> l.sumOf { it.value } }
            // 最忙那周要明显高出平常（有动静的周平均的 1.5 倍），不然每周都差不多，硬挑一周就是编
            val usual = byWeek.values.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 0.0
            byWeek.maxByOrNull { it.value }?.takeIf { it.value >= usual * 1.5 }?.let { (w, _) ->
                note("flame", "第 ${w + 1} 周排得最满，连轴转了一整周")
            }
            var run = 0; var longest = 0
            daily.forEach { if (it > 0) longest = maxOf(longest, ++run) else run = 0 }
            if (longest >= 7) note("bolt", "最长连着 $longest 天每天都有课或事")
            quote("这一百多天里最忙的几个星期都已经翻篇了，放假好好歇口气")
        })

        // 学籍专业字段变了：大类分流、试验班退出、自己申请转专业都会走到这里，程序分不出是哪种、
        // 也分不出是不是本人想要的：不恭喜、不说「不容易」，只说来到了哪里
        major?.let { m ->
            add(slide("新专业", "#152042", "#283875", "#C7D2FE", Hero.PLANE) {
                lead("plane", if (m.isDiversion()) "这学期，你完成了专业分流" else "这学期，你来到了新专业")
                big(m.to, 40)
                body("从「${m.from}」来到了「${m.to}」" +
                    if (m.toDept.isNotBlank() && m.toDept != m.fromDept) "，也成了${m.toDept}的一员" else "")
            })
        }

        // 先讲日子怎么过（吃饭、花销、图书馆），再讲课表和成绩：成绩不是这份总结的开场
        card?.let { c ->
            // 去掉臃肿的双图表叠加与凑数换算，保留消费分布 + 关键极值
            add(slide("校园卡", "#1F1713", "#3D281A", "#FCD34D", Hero.WALLET) {
                lead("wallet", "校园卡一共花了")
                count(c.spend.toLong(), 68, pre = "¥", sens = true)
                if (c.isPartial) {
                    small("这台手机上的流水从 ${c.from.md()} 开始，前面的没算进来")
                }
                fact("刷卡天数", "${c.activeDays} 天", "calendar")
                if (c.activeDays > 0) fact("日均", "¥%.1f".formatReportFields(c.spend / c.activeDays), "coin")
                val maxCat = c.categories.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
                c.categories.take(3).forEach { (name, v) -> hbar(name, "¥%.0f".formatReportFields(v), (v / maxCat).toFloat()) }
                // 最高那月比月均多两成以上才说「花得最多」
                val monthAvg = c.monthly.map { it.second }.average().takeIf { !it.isNaN() } ?: 0.0
                c.monthly.maxByOrNull { it.second }?.takeIf { it.second >= monthAvg * 1.2 }?.let { (m, v) ->
                    note("flame", "${monthName(m)}花得最多（¥%.0f）".formatReportFields(v) +
                        (c.topWeekday?.let { (d, _) -> "，${weekdayName(d)}最舍得花钱" } ?: ""))
                }
                c.priciest?.let { note("coin", "单笔最大：${it.stamp()} 在${it.displayMerchant}，¥%.0f".formatReportFields(-it.amount)) }
                if (!c.isPartial) previous?.spend?.let { compareNote("每周花销", c.spend, it, "元", noise = 0.15)?.let { t -> note("chart", t) } }
                quote(
                    if (c.recharges >= 10) "充了 ${c.recharges} 次卡，在学校把日子过得很踏实"
                    else "食堂、超市、浴室，这学期的日常都记在这张卡里"
                )
            })

            // 一学期不到 20 顿就不单独成页：顿数太少，这页只剩一句硬撑的收尾（校园卡页照常）
            c.meal?.takeIf { it.meals >= 20 }?.let { m ->
                add(slide("吃饭", "#22131A", "#4A1E2B", "#FDA4AF", Hero.BOWL) {
                    lead("bowl", "这学期你在食堂吃了")
                    count(m.meals.toLong(), 70, suf = "顿")
                    small("平均一顿 ¥%.1f · 餐饮占支出的 %d%%".formatReportFields(m.avgMeal, (m.mealShare * 100).toInt()))
                    val first = m.earliest?.time?.drop(11)?.take(5)
                    val last = m.latest?.time?.drop(11)?.take(5)
                    if (first != null && last != null) {
                        clock24(hourOf(first), hourOf(last), first, last, "你的吃饭时间带")
                    }
                    val mealFacts = buildList {
                        m.canteen?.let { add(Triple("最常去", "${it.first} · ${it.second} 次", "store")) }
                        m.stall?.let { add(Triple("最爱档口", "${it.first} · ${it.second} 次", "heart")) }
                        if (m.breakfastDays > 0) add(Triple("早饭", "${m.breakfastDays} 天", "sun"))
                        if (m.lateNights > 0) add(Triple("夜宵", "${m.lateNights} 次", "moon"))
                        else if (m.drinks > 0) add(Triple("饮品", "${m.drinks} 杯", "coffee"))
                    }
                    mealFacts.take(4).forEach { (l, v, ic) -> fact(l, v, ic) }
                    m.peak?.let { (h, quip) -> note("clock", "$h 点是你的吃饭高峰，$quip") }
                    if (!c.isPartial) previous?.meals?.let { compareNote("每周吃饭", m.meals, it, "顿", noise = 0.15)?.let { t -> note("chart", t) } }
                    quote(when {
                        m.lateNights >= 15 -> "夜里饿了也吃上了热的，记得早点休息"
                        m.breakfastDays >= 40 -> "吃了 ${m.breakfastDays} 天早饭，早起去食堂总能赶上第一笼热气"
                        m.avgMeal > 0 && m.avgMeal <= 11 -> "食堂哪家好吃不贵，你心里早有数了"
                        else -> "一学期 ${m.meals} 顿饭，忙归忙，总算没饿着自己"
                    })
                })
            }
        }

        // 约座不到 3 次撑不起一页
        library?.takeIf { it.bookings >= 3 }?.let { l -> add(librarySlide(l)) }

        courses?.let { c ->
            add(slide("课表", "#0D253A", "#164859", "#7DD3FC", Hero.BOOK) {
                lead("book", "这学期你上了")
                count(c.courses.toLong(), 64, suf = "门课")
                fact("总节数", "${c.totalSections} 节 · ${Equivalents.classHours(c.totalSections)}h", "list")
                fact("早八", "${c.earlyClasses} 次（周均 ${"%.1f".formatReportFields(c.earlyClasses.toFloat() / weeks)}）", "sunrise")
                val weekend = c.perWeekday.drop(5).sum()
                val shownDays = if (weekend > 0) c.perWeekday else c.perWeekday.take(5)
                val max = (shownDays.maxOrNull() ?: 0).coerceAtLeast(1)
                vbars(shownDays.mapIndexed { i, n -> weekdayName(i).drop(1) to n.toFloat() / max })
                // 那天要比第二多的那天每周多出 2 节以上，才说「课最多」；几天差不多就不挑
                val days = c.perWeekday.withIndex().sortedByDescending { it.value }
                val busy = days.firstOrNull()?.takeIf { top ->
                    top.value > 0 && (top.value - (days.getOrNull(1)?.value ?: 0)).toFloat() / weeks >= 2f
                }
                busy?.let {
                    note("bolt", "${weekdayName(it.index)}课最多" +
                        "，周均 ${"%.1f".formatReportFields(it.value.toFloat() / weeks)} 节")
                }
                when {
                    c.busiestDay.second >= 8 -> note("flame", "单日最多 ${c.busiestDay.second} 节，从早到晚连轴转")
                    weekend >= 4 -> note("alarm", "周末也排了 $weekend 节课，连休息日也没闲着")
                }
                previous?.sections?.let { compareNote("每周课时", c.totalSections, it, "节")?.let { t -> note("chart", t) } }
                quote(when {
                    c.earlyClasses >= 40 -> "赶了 ${c.earlyClasses} 次早八，闹钟一响就爬起来的早晨真不少"
                    c.earlyClasses > 0 -> "赶过 ${c.earlyClasses} 次早八，好在都坚持下来了"
                    else -> "这学期一节早八都没有，省下了不少早起的觉"
                })
            })

            if (c.topCourses.size >= 2 || c.periods.sum() > 0) add(slide("课表细看", "#0C2233", "#18434D", "#7DD3FC", null) {
                lead("book", "这些课占了你最多的时间")
                if (c.topCourses.isNotEmpty()) {
                    section("节数最多的课")
                    val max = c.topCourses.first().second.coerceAtLeast(1)
                    c.topCourses.take(3).forEach { (name, n) -> hbar(name, "$n 节", n.toFloat() / max) }
                }
                if (c.periods.sum() > 0) {
                    section("时段分布")
                    stacked(listOf("上午", "下午", "晚上").zip(c.periods))
                }
                c.topBuilding?.let { (b, n) -> fact("最常待的楼", "$b · $n 节", "building") }
                c.topTeacher?.let { (t, n) -> fact("见得最多的老师", "$t · $n 节", "user") }
                if (c.customEvents > 0) note("sparkle", "课表之外还自己记了 ${c.customEvents} 条安排，事情扎堆的时候也没乱了阵脚")
                c.topBuilding?.let { (b, n) -> quote("在${b}上了 $n 节课，哪排座位视野好你最清楚") }
            })
        }

        // 到场率很低时这页不出：环形图上一个刺眼的百分比，配什么话都不合适
        attendance?.takeIf { it.rate >= 0.6f }?.let { a ->
            add(slide("考勤", "#102438", "#1B4D69", "#67E8F9", Hero.CHECK) {
                lead("check", "这学期你打卡")
                celebrate = a.late == 0 && a.absent == 0 && a.total >= 20
                ring(a.rate, "${(a.rate * 100).toInt()}%", "共打卡 ${a.total} 次 · 到场率")
                fact("正常", "${a.normal} 次", "check")
                if (a.late > 0) fact("迟到", "${a.late} 次", "clock")
                if (a.absent > 0) fact("缺勤", "${a.absent} 次", "x")
                if (a.leave > 0) fact("请假", "${a.leave} 次", "doc")
                if (a.longestStreak >= 10) note("flame", "最长连续准时 ${a.longestStreak} 次")
                val lateCourse = a.mostLate?.takeIf { it.second >= 2 }
                val slipDay = a.slipWeekday?.takeIf { it.second >= 2 }
                when {
                    lateCourse != null -> note("alarm", "「${lateCourse.first}」迟到了 ${lateCourse.second} 次" +
                        (slipDay?.let { "，多在${weekdayName(it.first)}" } ?: "") + "，下学期早出门五分钟就好")
                    a.perfectNames.isNotEmpty() -> note("star", a.perfectNames.take(2).joinToString("、") { "「$it」" } + " 一次没落下")
                }
                quote(when {
                    a.late == 0 && a.absent == 0 -> "一整学期零迟到零缺勤，风雨无阻都按时坐在了教室里"
                    a.rate >= 0.95f -> "不管天冷还是犯困，绝大多数课你都按时坐在了教室里"
                    a.rate >= 0.8f -> "大部分课都没落下，偶尔赶不及也情有可原"
                    else -> "这学期有些课没赶上，放假先歇好，下学期调好闹钟重新出发"
                })
            })
        }

        grades?.let { g ->
            add(slide("成绩", "#1D1433", "#431D52", "#F9A8D4", Hero.TROPHY) {
                lead("trophy", "这学期的 GPA")
                celebrate = g.gpa >= 3.8 || (g.history.size >= 2 && g.history.maxOf { it.second } <= g.gpa)
                big("%.2f".formatReportFields(g.gpa), 76, sens = true)
                fact("课程", "${g.count} 门", "book")
                fact("学分", "%.1f".formatReportFields(g.credits), "star")
                fact("均分", "%.1f".formatReportFields(g.average), "chart", sens = true)
                g.best?.let { fact("最高分", scoreLabel(it), "trophy") }
                stacked(g.bands)
                when {
                    g.failed > 0 -> note("heart", "有 ${g.failed} 门课这次没过，补考时再把它拿下，安排留意教务处通知")
                    g.top95 > 0 -> note("sparkle", "${g.top95} 门 95 分或 A+ 以上${g.best?.let { "，最高来自「${it.courseName}」" }.orEmpty()}")
                    g.best != null -> {
                        val high = (equivalentScore(g.best) ?: 0.0) >= 90.0
                        note(
                            "medal",
                            if (high) "「${g.best.courseName}」考了 ${scoreLabel(g.best)}，查到分那刻应该挺开心"
                            else "这学期最拿手的是「${g.best.courseName}」，${scoreLabel(g.best)}"
                        )
                    }
                }
                quote(gpaDelta = g.previousGpa != null, t = g.previousGpa?.let { p ->
                    val d = g.gpa - p
                    when {
                        // 差不到 0.1 不算涨跌：一两门课的分数就能带出这点差
                        d >= 0.3 -> "比上学期高了 %.2f，付出的心血都在成绩单上了".formatReportFields(d)
                        d >= 0.1 -> "比上学期高了 %.2f，平时多花在书上的那些时间没有白费".formatReportFields(d)
                        d <= -0.1 -> "比上学期低了 %.2f，难啃的课赶上同一学期，分数有起伏很正常".formatReportFields(-d)
                        else -> "和上学期基本持平，发挥一直很稳"
                    }
                } ?: when {
                    g.gpa >= 3.8 -> "出完分关掉教务系统那刻，应该松了好大一口气"
                    g.gpa >= 3.3 -> "这 ${g.count} 门课能拿到这个分数并不轻松，去吃顿好的犒劳一下自己吧"
                    else -> "${g.count} 门课都告一段落了，先好好放个假"
                })
                cite(Quotes.GRADES)
            })

            if (g.top.size >= 2 || g.history.size >= 2) add(slide("成绩细看", "#19122E", "#3A1C49", "#F9A8D4", null) {
                lead("trophy", "每一门课")
                if (g.top.isNotEmpty()) {
                    section("分数最高的课")
                    g.top.take(4).forEach { (name, label, v) -> hbar(name, label, ((v - 60) / 40).toFloat()) }
                }
                if (g.history.size >= 2) {
                    section("每学期 GPA")
                    val lo = (g.history.minOf { it.second } - 0.3).coerceAtLeast(0.0)
                    val hi = g.history.maxOf { it.second }
                    vbars(g.history.map { (t, v) -> t to ((v - lo) / (hi - lo).coerceAtLeast(0.01)).toFloat() },
                        g.history.map { "%.2f".formatReportFields(it.second) }, sens = true)
                    val sorted = g.history.sortedByDescending { it.second }
                    val rank = sorted.indexOfFirst { it.second == g.gpa } + 1
                    // 「最高的一次」要有得比（至少 3 个学期）、也要真的拉开（比第二高 0.05 以上）
                    val best = rank == 1 && sorted.size >= 3 && g.gpa - sorted[1].second >= 0.05
                    // 只在真是最高时说一句；别的名次图上看得到，不再配话
                    if (best) note("medal", "这是你 ${g.history.size} 个学期里 GPA 最高的一次")
                } else {
                    g.heaviest?.let { h ->
                        val credits = if (h.coursePoint % 1.0 == 0.0) h.coursePoint.toInt().toString() else "%.1f".formatReportFields(h.coursePoint)
                        note("star", "学分最重的是「${h.courseName}」（$credits 学分），拿了 ${scoreLabel(h)}")
                    }
                }
                quote("每一门分数的背后，都是考前翻旧的讲义和草稿纸")
            })
        }

        study?.let { s -> add(studySlide(s)) }

        todos?.let { t ->
            add(slide("待办", "#0F241F", "#1B4539", "#6EE7B7", Hero.CLIPBOARD) {
                lead("list", "这学期你给自己定了")
                // 完成率很低时不画百分比环，只说记了几件
                if (t.rate >= 0.3f) ring(t.rate, "${(t.rate * 100).toInt()}%", "共 ${t.created} 件 · 已完成 ${t.done} 件")
                else count(t.created.toLong(), 66, suf = "件事")
                if (t.monthly.size >= 2) {
                    val max = t.monthly.maxOf { it.second }.coerceAtLeast(1)
                    vbars(t.monthly.map { (m, n) -> monthName(m) to n.toFloat() / max }, t.monthly.map { it.second.toString() })
                    t.monthly.maxByOrNull { it.second }?.let { (m, n) ->
                        note("flame", "${monthName(m)}最忙，记了 $n 件" + if (n >= 5) "，那个月事情真多" else "")
                    }
                }
                when {
                    t.byAgent > 0 -> note("chat", "其中 ${t.byAgent} 件是让小岱帮你记的")
                    t.overdue > 0 -> note("clock", "还有 ${t.overdue} 件过了截止没勾掉，可能早做完只是忘了点")
                }
                quote(when {
                    t.rate >= 0.85f -> "列出来的事大多都有了着落，不用总在心里惦记着了"
                    t.rate >= 0.5f -> "勾掉了 ${t.done} 件事，剩下的慢慢来"
                    else -> "记下来就已经理清了一半，不必事事都逼自己做完"
                })
            })
        }

        if (insights.size >= 2) {
            add(slide("交叉发现", "#121C3D", "#26366B", "#93C5FD", null) {
                lead("sparkle", "交叉发现")
                big("几样数据放一起看", 30)
                insights.take(3).forEach { ins ->
                    raw("<div class=\"icard\"><div class=\"ic-h\">${icon(ins.icon)}<span>${esc(ins.title)}</span></div><div class=\"ic-b\">${esc(ins.detail)}</div></div>")
                }
                quote("几条不相干的记录撞在一起，才看得出你平时的作息")
            })
        }

        // 单独成页太单薄的几块（体测、只玩了一会儿的小游戏、只有一条的彩蛋或发现）：
        // 凑够两块就合成一页「这学期还有这些」，只有一块时照旧单独一页
        val eggs = eggs()
        val g = games
        val gamesThin = g != null && (g.minutes in 1..59 || (g.minutes == 0L && g.records.isNotEmpty()))
        val eggThin = eggs.size == 1 && insights.size != 1
        val insightThin = insights.size == 1 && eggs.isEmpty()
        val extras = buildList {
            // 没测过的不进合并页：和小游戏、彩蛋放一页太轻飘，单独一页说清楚补测
            fitness?.takeUnless { fitnessFailed(it) }?.let { fit ->
                val level = fit.substringBefore(" · ")
                add(Triple("体测$level", fit.substringAfter(" · ", "").ifBlank { "本学年的体测成绩" }, "run"))
            }
            if (gamesThin && g != null) {
                if (g.minutes > 0) add(Triple("小游戏 ${g.minutes} 分钟", g.records.firstOrNull() ?: "课间偶尔玩两把", "game"))
                else add(Triple("小游戏纪录", g.records.first(), "trophy"))
            }
            if (eggThin) add(Triple(eggs[0].first, eggs[0].second, "egg"))
            if (insightThin) insights.first().let { add(Triple(it.title, it.detail, it.icon)) }
        }
        val merged = extras.size >= 2
        if (merged) add(slide("这学期还有这些", "#171A3A", "#2E2F6B", "#C4B5FD", Hero.EGG) {
            lead("sparkle", "这学期还有这些")
            big(extras[0].first, 40)
            body(extras[0].second)
            extras.drop(1).forEach { (head, text, ic) -> note(ic, "$head：$text") }
            quote("正经课业之外，这些小事也陪你调剂了不少日子")
            cite(Quotes.POETIC)
        })

        if (!(merged && (eggThin || insightThin)) && (eggs.isNotEmpty() || insights.size == 1)) add(slide("彩蛋", "#1E1333", "#432159", "#E9D5FF", Hero.EGG) {
            lead("egg", if (eggs.size > 1) "彩蛋 × ${minOf(eggs.size, 3)}" else "彩蛋")
            if (eggs.isNotEmpty()) {
                big(eggs[0].first, 36)
                quote(eggs[0].second)
                eggs.drop(1).take(2).forEach { (head, text) -> note("sparkle", "$head：$text") }
            }
            if (insights.size == 1) {
                val ins = insights.first()
                note(ins.icon, "${ins.title}：${ins.detail}")
            }
        })

        if (!merged || fitness?.let(::fitnessFailed) == true) fitness?.let { fit ->
            add(slide("体测", "#0F2924", "#1A4D42", "#6EE7B7", null) {
                lead("run", "本学年体测")
                big(fit.substringBefore(" · "), 52)
                val detail = fit.substringAfter(" · ", "")
                if (detail.isNotBlank()) body(detail)
                quote(when {
                    // 「不及格」里也有「及格」两个字，先判没过的
                    fitnessFailed(fit) -> "这次没测过，补测还有机会，留意体育部的通知"
                    "优秀" in fit -> "体测拿了优秀，平时没少去操场流汗"
                    "良好" in fit -> "体测顺利过关了，不用再惦记着补测的事"
                    "及格" in fit -> "体测过关了，补测的事不用再惦记"
                    "部分已出" in fit -> "还有几项成绩没出，出齐了再来看一眼"
                    else -> "体测总算测完了，平时累了多去操场吹吹风"
                })
            })
        }

        if (g != null && !(merged && gamesThin) && (g.minutes > 0 || g.records.isNotEmpty())) add(slide("小游戏", "#151E42", "#2D3F87", "#A5B4FC", Hero.GAMEPAD) {
            lead("game", "课余时间")
            if (g.minutes > 0) {
                body("小游戏一共玩了")
                count(g.minutes, 62, suf = "分钟")
                fact("游玩天数", "${g.days} 天", "calendar")
                g.longestDay?.let { (d, s) -> fact("最久一天", "${d.md()} · ${s / 60} 分钟", "clock") }
                if (g.perGame.size >= 2) {
                    val max = g.perGame.first().second.coerceAtLeast(1)
                    g.perGame.take(3).forEach { (name, n) -> hbar(name, "$n 分钟", n.toFloat() / max) }
                }
                g.records.take(2).forEach { note("trophy", it) }
                quote(when {
                    g.minutes >= 600 -> "课余玩了 ${g.minutes} 分钟，弦绷紧的时候，总得留点空档喘口气"
                    else -> "课间偶尔玩上两把，换换脑子刚刚好"
                })
            } else {
                g.records.take(3).forEach { note("trophy", it) }
                quote("小游戏没怎么碰，课余时间另有安排")
            }
        })

        agent?.let { a ->
            add(slide("小岱", "#132430", "#214D54", "#5EEAD4", Hero.CHAT) {
                lead("chat", "这学期你和小岱聊了")
                count(a.messages, 66, suf = "句")
                val agentFacts = buildList {
                    add(Triple("对话", "${a.chats} 个", "chat"))
                    add(Triple("来找它", "${a.days} 天", "calendar"))
                    if (a.tools > 0) add(Triple("帮你查", "${a.tools} 次", "bolt"))
                    if (a.lateNight > 0) add(Triple("深夜聊天", "${a.lateNight} 句", "moon"))
                }
                agentFacts.take(if (agentFacts.size == 3) 2 else 4).forEach { (l, v, ic) -> fact(l, v, ic) }
                a.peakHour?.let { h ->
                    hours(a.hourly, "$h 点，是你最常找它的时候")
                }
                if (a.topTools.isNotEmpty()) {
                    note("sparkle", "最常让它帮忙：" + a.topTools.take(3).joinToString("、") { "${it.first}（${it.second} 次）" })
                }
                quote(when {
                    a.lateNight >= 20 -> "有 ${a.lateNight} 句是在深夜发过来的，藏着不少半夜才冒出来的念头"
                    a.tools > 0 -> "查课表、找空教室，随口问一句就能省不少翻找的工夫"
                    else -> "有什么突发奇想或拿不准的事，随时来聊两句"
                })
            })
        }

        usage?.let { u ->
            add(slide("岱宗盒子", "#1B1536", "#392866", "#C4B5FD", Hero.PHONE) {
                lead("phone", "这学期你打开岱宗盒子")
                count(u.launches, 66, suf = "次")
                val useFacts = buildList {
                    add(Triple("用到它", "${u.days} 天", "calendar"))
                    if (u.days > 0) add(Triple("日均打开", "${"%.1f".formatReportFields(u.launches.toFloat() / u.days)} 次", "phone"))
                    if (u.payCodeOpens > 0) add(Triple("亮付款码", "${u.payCodeOpens} 次", "qr"))
                    if (u.features > 0) add(Triple("用过功能", "${u.features} 个", "sparkle"))
                }
                useFacts.take(if (useFacts.size == 3) 2 else 4).forEach { (l, v, ic) -> fact(l, v, ic) }
                u.hourly.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let { (h, _) ->
                    hours(u.hourly, "$h 点最常打开" + when (h) {
                        in 7..8 -> "，出门前看一眼课表"
                        in 11..13 -> "，饭点刷卡最忙"
                        in 22..23, in 0..3 -> "，睡前再看一眼"
                        else -> ""
                    })
                }
                if (u.topFeatures.isNotEmpty()) {
                    note("star", "最常用：" + u.topFeatures.take(3).joinToString("、") { "${it.first}（${it.second} 次）" })
                }
                // 说最晚的那一夜（哪天、几点），比「凌晨打开了几次」具体
                val night = u.latestNight
                if (night != null) {
                    val (d, h) = night
                    val clock = if (h == 0) "零点多" else "凌晨 $h 点多"
                    note("moon", "最晚的一次是 ${d.md()}$clock" +
                        if (u.lateNightCount > 1) "，这学期有 ${u.lateNightCount} 个晚上过了零点还没睡" else "")
                } else if (u.lateLaunches > 0) {
                    note("moon", "凌晨还打开了 ${u.lateLaunches} 次，早点休息")
                }
                quote(
                    if (u.payCodeOpens >= 50) "赶早八看教室、食堂排队亮码，平时能替你省点事就好"
                    else "查课表、看考勤、刷成绩，这学期没少打照面"
                )
            })
        }

        persona()?.let { p ->
            add(slide("这学期的你", "#161430", "#352669", "#FBCFE8", null) {
                lead("sparkle", "这学期的几项数据")
                radar(p.axes)
                quote(p.desc)
                val growthAxes = setOf("学业", "出勤", "自律", "自习", "干饭")
                // 毕业那学期没有下学期了，不说
                if (farewell == null) p.axes.filter { it.first in growthAxes }.minByOrNull { it.second }?.takeIf { it.second < 0.5f }?.let { (axis, _) ->
                    note("bulb", "「$axis」是还没点满的一格，" + "下学期可以多给它一点时间")
                }
            })
        }

        // 星盘：判词图个乐，数字都是真的；放在「写给下学期」之前
        weekWheel().let { w ->
            val hot = w.indices.maxByOrNull { w[it] }?.takeIf { w[it] > 0 }
            addAll(starSlides(zodiac, proofMetrics(taste), w, false, hot?.let { "外圈一格是一周，最亮的是第 ${it + 1} 周" }, starLots(), "下学期"))
        }

        // 毕业那学期：没有下学期了，换成「在交大的最后一次」和抛帽那一页
        val f = farewell
        if (f != null) addAll(farewellSlides(f)) else add(slide("写给下学期", "#0D2930", "#1A5752", "#99F6E4", Hero.PLANE) {
            lead("plane", "写给下学期")
            val next = nextTerm()
            if (next.keep.isNotEmpty()) {
                section("继续保持")
                next.keep.take(2).forEach { note("check", it) }
            }
            section("可以试试")
            next.tries.take(2).forEach { note("bulb", it) }
            if (next.goals.isNotEmpty()) {
                section("下学期小目标")
                val gs = next.goals
                gs.take(if (gs.size == 3) 2 else 4).forEach { (label, value, icon) -> fact(label, value, icon, sens = "GPA" in label) }
            }
            // 收尾落在盒子写的一句话上：这学期走过的几样，再说下学期见
            val bye = if (term.code.endsWith("-1")) "冬天冷，放假好好睡几个懒觉，下学期见。"
            else "夏天长，放假去吹吹风、歇够精神，下学期见。"
            boxNote(bye)?.let { raw(it) } ?: quote(bye.removeSuffix("。"))
        })

        // 先完成个人总结海报的情绪收束，再把「关于岱宗盒子」放尾页致谢
        // 压轴海报：整页排版，不用通用的卡片样式。入场分几拍——
        // 学期颜色从中心晕开 → 卡片翻起 → 称号像盖章一样砸下来（光环 + 震动 + 彩带）→ 镭射光泽扫过 → 之最逐条亮起
        val color = termColor()
        add(slide("总结海报", "#0B0A1A", "#1A1636", color.main, null, id = "poster-slide") {
            celebrate = true
            raw(buildString {
                append("<div class=\"pz\" style=\"--c1:${color.main};--c2:${color.second}\">")
                append("<b class=\"pz-orb\"></b>")
                append("<div class=\"pz-card\"><b class=\"pz-holo\"></b>")
                append("<div class=\"pz-kw\" aria-hidden=\"true\">${esc(keyword())}</div>")
                append("<div class=\"pz-top\"><span>${esc(termName)}</span><span>这学期的你是</span></div>")
                val name = title.name
                // 按字数定字号，一行放得下：375 宽的屏上卡片内约 280px
                val size = when {
                    name.length <= 4 -> 64
                    name.length == 5 -> 52
                    name.length == 6 -> 44
                    else -> 36
                }
                append("<div class=\"pz-title\" style=\"${fontSize(size)}\"><i class=\"pz-wave\"></i><span>${esc(name)}</span></div>")
                append("<div class=\"pz-why\">${sensHtml(title.reason)}</div>")
                append("<div class=\"pz-meta\"><div><i class=\"pz-dot\"></i><div><div class=\"l\">学期颜色</div><div class=\"v\">${esc(color.name)}</div></div></div>")
                append("<div><div class=\"l\">学期关键词</div><div class=\"v\">${esc(keyword())}</div></div></div>")
                val hls = highlights().take(5)
                if (hls.isNotEmpty()) {
                    append("<ol class=\"pz-hl\">")
                    hls.forEachIndexed { i, h -> append("<li style=\"--i:$i\"><em>${(i + 1).toString().padStart(2, '0')}</em><span>${sensHtml(h)}</span></li>") }
                    append("</ol>")
                }
                append("<div class=\"pz-foot\"><div><b>岱宗盒子</b><span>学期手账 · ${esc(term.code)}</span></div>")
                append("<div class=\"pz-qr\">${posterQrSvg(logoDataUri)}<span>$SITE</span></div></div>")
                append("</div></div>")
            })
        })

        project?.let { addAll(projectSlides(it)) }
    }
    val safeCss = ":root{--safe-top:${topInsetPx.coerceAtLeast(64)}px;--safe-bottom:${bottomInsetPx.coerceAtLeast(44)}px}"
    return """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>${esc(termName)} · 学期手账</title><style>$safeCss$CSS${if (farewell != null) ReportScene.CSS + FAREWELL_CSS else ""}</style></head>
<body>
${introHtml(termName, days)}
<div class="pbar"><b id="pfill"></b></div>
<button id="tocbtn" class="tocbtn" type="button" aria-label="章节目录">目录</button>
<main id="deck">${slides.joinToString("")}</main>
<div id="chev" class="chev" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M6 15l6-6 6 6"/></svg></div>
<div id="drawer" class="drawer" aria-hidden="true"><div class="dpanel" role="dialog" aria-modal="true" aria-labelledby="dtitle"><div class="dhead"><span id="dtitle">章节目录</span><button id="dclose" type="button">关闭</button></div><div id="dlist" class="dlist"></div></div></div>
<script>$JS</script></body></html>"""
}

private const val REPO_URL = "https://github.com/xjtu-dzhz/dzhz"

/**
 * 「关于岱宗盒子」一页：来历、你和它、Star 曲线、参与人数，收在开源与致谢上。
 * 只写数据里查得到的事；时间、人数都按 [ProjectStory] 截至那天的数。
 */
private fun TermReport.projectSlides(p: ProjectStory): List<String> = listOf(projectStorySlide(p), creditsSlide(p))

/** 来历：一条竖着的时间线——它出生那晚、你装上它那天、今天，再看 Star 一颗颗攒起来。 */
private fun TermReport.projectStorySlide(p: ProjectStory): String = slide("关于岱宗盒子", "#0D172E", "#241B4B", "#FDE68A", null) {
    val born = p.bornDate
    fun day(s: String) = LocalDate.parse(s)
    val today = day(p.date)
    lead("sparkle", "最后，说说这个盒子")
    raw(buildString {
        append("<ol class=\"pj-tl\">")
        // 2026-02-18 是农历正月初二
        val eve = if (born == LocalDate(2026, 2, 18)) "大年初二，" else ""
        append("<li style=\"--i:0\"><b>${born.year}.${born.monthNumber}.${born.dayOfMonth}</b>")
        append("<span>${eve}晚上 ${esc(p.born.drop(11))}，第一行代码</span>")
        append("<em>「${esc(p.firstCommit.substringAfter(": "))}」</em></li>")
        installedOn?.takeIf { it >= born }?.let { d ->
            val then = p.releases.lastOrNull { day(it.d) <= d }
            append("<li class=\"you\" style=\"--i:1\"><b>${d.year}.${d.monthNumber}.${d.dayOfMonth}</b><span>你装上了它</span>")
            then?.let { append("<em class=\"hand\">那时它还是 v${esc(it.v)}</em>") }
            append("</li>")
        }
        val after = installedOn?.let { d -> p.releases.count { day(it.d) > d } } ?: 0
        append("<li style=\"--i:2\"><b>${today.monthNumber}.${today.dayOfMonth}</b><span>今天</span>")
        p.releases.lastOrNull()?.let { r -> append("<em>v${esc(r.v)}" + if (after > 0) "，这中间又更新了 $after 个版本</em>" else "</em>") }
        append("</li></ol>")
    })
    if (p.stars.isNotEmpty()) {
        val dates = p.stars.map(::day)
        val marks = (listOf(1, 100, 500).filter { it < dates.size } + dates.size).distinct()
        starCurve(dates, born, maxOf(today, dates.last()), marks)
        val inTerm = dates.count { it in start..end }
        small("一共 ${dates.size} 颗星" + if (inTerm > 0) "，其中 $inTerm 颗是这学期点的" else "")
    }
}

/**
 * 致谢：像片尾字幕一样把写过代码、提过问题、参与过讨论的同学一个个滚过去，最后说一声谢谢。
 * 名字是 GitHub 上公开的用户名（[ProjectStory] 里本来就有）。
 */
internal fun creditsSlide(
    p: ProjectStory,
    from: String = "#0B1226",
    to: String = "#1C1640",
    accent: String = "#FDE68A",
    quote: Pair<String, String> = Quotes.PEOPLE,
): String = slide("致谢", from, to, accent, null) {
    // 机器人账号（AI 写代码、自动审查、依赖更新）不算同学：名单和人数里都去掉
    fun human(name: String) = !name.endsWith("[bot]") && name.lowercase() !in BOT_ACCOUNTS
    val groups = listOf("写代码" to p.coders, "提问题" to p.askers, "一起讨论" to p.talkers)
        .map { (h, l) -> h to l.map { it.name }.filter(::human).distinct() }.filter { it.second.isNotEmpty() }
    val people = groups.flatMap { it.second }.map { it.lowercase() }.distinct().size
    lead("heart", "致谢")
    body("写盒子的同学大多也在交大上课，说不定你们在食堂排过同一队")
    raw("<div class=\"pj-num\"><div><b data-count=\"$people\">0</b><span>位 GitHub 参与者</span></div>" +
        "<div><b data-count=\"${p.commits}\">0</b><span>次提交</span></div>" +
        "<div><b data-count=\"${p.lateCommits}\">0</b><span>次在凌晨</span></div></div>")
    cite(quote)
    if (groups.isNotEmpty()) raw(buildString {
        // 名单只有 GitHub 上留过名的；在群里、匿名反馈里提意见的同学没有名字可写，最后单独算上他们
        val lines = groups.sumOf { it.second.size + 1 } + 3
        append("<div class=\"credits\" style=\"--dur:${(lines * 0.9 + 6).toInt()}s\"><ol>")
        groups.forEach { (h, names) ->
            append("<li class=\"h\">${esc(h)}</li>")
            names.forEach { append("<li>${esc(it)}</li>") }
        }
        append("<li class=\"h\">还有</li><li>在群里和匿名反馈里</li><li>提过意见的每一位同学</li>")
        append("</ol></div>")
    })
    quote("下一个名字，也可以是你")
    small("GPL-3.0 开源 · 免费")
    link(REPO_URL, "☆ 在 GitHub 点个 Star")
}

/** 参与者名单里要去掉的机器人账号（小写）。 */
private val BOT_ACCOUNTS = setOf("codex", "copilot", "claude", "coderabbitai", "dependabot", "github-actions", "renovate")

/** 图书馆一页：只算本机攒下的预约卡（学校页面只列最近几张）。 */
private fun librarySlide(l: LibraryStats): String = slide("图书馆", "#0F2030", "#1E425E", "#BAE6FD", null) {
    lead("building", "图书馆")
    body("这学期约了座位")
    count(l.bookings.toLong(), 64, suf = "次")
    val libFacts = buildList {
        add(Triple("去了", "${l.days} 天", "calendar"))
        l.earliestIn?.let { add(Triple("最早签到", it, "sunrise")) }
        l.topArea?.let { (a, n) -> add(Triple("最常去", "$a · $n 次", "pin")) }
        l.topSeat?.let { (s, n) -> add(Triple("老位置", "$s · $n 次", "star")) }
    }
    libFacts.take(if (libFacts.size == 3) 2 else 4).forEach { (k, v, ic) -> fact(k, v, ic) }
    if (l.perWeekday.count { it > 0 } >= 3) {
        val max = l.perWeekday.max().coerceAtLeast(1)
        vbars(l.perWeekday.mapIndexed { i, n -> weekdayName(i).drop(1) to n.toFloat() / max }, l.perWeekday.map { it.toString() })
    }
    if (l.leaves > 0) note("coffee", "中途暂离过 ${l.leaves} 次，出去透口气、接杯水再接着看")
    if (l.days >= 20) quote("在图书馆待过的这 ${l.days} 天，外头再吵，翻开书的那一刻都是属于你自己的")
    cite(Quotes.LIBRARY)
    small("只算在这台手机上用盒子约的座")
}

/** 作业、学辅资料、空闲教室、考试，凑成一页。 */
private fun studySlide(s: StudyStats): String = slide("作业与考试", "#131F36", "#253D66", "#A5F3FC", null) {
    lead("doc", "作业、资料与考试")
    val stFacts = buildList {
        if (s.submitted > 0) add(Triple("思源交作业", "${s.submitted} 份", "doc"))
        if (s.exams > 0) add(Triple("考试", "${s.exams} 场", "calendar"))
        if (s.zyxfDownloads > 0) add(Triple("学辅资料", "${s.zyxfDownloads} 份", "book"))
        if (s.roomQueries > 0) add(Triple("查空教室", "${s.roomQueries} 次", "building"))
    }
    stFacts.forEach { (k, v, ic) -> fact(k, v, ic) }
    val stNotes = buildList {
        if (s.lastMinute > 0) add("clock" to "有 ${s.lastMinute} 份作业是截止前 3 小时内交的")
        s.topCourse?.let { (c, n) -> add("medal" to "交得最多的是「$c」，$n 份") }
        s.zyxfTop?.let { (c, n) -> add("book" to "学辅里翻得最多的是「$c」，$n 次") }
        s.examSpan?.let { (a, b) ->
            val peakStr = s.examPeak?.let { (d, n) -> "（${d.md()} 一天考了 $n 场）" }.orEmpty()
            add("calendar" to "考试从 ${a.md()} 考到 ${b.md()}$peakStr")
        } ?: s.examPeak?.let { (d, n) -> add("flame" to "${d.md()} 一天考了 $n 场") }
    }
    stNotes.take(3).forEach { (ic, txt) -> note(ic, txt) }
    when {
        s.exams > 0 && s.submitted > 0 -> quote("交完 ${s.submitted} 份作业、考完 ${s.exams} 场试，这学期的担子总算卸下来了")
        s.exams > 0 -> quote("${s.exams} 场试都考完了，合上笔袋，安心放假")
        s.submitted > 0 -> quote("${s.submitted} 份作业全部交齐，没有悬着的截止日期了")
    }
    if (s.submitted + s.zyxfDownloads + s.roomQueries > 0) {
        small("作业、学辅和空教室，只算在盒子里留下的记录")
    }
}

/**
 * 开场序幕：黑屏上逐字打出学期名，四散的光点向中心汇聚，「N 天」从光里亮出来，然后整幕放大淡出露出封面。
 * 约 3 秒，轻点跳过；App 记着看过的学期，第二次打开时给 body 加 `nointro` 直接进封面。
 */
/** [countFrom]：数字从几开始滚（年份从 0 滚会闪过「1912」这种不相干的年份）。 */
internal fun introHtml(termName: String, days: Int, unit: String = "天", sub: String = "", countFrom: Int = 0): String = buildString {
    append("<div id=\"intro\" role=\"button\" aria-label=\"跳过开场\"><div class=\"in-dots\">")
    // 光点位置用固定的伪随机（同一份报告每次一样）
    var seed = 7
    fun rnd(): Int { seed = seed * 1103515245 + 12345 and 0x7fffffff; return seed }
    repeat(28) { i ->
        val ang = i * 360.0 / 28 + rnd() % 9
        val dist = 34 + rnd() % 30
        val x = (kotlin.math.cos(ang * kotlin.math.PI / 180) * dist).toInt()
        val y = (kotlin.math.sin(ang * kotlin.math.PI / 180) * dist).toInt()
        append("<i style=\"--x:${x}vmin;--y:${y}vmin;animation-delay:${700 + rnd() % 300}ms\"></i>")
    }
    append("</div><div class=\"in-t\">")
    termName.forEachIndexed { i, ch -> append("<span style=\"animation-delay:${200 + i * 55}ms\">${esc(ch.toString())}</span>") }
    append("</div><div class=\"in-n\"><span data-count=\"$days\" data-from=\"$countFrom\">$countFrom</span><em>${esc(unit)}</em></div>")
    append("<div class=\"in-s\">${esc(sub)}</div><div class=\"in-skip\">轻点跳过</div></div>")
}

/**
 * 给存下来的报告 HTML 的 `<body>` 加上 class（`nointro` 跳过开场、`private` 分享打码），
 * body 上原来有没有 class 都行（年度总结是 `<body class="paper">`）。每次装进 WebView 前按当时的状态加。
 */
fun withBodyClasses(html: String, classes: List<String>): String {
    if (classes.isEmpty()) return html
    val extra = classes.joinToString(" ")
    val tag = Regex("<body\\b([^>]*)>").find(html) ?: return html
    val attrs = tag.groupValues[1]
    val cls = Regex("class=\"([^\"]*)\"").find(attrs)
    val newAttrs = if (cls != null) attrs.replaceRange(cls.range, "class=\"${cls.groupValues[1]} $extra\"") else "$attrs class=\"$extra\""
    return html.replaceRange(tag.range, "<body$newAttrs>")
}

/** 海报上的二维码和导出图品牌条都指向这里。 */
internal const val SITE = "dzhz.top"

/**
 * 海报上那个指向 [SITE] 的二维码：内容固定，离线用 zxing 按 **H 级纠错**（可损 30%）编好写死在这里，
 * 中间盖应用图标也扫得出（平台的 [com.xjtu.toolbox.platform.qrCodeModules] 是 L 级，盖不得）。
 * 换网址要重新生成：zxing `QRCodeWriter`，ErrorCorrectionLevel.H，MARGIN 0。
 */
private val POSTER_QR = listOf(
    "11111110110111100110001111111",
    "10000010000110101100001000001",
    "10111010010110110011001011101",
    "10111010100111001010001011101",
    "10111010011001101001001011101",
    "10000010001010010101001000001",
    "11111110101010101010101111111",
    "00000000000010000110000000000",
    "00101110111110111011010001001",
    "10010100100101001011000100001",
    "10110011101101100110000110111",
    "11000001010100011011011100010",
    "00011010011101110110001100000",
    "01110001110001010100111100001",
    "00101111000111110110110100111",
    "00101000000010011111111100011",
    "11000011100111010100110011010",
    "00011100110100010111110010111",
    "10101011100111011001110001011",
    "01000000111111100000101010010",
    "10000110011011111011111111001",
    "00000000111011100001100010011",
    "11111110011110101011101010101",
    "10000010101110100110100010011",
    "10111010100001010000111111000",
    "10111010011110001000110011000",
    "10111010111110001011000110101",
    "10000010000001010000010101010",
    "11111110000010001000111010111",
)

/** 中间留白的格数（奇数，居中）：9×9 约占 29×29 的 10%，远在 H 级纠错能补回的范围内，也避开了定位和校正图形。 */
private const val QR_HOLE = 9

/** 海报二维码的 SVG。[logo] 是应用图标的 data URI；给了就在中间挖空放图标，没给就是完整的码。 */
internal fun posterQrSvg(logo: String?): String {
    val n = POSTER_QR.size
    val from = (n - QR_HOLE) / 2
    val hole = if (logo != null) from until from + QR_HOLE else IntRange.EMPTY
    val d = buildString {
        for (y in 0 until n) for (x in 0 until n) {
            if (POSTER_QR[y][x] == '1' && !(x in hole && y in hole)) append("M$x ${y}h1v1h-1z")
        }
    }
    val icon = logo?.let {
        val inset = from + 1.0
        val size = QR_HOLE - 2.0
        "<image href=\"$it\" x=\"$inset\" y=\"$inset\" width=\"$size\" height=\"$size\" style=\"clip-path:inset(0 round 1.6px)\"/>"
    }.orEmpty()
    return "<svg viewBox=\"0 0 $n $n\" shape-rendering=\"crispEdges\" aria-label=\"$SITE\"><path fill=\"#111\" d=\"$d\"/>$icon</svg>"
}

/** "2025-09" → 「9 月」 */
private fun monthName(ym: String) = "${ym.takeLast(2).trimStart('0')} 月"

internal class SlideBuilder {
    val sb = StringBuilder()
    private var n = 0
    private val tiles = mutableListOf<String>()

    /**
     * 每块依次浮上来。页里第一个大数字是「揭晓」：前面的引子先出来，停一拍，数字再从模糊里放大落定，
     * 后面的内容等它落定再接着出。
     */
    private var revealed = false

    private fun put(html: String) {
        blocks++
        val reveal = !revealed && html.startsWith("<div class=\"big")
        if (reveal) {
            revealed = true
            n += 4 // 停一拍
            // 数字落定那一下，从它身后扩散一圈光环，再用笔随手圈一下
            val ringed = html.removeSuffix("</div>") + HAND_RING + "</div>"
            sb.append("<div class=\"r rv\" style=\"transition-delay:${n * 75}ms;--land:${n * 75 + 650}ms\"><i class=\"burst\"></i>").append(ringed).append("</div>")
            n += 8 // 等数字落定（含滚动计数）
        } else {
            sb.append("<div class=\"r\" style=\"transition-delay:${n++ * 75}ms\">").append(html).append("</div>")
        }
    }

    /** 连续的 [fact] 攒成一个两列网格。 */
    fun flush() {
        if (tiles.isEmpty()) return
        put("<div class=\"tiles\">${tiles.joinToString("")}</div>")
        tiles.clear()
    }

    fun raw(html: String) { flush(); put(html) }

    fun lead(icon: String, t: String) = raw("<div class=\"kicker\">${icon(icon)}<span>${esc(t)}</span></div>")
    fun small(t: String) = raw("<div class=\"small\">${sensHtml(t)}</div>")
    /** 页内小标题。 */
    fun section(t: String) = raw("<div class=\"sec\">${esc(t)}</div>")
    fun body(t: String) = raw("<div class=\"body\">${sensHtml(t)}</div>")
    /** [gpaDelta]：这句里的小数是 GPA 差值（「比上学期高了 0.31」），分享打码时一起遮住。 */
    fun quote(t: String, gpaDelta: Boolean = false) =
        raw("<div class=\"quote\">${if (gpaDelta) sensDecimals(esc(t)) else sensHtml(t)}$HAND_UNDERLINE</div>")
    /** 一句引文：手写体，后面跟作者和出处。每页最多一句，放在场景描写之后，不放进框里。 */
    fun cite(q: Pair<String, String>) = cite(q.first, q.second)
    fun cite(text: String, by: String) =
        raw("<figure class=\"cite\"><blockquote class=\"hand\">${esc(text)}</blockquote><figcaption>—— ${esc(by)}</figcaption></figure>")
    fun note(icon: String, t: String) = raw("<div class=\"note\">${icon(icon)}<span>${sensHtml(t)}</span></div>")
    /** [sens]：分享时可打码的数字（GPA、钱），见 `__setPrivate`。 */
    fun big(t: String, size: Int, sens: Boolean = false) =
        raw("<div class=\"big${if (sens) " sens" else ""}\" style=\"${fontSize(size)}\">${esc(t)}</div>")
    fun count(value: Long, size: Int, pre: String = "", suf: String = "", sens: Boolean = false) = raw(
        "<div class=\"big${if (sens) " sens" else ""}\" style=\"${fontSize(size)}\">" +
            (if (pre.isNotEmpty()) "<span class=\"unit\">${esc(pre)}</span>" else "") +
            "<span data-count=\"$value\">0</span>" +
            (if (suf.isNotEmpty()) "<span class=\"unit\">${esc(suf)}</span>" else "") + "</div>",
    )

    /** [sens]：分享打码时遮住这个值（GPA、均分这类）。 */
    fun fact(label: String, value: String, icon: String, sens: Boolean = false) {
        tiles += "<div class=\"tile\">${icon(icon)}<div><div class=\"l\">${esc(label)}</div><div class=\"v${if (sens) " sens" else ""}\">${esc(value)}</div></div></div>"
    }

    fun hbar(label: String, value: String, fraction: Float) = raw(
        "<div class=\"hbar\"><div class=\"row\"><span>${esc(label)}</span><span class=\"hv\">${esc(value)}</span></div>" +
            "<div class=\"track\"><div class=\"fill\" style=\"--v:${frac(fraction)}\"></div></div></div>",
    )

    /** 竖条；[values] 给了就在条顶标上数。 */
    fun vbars(bars: List<Pair<String, Float>>, values: List<String>? = null, sens: Boolean = false) = raw(
        "<div class=\"vbars\">" + bars.withIndex().joinToString("") { (i, b) ->
            val v = values?.getOrNull(i)?.let { "<span class=\"val${if (sens) " sens" else ""}\">${esc(it)}</span>" }.orEmpty()
            "<div>$v<div class=\"bar\" style=\"--v:${frac(b.second)}\"></div><span class=\"small\">${esc(b.first)}</span></div>"
        } + "</div>",
    )

    /** Star 累计曲线：横轴从 [from] 到 [until]，[marks] 是要标出来的第几颗（从 1 数）。 */
    fun starCurve(dates: List<LocalDate>, from: LocalDate, until: LocalDate, marks: List<Int>) {
        if (dates.isEmpty()) return
        val w = 300.0; val h = 108.0; val top = 14.0
        val span = (until.toEpochDays() - from.toEpochDays()).coerceAtLeast(1).toDouble()
        fun x(d: LocalDate) = (d.toEpochDays() - from.toEpochDays()) / span * w
        fun y(n: Int) = h - n.toDouble() / dates.size * (h - top)
        val line = buildString {
            append("M0 %.1f".formatReportFields(h))
            dates.forEachIndexed { i, d -> append(" L%.1f %.1f L%.1f %.1f".formatReportFields(x(d), y(i), x(d), y(i + 1))) }
            append(" L%.1f %.1f".formatReportFields(w, y(dates.size)))
        }
        val dots = marks.filter { it in 1..dates.size }.joinToString("") { n ->
            val cx = x(dates[n - 1]); val cy = y(n)
            "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\" class=\"mk\"/><text x=\"%.1f\" y=\"%.1f\" text-anchor=\"%s\">$n</text>".formatReportFields(
                cx, cy, cx, cy - 8, if (cx > w - 20) "end" else if (cx < 20) "start" else "middle")
        }
        raw("<svg class=\"stars\" viewBox=\"0 0 $w $h\"><path class=\"area\" d=\"$line L$w $h Z\"/>" +
            "<path class=\"ln\" pathLength=\"100\" d=\"$line\"/>$dots</svg>")
    }

    fun link(url: String, text: String) = raw("<div class=\"ctarow\"><a class=\"cta\" href=\"${esc(url)}\">${esc(text)}</a></div>")

    /** 已排进页面的块数，内容偏多的页不放顶部插画以留出呼吸空间。 */
    /** 页里有几块内容（不是 [n]：[n] 还含揭晓停顿的拍数），太多就不放插画。 */
    private var blocks = 0
    val items get() = blocks + if (tiles.isEmpty()) 0 else (tiles.size + 1) / 2

    /** 这一页的大数字落定时撒彩带（真正的高光才开：GPA 新高、全勤这类）。 */
    var celebrate = false

    /** 24 小时分布：24 根细条，最高的那根点亮。 */
    fun hours(counts: List<Long>, caption: String) {
        val max = counts.maxOrNull()?.takeIf { it > 0 } ?: return
        val peak = counts.indexOf(max)
        raw(
            "<div class=\"hrs\"><div class=\"cols\">" + counts.withIndex().joinToString("") { (h, n) ->
                "<i class=\"${if (h == peak) "pk" else ""}\" style=\"--v:${frac(n.toFloat() / max, 0.04f)};transition-delay:${h * 20}ms\"></i>"
            } + "</div><div class=\"axis\"><span>0</span><span>6</span><span>12</span><span>18</span><span>24</span></div>" +
                "<div class=\"small\">${esc(caption)}</div></div>",
        )
    }

    /** 学期日历：一列一周、一行星期几，颜色按当天动静分五档。[firstDow] 开学那天是星期几（0 = 周一）。 */
    fun heatmap(daily: List<Int>, firstDow: Int) {
        val nonZero = daily.filter { it > 0 }.sorted().takeIf { it.isNotEmpty() } ?: return
        val cuts = listOf(0.25, 0.5, 0.75).map { nonZero[((nonZero.size - 1) * it).toInt()] }
        fun level(n: Int) = if (n <= 0) 0 else 1 + cuts.count { n > it }
        val cols = (daily.size + firstDow + 6) / 7
        val cell = 13; val gap = 3; val step = cell + gap
        val w = cols * step; val h = 7 * step
        val rects = daily.withIndex().joinToString("") { (i, n) ->
            val pos = i + firstDow
            "<rect x=\"${pos / 7 * step}\" y=\"${pos % 7 * step}\" width=\"$cell\" height=\"$cell\" rx=\"3\" class=\"l${level(n)}\" style=\"transition-delay:${pos / 7 * 35}ms\"/>"
        }
        val days = listOf(0 to "一", 2 to "三", 4 to "五", 6 to "日").joinToString("") { (r, t) ->
            "<text x=\"-6\" y=\"${r * step + cell - 2}\">$t</text>"
        }
        raw("<svg class=\"heat\" viewBox=\"-18 0 ${w + 18} $h\">$days$rects</svg>" +
            "<div class=\"legend heatlg\"><span>少</span>" + (0..4).joinToString("") { "<b class=\"l$it\"></b>" } + "<span>多</span></div>")
    }

    /** 一条分段横条，各段按门数占比，下面配图例。 */
    fun stacked(bands: List<Pair<String, Int>>) {
        val total = bands.sumOf { it.second }.takeIf { it > 0 } ?: return
        val shown = bands.withIndex().filter { it.value.second > 0 }
        val alpha = { i: Int -> (1.0 - i * 0.2).coerceAtLeast(0.25) }
        raw(
            "<div class=\"stack\"><div class=\"seg\">" + shown.joinToString("") { (i, b) ->
                "<i style=\"--w:${b.second * 100.0 / total}%;opacity:${alpha(i)}\"></i>"
            } + "</div><div class=\"legend\">" + shown.joinToString("") { (i, b) ->
                "<span><b style=\"opacity:${alpha(i)}\"></b>${esc(b.first)} · ${b.second}</span>"
            } + "</div></div>",
        )
    }

    /** 24 小时表盘：从 [from] 到 [to] 点画一段弧，两端标上时间。 */
    fun clock24(from: Float, to: Float, fromLabel: String, toLabel: String, caption: String) {
        val cx = 70.0; val cy = 70.0; val r = 52.0
        fun pt(h: Float, rr: Double = r): Pair<Double, Double> {
            val a = (h / 24.0 * 360 - 90) * kotlin.math.PI / 180.0
            return cx + rr * kotlin.math.cos(a) to cy + rr * kotlin.math.sin(a)
        }
        val span = ((to - from) % 24 + 24) % 24
        val (x1, y1) = pt(from)
        val (x2, y2) = pt(from + span)
        val large = if (span > 12) 1 else 0
        val ticks = (0 until 24).joinToString("") { h ->
            val (ax, ay) = pt(h.toFloat(), r + 10)
            val (bx, by) = pt(h.toFloat(), r + if (h % 6 == 0) 15 else 12)
            "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" class=\"tick${if (h % 6 == 0) " major" else ""}\"/>".formatReportFields(ax, ay, bx, by)
        }
        val nums = listOf(0, 6, 12, 18).joinToString("") { h ->
            val (x, y) = pt(h.toFloat(), r - 14)
            "<text x=\"%.1f\" y=\"%.1f\">$h</text>".formatReportFields(x, y + 4)
        }
        val dot = { x: Double, y: Double, cls: String -> "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"5.5\" class=\"$cls\"/>".formatReportFields(x, y) }
        raw(
            "<div class=\"clockrow\"><svg class=\"clock\" viewBox=\"0 0 140 140\"><circle cx=\"70\" cy=\"70\" r=\"52\" class=\"face\"/>$ticks$nums" +
                "<path pathLength=\"100\" class=\"arc\" d=\"M%.1f %.1fA52 52 0 $large 1 %.1f %.1f\"/>".formatReportFields(x1, y1, x2, y2) +
                dot(x1, y1, "d1") + (if (toLabel.isNotEmpty()) dot(x2, y2, "d2") else "") +
                "</svg><div><div class=\"ctime\">${esc(fromLabel)}${if (toLabel.isNotEmpty()) "<span> → </span>${esc(toLabel)}" else ""}</div>" +
                "<div class=\"small\">${esc(caption)}</div></div></div>",
        )
    }

    /** 雷达图：各维度 0–1。 */
    fun radar(axes: List<Pair<String, Float>>) {
        val cx = 130.0; val cy = 112.0; val r = 76.0
        fun pt(i: Int, v: Double): Pair<Double, Double> {
            val a = kotlin.math.PI * 2 * i / axes.size - kotlin.math.PI / 2
            return cx + r * v * kotlin.math.cos(a) to cy + r * v * kotlin.math.sin(a)
        }
        fun poly(v: (Int) -> Double) = axes.indices.joinToString(" ") { i -> pt(i, v(i)).let { (x, y) -> "%.1f,%.1f".formatReportFields(x, y) } }
        val grid = listOf(0.33, 0.66, 1.0).joinToString("") { s -> "<polygon class=\"grid\" points=\"${poly { s }}\"/>" }
        val spokes = axes.indices.joinToString("") { i -> pt(i, 1.0).let { (x, y) -> "<line class=\"grid\" x1=\"$cx\" y1=\"$cy\" x2=\"%.1f\" y2=\"%.1f\"/>".formatReportFields(x, y) } }
        val labels = axes.withIndex().joinToString("") { (i, a) ->
            val (x, y) = pt(i, 1.22)
            "<text x=\"%.1f\" y=\"%.1f\">${esc(a.first)}</text>".formatReportFields(x, y + 4)
        }
        val dots = axes.withIndex().joinToString("") { (i, a) ->
            pt(i, a.second.toDouble()).let { (x, y) -> "<circle class=\"pt\" cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\"/>".formatReportFields(x, y) }
        }
        raw(
            "<svg class=\"radar\" viewBox=\"0 0 260 224\">$grid$spokes" +
                "<g class=\"shape\"><polygon class=\"area\" points=\"${poly { axes[it].second.toDouble() }}\"/>$dots</g>$labels</svg>",
        )
    }

    fun ring(fraction: Float, value: String, caption: String) = raw(
        "<div class=\"ringrow\"><svg class=\"ring\" viewBox=\"0 0 100 100\" style=\"--v:${frac(fraction, 0f)}\">" +
            "<circle cx=\"50\" cy=\"50\" r=\"44\" class=\"bg\"/><circle cx=\"50\" cy=\"50\" r=\"44\" class=\"fg\"/></svg>" +
            "<div><div class=\"big\" style=\"${fontSize(42)}\">${esc(value)}</div><div class=\"small\">${esc(caption)}</div></div></div>",
    )
}

/**
 * 一页：深邃渐变底 + 柔和弥散光晕 + 顶部动画插画；[accent] 是本页的点缀色。
 * 内容放在限宽的 `.wrap` 里，平板和横屏不会拉成一长条。
 */
internal fun slide(
    toc: String,
    from: String,
    to: String,
    accent: String,
    hero: Hero?,
    id: String? = null,
    /** 画在背景层里的装饰（年度总结季节页的花瓣、落叶、雪），不占内容的排版。 */
    decor: String = "",
    /** 一屏放不下时，页面脚本按优先级藏掉次要内容（见 JS 里的 fitSlides），保证一页就是一屏。 */
    fit: Boolean = false,
    build: SlideBuilder.() -> Unit,
): String {
    val builder = SlideBuilder().apply { build() }
    val art = hero?.takeIf { builder.items <= 8 }
    val content = builder.apply { flush() }.sb
    val idAttr = id?.let { " id=\"${esc(it)}\"" }.orEmpty() + (if (builder.celebrate) " data-celebrate=\"1\"" else "") +
        if (fit) " data-fit=\"1\"" else ""
    return "<section$idAttr data-toc=\"${esc(toc)}\" style=\"background:linear-gradient(165deg,$from,$to);--a:$accent\">" +
        "<div class=\"bg\"><b class=\"glow g1\"></b><b class=\"glow g2\"></b>$decor</div>" +
        "<div class=\"wrap\">${art?.let { "<div class=\"r hero\">${it.svg}</div>" }.orEmpty()}$content</div></section>"
}

/**
 * 两份总结里插的引文：一句话 → 作者和出处。每句只用在一处，跟那一页的场景对得上；外国作家用流传最广的中译。
 * 不收劝学、励志一类（「三更灯火五更鸡」）：这份总结不该再催人用功。
 */
/** 封面上的落款。 */
internal const val BRAND_LINE = "岱宗盒子 · 学期手账"

/** 「2025-2026-1」→ 学年小字 +「第一学期」大字（逐字落下）；学期码认不出就用学校给的名字。 */
private fun TermReport.coverTitle(): String {
    val m = Regex("""^(\d{4})-(\d{4})-([123])$""").find(term.code)
    val year = m?.let { "${it.groupValues[1]}—${it.groupValues[2]} 学年" }.orEmpty()
    val name = when (m?.groupValues?.get(3)) {
        "1" -> "第一学期"
        "2" -> "第二学期"
        "3" -> "小学期"
        else -> termName
    }
    return buildString {
        append("<div class=\"tc-brand\">$BRAND_LINE</div>")
        if (year.isNotEmpty()) append("<div class=\"tc-year\">$year</div>")
        append("<div class=\"tc-term\">")
        name.forEachIndexed { i, ch -> append("<span style=\"--i:$i\">${esc(ch.toString())}</span>") }
        append("</div>")
    }
}

/** 这学期每一周你在盒子里留下的记录（上课、刷卡、图书馆……合起来）：一周一根柱子，没记录的周是一道淡线。 */
private fun TermReport.weekStrip(weeks: Int): String {
    val offset = start.dayOfWeek.ordinal
    val perWeek = IntArray(weeks)
    daily.forEachIndexed { i, n -> ((i + offset) / 7).takeIf { it < weeks }?.let { perWeek[it] += n } }
    val max = perWeek.maxOrNull()?.takeIf { it > 0 } ?: 1
    return "<div class=\"tc-weeks\" aria-hidden=\"true\">" + perWeek.withIndex().joinToString("") { (i, n) ->
        if (n == 0) "<i class=\"off\" style=\"--i:$i\"></i>"
        else "<i style=\"--i:$i;--v:${frac(n.toFloat() / max, 0.08f)}\"></i>"
    } + "</div>"
}

/** 盒子陪你的第几个学期；这学期才装的不说第几个（可能只是换了手机）。 */
private fun TermReport.companionLine(): String = companionTerms?.takeIf { it >= 2 }
    ?.let { "用盒子的第 $it 个学期" } ?: "西安交通大学"

internal object Quotes {
    val NEW_YEAR = "我们所谓的开始往往就是结束，而结束就是一个新的开始。" to "T.S. 艾略特《小吉丁》"
    val SPRING = "凌晨四点钟，看到海棠花未眠。" to "川端康成《花未眠》"
    val SUMMER = "人生如逆旅，我亦是行人。" to "苏轼《临江仙·送钱穆父》"
    val AUTUMN = "主啊，是时候了。夏日曾经很盛大。" to "里尔克《秋日》，冯至译"
    val FIRST_SNOW = "人生到处知何似，应似飞鸿踏雪泥。" to "苏轼《和子由渑池怀旧》"
    /** 原文下一句是「以有涯随无涯，殆已」：放在成绩页，算是给分数降降温。 */
    val GRADES = "吾生也有涯，而知也无涯。" to "《庄子·养生主》"
    val LIBRARY = "天堂应该是图书馆的模样。" to "博尔赫斯"
    val POETIC = "一个人只拥有此生此世是不够的，他还应该拥有诗意的世界。" to "王小波"
    val PEOPLE = "无穷的远方，无数的人们，都和我有关。" to "鲁迅《“这也是生活”……》"
    val SUMMER_WITHIN = "在隆冬，我终于知道，我身上有一个不可战胜的夏天。" to "加缪"

    // 年度总结里和学期总结同位置的页换一句，两份放一起看不重样；去掉翻译腔重和课本烂大街句
    val YEAR_WINTER_START = "太阳，它每时每刻都是夕阳也都是旭日。" to "史铁生《我与地坛》"
    val YEAR_SPRING = "一定要爱着点什么，恰似草木对光阴的钟情。" to "汪曾祺《人间草木》"
    val YEAR_AUTUMN = "秋风生渭水，落叶满长安。" to "贾岛《忆江上吴处士》"
    val YEAR_GRADES = "我知道什么？" to "蒙田《随笔集》"
    val YEAR_EXTRAS = "我步入丛林，因为我希望生活得有意义。" to "梭罗《瓦尔登湖》"
    val YEAR_PEOPLE = "没有人是一座孤岛。" to "约翰·多恩《沉思录》"
}

/** 盒子署名的一句收尾：这学期你走过的几样 + [bye]。能说的不到两样就不写（返回 null，调用处换成普通的一句）。 */
private fun TermReport.boxNote(bye: String): String? {
    val kept = listOfNotNull(
        courses?.totalSections?.takeIf { it > 0 }?.let { "上了 $it 节课" },
        card?.meal?.meals?.takeIf { it > 0 }?.let { "吃了 $it 顿饭" },
        usage?.lateNightCount?.takeIf { it > 0 }?.let { "熬过 $it 个过了零点的夜晚" },
    )
    if (kept.size < 2) return null
    return "<div class=\"tc-note hand\"><p>这学期你${esc(kept.joinToString("，"))}。</p>" +
        "<p>${esc(bye)}</p><p class=\"tc-sign\">—— 岱宗盒子</p></div>"
}

/**
 * 毕业那学期的最后两页：先是「本科/读研这一程的最后一次」（最后一节课、离校前最后一顿、最后一次刷卡），
 * 再是抛帽——和多少同学一起毕业、哪年一起走进交大，最后盒子说一句毕业快乐（不预设离开交大，避免误伤留校深造同学）。
 */
private fun TermReport.farewellSlides(f: Farewell): List<String> = buildList {
    val stage = if (f.postgraduate) "读研" else "本科"
    if (f.lastClass != null || f.lastMeal != null) add(slide("最后一次", "#1C1626", "#40283A", "#FDBA74", null) {
        raw(ReportScene.friends())
        lead("clock", "${stage}这一程的最后一次")
        raw(buildString {
            append("<ol class=\"fw-list\">")
            var i = 0
            fun row(d: LocalDate, title: String, line: String, you: String?) {
                append("<li style=\"--i:${i++}\"><div class=\"d\"><b>${d.monthNumber}.${d.dayOfMonth}</b><span>${esc(title)}</span></div>")
                append("<div class=\"t\">${esc(line)}${you?.let { "<em class=\"hand\">${esc(it)}</em>" }.orEmpty()}</div></li>")
            }
            f.lastClass?.let { c -> row(c.date, "最后一节课", "「${c.course}」", c.teacher?.let { "${it}老师" }) }
            f.lastMeal?.let { (d, at) -> row(d, "离校前最后一顿", at, null) }
            f.lastSwipe?.let { (d, at) -> row(d, "最后一次刷卡", at, null) }
            append("</ol>")
        })
        if (f.lastMeal == null && f.lastClass != null) small("离校以后再刷新一次，这里会补上最后一顿和最后一次刷卡")
        quote(if (f.lastClass != null) "那天走出教室的时候，还不知道那是最后一节" else "那天刷完卡的时候，大概没留意那是离校前最后一笔")
    })
    add(slide("毕业", "#18142E", "#3A2758", "#FBCFE8", null) {
        celebrate = true
        raw(ReportScene.graduate())
        val who = if (f.postgraduate) "研究生" else "本科"
        val c = f.ceremony
        if (c != null) {
            big("${c.second} 名", 64)
            body("${c.first.md()}，你和 ${c.second} 名${who}同学一起结束了${stage}这一程")
        } else {
            big("毕业了", 64)
            body("这学期结束，${stage}这一程就圆满收官了")
        }
        if (!f.postgraduate) YearEvents.undergradIntake[f.enrollYear]?.let { note("calendar", "${f.enrollYear} 年秋天，你们 ${it.people}同学一起走进交大") }
        boxNote("毕业快乐，愿往后的日子三餐按时，去往想去的地方。")?.let { raw(it) } ?: quote("毕业快乐，愿往后的路越走越宽阔")
    })
}

/** 毕业那两页的样式（深色底上）。 */
private const val FAREWELL_CSS = """
.fw-list{list-style:none;margin:8px 0 4px;padding:0}
.fw-list li{display:flex;gap:14px;padding:11px 0;border-bottom:1px dashed rgba(255,255,255,.14);opacity:0;transform:translateY(10px)}
section.on .fw-list li{transition:opacity .5s ease calc(.5s + var(--i,0) * .25s),transform .5s ease calc(.5s + var(--i,0) * .25s);opacity:1;transform:none}
.fw-list .d{flex:none;width:92px;display:flex;flex-direction:column;gap:2px}
.fw-list .d b{font-size:21px;font-weight:900;color:var(--a);font-variant-numeric:tabular-nums;letter-spacing:-.02em}
.fw-list .d span{font-size:11.5px;color:rgba(255,255,255,.6)}
.fw-list .t{font-size:16px;font-weight:600;line-height:1.5;color:#fff}
.fw-list .t em{display:block;margin-top:3px;font-size:15px;font-style:normal;color:var(--a)}
@media (prefers-reduced-motion:reduce){.fw-list li{opacity:1!important;transform:none!important}}
"""

/** 揭晓的大数字外面手画的一圈：起笔和收笔不闭合、略微出头，像随手圈的。 */
private const val HAND_RING = "<svg class=\"hand-ring\" viewBox=\"0 0 200 80\" preserveAspectRatio=\"none\" aria-hidden=\"true\">" +
    "<path pathLength=\"100\" d=\"M26 30C46 9 160 4 186 28 C204 46 168 72 104 74 C44 76 6 62 12 40 C16 26 40 16 66 13\"/></svg>"

/** 收尾那句底下手画的一道波浪线。 */
private const val HAND_UNDERLINE = "<svg class=\"hand-ul\" viewBox=\"0 0 120 12\" aria-hidden=\"true\">" +
    "<path pathLength=\"100\" d=\"M3 8C18 3 28 11 44 6S74 3 90 7 110 9 117 4\"/></svg>"

/** 大字随屏宽缩放：400px 宽时正好是设计值，窄屏最多缩到 72%，宽屏不再放大。 */
internal fun fontSize(px: Int) = "font-size:clamp(${(px * 0.72).toInt()}px,${px / 4.0}vw,${px}px)"

/** "06:48" → 6.8 */
private fun hourOf(hm: String): Float =
    (hm.substringBefore(':').toIntOrNull() ?: 0) + (hm.substringAfter(':', "0").toIntOrNull() ?: 0) / 60f

/** 线条图标，颜色跟随本页点缀色。 */
internal fun icon(name: String) =
    "<svg class=\"ic\" viewBox=\"0 0 24 24\">${ICONS[name] ?: ICONS.getValue("sparkle")}</svg>"

private val ICONS = mapOf(
    "calendar" to "<rect x=\"3\" y=\"5\" width=\"18\" height=\"16\" rx=\"3\"/><path d=\"M3 10h18M8 3v4M16 3v4\"/>",
    "book" to "<path d=\"M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2z\"/><path d=\"M4 19V5M8 7h7\"/>",
    "flower" to "<circle cx=\"12\" cy=\"6.5\" r=\"3\"/><circle cx=\"17.2\" cy=\"10.3\" r=\"3\"/><circle cx=\"15.2\" cy=\"16.5\" r=\"3\"/><circle cx=\"8.8\" cy=\"16.5\" r=\"3\"/><circle cx=\"6.8\" cy=\"10.3\" r=\"3\"/><circle cx=\"12\" cy=\"12\" r=\"1.6\"/>",
    "leaf" to "<path d=\"M5 19c0-9 6-14 15-14 0 9-5 15-14 15\"/><path d=\"m5 19 8-8\"/>",
    "snow" to "<path d=\"M12 2v20M4.9 6l14.2 12M19.1 6 4.9 18M9 4l3 3 3-3M9 20l3-3 3 3\"/>",
    "sun" to "<circle cx=\"12\" cy=\"12\" r=\"4\"/><path d=\"M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4\"/>",
    "sunrise" to "<path d=\"M12 3v4M5 10l1.5 1.5M19 10l-1.5 1.5M3 18h18M7 18a5 5 0 0 1 10 0\"/>",
    "moon" to "<path d=\"M20 14.5A8 8 0 1 1 9.5 4 6.5 6.5 0 0 0 20 14.5z\"/>",
    "building" to "<path d=\"M4 21V5l8-3 8 3v16M2 21h20M9 21v-4h6v4M8 9h.01M12 9h.01M16 9h.01M8 13h.01M12 13h.01M16 13h.01\"/>",
    "user" to "<circle cx=\"12\" cy=\"8\" r=\"4\"/><path d=\"M4 21a8 8 0 0 1 16 0\"/>",
    "check" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m8 12 3 3 5-6\"/>",
    "clock" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M12 7v5l3 2\"/>",
    "alarm" to "<circle cx=\"12\" cy=\"13\" r=\"8\"/><path d=\"M12 9v4l2 2M5 3 2 6M19 3l3 3\"/>",
    "x" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m9 9 6 6M15 9l-6 6\"/>",
    "doc" to "<path d=\"M6 3h9l4 4v14H6z\"/><path d=\"M14 3v5h5M9 13h6M9 17h4\"/>",
    "flame" to "<path d=\"M12 22c4 0 7-3 7-7 0-5-5-7-5-12-3 2-5 5-5 8-1-1-2-2-2-4-2 2-2 5-2 8 0 4 3 7 7 7z\"/>",
    "pin" to "<path d=\"M12 22s7-6.5 7-12a7 7 0 0 0-14 0c0 5.5 7 12 7 12z\"/><circle cx=\"12\" cy=\"10\" r=\"2.5\"/>",
    "trophy" to "<path d=\"M7 4h10v5a5 5 0 0 1-10 0z\"/><path d=\"M7 6H4a3 3 0 0 0 3 4M17 6h3a3 3 0 0 1-3 4M12 14v4M8 21h8M9 18h6\"/>",
    "medal" to "<circle cx=\"12\" cy=\"15\" r=\"6\"/><path d=\"M8.5 10 5 3h4l3 5M15.5 10 19 3h-4l-3 5\"/>",
    "star" to "<path d=\"m12 3 2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z\"/>",
    "chart" to "<path d=\"M4 20V10M10 20V4M16 20v-7M22 20H2\"/>",
    "list" to "<path d=\"M10 6h10M10 12h10M10 18h10\"/><path d=\"m3 6 1.5 1.5L7 5M3 12l1.5 1.5L7 11M3 18l1.5 1.5L7 17\"/>",
    "wallet" to "<rect x=\"3\" y=\"6\" width=\"18\" height=\"14\" rx=\"3\"/><path d=\"M3 10h18M16 15h2\"/>",
    "coin" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M14.5 9.5C14 8.5 13 8 12 8c-1.5 0-2.5.8-2.5 2 0 2.8 5 1.5 5 4 0 1.2-1 2-2.5 2-1.1 0-2-.5-2.5-1.5M12 6v2M12 16v2\"/>",
    "plus" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M12 8v8M8 12h8\"/>",
    "bowl" to "<path d=\"M3 11h18a9 9 0 0 1-18 0z\"/><path d=\"M8 7c0-1.5 1-2 1-3M12 7c0-1.5 1-2 1-3M16 7c0-1.5 1-2 1-3\"/>",
    "coffee" to "<path d=\"M4 9h13v5a6 6 0 0 1-6 6h-1a6 6 0 0 1-6-6z\"/><path d=\"M17 11h1.5a2.5 2.5 0 0 1 0 5H17M8 3v3M12 3v3\"/>",
    "store" to "<path d=\"M4 9 5.5 4h13L20 9M4 9h16v11H4zM10 20v-5h4v5\"/>",
    "heart" to "<path d=\"M12 20s-8-4.6-8-10.5A4.5 4.5 0 0 1 12 7a4.5 4.5 0 0 1 8 2.5C20 15.4 12 20 12 20z\"/>",
    "game" to "<rect x=\"2\" y=\"7\" width=\"20\" height=\"11\" rx=\"5\"/><path d=\"M7 11v3M5.5 12.5h3M15 12h.01M18 13.5h.01\"/>",
    "film" to "<rect x=\"3\" y=\"4\" width=\"18\" height=\"16\" rx=\"2\"/><path d=\"M7 4v16M17 4v16M3 9h4M3 15h4M17 9h4M17 15h4\"/>",
    "run" to "<circle cx=\"15\" cy=\"4.5\" r=\"2\"/><path d=\"m6 21 3.5-6 3 2.5V21M5 11l3-3h5l3 4 3 1M10 15l3-7\"/>",
    "chat" to "<path d=\"M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z\"/><path d=\"M8 12h.01M12 12h.01M16 12h.01\"/>",
    "phone" to "<rect x=\"6\" y=\"2\" width=\"12\" height=\"20\" rx=\"3\"/><path d=\"M11 18h2\"/>",
    "qr" to "<rect x=\"3\" y=\"3\" width=\"7\" height=\"7\" rx=\"1\"/><rect x=\"14\" y=\"3\" width=\"7\" height=\"7\" rx=\"1\"/><rect x=\"3\" y=\"14\" width=\"7\" height=\"7\" rx=\"1\"/><path d=\"M14 14h3v3M21 14v7h-4M14 21v-3\"/>",
    "sparkle" to "<path d=\"M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z\"/><path d=\"M19 15v4M17 17h4\"/>",
    "egg" to "<path d=\"M12 3c4 0 7 6.5 7 11a7 7 0 0 1-14 0c0-4.5 3-11 7-11z\"/>",
    "plane" to "<path d=\"m22 2-7 20-4-9-9-4z\"/><path d=\"M22 2 11 13\"/>",
    "bolt" to "<path d=\"M13 2 4 14h7l-1 8 9-12h-7z\"/>",
    "bulb" to "<path d=\"M9 18h6M10 22h4M12 2a7 7 0 0 0-4 12.7c.6.5 1 1.3 1 2.3h6c0-1 .4-1.8 1-2.3A7 7 0 0 0 12 2z\"/>",
)

/** 小闪光，插画旁克制点缀两颗即可。 */
private fun spark(x: Int, y: Int, s: Double, delay: Double, cls: String = "W") =
    "<g transform=\"translate($x $y) scale($s)\"><path class=\"tw $cls\" style=\"animation-delay:${delay}s\" " +
        "d=\"M0-8C1-2 2-1 8 0 2 1 1 2 0 8-1 2-2 1-8 0-2-1-1-2 0-8z\"/></g>"

private fun starPath(cx: Double, cy: Double, r: Double): String {
    val pts = (0 until 10).map { i ->
        val rad = if (i % 2 == 0) r else r * 0.45
        val ang = kotlin.math.PI / 5 * i - kotlin.math.PI / 2
        "%.1f %.1f".formatReportFields(cx + rad * kotlin.math.cos(ang), cy + rad * kotlin.math.sin(ang))
    }
    return "M" + pts.joinToString("L") + "z"
}

/** 每页顶部的轻量动画插画（160×120），收紧多余闪烁星星。 */
internal enum class Hero(body: String) {
    CALENDAR(
        "<g class=\"fl\"><rect x=\"38\" y=\"24\" width=\"84\" height=\"80\" rx=\"14\" class=\"W\"/>" +
            "<path class=\"A\" d=\"M38 38a14 14 0 0 1 14-14h56a14 14 0 0 1 14 14v10H38z\"/>" +
            "<rect x=\"56\" y=\"14\" width=\"7\" height=\"18\" rx=\"3.5\" class=\"K\"/><rect x=\"97\" y=\"14\" width=\"7\" height=\"18\" rx=\"3.5\" class=\"K\"/>" +
            (0 until 3).joinToString("") { r -> (0 until 4).joinToString("") { c ->
                "<rect x=\"${52 + c * 15}\" y=\"${58 + r * 14}\" width=\"9\" height=\"8\" rx=\"2\" class=\"G\"/>"
            } } +
            "<circle cx=\"86.5\" cy=\"76\" r=\"9\" class=\"A pl\"/></g>" +
            spark(26, 32, 0.85, 0.0) + spark(136, 30, 0.7, 0.9, "A"),
    ),
    BOOK(
        "<g class=\"fl\"><path class=\"W\" d=\"M80 32c-14-8-30-9-46-6v66c16-3 32-2 46 6z\"/>" +
            "<path class=\"W2\" d=\"M80 32c14-8 30-9 46-6v66c-16-3-32-2-46 6z\"/><rect x=\"78\" y=\"30\" width=\"4\" height=\"68\" rx=\"2\" class=\"A\"/>" +
            listOf(42, 52, 62, 72).withIndex().joinToString("") { (i, y) ->
                "<path class=\"L dr\" style=\"animation-delay:${i * 0.35}s\" d=\"M44 ${y}h${if (i % 2 == 0) 26 else 20}\"/>" +
                    "<path class=\"L dr\" style=\"animation-delay:${1.4 + i * 0.35}s\" d=\"M90 ${y}h${if (i % 2 == 1) 26 else 20}\"/>"
            } + "</g>" + spark(30, 24, 0.8, 0.3, "A") + spark(134, 32, 0.85, 1.1),
    ),
    CHECK(
        "<circle cx=\"80\" cy=\"60\" r=\"34\" class=\"A ripple\"/>" +
            "<g class=\"fl\"><circle cx=\"80\" cy=\"60\" r=\"34\" class=\"A\"/><circle cx=\"80\" cy=\"60\" r=\"26\" class=\"G2\"/>" +
            "<path class=\"S dr\" style=\"--len:60\" d=\"M65 61l10 10 21-23\"/></g>" +
            spark(32, 30, 0.8, 0.2) + spark(130, 36, 0.65, 1.0, "A"),
    ),
    TROPHY(
        "<g class=\"fl\"><path class=\"SA5\" d=\"M58 34H46a12 12 0 0 0 14 16M102 34h12a12 12 0 0 1-14 16\"/>" +
            "<path class=\"A\" d=\"M56 24h48v22a24 24 0 0 1-48 0z\"/><path class=\"shine\" d=\"M64 26h9L63 66h-7z\"/>" +
            "<rect x=\"75\" y=\"68\" width=\"10\" height=\"14\" class=\"A\"/><rect x=\"60\" y=\"82\" width=\"40\" height=\"12\" rx=\"5\" class=\"W\"/>" +
            "<path class=\"W\" d=\"${starPath(80.0, 44.0, 9.0)}\"/></g>" +
            spark(34, 28, 0.9, 0.0, "Y") + spark(128, 26, 0.75, 0.8),
    ),
    CLIPBOARD(
        "<g class=\"fl\"><rect x=\"48\" y=\"20\" width=\"64\" height=\"86\" rx=\"10\" class=\"W\"/>" +
            "<rect x=\"64\" y=\"13\" width=\"32\" height=\"14\" rx=\"6\" class=\"A\"/>" +
            (0 until 3).joinToString("") { i ->
                val y = 46 + i * 20
                "<rect x=\"58\" y=\"${y - 7}\" width=\"14\" height=\"14\" rx=\"4\" class=\"G\"/>" +
                    "<path class=\"SA dr\" style=\"--len:16;animation-delay:${i * 0.6}s\" d=\"M61 ${y}l3 3.5 6-7\"/>" +
                    "<rect x=\"78\" y=\"${y - 3}\" width=\"${if (i == 1) 18 else 24}\" height=\"6\" rx=\"3\" class=\"G\"/>"
            } + "</g>" + spark(32, 38, 0.8, 0.4, "A"),
    ),
    WALLET(
        listOf(66, 86).withIndex().joinToString("") { (i, x) ->
            "<g class=\"drop\" style=\"animation-delay:${i * 0.9}s\"><circle cx=\"$x\" cy=\"20\" r=\"8.5\" class=\"Y\"/>" +
                "<circle cx=\"$x\" cy=\"20\" r=\"4.5\" fill=\"none\" stroke=\"rgba(0,0,0,.18)\" stroke-width=\"2\"/></g>"
        } +
            "<g class=\"fl\"><rect x=\"38\" y=\"46\" width=\"84\" height=\"56\" rx=\"13\" class=\"A\"/>" +
            "<rect x=\"38\" y=\"46\" width=\"84\" height=\"14\" rx=\"7\" class=\"K\"/>" +
            "<rect x=\"94\" y=\"64\" width=\"34\" height=\"22\" rx=\"9\" class=\"W\"/><circle cx=\"106\" cy=\"75\" r=\"4\" class=\"A\"/></g>" +
            spark(136, 40, 0.85, 1.1, "Y"),
    ),
    BOWL(
        listOf(66, 82, 98).withIndex().joinToString("") { (i, x) ->
            "<path class=\"steam\" style=\"animation-delay:${i * 0.6}s\" d=\"M$x 44c-6-6 6-10 0-16s6-10 0-16\"/>"
        } +
            "<g class=\"fl\"><path class=\"SK\" d=\"M98 40 134 16M104 44l34-22\"/>" +
            "<path class=\"W\" d=\"M36 58h88a44 40 0 0 1-88 0z\"/><rect x=\"32\" y=\"53\" width=\"96\" height=\"10\" rx=\"5\" class=\"A\"/>" +
            "<path class=\"G\" d=\"M56 78h48a24 16 0 0 1-48 0z\"/></g>" + spark(28, 32, 0.8, 0.2, "A"),
    ),
    EGG(
        "<g class=\"wob\"><path class=\"W\" d=\"M80 16c18 0 32 30 32 54a32 32 0 0 1-64 0c0-24 14-54 32-54z\"/>" +
            "<path class=\"SA\" d=\"M50 68l10-8 8 8 8-8 8 8 8-8 8 8 10-8\"/>" +
            "<circle cx=\"68\" cy=\"84\" r=\"5\" class=\"A\"/><circle cx=\"92\" cy=\"88\" r=\"4\" class=\"A\"/><circle cx=\"80\" cy=\"40\" r=\"4\" class=\"A\"/></g>" +
            spark(34, 30, 0.9, 0.0, "A") + spark(128, 28, 0.75, 0.6),
    ),
    GAMEPAD(
        "<g class=\"fl\"><rect x=\"32\" y=\"40\" width=\"96\" height=\"52\" rx=\"26\" class=\"W\"/>" +
            "<path class=\"SA5\" d=\"M58 56v20M48 66h20\"/>" +
            "<circle cx=\"102\" cy=\"58\" r=\"6\" class=\"A bn\"/><circle cx=\"114\" cy=\"72\" r=\"6\" class=\"A bn\" style=\"animation-delay:.25s\"/></g>" +
            spark(30, 28, 0.8, 0.4, "A") + spark(134, 32, 0.75, 1.0),
    ),
    CHAT(
        "<g class=\"fl\"><path class=\"W\" d=\"M28 32a12 12 0 0 1 12-12h58a12 12 0 0 1 12 12v26a12 12 0 0 1-12 12H58L42 82V70a12 12 0 0 1-14-12z\"/>" +
            listOf(50, 69, 88).withIndex().joinToString("") { (i, x) ->
                "<circle cx=\"$x\" cy=\"45\" r=\"5.5\" class=\"A bn\" style=\"animation-delay:${i * 0.18}s\"/>"
            } + "</g>" +
            "<g class=\"fl\" style=\"animation-delay:-1.5s\"><path class=\"A\" d=\"M86 74a10 10 0 0 1 10-10h30a10 10 0 0 1 10 10v14a10 10 0 0 1-10 10h-2v9l-12-9H96a10 10 0 0 1-10-10z\"/>" +
            "<path class=\"S3\" d=\"M99 81l5 0M110 81l13 0\"/></g>" + spark(138, 30, 0.8, 0.3),
    ),
    PHONE(
        "<g class=\"fl\"><rect x=\"54\" y=\"10\" width=\"52\" height=\"100\" rx=\"13\" class=\"W\"/>" +
            "<rect x=\"60\" y=\"22\" width=\"40\" height=\"76\" rx=\"5\" class=\"G\"/>" +
            (0 until 3).joinToString("") { r -> (0 until 2).joinToString("") { c ->
                "<rect x=\"${65 + c * 16}\" y=\"${28 + r * 18}\" width=\"13\" height=\"13\" rx=\"4\" class=\"A\" opacity=\"${0.55 + 0.15 * ((r + c) % 3)}\"/>"
            } } +
            "<circle cx=\"87.5\" cy=\"70.5\" r=\"7\" class=\"tap\"/></g>" +
            spark(32, 36, 0.85, 0.2, "A") + spark(130, 30, 0.75, 0.9),
    ),
    PLANE(
        "<path class=\"trail\" d=\"M14 104C44 98 52 68 88 62\"/>" +
            "<g class=\"fly\"><path class=\"W\" d=\"M88 62l54-32-20 58-12-18z\"/><path class=\"A\" d=\"M110 70l32-40-36 34z\"/></g>" +
            "<g class=\"fl\" style=\"animation-delay:-2s\"><path class=\"W2\" d=\"M24 40a10 10 0 0 1 10-10 13 13 0 0 1 25 2 9 9 0 0 1 0 18H34a10 10 0 0 1-10-10z\" opacity=\".45\"/></g>" +
            spark(130, 100, 0.75, 0.5, "A"),
    ),
    MEDAL(
        "<g class=\"swing\"><path class=\"A\" d=\"M60 6h16l12 34H72zM100 6H84L72 40h16z\" opacity=\".85\"/>" +
            "<circle cx=\"80\" cy=\"70\" r=\"30\" class=\"Y\"/><circle cx=\"80\" cy=\"70\" r=\"22\" class=\"A\"/>" +
            "<path class=\"W\" d=\"${starPath(80.0, 70.0, 13.0)}\"/><path class=\"shine\" d=\"M66 48h8L60 92h-6z\"/></g>" +
            spark(30, 32, 0.95, 0.0, "Y") + spark(132, 36, 0.8, 0.7),
    );

    val svg = "<svg class=\"art\" viewBox=\"0 0 160 120\">$body</svg>"
}

internal fun frac(f: Float, min: Float = 0.03f) = f.coerceIn(min, 1f).toString()

/**
 * 转义后，把分享打码要遮的数字包进 `<span class="sens">`：GPA 后面的数（中间隔几个字也算，如「GPA 比上学期高 0.40」）、
 * 均分、钱。在生成时就标好，不靠网页里的正则去猜。
 */
internal fun sensHtml(text: String): String = esc(text)
    // 小数点按系统语言区域可能是「.」也可能是「,」（德语区域下 String.format 会出「3,50」），两种都认
    .replace(Regex("(GPA[^0-9<]{0,12}?)(\\d+[.,]\\d+)")) { "${it.groupValues[1]}<span class=\"sens\">${it.groupValues[2]}</span>" }
    .replace(Regex("(均分\\s*)(\\d+(?:[.,]\\d+)?)")) { "${it.groupValues[1]}<span class=\"sens\">${it.groupValues[2]}</span>" }
    .replace(Regex("¥\\s?\\d[\\d,]*(?:\\.\\d+)?")) { "<span class=\"sens\">${it.value}</span>" }

/** 已转义的一句里所有小数都标成可打码（GPA 差值这类句子里没有「GPA」两个字）。 */
private fun sensDecimals(escaped: String): String =
    escaped.replace(Regex("\\d+[.,]\\d+")) { "<span class=\"sens\">${it.value}</span>" }

internal fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal const val CSS = """
html,body{margin:0;height:100%;background:#0E1122;color:#fff;font-family:-apple-system,"PingFang SC","Noto Sans CJK SC","Microsoft YaHei",sans-serif;-webkit-font-smoothing:antialiased;-webkit-tap-highlight-color:transparent}
main{height:100%;overflow-y:scroll;scroll-snap-type:y mandatory;scroll-behavior:smooth;overscroll-behavior-y:contain}
main::-webkit-scrollbar{width:0;height:0}
section{position:relative;overflow-x:hidden;min-height:100vh;min-height:100dvh;scroll-snap-align:start;scroll-snap-stop:always;box-sizing:border-box;padding:max(env(safe-area-inset-top),var(--safe-top,80px)) 24px max(env(safe-area-inset-bottom),var(--safe-bottom,52px));display:flex;flex-direction:column;justify-content:center}
section:not(.on) *{animation-play-state:paused!important}
.r{position:relative;z-index:1;opacity:0;transform:translateY(20px);transition:opacity .55s ease,transform .55s cubic-bezier(.2,.8,.2,1)}
section.on .r{opacity:1;transform:none}
.rv{transform:scale(.72);filter:blur(12px);transition:opacity .7s ease,transform .8s cubic-bezier(.2,1.3,.3,1),filter .7s ease}
section.on .rv{filter:none}
.bg{position:absolute;inset:0;z-index:0;pointer-events:none;overflow:hidden}
.glow{position:absolute;border-radius:50%;background:radial-gradient(circle,var(--a),transparent 68%);opacity:.16;animation:drift 16s ease-in-out infinite}
.g1{width:85vw;height:85vw;right:-32vw;top:-18vw}.g2{width:75vw;height:75vw;left:-32vw;bottom:-22vw;animation-delay:-8s;opacity:.10}
.hero{display:flex;justify-content:center;margin:0 0 8px}
.art{width:132px;height:99px;overflow:visible;filter:drop-shadow(0 8px 20px rgba(0,0,0,.24))}
.art *{transform-box:fill-box;transform-origin:center}
.W{fill:#fff}.W2{fill:rgba(255,255,255,.82)}.A{fill:var(--a)}.Y{fill:#FFD36E}.K{fill:rgba(0,0,0,.28)}.G{fill:rgba(0,0,0,.1)}.G2{fill:rgba(255,255,255,.22)}
.S,.S3,.SA,.SA5,.SK,.SW,.L{fill:none;stroke-linecap:round;stroke-linejoin:round}
.S{stroke:#fff;stroke-width:7}.S3{stroke:rgba(0,0,0,.25);stroke-width:4}.SA{stroke:var(--a);stroke-width:4}.SA5{stroke:var(--a);stroke-width:6}
.SK{stroke:rgba(255,255,255,.75);stroke-width:4}.SW{stroke:rgba(255,255,255,.7);stroke-width:3;fill:none}.L{stroke:rgba(0,0,0,.2);stroke-width:3.5}
.fl{animation:float 4.2s ease-in-out infinite}
.tw{animation:twinkle 2.8s ease-in-out infinite}
.pl{animation:pulse 2s ease-in-out infinite}
.dr{stroke-dasharray:var(--len,30);stroke-dashoffset:var(--len,30);animation:draw 3.4s ease-in-out infinite}
.ripple{animation:ripple 2.6s ease-out infinite;opacity:0}
.bn{animation:bounce 1.3s ease-in-out infinite}
.drop{animation:drop 2.3s ease-in infinite;opacity:0}
.steam{fill:none;stroke:rgba(255,255,255,.7);stroke-width:4;stroke-linecap:round;animation:steam 2.4s ease-in-out infinite;opacity:0}
.wob{transform-origin:50% 90%!important;animation:wobble 2s ease-in-out infinite}
.swing{transform-origin:50% 0!important;animation:swing 3.2s ease-in-out infinite}
.shine{fill:rgba(255,255,255,.5);animation:shine 3.6s ease-in-out infinite}
.tap{fill:none;stroke:#fff;stroke-width:2.5;animation:ripple 2s ease-out infinite;opacity:0}
.trail{fill:none;stroke:rgba(255,255,255,.4);stroke-width:3;stroke-linecap:round;stroke-dasharray:3 9;animation:dash 1.4s linear infinite}
.fly{animation:fly 3.8s ease-in-out infinite}
@keyframes float{0%,100%{transform:translateY(0)}50%{transform:translateY(-6px)}}
@keyframes twinkle{0%,100%{opacity:.2;transform:scale(.6) rotate(0)}50%{opacity:.9;transform:scale(1) rotate(45deg)}}
@keyframes pulse{0%,100%{transform:scale(1)}50%{transform:scale(1.2)}}
@keyframes draw{0%{stroke-dashoffset:var(--len,30)}35%,80%{stroke-dashoffset:0;opacity:1}100%{stroke-dashoffset:0;opacity:0}}
@keyframes ripple{0%{transform:scale(1);opacity:.5}100%{transform:scale(1.65);opacity:0}}
@keyframes bounce{0%,100%{transform:translateY(0)}40%{transform:translateY(-6px)}}
@keyframes drop{0%{transform:translateY(-14px);opacity:0}20%{opacity:1}70%{transform:translateY(34px);opacity:1}85%,100%{transform:translateY(40px) scale(.6);opacity:0}}
@keyframes steam{0%{transform:translateY(8px);opacity:0}40%{opacity:.8}100%{transform:translateY(-12px);opacity:0}}
@keyframes wobble{0%,100%{transform:rotate(-5deg)}50%{transform:rotate(5deg)}}
@keyframes swing{0%,100%{transform:rotate(-5deg)}50%{transform:rotate(5deg)}}
@keyframes shine{0%,60%{transform:translateX(-10px);opacity:0}70%{opacity:1}100%{transform:translateX(44px);opacity:0}}
@keyframes dash{to{stroke-dashoffset:-24}}
@keyframes fly{0%,100%{transform:translate(0,0) rotate(0)}50%{transform:translate(6px,-7px) rotate(-4deg)}}
@keyframes drift{0%,100%{transform:translate(0,0) scale(1)}50%{transform:translate(-3vw,3vw) scale(1.1)}}
@keyframes nudge{0%,100%{transform:translateY(0)}50%{transform:translateY(-4px)}}
.ic{width:17px;height:17px;flex:none;fill:none;stroke:var(--a);stroke-width:2;stroke-linecap:round;stroke-linejoin:round}
.kicker{align-self:flex-start;display:inline-flex;align-items:center;gap:7px;font-size:13px;font-weight:600;padding:5px 12px 5px 9px;border-radius:999px;background:rgba(255,255,255,.08);border:1px solid rgba(255,255,255,.11);margin:0 0 8px;color:rgba(255,255,255,.92)}
.big{font-weight:800;line-height:1.08;margin:4px 0 6px;letter-spacing:-.02em;font-variant-numeric:tabular-nums;color:#fff}
.unit{font-size:.34em;font-weight:700;margin:0 5px;letter-spacing:0;color:var(--a)}
.body{font-size:15.5px;line-height:1.6;color:rgba(255,255,255,.88);margin:2px 0}
.small{font-size:12.5px;color:rgba(255,255,255,.62);margin:4px 0;line-height:1.5}
/* 收尾那句：不垫底、不加色条。随整块浮上来的同时，像墨迹一样从左往右写出来，写完句尾下面划一道短线 */
.quote{margin:16px 0 4px;font-size:16px;font-weight:600;line-height:1.65;letter-spacing:.01em;color:rgba(255,255,255,.95);
-webkit-mask-image:linear-gradient(90deg,#000 42%,transparent 58%);mask-image:linear-gradient(90deg,#000 42%,transparent 58%);
-webkit-mask-size:260% 100%;mask-size:260% 100%;-webkit-mask-position:100% 0;mask-position:100% 0}
section.on .quote{transition:-webkit-mask-position 1.5s cubic-bezier(.45,.1,.25,1),mask-position 1.5s cubic-bezier(.45,.1,.25,1);transition-delay:inherit;-webkit-mask-position:0 0;mask-position:0 0}
/* 关于岱宗盒子：竖着的时间线，线从上往下画出来，三个点依次亮起 */
.pj-tl{list-style:none;margin:14px 0 18px;padding:0 0 0 22px;position:relative}
.pj-tl::before{content:"";position:absolute;left:5px;top:8px;bottom:8px;width:2px;background:linear-gradient(var(--a),rgba(253,230,138,.15));transform:scaleY(0);transform-origin:top}
section.on .pj-tl::before{transition:transform 1.6s cubic-bezier(.4,.1,.2,1) .3s;transform:none}
.pj-tl li{position:relative;padding:0 0 22px;opacity:0;transform:translateY(8px)}
section.on .pj-tl li{transition:opacity .5s ease calc(.4s + var(--i) * .5s),transform .5s ease calc(.4s + var(--i) * .5s);opacity:1;transform:none}
.pj-tl li::before{content:"";position:absolute;left:-22px;top:6px;width:12px;height:12px;border-radius:50%;background:#0D172E;border:2px solid var(--a);box-sizing:border-box}
.pj-tl li.you::before{background:var(--a);box-shadow:0 0 12px var(--a)}
.pj-tl b{display:block;font-size:22px;font-weight:800;letter-spacing:-.01em;color:#fff;font-variant-numeric:tabular-nums}
.pj-tl span{display:block;margin-top:2px;font-size:15px;color:rgba(255,255,255,.9)}
.pj-tl em{display:block;margin-top:4px;font-style:normal;font-size:13px;color:rgba(255,255,255,.6)}
.pj-tl em.hand{font-size:15px;color:var(--a)}
/* 致谢：三个数，再像片尾字幕一样滚名字 */
.pj-num{display:flex;gap:10px;margin:12px 0 4px}
.pj-num div{flex:1;display:flex;flex-direction:column;gap:2px}
.pj-num b{font-size:28px;font-weight:800;color:var(--a);font-variant-numeric:tabular-nums}
.pj-num span{font-size:12px;color:rgba(255,255,255,.6)}
.credits{--h:240px;position:relative;height:var(--h);overflow:hidden;margin:12px 0 4px;
-webkit-mask-image:linear-gradient(transparent,#000 22%,#000 78%,transparent);mask-image:linear-gradient(transparent,#000 22%,#000 78%,transparent)}
.credits ol{list-style:none;margin:0;padding:0;position:absolute;left:0;right:0;top:100%;text-align:center}
section.on .credits ol{animation:roll var(--dur) linear .6s infinite}
@keyframes roll{to{transform:translateY(calc(-100% - var(--h)))}}
.credits li{font-size:15px;line-height:2;color:rgba(255,255,255,.88)}
.credits li.h{margin-top:18px;font-size:11px;letter-spacing:.3em;color:var(--a)}
.credits li.h:first-child{margin-top:0}
/* 导出、减少动态时：名单框不变，停在开头那一段（像按了暂停），不把整页撑长；减少动态时框里可以自己滑 */
body.frozen .credits ol{top:calc(var(--h) * .2);animation:none!important}
@media (prefers-reduced-motion:reduce){.credits{overflow-y:auto}.credits ol{top:calc(var(--h) * .2);animation:none!important}}
@media (max-height:720px){.credits{--h:180px}.pj-tl li{padding-bottom:14px}}
/* 引文：只有手写体的一句和下面小一号的出处，不加框、不加色条 */
.cite{margin:16px 0 6px}
.cite blockquote{margin:0;font-size:16px;line-height:1.7;transform:none;display:block}
.cite figcaption{margin-top:4px;font-size:12px;color:rgba(255,255,255,.55)}
body.paper .cite figcaption{color:rgba(43,38,34,.5)}
/* 封面：落款、学年、大学期名逐字落下，一排周柱依次升起 */
.tc-brand{font-size:12px;letter-spacing:.28em;color:rgba(255,255,255,.5);margin:0 0 30px}
.tc-year{font-size:15px;letter-spacing:.06em;color:rgba(255,255,255,.72)}
.tc-term{display:flex;flex-wrap:wrap;font-size:clamp(64px,22vw,100px);font-weight:900;line-height:1.04;letter-spacing:-.02em;color:#fff;margin:4px 0 0}
.tc-term span{display:inline-block;opacity:0;transform:translateY(-36px) rotate(-6deg)}
section.on .tc-term span{transition:opacity .5s ease calc(var(--i) * .12s),transform .7s cubic-bezier(.2,1.5,.4,1) calc(var(--i) * .12s);opacity:1;transform:none}
.tc-weeks{display:flex;align-items:flex-end;gap:3px;height:58px;margin:26px 0 10px}
.tc-weeks i{flex:1;min-width:0;border-radius:3px 3px 1px 1px;background:var(--a);height:calc(4px + var(--v) * 54px);opacity:calc(.35 + var(--v) * .65);transform:scaleY(0);transform-origin:bottom}
.tc-weeks i.off{background:rgba(255,255,255,.18);height:3px;opacity:1}
section.on .tc-weeks i{transition:transform .5s cubic-bezier(.2,1.3,.4,1) calc(.6s + var(--i) * .04s);transform:none}
.tc-with{margin:16px 0 0;font-size:17px}
.tc-note{display:block;margin:16px 0 0;font-size:17px;line-height:1.75}.tc-note p{margin:0}.tc-note .tc-sign{text-align:right;margin-top:4px}
body.paper .tc-brand{color:rgba(43,38,34,.5)}
/* 手写的笔迹：圈数字、句子底下的波浪线、批注（.hand）。都是一笔画出来的 */
.hand-ul{display:block;width:92px;height:12px;margin-top:5px;overflow:visible}
.hand-ul path,.hand-ring path{fill:none;stroke:var(--a);stroke-linecap:round;stroke-linejoin:round;stroke-dasharray:100;stroke-dashoffset:100}
.hand-ul path{stroke-width:2.4}
section.on .hand-ul path{transition:stroke-dashoffset .7s cubic-bezier(.5,.1,.3,1) 1.35s;stroke-dashoffset:0}
.rv .big{display:inline-block;position:relative}
.hand-ring{position:absolute;left:-16px;top:-12px;width:calc(100% + 48px);height:calc(100% + 26px);overflow:visible;pointer-events:none}
.hand-ring path{stroke-width:2.2;opacity:.85;vector-effect:non-scaling-stroke}
section.on .hand-ring path{transition:stroke-dashoffset .75s cubic-bezier(.5,.1,.3,1) calc(var(--land,600ms) + .25s);stroke-dashoffset:0}
.hand{font-family:"Kaiti SC","STKaiti","KaiTi","楷体","Noto Serif CJK SC","Source Han Serif SC","Songti SC",serif;color:var(--a);transform:rotate(-1.5deg);transform-origin:left center;display:inline-block}
.tiles{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin:12px 0}
.tile:last-child:nth-child(odd){grid-column:1/-1}
.tile{display:flex;align-items:center;gap:10px;padding:11px 13px;border-radius:14px;background:rgba(255,255,255,.065);border:1px solid rgba(255,255,255,.09);min-width:0}
.tile>div{min-width:0}
.tile .ic{width:19px;height:19px;opacity:.9}
.tile .l{font-size:12px;color:rgba(255,255,255,.6)}.tile .v{font-size:15.5px;font-weight:700;margin-top:2px;overflow-wrap:anywhere;line-height:1.35}
.note{display:flex;align-items:flex-start;gap:9px;font-size:13.5px;line-height:1.55;color:rgba(255,255,255,.84);margin:6px 0}
.note .ic{margin-top:2px;width:16px;height:16px}
.chev{position:fixed;left:50%;bottom:calc(max(env(safe-area-inset-bottom),10px) + 6px);transform:translateX(-50%);z-index:30;pointer-events:none;opacity:.32;transition:opacity .4s ease;animation:nudge 2.2s ease-in-out infinite}
.chev svg{width:22px;height:22px;fill:none;stroke:#fff;stroke-width:2;stroke-linecap:round;stroke-linejoin:round;display:block}
body.last .chev{opacity:0}
/* 分享打码：实心色块盖住，一眼看得出是刻意遮的（模糊像渲染坏了） */
body.private .sens,body.private .sens *{color:transparent!important;text-shadow:none!important}
body.private .sens{background:rgba(255,255,255,.16);border-radius:.3em;box-decoration-break:clone;-webkit-box-decoration-break:clone}
body.private .big.sens{display:inline-block;align-self:flex-start;padding:0 .12em}
/* SVG 里的字不认 color，也铺不了底色：直接藏掉 */
body.private svg .sens{fill:transparent!important}
.pcolor{display:flex;gap:22px;align-items:center;margin:14px 0 6px}
.pcolor i{width:34px;height:34px;border-radius:50%;background:linear-gradient(135deg,var(--c1),var(--c2));box-shadow:0 0 18px color-mix(in srgb,var(--c1) 60%,transparent);margin-right:-12px}
.pcolor .l{font-size:11px;color:rgba(255,255,255,.55);letter-spacing:1px}.pcolor .v{font-size:17px;font-weight:700;color:#fff}
.sign .pqr{display:flex;flex-direction:column;align-items:center;gap:4px;font-size:10px;color:rgba(255,255,255,.6);letter-spacing:.5px}
.sign .pqr svg{width:64px;height:64px;background:#fff;border-radius:6px;padding:4px;box-sizing:border-box}
body.frozen #deck{scroll-behavior:auto!important;overflow:hidden!important}
/* 网页自己的目录按钮：桌面、单独打开的 HTML 用；App 里顶栏已有，加 native 隐藏 */
.tocbtn{position:fixed;top:calc(max(env(safe-area-inset-top),12px) + 6px);right:14px;z-index:31;border:1px solid rgba(255,255,255,.18);background:rgba(14,17,34,.55);color:#fff;border-radius:999px;padding:6px 14px;font-size:12px;cursor:pointer;backdrop-filter:blur(8px);-webkit-backdrop-filter:blur(8px)}
body.native .tocbtn,body.sharing .tocbtn,body.frozen .tocbtn{display:none}
/* ── 开场序幕 ── */
#intro{position:fixed;inset:0;z-index:60;background:radial-gradient(circle at 50% 46%,#1A1840,#07070F 70%);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;transition:opacity .8s ease,transform 1s cubic-bezier(.6,0,.2,1)}
#intro.out{opacity:0;transform:scale(1.7);pointer-events:none}
body.nointro #intro,body.frozen #intro,body.sharing #intro{display:none}
.in-t{font-size:15px;letter-spacing:3px;color:rgba(255,255,255,.75)}
.in-t span{display:inline-block;opacity:0;transform:translateY(10px);animation:inChar .45s ease forwards}
.in-dots{position:absolute;left:50%;top:50%;width:0;height:0}
.in-dots i{position:absolute;width:5px;height:5px;margin:-2.5px;border-radius:50%;background:#FDE68A;box-shadow:0 0 10px #FDE68A;opacity:0;animation:inDot .8s cubic-bezier(.6,0,.4,1) forwards}
.in-n{font-size:clamp(84px,30vw,120px);font-weight:900;line-height:1;letter-spacing:-.03em;font-variant-numeric:tabular-nums;opacity:0;transform:scale(.4);filter:blur(14px);animation:inNum .9s cubic-bezier(.2,1.4,.3,1) 1.35s forwards;text-shadow:0 0 40px rgba(253,230,138,.55)}
.in-n em{font-style:normal;font-size:.3em;font-weight:700;margin-left:6px;color:#FDE68A}
.in-s{font-size:15px;color:rgba(255,255,255,.8);opacity:0;animation:inFade .6s ease 2.2s forwards}
.in-skip{position:absolute;bottom:calc(max(env(safe-area-inset-bottom),16px) + 10px);font-size:11px;color:rgba(255,255,255,.35);letter-spacing:2px}
@keyframes inChar{to{opacity:1;transform:none}}
@keyframes inDot{0%{opacity:0;transform:translate(var(--x),var(--y)) scale(.6)}25%{opacity:1}90%{opacity:1;transform:translate(0,0) scale(1.4)}100%{opacity:0;transform:translate(0,0) scale(3)}}
@keyframes inNum{to{opacity:1;transform:none;filter:none}}
@keyframes inFade{to{opacity:1}}
/* ── 揭晓：数字落定时身后扩散一圈光环 ── */
.rv{position:relative}
.burst{position:absolute;left:18%;top:50%;width:120px;height:120px;margin:-60px;border-radius:50%;border:2px solid var(--a);box-shadow:0 0 30px var(--a);opacity:0;transform:scale(.2);pointer-events:none}
section.on .burst{animation:burst 1s cubic-bezier(.1,.7,.3,1) var(--land,600ms) 1 both}
@keyframes burst{0%{opacity:.9;transform:scale(.2)}100%{opacity:0;transform:scale(2.6)}}
/* 彩带 */
.cf{position:absolute;inset:0;pointer-events:none;z-index:6;overflow:hidden}
.cf i{position:absolute;left:50%;top:42%;width:7px;height:12px;border-radius:2px;animation:cf 2.4s cubic-bezier(.12,.65,.35,1) forwards}
@keyframes cf{0%{transform:translate(0,0) rotate(0);opacity:1}35%{transform:translate(var(--dx),var(--dy)) rotate(var(--r));opacity:1}100%{transform:translate(calc(var(--dx) * 1.25),calc(var(--dy) + 560px)) rotate(calc(var(--r) * 2.2));opacity:0}}
/* ── 压轴海报 ── */
/* 光晕比整页大得多：两个方向都裁掉。只裁横向的话纵向会被算成 auto，这页自己变成滚动容器，手指滑到这里就翻不动了 */
#poster-slide{overflow:hidden}
#poster-slide .wrap{max-width:460px}
.pz{position:relative;perspective:1100px}
.pz-orb{position:absolute;left:50%;top:42%;width:150vmax;height:150vmax;translate:-50% -50%;border-radius:50%;background:radial-gradient(circle,color-mix(in srgb,var(--c1) 80%,transparent) 0,color-mix(in srgb,var(--c1) 45%,transparent) 22%,color-mix(in srgb,var(--c2) 30%,transparent) 40%,transparent 66%);transform:scale(0);opacity:0;pointer-events:none;z-index:0}
section.on .pz-orb{animation:orb 1.6s cubic-bezier(.2,.8,.2,1) forwards}
@keyframes orb{to{transform:scale(1);opacity:.85}}
.pz-kw{position:absolute;right:-14px;top:64px;writing-mode:vertical-rl;font-size:clamp(110px,38vw,168px);font-weight:900;line-height:.92;color:transparent;-webkit-text-stroke:1.5px var(--c1);opacity:0;transform:translateY(40px);z-index:0;pointer-events:none;letter-spacing:-.02em}
section.on .pz-kw{transition:opacity 1.4s ease 1.6s,transform 1.6s cubic-bezier(.2,.8,.2,1) 1.6s;opacity:.22;transform:none}
.pz-card>*:not(.pz-holo):not(.pz-kw){position:relative;z-index:1}
.pz-card{position:relative;z-index:1;overflow:hidden;border-radius:28px;padding:26px 22px 18px;background:linear-gradient(165deg,color-mix(in srgb,var(--c1) 26%,rgba(20,18,44,.72)),rgba(14,12,32,.78) 58%,color-mix(in srgb,var(--c2) 18%,rgba(14,12,32,.8)));border:1px solid color-mix(in srgb,var(--c1) 45%,transparent);box-shadow:0 30px 80px rgba(0,0,0,.5),0 0 0 1px rgba(255,255,255,.04) inset;transform-origin:50% 100%;transform:rotateX(68deg) translateY(60px);opacity:0}
section.on .pz-card{transition:transform 1s cubic-bezier(.2,1.1,.3,1) .35s,opacity .6s ease .35s;transform:none;opacity:1}
.pz-holo{position:absolute;inset:-40%;background:linear-gradient(115deg,transparent 40%,rgba(255,255,255,.0) 44%,rgba(255,255,255,.28) 48%,color-mix(in srgb,var(--c2) 40%,transparent) 50%,rgba(255,255,255,.22) 52%,transparent 58%);transform:translateX(-70%);pointer-events:none;mix-blend-mode:screen}
section.on .pz-holo{animation:holo 1.4s ease-in-out 1.55s 1 forwards,holo 2.2s ease-in-out 6s infinite}
@keyframes holo{0%{transform:translateX(-70%)}100%{transform:translateX(70%)}}
.pz-top{display:flex;justify-content:space-between;font-size:12px;letter-spacing:1.5px;color:rgba(255,255,255,.62)}
.pz-title{position:relative;margin:18px 0 10px;text-wrap:balance;font-weight:900;line-height:1.05;letter-spacing:-.03em;background:linear-gradient(120deg,#fff 10%,var(--c1) 55%,var(--c2));-webkit-background-clip:text;background-clip:text;color:transparent;opacity:0;transform:scale(2.6) rotate(-4deg);filter:blur(6px)}
.pz-title span{position:relative;z-index:1}
section.on .pz-title{animation:stamp .55s cubic-bezier(.3,0,.3,1) .95s forwards}
@keyframes stamp{0%{opacity:0;transform:scale(2.6) rotate(-4deg);filter:blur(6px)}70%{opacity:1;transform:scale(.94) rotate(0);filter:none}100%{opacity:1;transform:none;filter:none}}
.pz-wave{position:absolute;left:30%;top:50%;width:140px;height:140px;margin:-70px;border-radius:50%;border:3px solid var(--c1);opacity:0;pointer-events:none}
section.on .pz-wave{animation:burst 1.1s cubic-bezier(.1,.7,.3,1) 1.4s 1 both}
.pz-why{font-size:15px;line-height:1.55;color:rgba(255,255,255,.9);opacity:0;transform:translateY(8px)}
section.on .pz-why{transition:opacity .6s ease 1.5s,transform .6s ease 1.5s;opacity:1;transform:none}
.pz-meta{display:flex;gap:26px;margin:18px 0 4px;opacity:0}
section.on .pz-meta{transition:opacity .6s ease 1.7s;opacity:1}
.pz-meta>div{display:flex;align-items:center;gap:10px}
.pz-meta .l{font-size:11px;letter-spacing:1px;color:rgba(255,255,255,.55)}.pz-meta .v{font-size:18px;font-weight:800}
.pz-dot{width:30px;height:30px;border-radius:50%;background:linear-gradient(135deg,var(--c1),var(--c2));box-shadow:0 0 22px var(--c1)}
.pz-hl{list-style:none;margin:16px 0 0;padding:0;border-top:1px solid rgba(255,255,255,.1)}
.pz-hl li{display:flex;gap:12px;align-items:baseline;padding:9px 0;border-bottom:1px solid rgba(255,255,255,.06);font-size:14px;line-height:1.5;color:rgba(255,255,255,.9);opacity:0;transform:translateX(-14px)}
section.on .pz-hl li{transition:opacity .5s ease calc(1.9s + var(--i) * .12s),transform .5s cubic-bezier(.2,.8,.2,1) calc(1.9s + var(--i) * .12s);opacity:1;transform:none}
.pz-hl em{font-style:normal;font-size:12px;font-weight:800;color:var(--c1);font-variant-numeric:tabular-nums;letter-spacing:1px}
.pz-foot{display:flex;justify-content:space-between;align-items:flex-end;margin-top:16px}
.pz-foot>div:first-child{display:flex;flex-direction:column;gap:3px;font-size:11px;letter-spacing:1px;color:rgba(255,255,255,.5)}
.pz-foot b{font-size:15px;letter-spacing:2px;color:#fff}
.pz-qr{display:flex;flex-direction:column;align-items:center;gap:4px;font-size:10px;color:rgba(255,255,255,.6);letter-spacing:.5px}
.pz-qr svg{width:68px;height:68px;background:#fff;border-radius:8px;padding:4px;box-sizing:border-box}
body.frozen .pz-holo{display:none}
body.frozen *,body.frozen *::before,body.frozen *::after{animation-delay:0s!important;animation-duration:0s!important;animation-iteration-count:1!important;transition:none!important}
.vbars{display:flex;align-items:flex-end;gap:8px;height:118px;margin:14px 0 8px;padding:12px 12px 8px;border-radius:16px;background:rgba(255,255,255,.05);border:1px solid rgba(255,255,255,.07)}
.vbars>div{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:flex-end;height:100%}
.vbars .bar{width:13px;height:0;border-radius:6px;background:linear-gradient(180deg,#fff,var(--a));transition:height .85s cubic-bezier(.2,.8,.2,1);margin-bottom:6px}
section.on .vbars .bar{height:calc(var(--v) * 80px)}
.hbar{margin:9px 0}.hbar .row{display:flex;justify-content:space-between;font-size:13.5px;color:rgba(255,255,255,.88)}
.hbar .hv{font-variant-numeric:tabular-nums;font-weight:600;color:var(--a)}
.hbar .track{height:7px;border-radius:4px;background:rgba(255,255,255,.1);margin-top:5px;overflow:hidden}
.hbar .fill{height:100%;width:0;border-radius:4px;background:var(--a);transition:width .85s cubic-bezier(.2,.8,.2,1)}
section.on .hbar .fill{width:calc(var(--v) * 100%)}
.ringrow{display:flex;align-items:center;gap:18px;margin:12px 0}
.ring{width:88px;height:88px;transform:rotate(-90deg);flex:none}
.ring circle{fill:none;stroke-width:8.5}.ring .bg{stroke:rgba(255,255,255,.12)}
.ring .fg{stroke:var(--a);stroke-linecap:round;stroke-dasharray:277;stroke-dashoffset:277;transition:stroke-dashoffset 1.1s ease}
section.on .ring .fg{stroke-dashoffset:calc(277 * (1 - var(--v)))}
.poster{position:relative;border-radius:24px;padding:24px 22px 20px;background:linear-gradient(155deg,rgba(255,255,255,.12),rgba(255,255,255,.04));background:linear-gradient(160deg,color-mix(in srgb,var(--c1,#fff) 24%,transparent),color-mix(in srgb,var(--c2,#fff) 10%,transparent));border:1px solid rgba(255,255,255,.16);box-shadow:0 20px 48px rgba(0,0,0,.32)}
.pt{display:flex;align-items:center;gap:7px;font-size:12.5px;color:rgba(255,255,255,.72);margin-bottom:4px}
.poster-title{color:var(--a);margin:6px 0}
.poster-sub{font-size:14.5px;color:rgba(255,255,255,.88)}
.tags{display:flex;flex-wrap:wrap;gap:7px;margin:14px 0}.tags span{font-size:12px;padding:4px 11px;border-radius:999px;background:rgba(255,255,255,.1);border:1px solid rgba(255,255,255,.12);color:rgba(255,255,255,.9)}
.hl-list{margin-top:12px;padding-top:12px;border-top:1px solid rgba(255,255,255,.1)}
.hl{display:flex;gap:9px;align-items:flex-start;font-size:14px;line-height:1.55;margin:7px 0;color:rgba(255,255,255,.88)}.hl .ic{margin-top:3px;width:15px;height:15px}
.sign>div:first-child{display:flex;flex-direction:column;gap:4px}
.sign{margin-top:16px;padding-top:12px;border-top:1px solid rgba(255,255,255,.08);display:flex;justify-content:space-between;align-items:flex-end;font-size:11.5px;color:rgba(255,255,255,.48);letter-spacing:1px}
.sec{margin:14px 0 4px;font-size:11.5px;font-weight:700;letter-spacing:1.5px;color:var(--a);opacity:.9}
.wrap{position:relative;z-index:1;width:100%;max-width:430px;margin:0 auto;display:flex;flex-direction:column}
.stack{margin:12px 0 6px}
.seg{display:flex;height:11px;border-radius:6px;overflow:hidden;background:rgba(255,255,255,.1)}
.seg i{width:0;background:var(--a);transition:width .95s cubic-bezier(.2,.8,.2,1)}
.seg i+i{border-left:2px solid rgba(0,0,0,.25)}
section.on .seg i{width:var(--w)}
.legend{display:flex;flex-wrap:wrap;gap:6px 12px;margin-top:8px;font-size:12px;color:rgba(255,255,255,.78)}
.legend span{display:inline-flex;align-items:center;gap:5px}.legend b{width:8px;height:8px;border-radius:2.5px;background:var(--a)}
.clockrow{display:flex;align-items:center;gap:16px;margin:12px 0;padding:11px 14px 11px 10px;border-radius:18px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.08)}
.clock{width:108px;height:108px;flex:none}
.clock .face{fill:rgba(0,0,0,.16);stroke:rgba(255,255,255,.14);stroke-width:1}
.clock .tick{stroke:rgba(255,255,255,.3);stroke-width:1.4;stroke-linecap:round}.clock .major{stroke:#fff;stroke-width:2.2}
.clock text{fill:rgba(255,255,255,.7);font-size:10.5px;text-anchor:middle;font-weight:600}
.clock .arc{fill:none;stroke:var(--a);stroke-width:9;stroke-linecap:round;stroke-dasharray:100;stroke-dashoffset:100;transition:stroke-dashoffset 1.3s ease .25s}
section.on .clock .arc{stroke-dashoffset:0}
.clock .d1{fill:#fff;stroke:var(--a);stroke-width:2.8}.clock .d2{fill:var(--a);stroke:#fff;stroke-width:2.8}
.ctime{font-size:21px;font-weight:800;font-variant-numeric:tabular-nums}.ctime span{opacity:.45;font-weight:400}
.radar{width:100%;max-width:300px;align-self:center;margin:4px auto;overflow:visible}
.radar .grid{fill:none;stroke:rgba(255,255,255,.16);stroke-width:1}
.radar .area{fill:var(--a);fill-opacity:.32;stroke:var(--a);stroke-width:2.2;stroke-linejoin:round}
.radar .pt{fill:#fff}
.radar text{fill:rgba(255,255,255,.88);font-size:12.5px;font-weight:600;text-anchor:middle}
.radar .shape{transform-box:view-box;transform-origin:130px 112px;transform:scale(0);transition:transform 1s cubic-bezier(.25,1.2,.5,1) .2s}
section.on .radar .shape{transform:scale(1)}
.vbars .val{font-size:11px;font-weight:600;color:rgba(255,255,255,.78);margin-bottom:4px;font-variant-numeric:tabular-nums;white-space:nowrap}
.hrs{margin:12px 0 6px;padding:12px 12px 8px;border-radius:16px;background:rgba(255,255,255,.055);border:1px solid rgba(255,255,255,.08)}
.hrs .cols{display:flex;align-items:flex-end;gap:3px;height:66px}
.hrs i{flex:1;height:0;border-radius:2.5px;background:rgba(255,255,255,.32);transition:height .8s cubic-bezier(.2,.8,.2,1)}
.hrs i.pk{background:var(--a)}
section.on .hrs i{height:calc(var(--v) * 100%)}
.hrs .axis{display:flex;justify-content:space-between;font-size:10px;color:rgba(255,255,255,.48);margin:4px 0 2px}
.heat{width:100%;margin:12px 0 4px;overflow:visible}
.heat text{fill:rgba(255,255,255,.55);font-size:9px;text-anchor:end}
.heat rect{opacity:0;transition:opacity .45s ease}
section.on .heat rect{opacity:1}
.heat .l0{fill:rgba(255,255,255,.07)}.heat .l1{fill:var(--a);fill-opacity:.28}.heat .l2{fill:var(--a);fill-opacity:.52}
.heat .l3{fill:var(--a);fill-opacity:.78}.heat .l4{fill:#fff}
.heatlg{align-items:center;justify-content:flex-end;gap:4px}.heatlg b{width:9px;height:9px;border-radius:2.5px}
.stars{width:100%;margin:10px 0 4px;overflow:visible}
.stars .area{fill:var(--a);fill-opacity:0;transition:fill-opacity 1s ease 1s}
section.on .stars .area{fill-opacity:.14}
.stars .ln{fill:none;stroke:var(--a);stroke-width:2.2;stroke-linejoin:round;stroke-dasharray:100;stroke-dashoffset:100;transition:stroke-dashoffset 1.8s ease .25s}
section.on .stars .ln{stroke-dashoffset:0}
.stars .mk{fill:#fff;stroke:var(--a);stroke-width:2.2}.stars text{fill:#fff;font-size:10px;font-weight:700}
.ctarow{display:flex;justify-content:center;margin:16px 0 4px}
.cta{display:inline-block;padding:10px 22px;line-height:1.3;border-radius:999px;background:color-mix(in srgb,var(--a) 10%,transparent);color:var(--a);border:1px solid color-mix(in srgb,var(--a) 42%,transparent);font-weight:600;font-size:14px;text-decoration:none}
.heatlg b.l0{background:rgba(255,255,255,.07)}.heatlg b.l1{opacity:.28}.heatlg b.l2{opacity:.52}.heatlg b.l3{opacity:.78}.heatlg b.l4{background:#fff}
@media (max-height:840px){
.art{width:116px;height:87px}.hero{margin:0 0 4px}
.tiles{gap:8px;margin:9px 0}.tile{padding:9px 11px}
.vbars{height:104px;margin:10px 0 6px}section.on .vbars .bar{height:calc(var(--v) * 68px)}
.hbar{margin:7px 0}.sec{margin:10px 0 3px}.quote{margin:12px 0 4px}
}
@media (max-height:720px){
section{padding-top:max(env(safe-area-inset-top),var(--safe-top,48px));padding-bottom:max(env(safe-area-inset-bottom),var(--safe-bottom,28px))}
.art{width:100px;height:75px}.hero{margin:0}
.tiles{gap:7px;margin:7px 0}.tile{padding:8px 10px;gap:8px}
.quote{margin:10px 0 4px;font-size:14.5px}
.note{margin:4px 0}.vbars{height:94px;margin:8px 0 4px}section.on .vbars .bar{height:calc(var(--v) * 60px)}
.clock{width:92px;height:92px}.radar{max-width:248px}
}
@media (max-width:350px){.tiles{grid-template-columns:1fr}.tile .v{font-size:15px}.tile:last-child:nth-child(odd){grid-column:auto}}
@media (min-width:600px){.wrap{max-width:480px}.art{width:148px;height:111px}}
.icard{margin:8px 0;padding:12px 15px;border-radius:15px;background:rgba(255,255,255,.065);border:1px solid rgba(255,255,255,.1)}
.ic-h{display:flex;align-items:center;gap:8px;font-size:13px;font-weight:700;color:var(--a);margin-bottom:4px}
.ic-b{font-size:14.5px;line-height:1.55;color:rgba(255,255,255,.9)}
.pbar{position:fixed;top:0;left:0;right:0;height:2.5px;z-index:30;background:rgba(255,255,255,.08);pointer-events:none}
.pbar b{display:block;height:100%;width:0;background:linear-gradient(90deg,#A5B4FC,#FDE68A);transition:width .35s ease}
.drawer{position:fixed;inset:0;z-index:40;background:rgba(8,10,22,.66);backdrop-filter:blur(6px);-webkit-backdrop-filter:blur(6px);display:none;align-items:flex-end;justify-content:center;padding:16px}
.drawer.open{display:flex}
.dpanel{width:100%;max-width:440px;max-height:70vh;display:flex;flex-direction:column;border-radius:22px;background:#171B34;border:1px solid rgba(255,255,255,.12);padding:16px;box-sizing:border-box}
.dhead{display:flex;align-items:center;justify-content:space-between;margin-bottom:10px;font-size:15px;font-weight:700}
.dhead button{border:none;background:rgba(255,255,255,.1);color:#fff;border-radius:999px;padding:5px 12px;font-size:12px;cursor:pointer}
.dlist{overflow-y:auto;display:grid;grid-template-columns:1fr 1fr;gap:8px}
.ditem{display:flex;align-items:center;gap:8px;padding:10px 12px;border-radius:12px;border:1px solid rgba(255,255,255,.08);background:rgba(255,255,255,.05);color:#fff;font-size:13px;text-align:left;cursor:pointer}
.ditem.cur{background:rgba(165,180,252,.2);border-color:rgba(165,180,252,.5);font-weight:700}
.ditem em{font-style:normal;opacity:.55;font-size:11px;font-variant-numeric:tabular-nums}
.wm{position:fixed;left:0;right:0;bottom:14px;text-align:center;font-size:11px;letter-spacing:1.5px;color:rgba(255,255,255,.55);z-index:35;pointer-events:none;display:none}
body.sharing .pbar,body.sharing .chev,body.sharing .drawer{display:none!important}
@media (prefers-reduced-motion:reduce){#intro{display:none}.pz-orb{transform:scale(1);opacity:.85}.pz-kw{opacity:.22!important;transform:none!important}.pz-card,.pz-title,.pz-why,.pz-meta,.pz-hl li{opacity:1!important;transform:none!important;filter:none!important}}
@media (prefers-reduced-motion:reduce){*{animation:none!important;transition:none!important}.r{opacity:1!important;transform:none!important}section .vbars .bar{height:calc(var(--v) * 80px)}section .hbar .fill{width:calc(var(--v) * 100%)}section .seg i{width:var(--w)}section .hrs i{height:calc(var(--v) * 100%)}section .heat rect{opacity:1}}
"""

internal const val JS = """
function countUp(el){var to=+el.dataset.count,from=+(el.dataset.from||0),t0=null;
// 跟着所在那块的入场延迟起跳：揭晓的数字等它浮上来再滚
var r=el.closest&&el.closest('.r'),wait=r?parseFloat(r.style.transitionDelay)||0:0;
function step(t){if(document.body.classList.contains('frozen')){el.textContent=to;return;}
if(!t0)t0=t;var p=Math.min(1,(t-t0)/900);el.textContent=Math.round(from+(to-from)*(1-Math.pow(1-p,3)));if(p<1)requestAnimationFrame(step);}
setTimeout(function(){requestAnimationFrame(step);},wait);}
var secs=Array.prototype.slice.call(document.querySelectorAll('section'));
var pfill=document.getElementById('pfill');
var drawer=document.getElementById('drawer'),dlist=document.getElementById('dlist'),cur=0;
function setActive(i){cur=i;var total=secs.length||1;
if(pfill)pfill.style.width=((i+1)/total*100)+'%';
document.body.classList.toggle('last',i===total-1);
if(dlist){Array.prototype.forEach.call(dlist.children,function(b,j){b.classList.toggle('cur',j===i);});}}
var calm=window.matchMedia&&matchMedia('(prefers-reduced-motion: reduce)').matches;
// 原生触感（App 注入 DzHaptic）；网页单独打开时没有就算了
function buzz(){try{if(window.DzHaptic)DzHaptic.tick();}catch(e){}}
function confetti(sec){
  if(calm||document.body.classList.contains('frozen'))return;
  var st=getComputedStyle(sec),a=st.getPropertyValue('--a').trim()||'#FDE68A';
  var pz=sec.querySelector('.pz'),c1=pz?getComputedStyle(pz).getPropertyValue('--c1').trim():a,c2=pz?getComputedStyle(pz).getPropertyValue('--c2').trim():'#fff';
  var cols=[a,c1,c2,'#ffffff','#FDE68A'],box=document.createElement('div');box.className='cf';
  for(var k=0;k<42;k++){var p=document.createElement('i');
    p.style.background=cols[k%cols.length];
    p.style.setProperty('--dx',Math.round((Math.random()-.5)*380)+'px');
    p.style.setProperty('--dy',-Math.round(160+Math.random()*280)+'px');
    p.style.setProperty('--r',Math.round(Math.random()*720-360)+'deg');
    p.style.animationDelay=(Math.random()*.15).toFixed(2)+'s';box.appendChild(p);}
  sec.appendChild(box);setTimeout(function(){box.remove();},2800);}
// 大数字落定（或海报称号盖下来）的那一刻：震一下；高光页再撒彩带
function landing(s){
  if(calm)return;
  var rv=s.querySelector('.rv'),at=s.id==='poster-slide'?1300:(rv?(parseFloat(getComputedStyle(rv).getPropertyValue('--land'))||600):-1);
  if(at<0&&!s.dataset.celebrate)return;
  var gen=exportGen;
  // 导出期间（或导出过后）作废：不然导出完回到页面时，几秒前排下的震动和彩带会突然冒出来
  setTimeout(function(){if(gen!==exportGen||document.body.classList.contains('frozen'))return;buzz();if(s.dataset.celebrate)confetti(s);},Math.max(at,500));}
var exportGen=0,exportFrom=null;
var io=new IntersectionObserver(function(es){es.forEach(function(e){if(!e.isIntersecting)return;var s=e.target;
var i=secs.indexOf(s);if(i>=0)setActive(i);
if(s.classList.contains('on'))return;
s.classList.add('on');s.querySelectorAll('[data-count]').forEach(countUp);landing(s);});},{threshold:0.4});
// 开场序幕放完（或被跳过）才开始逐页入场，封面不在幕布后面白白播掉
var intro=document.getElementById('intro'),started=false;
function start(){if(started)return;started=true;secs.forEach(function(s){io.observe(s);});}
function endIntro(){if(!intro||intro.classList.contains('out')){start();return;}intro.classList.add('out');start();setTimeout(function(){intro.style.display='none';},1000);}
window.__skipIntro=endIntro;
if(!intro||calm||getComputedStyle(intro).display==='none'){start();}
else{intro.onclick=endIntro;
  setTimeout(function(){var n=intro.querySelector('[data-count]');if(n&&!document.body.classList.contains('frozen'))countUp(n);},1350);
  setTimeout(function(){buzz();},2050);
  setTimeout(endIntro,3300);}
secs.forEach(function(s,i){
if(dlist){var b=document.createElement('button');b.type='button';b.className='ditem';
var em=document.createElement('em');em.textContent=String(i+1);var sp=document.createElement('span');sp.textContent=s.dataset.toc||('第'+(i+1)+'页');b.appendChild(em);b.appendChild(sp);
b.onclick=function(){setDrawer(false);s.scrollIntoView({behavior:'smooth'});};
dlist.appendChild(b);}});
if(secs.length)setActive(0);
var dclose=document.getElementById('dclose');
var deck=document.getElementById('deck');
function setDrawer(open){
  if(!drawer||drawer.classList.contains('open')===open)return;
  if(open){
    drawer.classList.add('open');
    drawer.setAttribute('aria-hidden','false');
    var first=(dlist&&dlist.querySelector('button'))||dclose;
    if(first)first.focus();
  }
  if(deck)deck.toggleAttribute('inert',open);
  if(!open){
    drawer.classList.remove('open');
    drawer.setAttribute('aria-hidden','true');
  }
}
if(dclose&&drawer)dclose.onclick=function(){setDrawer(false);};
if(drawer)drawer.onclick=function(e){if(e.target===drawer)setDrawer(false);};
document.addEventListener('keydown',function(e){
  if(drawer&&drawer.classList.contains('open')){
    if(e.key==='Escape'){e.preventDefault();setDrawer(false);return;}
    if(e.key!=='Tab')return;
    var buttons=drawer.querySelectorAll('button:not([disabled])');
    if(!buttons.length)return;
    var first=buttons[0],last=buttons[buttons.length-1],active=document.activeElement;
    if(!drawer.contains(active)||(e.shiftKey?active===first:active===last)){
      e.preventDefault();
      (e.shiftKey?last:first).focus();
    }
    return;
  }
  function visibleIndex(){
    var best=cur,bestArea=-1,vh=window.innerHeight||1;
    for(var i=0;i<secs.length;i++){
      var r=secs[i].getBoundingClientRect();
      var area=Math.max(0,Math.min(r.bottom,vh)-Math.max(r.top,0));
      if(area>bestArea){bestArea=area;best=i;}
    }
    return best;
  }
  var isInteractive=e.target&&e.target.closest&&e.target.closest('button,a,input,textarea,select,[role="button"],[contenteditable]');
  var inDeck=deck&&e.target&&deck.contains(e.target);
  var idx=visibleIndex();
  var rect=secs[idx]?secs[idx].getBoundingClientRect():null;
  if(e.key==='ArrowDown'||e.key==='PageDown'||(e.key===' '&&!isInteractive)){
    if(rect&&rect.bottom>window.innerHeight+2){
      if(!inDeck&&deck){e.preventDefault();deck.scrollBy({top:e.key==='ArrowDown'?120:Math.max(120,Math.round(window.innerHeight*0.8)),behavior:'smooth'});}
      return;
    }
    if(idx<secs.length-1){e.preventDefault();secs[idx+1].scrollIntoView({behavior:'smooth'});}
  }else if(e.key==='ArrowUp'||e.key==='PageUp'){
    if(rect&&rect.top<-2){
      if(!inDeck&&deck){e.preventDefault();deck.scrollBy({top:-(e.key==='ArrowUp'?120:Math.max(120,Math.round(window.innerHeight*0.8))),behavior:'smooth'});}
      return;
    }
    if(idx>0){e.preventDefault();secs[idx-1].scrollIntoView({behavior:'smooth'});}
  }
});
window.__setShareMode=function(on){if(on)endIntro();document.body.classList.toggle('sharing',!!on);setDrawer(false);};
// 章节目录：原生顶栏的「目录」按钮打开（页面上不再常驻页码胶囊）
window.__openToc=function(){setDrawer(true);};
var tocbtn=document.getElementById('tocbtn');if(tocbtn)tocbtn.onclick=function(){setDrawer(true);};
// 长页面一屏装不下：导出时按屏分几张截。截图底部会压一条品牌条（[cover] 像素高），
// 所以每次往下滚的步长要扣掉它：交界处被品牌条盖住的那截，下一张从它开始，不会丢字
function partStep(cover){var vh=window.innerHeight||1;return Math.max(vh*0.5,vh-(+cover||0));}
// 第 i 页要截几张
window.__slideParts=function(i,cover){var s=secs[i];if(!s)return 0;var vh=window.innerHeight||1,over=s.scrollHeight-4-vh;
  return over<=0?1:1+Math.ceil(over/partStep(cover));};
// 定格第 i 页并滚到它的第 k 张（最后一张贴着页底）
window.__showSlidePart=function(i,k,cover){if(!window.__showSlide(i))return false;var s=secs[i],vh=window.innerHeight||1;
  if(k>0&&deck){var top=s.getBoundingClientRect().top+deck.scrollTop;deck.scrollTop=top+Math.min(k*partStep(cover),Math.max(0,s.scrollHeight-vh));}
  return true;};
// 一键导出：逐页截图前把第 i 页立即放到视口、数字直接到终值、动画定格到结束的样子
// 季节页一屏放不下（屏幕矮、安全区大）时，从最次要的开始藏，直到放下：时间线按 data-prio 从小往大（同级先藏靠后的，至少留一条），
// 再藏数据格。季节字、校园那件事、引文不动。导出截图用同一份页面，也就只截一张
function fitSlides(){var vh=window.innerHeight||1;
  document.querySelectorAll('section[data-fit]').forEach(function(s){
    s.querySelectorAll('[data-fitout]').forEach(function(e){e.style.display='';e.removeAttribute('data-fitout');});
    if(s.offsetHeight<=vh+2)return;
    var li=[].slice.call(s.querySelectorAll('.yr-ev li')).map(function(e,i){return {e:e,p:+(e.getAttribute('data-prio')||0),i:i};});
    li.sort(function(a,b){return a.p-b.p||b.i-a.i;});
    var q=li.slice(0,Math.max(0,li.length-1)).map(function(x){return x.e;});
    var f=s.querySelector('.tiles');if(f)q.push(f.closest('.r')||f);
    for(var i=0;i<q.length&&s.offsetHeight>vh+2;i++){q[i].style.display='none';q[i].setAttribute('data-fitout','1');}
  });}
fitSlides();window.addEventListener('load',fitSlides);
var fitTimer;window.addEventListener('resize',function(){clearTimeout(fitTimer);fitTimer=setTimeout(fitSlides,150);});
window.__slideCount=function(){return secs.length;};
window.__showSlide=function(i){var s=secs[i];if(!s)return false;
  endIntro();exportGen++;if(exportFrom===null)exportFrom=cur;document.body.classList.add('frozen');
  // #deck 设了平滑滚动，'auto' 也会滑过去；导出要立即到位
  s.scrollIntoView({behavior:'instant'});setActive(i);
  s.classList.add('on');s.querySelectorAll('[data-count]').forEach(function(el){el.textContent=el.dataset.count;});
  return true;};
// 导出完：解除定格，回到导出前看的那一页
window.__endExport=function(){var back=exportFrom;exportFrom=null;
  if(back!==null&&secs[back]){secs[back].scrollIntoView({behavior:'instant'});setActive(back);}
  document.body.classList.remove('frozen');};
// 分享打码：钱（¥ 数字）和「GPA 数字」在文字里出现的地方，加载时统一包成可打码的片段；大字 GPA 等已在生成时标好
(function(){var re=/(¥\s?\d[\d,]*(?:\.\d+)?)|(GPA\s*)(\d\.\d{2})/g,has=/¥\s?\d|GPA\s*\d\.\d{2}/;
  var w=document.createTreeWalker(document.getElementById('deck')||document.body,NodeFilter.SHOW_TEXT,null),nodes=[],n;
  // SVG 里的文字不能塞 HTML 的 span（会整段不显示）：图表里要打码的数字生成时已经标了 sens
  while((n=w.nextNode()))if(has.test(n.nodeValue)&&!(n.parentNode&&n.parentNode.closest&&n.parentNode.closest('svg')))nodes.push(n);
  nodes.forEach(function(t){re.lastIndex=0;var f=document.createDocumentFragment(),s=t.nodeValue,last=0,m;
    while((m=re.exec(s))){f.appendChild(document.createTextNode(s.slice(last,m.index)));
      if(m[1]){var a=document.createElement('span');a.className='sens';a.textContent=m[1];f.appendChild(a);}
      else{f.appendChild(document.createTextNode(m[2]));var b=document.createElement('span');b.className='sens';b.textContent=m[3];f.appendChild(b);}
      last=re.lastIndex;}
    f.appendChild(document.createTextNode(s.slice(last)));t.parentNode.replaceChild(f,t);});})();
window.__setPrivate=function(on){document.body.classList.toggle('private',!!on);};
window.__scrollToPoster=function(){var p=document.getElementById('poster-slide');if(p){p.scrollIntoView({behavior:'smooth'});return true;}return false;};
"""

/** 体测没过：等级写着「不及格」「不合格」。 */
internal fun fitnessFailed(summary: String): Boolean = "不及格" in summary || "不合格" in summary

/** 大类分流：原专业是大类、试验班这类还没定专业的名字。 */
internal fun MajorChange.isDiversion(): Boolean =
    from.endsWith("类") || "大类" in from || "试验班" in from || "实验班" in from
