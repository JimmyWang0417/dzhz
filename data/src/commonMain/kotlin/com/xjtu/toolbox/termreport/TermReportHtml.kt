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
internal fun TermReport.compareNote(label: String, now: Number, before: Number, unit: String): String? {
    val p = previous ?: return null
    val a = now.toDouble() / term.weeks.coerceAtLeast(1)
    val b = p.perWeek(before)
    if (b <= 0.0 || a <= 0.0) return null
    fun fmt(v: Double) = if (unit == "元") "¥%.0f".format(v) else if (v >= 10) "%.0f $unit".format(v) else "%.1f $unit".format(v)
    val ratio = a / b - 1
    return when {
        kotlin.math.abs(ratio) < 0.05 -> "${label}和 ${p.name}差不多（每周 ${fmt(a)}）"
        ratio > 0 -> "${label}比 ${p.name}多 ${(ratio * 100).toInt()}%（${fmt(b)} → ${fmt(a)}）"
        else -> "${label}比 ${p.name}少 ${(-ratio * 100).toInt()}%（${fmt(b)} → ${fmt(a)}）"
    }
}

/** [logoDataUri]：应用图标（`data:image/png;base64,…`），放在海报二维码中间；平台给不了就传 null。 */
fun TermReport.toHtml(topInsetPx: Int = 84, bottomInsetPx: Int = 52, logoDataUri: String? = null): String {
    val title = mainTitle()
    val weeks = term.weeks.coerceAtLeast(1)
    val slides = buildList {
        // 封面：砍掉凑数换算格与目录长串，保留纯粹的开篇仪式感
        add(slide("封面", "#131736", "#262056", "#A5B4FC", Hero.CALENDAR) {
            lead("calendar", termName)
            body("这学期一共")
            count(days.toLong(), 80, suf = "天")
            small("${start.year} 年 ${start.md()} — ${if (end.year != start.year) "${end.year} 年 " else ""}${end.md()} · 共 $weeks 教学周")
            quote("辛苦了，来看看这学期的你")
        })

        if (daily.count { it > 0 } >= 7) add(slide("学期日历", "#101B33", "#1E3563", "#93C5FD", null) {
            lead("calendar", "你的学期日历")
            val active = daily.count { it > 0 }
            count(active.toLong(), 64, suf = "天有动静")
            heatmap(daily, start.dayOfWeek.ordinal)
            small("综合考勤、考试、图书馆、交作业、消费与盒子使用，颜色越深那天越忙")
            val byWeek = daily.withIndex().groupBy { (i, _) -> (i + start.dayOfWeek.ordinal) / 7 }.mapValues { (_, l) -> l.sumOf { it.value } }
            byWeek.maxByOrNull { it.value }?.let { (w, _) ->
                note("flame", "第 ${w + 1} 周最忙，" + "那一周的事一件接一件")
            }
            var run = 0; var longest = 0
            daily.forEach { if (it > 0) longest = maxOf(longest, ++run) else run = 0 }
            if (longest >= 7) note("bolt", "最长连着 $longest 天没停过")
        })

        major?.let { m ->
            add(slide("转专业", "#152042", "#283875", "#C7D2FE", Hero.PLANE) {
                lead("plane", "这学期，你换了专业")
                big(m.to, 40)
                body("从「${m.from}」来到了「${m.to}」" +
                    if (m.toDept.isNotBlank() && m.toDept != m.fromDept) "，也成了${m.toDept}的一员" else "")
                quote("转专业这一路不容易，恭喜你走到了想去的地方")
            })
        }

        courses?.let { c ->
            add(slide("课表", "#0D253A", "#164859", "#7DD3FC", Hero.BOOK) {
                lead("book", "这学期你上了")
                count(c.courses.toLong(), 64, suf = "门课")
                fact("总节数", "${c.totalSections} 节 · ${Equivalents.classHours(c.totalSections)}h", "list")
                fact("早八", "${c.earlyClasses} 次（周均 ${"%.1f".format(c.earlyClasses.toFloat() / weeks)}）", "sunrise")
                val weekend = c.perWeekday.drop(5).sum()
                val shownDays = if (weekend > 0) c.perWeekday else c.perWeekday.take(5)
                val max = (shownDays.maxOrNull() ?: 0).coerceAtLeast(1)
                vbars(shownDays.mapIndexed { i, n -> weekdayName(i).drop(1) to n.toFloat() / max })
                val busy = c.perWeekday.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }
                busy?.let {
                    note("bolt", "${weekdayName(it.index)}是你最满的一天" +
                        "，周均 ${"%.1f".format(it.value.toFloat() / weeks)} 节")
                }
                when {
                    c.busiestDay.second >= 8 -> note("flame", "单日最多 ${c.busiestDay.second} 节，从早到晚连轴转")
                    weekend > 0 -> note("alarm", "周末也上了 $weekend 节，辛苦了")
                }
                previous?.sections?.let { compareNote("每周课时", c.totalSections, it, "节")?.let { t -> note("chart", t) } }
                quote(when {
                    c.earlyClasses >= 40 -> "早八 ${c.earlyClasses} 次。每一个早起的清晨都算数"
                    c.earlyClasses > 0 -> "其中早八 ${c.earlyClasses} 次，辛苦了"
                    else -> "这学期一个早八都没有，可以多睡一会儿"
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
                if (c.customEvents > 0) note("sparkle", "自己还排了 ${c.customEvents} 条日程，时间管理有一套")
                c.topBuilding?.let { (b, _) -> quote("${b}，是这学期你走得最多的地方") }
            })
        }

        attendance?.let { a ->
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
                    a.late == 0 && a.absent == 0 -> "一次迟到、缺勤都没有，每一节都在"
                    a.rate >= 0.95f -> "几乎每节课都在"
                    a.rate >= 0.8f -> "大多数课都在，下学期可以再稳一点"
                    else -> "下学期先把最重要的几门课上满，节奏会越来越顺"
                })
            })
        }

        grades?.let { g ->
            add(slide("成绩", "#1D1433", "#431D52", "#F9A8D4", Hero.TROPHY) {
                lead("trophy", "这学期的 GPA")
                celebrate = g.gpa >= 3.8 || (g.history.size >= 2 && g.history.maxOf { it.second } <= g.gpa)
                big("%.2f".format(g.gpa), 76, sens = true)
                fact("课程", "${g.count} 门", "book")
                fact("学分", "%.1f".format(g.credits), "star")
                fact("均分", "%.1f".format(g.average), "chart", sens = true)
                g.best?.let { fact("最高分", scoreLabel(it), "trophy") }
                stacked(g.bands)
                when {
                    g.failed > 0 -> note("heart", "有 ${g.failed} 门暂时没过，补考和重修都还来得及")
                    g.top95 > 0 -> note("sparkle", "${g.top95} 门 95 分或 A+ 以上${g.best?.let { "，最高来自「${it.courseName}」" }.orEmpty()}")
                    g.best != null -> note("medal", "最高分来自「${g.best.courseName}」")
                }
                quote(gpaDelta = g.previousGpa != null, t = g.previousGpa?.let { p ->
                    val d = g.gpa - p
                    when {
                        d >= 0.3 -> "比上学期高了 %.2f，这学期的努力看得见".format(d)
                        d > 0.005 -> "比上学期高了 %.2f，在一点点变好".format(d)
                        d < -0.005 -> "比上学期低了 %.2f，起伏是常事，下学期再找回来".format(-d)
                        else -> "和上学期差不多，状态很稳"
                    }
                } ?: when {
                    g.gpa >= 3.8 -> "这份成绩单，值得为自己高兴一下"
                    g.gpa >= 3.3 -> "扎实的一学期"
                    else -> "这只是一个学期，后面还长，下学期挑几门重点用力"
                })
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
                        g.history.map { "%.2f".format(it.second) }, sens = true)
                    val rank = g.history.sortedByDescending { it.second }.indexOfFirst { it.second == g.gpa } + 1
                    note(if (rank == 1) "medal" else "chart", when {
                        rank == 1 -> "这是你 ${g.history.size} 个学期里 GPA 最高的一次"
                        rank > 0 -> "在你的 ${g.history.size} 个学期里排第 $rank"
                        else -> "一共记录了 ${g.history.size} 个学期"
                    })
                } else {
                    g.heaviest?.let { h ->
                        val credits = if (h.coursePoint % 1.0 == 0.0) h.coursePoint.toInt().toString() else "%.1f".format(h.coursePoint)
                        note("star", "学分最重的是「${h.courseName}」（$credits 学分），拿了 ${scoreLabel(h)}")
                    }
                }
                quote("这几行数字，是你一门一门考出来的")
            })
        }

        study?.let { s -> add(studySlide(s)) }

        todos?.let { t ->
            add(slide("待办", "#0F241F", "#1B4539", "#6EE7B7", Hero.CLIPBOARD) {
                lead("list", "这学期你给自己定了")
                ring(t.rate, "${(t.rate * 100).toInt()}%", "共 ${t.created} 件 · 已完成 ${t.done} 件")
                if (t.monthly.size >= 2) {
                    val max = t.monthly.maxOf { it.second }.coerceAtLeast(1)
                    vbars(t.monthly.map { (m, n) -> monthName(m) to n.toFloat() / max }, t.monthly.map { it.second.toString() })
                    t.monthly.maxByOrNull { it.second }?.let { (m, n) ->
                        note("flame", "${monthName(m)}最忙，记了 $n 件" + "，那个月事情真多")
                    }
                }
                when {
                    t.byAgent > 0 -> note("chat", "其中 ${t.byAgent} 件是让小岱帮你记的")
                    t.overdue > 0 -> note("clock", "还有 ${t.overdue} 件过了截止没勾掉，可能早做完只是忘了点")
                }
                quote(when {
                    t.rate >= 0.85f -> "定下的事，几乎都做到了"
                    t.rate >= 0.5f -> "一大半都完成了"
                    else -> "想做的事比时间多，下学期挑几件最要紧的先做"
                })
            })
        }

        library?.let { l -> add(librarySlide(l)) }

        card?.let { c ->
            // 去掉臃肿的双图表叠加与凑数换算，保留消费分布 + 关键极值
            add(slide("校园卡", "#1F1713", "#3D281A", "#FCD34D", Hero.WALLET) {
                lead("wallet", "校园卡一共花了")
                count(c.spend.toLong(), 68, pre = "¥", sens = true)
                if (c.isPartial) {
                    small("注：本机仅缓存了 ${c.from.md()} 之后的流水，以下统计基于该时段")
                }
                fact("刷卡天数", "${c.activeDays} 天", "calendar")
                if (c.activeDays > 0) fact("日均", "¥%.1f".format(c.spend / c.activeDays), "coin")
                val maxCat = c.categories.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
                c.categories.take(3).forEach { (name, v) -> hbar(name, "¥%.0f".format(v), (v / maxCat).toFloat()) }
                c.monthly.maxByOrNull { it.second }?.let { (m, v) ->
                    note("flame", "${monthName(m)}花得最多（¥%.0f）".format(v) +
                        (c.topWeekday?.let { (d, _) -> "，${weekdayName(d)}最舍得花钱" } ?: ""))
                }
                c.priciest?.let { note("coin", "单笔最大：${it.stamp()} 在${it.displayMerchant}，¥%.0f".format(-it.amount)) }
                if (!c.isPartial) previous?.spend?.let { compareNote("每周花销", c.spend, it, "元")?.let { t -> note("chart", t) } }
                quote(when {
                    c.spend / c.activeDays.coerceAtLeast(1) <= 25 -> "花得有分寸，日子过得有条理"
                    else -> "该花的都花了，没亏待自己"
                })
            })

            c.meal?.let { m ->
                add(slide("吃饭", "#22131A", "#4A1E2B", "#FDA4AF", Hero.BOWL) {
                    lead("bowl", "这学期你在食堂吃了")
                    count(m.meals.toLong(), 70, suf = "顿")
                    small("平均一顿 ¥%.1f · 餐饮占支出的 %d%%".format(m.avgMeal, (m.mealShare * 100).toInt()))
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
                    if (!c.isPartial) previous?.meals?.let { compareNote("每周吃饭", m.meals, it, "顿")?.let { t -> note("chart", t) } }
                    quote(when {
                        m.lateNights >= 15 -> "夜里饿了也吃上了热的，记得早点休息"
                        m.breakfastDays >= 40 -> "早饭很少落下，上午的课更有精神"
                        m.avgMeal > 0 && m.avgMeal <= 11 -> "吃得实惠，也吃得饱"
                        else -> "三餐都有着落，这学期没亏待自己"
                    })
                })
            }
        }

        if (insights.size >= 2) {
            add(slide("交叉发现", "#121C3D", "#26366B", "#93C5FD", null) {
                lead("sparkle", "数据里的隐藏关联")
                big("把几张表叠在一起看", 30)
                insights.take(3).forEach { ins ->
                    raw("<div class=\"icard\"><div class=\"ic-h\">${icon(ins.icon)}<span>${esc(ins.title)}</span></div><div class=\"ic-b\">${esc(ins.detail)}</div></div>")
                }
                quote("单独看都很平常，连在一起，就是你这学期的节奏")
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
            fitness?.let { fit ->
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
            quote("零零碎碎的小事，也是这学期的一部分")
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

        if (!merged) fitness?.let { fit ->
            add(slide("体测", "#0F2924", "#1A4D42", "#6EE7B7", null) {
                lead("run", "本学年体测")
                big(fit.substringBefore(" · "), 52)
                val detail = fit.substringAfter(" · ", "")
                if (detail.isNotBlank()) body(detail)
                quote(when {
                    "优秀" in fit -> "体测优秀，身体是最好的底子"
                    "良好" in fit -> "体测良好，保持运动的习惯"
                    else -> "平时抽空去操场走走跑跑，下学年会更轻松"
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
                    g.minutes >= 600 -> "学累了，玩一会儿也很好"
                    else -> "偶尔玩两把，刚刚好"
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
                    hours(a.hourly, "$h 点" + "，是你最常找它的时候")
                }
                if (a.topTools.isNotEmpty()) {
                    note("sparkle", "最常让它帮忙：" + a.topTools.take(3).joinToString("、") { "${it.first}（${it.second} 次）" })
                }
                quote("下学期也请多多关照" +
                    (a.peakHour?.takeIf { it >= 23 || it < 4 }?.let { "，也记得早点睡呀" } ?: ""))
            })
        }

        usage?.let { u ->
            add(slide("岱宗盒子", "#1B1536", "#392866", "#C4B5FD", Hero.PHONE) {
                lead("phone", "这学期你打开岱宗盒子")
                count(u.launches, 66, suf = "次")
                val useFacts = buildList {
                    add(Triple("用到它", "${u.days} 天", "calendar"))
                    if (u.days > 0) add(Triple("日均打开", "${"%.1f".format(u.launches.toFloat() / u.days)} 次", "phone"))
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
                if (u.lateLaunches > 0) note("moon", "凌晨还打开了 ${u.lateLaunches} 次，记得早点睡")
            })
        }

        persona()?.let { p ->
            add(slide("这学期的你", "#161430", "#352669", "#FBCFE8", null) {
                lead("sparkle", "这学期的你，在这几项上是这样的")
                radar(p.axes)
                quote(p.desc)
                val growthAxes = setOf("学业", "出勤", "自律", "自习", "干饭")
                p.axes.filter { it.first in growthAxes }.minByOrNull { it.second }?.takeIf { it.second < 0.5f }?.let { (axis, _) ->
                    note("bulb", "「$axis」是还没点满的一格，" + "下学期可以多给它一点时间")
                }
            })
        }

        add(slide("写给下学期", "#0D2930", "#1A5752", "#99F6E4", Hero.PLANE) {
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
            quote("假期好好休息，下学期见")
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
                append("<div class=\"pz-foot\"><div><b>岱宗盒子</b><span>学期总结 · ${esc(term.code)}</span></div>")
                append("<div class=\"pz-qr\">${posterQrSvg(logoDataUri)}<span>$SITE</span></div></div>")
                append("</div></div>")
            })
        })

        project?.let { add(projectSlide(it)) }
    }
    val safeCss = ":root{--safe-top:${topInsetPx.coerceAtLeast(64)}px;--safe-bottom:${bottomInsetPx.coerceAtLeast(44)}px}"
    return """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>${esc(termName)} · 学期总结</title><style>$safeCss$CSS</style></head>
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
private fun TermReport.projectSlide(p: ProjectStory): String = slide("关于岱宗盒子", "#0D172E", "#241B4B", "#FDE68A", null) {
    val born = p.bornDate
    fun day(s: String) = LocalDate.parse(s)
    lead("sparkle", "尾页致谢 · 岱宗盒子")
    big("${born.year} 年 ${born.md()}", 34)
    body(buildString {
        // 2026-02-18 是农历正月初二
        if (born == LocalDate(2026, 2, 18)) append("大年初二，")
        append("晚上 ${p.born.drop(11)}，第一次提交写着：「${p.firstCommit.substringAfter(": ")}」")
    })
    installedOn?.takeIf { it >= born }?.let { d ->
        val then = p.releases.lastOrNull { day(it.d) <= d }
        val after = p.releases.count { day(it.d) > d }
        note("heart", "你和它的这一段从 ${d.year} 年 ${d.md()}开始" + (then?.let { "，那时它还是 v${it.v}" } ?: "") +
            if (after > 0) "，之后又更新了 $after 个版本。" else "。")
    }
    if (p.stars.isNotEmpty()) {
        val dates = p.stars.map(::day)
        val marks = (listOf(1, 100, 500).filter { it < dates.size } + dates.size).distinct()
        starCurve(dates, born, maxOf(day(p.date), dates.last()), marks)
        val inTerm = dates.count { it in start..end }
        note("star", "现在一共 ${dates.size} 颗星" + if (inTerm > 0) "，其中 $inTerm 颗是这学期点的。" else "。")
    }
    note("user", "截至 ${day(p.date).md()}，${p.people} 位同学在 GitHub 上写过代码、提过问题或参与过讨论，" +
        "一共 ${p.commits} 次提交，${p.lateCommits} 次在凌晨。")
    small("岱宗盒子按 GPL-3.0 开源，不收费。想改代码可以提 PR；遇到问题，在 GitHub 或群里说一声就行。")
    link(REPO_URL, "☆ 在 GitHub 点个 Star")
}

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
    if (l.leaves > 0) note("coffee", "中途离开过 ${l.leaves} 次")
    small("注：仅统计在这台手机上通过盒子保存过的预约记录")
}

/** 作业、学辅资料、空闲教室、考试，凑成一页。 */
private fun studySlide(s: StudyStats): String = slide("作业与考试", "#131F36", "#253D66", "#A5F3FC", null) {
    lead("doc", "作业、资料与考试")
    val stFacts = buildList {
        if (s.submitted > 0) add(Triple("思源交作业", "${s.submitted} 份", "doc"))
        if (s.exams > 0) add(Triple("考试", "${s.exams} 场", "calendar"))
        if (s.zyxfPreviews + s.zyxfDownloads > 0) add(Triple("学辅资料", "${s.zyxfPreviews + s.zyxfDownloads} 次", "book"))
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
    if (s.submitted + s.zyxfPreviews + s.zyxfDownloads + s.roomQueries > 0) {
        small("注：作业、学辅与空教室统计基于本机盒子内的使用记录")
    }
}

/**
 * 开场序幕：黑屏上逐字打出学期名，四散的光点向中心汇聚，「N 天」从光里亮出来，然后整幕放大淡出露出封面。
 * 约 3 秒，轻点跳过；App 记着看过的学期，第二次打开时给 body 加 `nointro` 直接进封面。
 */
/** [countFrom]：数字从几开始滚（年份从 0 滚会闪过「1912」这种不相干的年份）。 */
internal fun introHtml(termName: String, days: Int, unit: String = "天", sub: String = "这学期，辛苦了", countFrom: Int = 0): String = buildString {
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
            // 数字落定那一下，从它身后扩散一圈光环
            sb.append("<div class=\"r rv\" style=\"transition-delay:${n * 75}ms;--land:${n * 75 + 650}ms\"><i class=\"burst\"></i>").append(html).append("</div>")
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
        raw("<div class=\"quote\">${if (gpaDelta) sensDecimals(esc(t)) else sensHtml(t)}</div>")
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
            append("M0 %.1f".format(h))
            dates.forEachIndexed { i, d -> append(" L%.1f %.1f L%.1f %.1f".format(x(d), y(i), x(d), y(i + 1))) }
            append(" L%.1f %.1f".format(w, y(dates.size)))
        }
        val dots = marks.filter { it in 1..dates.size }.joinToString("") { n ->
            val cx = x(dates[n - 1]); val cy = y(n)
            "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\" class=\"mk\"/><text x=\"%.1f\" y=\"%.1f\" text-anchor=\"%s\">$n</text>".format(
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
            val a = Math.toRadians(h / 24.0 * 360 - 90)
            return cx + rr * Math.cos(a) to cy + rr * Math.sin(a)
        }
        val span = ((to - from) % 24 + 24) % 24
        val (x1, y1) = pt(from)
        val (x2, y2) = pt(from + span)
        val large = if (span > 12) 1 else 0
        val ticks = (0 until 24).joinToString("") { h ->
            val (ax, ay) = pt(h.toFloat(), r + 10)
            val (bx, by) = pt(h.toFloat(), r + if (h % 6 == 0) 15 else 12)
            "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" class=\"tick${if (h % 6 == 0) " major" else ""}\"/>".format(ax, ay, bx, by)
        }
        val nums = listOf(0, 6, 12, 18).joinToString("") { h ->
            val (x, y) = pt(h.toFloat(), r - 14)
            "<text x=\"%.1f\" y=\"%.1f\">$h</text>".format(x, y + 4)
        }
        val dot = { x: Double, y: Double, cls: String -> "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"5.5\" class=\"$cls\"/>".format(x, y) }
        raw(
            "<div class=\"clockrow\"><svg class=\"clock\" viewBox=\"0 0 140 140\"><circle cx=\"70\" cy=\"70\" r=\"52\" class=\"face\"/>$ticks$nums" +
                "<path pathLength=\"100\" class=\"arc\" d=\"M%.1f %.1fA52 52 0 $large 1 %.1f %.1f\"/>".format(x1, y1, x2, y2) +
                dot(x1, y1, "d1") + (if (toLabel.isNotEmpty()) dot(x2, y2, "d2") else "") +
                "</svg><div><div class=\"ctime\">${esc(fromLabel)}${if (toLabel.isNotEmpty()) "<span> → </span>${esc(toLabel)}" else ""}</div>" +
                "<div class=\"small\">${esc(caption)}</div></div></div>",
        )
    }

    /** 雷达图：各维度 0–1。 */
    fun radar(axes: List<Pair<String, Float>>) {
        val cx = 130.0; val cy = 112.0; val r = 76.0
        fun pt(i: Int, v: Double): Pair<Double, Double> {
            val a = Math.PI * 2 * i / axes.size - Math.PI / 2
            return cx + r * v * Math.cos(a) to cy + r * v * Math.sin(a)
        }
        fun poly(v: (Int) -> Double) = axes.indices.joinToString(" ") { i -> pt(i, v(i)).let { (x, y) -> "%.1f,%.1f".format(x, y) } }
        val grid = listOf(0.33, 0.66, 1.0).joinToString("") { s -> "<polygon class=\"grid\" points=\"${poly { s }}\"/>" }
        val spokes = axes.indices.joinToString("") { i -> pt(i, 1.0).let { (x, y) -> "<line class=\"grid\" x1=\"$cx\" y1=\"$cy\" x2=\"%.1f\" y2=\"%.1f\"/>".format(x, y) } }
        val labels = axes.withIndex().joinToString("") { (i, a) ->
            val (x, y) = pt(i, 1.22)
            "<text x=\"%.1f\" y=\"%.1f\">${esc(a.first)}</text>".format(x, y + 4)
        }
        val dots = axes.withIndex().joinToString("") { (i, a) ->
            pt(i, a.second.toDouble()).let { (x, y) -> "<circle class=\"pt\" cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\"/>".format(x, y) }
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
    build: SlideBuilder.() -> Unit,
): String {
    val builder = SlideBuilder().apply { build() }
    val art = hero?.takeIf { builder.items <= 8 }
    val content = builder.apply { flush() }.sb
    val idAttr = id?.let { " id=\"${esc(it)}\"" }.orEmpty() + if (builder.celebrate) " data-celebrate=\"1\"" else ""
    return "<section$idAttr data-toc=\"${esc(toc)}\" style=\"background:linear-gradient(165deg,$from,$to);--a:$accent\">" +
        "<div class=\"bg\"><b class=\"glow g1\"></b><b class=\"glow g2\"></b></div>" +
        "<div class=\"wrap\">${art?.let { "<div class=\"r hero\">${it.svg}</div>" }.orEmpty()}$content</div></section>"
}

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
        val ang = Math.PI / 5 * i - Math.PI / 2
        "%.1f %.1f".format(cx + rad * Math.cos(ang), cy + rad * Math.sin(ang))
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
.quote{margin:14px 0 4px;padding:11px 15px;border-radius:12px;background:rgba(255,255,255,.06);border-left:3px solid var(--a);font-size:14.5px;line-height:1.6;color:rgba(255,255,255,.92)}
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
.cta{display:inline-block;padding:11px 24px;line-height:1.3;border-radius:999px;background:var(--a);color:#141126;font-weight:700;font-size:14.5px;text-decoration:none;box-shadow:0 8px 24px rgba(0,0,0,.22)}
.heatlg b.l0{background:rgba(255,255,255,.07)}.heatlg b.l1{opacity:.28}.heatlg b.l2{opacity:.52}.heatlg b.l3{opacity:.78}.heatlg b.l4{background:#fff}
@media (max-height:840px){
.art{width:116px;height:87px}.hero{margin:0 0 4px}
.tiles{gap:8px;margin:9px 0}.tile{padding:9px 11px}
.vbars{height:104px;margin:10px 0 6px}section.on .vbars .bar{height:calc(var(--v) * 68px)}
.hbar{margin:7px 0}.sec{margin:10px 0 3px}.quote{margin:10px 0 4px;padding:9px 13px}
}
@media (max-height:720px){
section{padding-top:max(env(safe-area-inset-top),var(--safe-top,48px));padding-bottom:max(env(safe-area-inset-bottom),var(--safe-bottom,28px))}
.art{width:100px;height:75px}.hero{margin:0}
.tiles{gap:7px;margin:7px 0}.tile{padding:8px 10px;gap:8px}
.quote{margin:8px 0 4px;padding:8px 12px;font-size:13.5px}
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
