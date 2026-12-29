// l10n-ignore-file — 生成中文手账文档的 HTML 模板，正文与历史手账使用相同语言。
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
