package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeatherStore
import com.xjtu.toolbox.weather.WeatherReading
import com.xjtu.toolbox.weather.isRain
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlin.math.abs
import kotlin.random.Random

/**
 * 首页闲话。全部本地短句，不调模型。
 *
 * 字数卡死在 [MAX_CHARS]，气泡禁止省略号——闲话被裁成「早八是一种…」就没了。
 */
data class ChatterLine(
    val id: String,
    val text: String,
    val hours: Set<Int>? = null,
    val months: Set<Int>? = null,
    val weekdays: Set<DayOfWeek>? = null,
    val weight: Double = 1.0,
    /** 生日祝福句才有：祝的是哪一次生日（那一年的那一天），展示后按它记「已祝福」。 */
    val birthdayOf: LocalDate? = null,
    /** 只说一次的句子（初次见面、安装周年、隔了很久再打开）才有：展示后按它记下，不再说。 */
    val once: String? = null,
)

/**
 * 闲话用得上的几件真事，由 [ChatterFactsLoader.load] 从本地缓存读出来（不联网、不读数据库）。
 * 读不到就是 null / 空，对应的情景句自然落选。
 *
 * 为什么要它：静态句子对谁都一样，「今天有点难吧」对着一个状态很好的人说就是错位。
 * 关心要落在真事上——今天有体育课、下午连上四节、明天放假——才不像模板。
 */
data class ChatterFacts(
    /** 今天的课，按节次排好。 */
    val today: List<Slot> = emptyList(),
    /** 明天第一节课的节次；明天没课为 null。 */
    val tomorrowFirstSection: Int? = null,
    /** 今天是法定假日时的节日名。 */
    val todayHoliday: String? = null,
    /** 最近一个还没到的法定假日：名字和还有几天（1 = 明天）。只看两周内。 */
    val nextHoliday: Pair<String, Int>? = null,
    /** 档案上的生日（公历，和年度报告同一来源）。读不到为 null。 */
    val birthday: LocalDate? = null,
    /** 生日对应的星座（「天蝎座」）。 */
    val zodiac: String? = null,
    /** 在读到第几年、学制几年；算不出为 null。 */
    val stage: Stage? = null,
    /** 入学日期，算「来交大一百天」「入学一周年」。 */
    val enrolledOn: LocalDate? = null,
    /** 已经祝福过的那一次生日（按账号落盘，见 [ChatterPool.onBirthdayShown]）；和本次生日相同就不再祝。 */
    val birthdayWished: LocalDate? = null,
    /** 本学期日期认得出的考试。 */
    val exams: List<Exam> = emptyList(),
    /** 还有日期认不出（多半是还没排）的考试：这时不说「全结束了」。 */
    val undatedExams: Boolean = false,
    /** 本学期最后三周（期末考试周）从哪天起；没有开学日期为 null。 */
    val termFinalFrom: LocalDate? = null,
    /** 今天是本学期第一个有课的日子时，今天第一节课的课名。 */
    val termFirstCourse: String? = null,
    /** 今天上的是本学期最后一次的课（本学期上过不止一次的）。 */
    val lastSessionToday: List<String> = emptyList(),
    /** 本周（周一到周日）有几天第一节就有课。 */
    val earlyEightsThisWeek: Int = 0,
    /** 本机装上岱宗盒子的日期。 */
    val installedOn: LocalDate? = null,
    /** 今天这次打开距上一次打开隔了几天（今天第一次回到前台时记下）；今天以前没有记录为 null。 */
    val daysSinceLastOpen: Int? = null,
    /** 还从没冒过闲话。 */
    val firstChatter: Boolean = false,
    /** 已经说过的只说一次的句子（[ChatterLine.once]）。 */
    val onceShown: Set<String> = emptySet(),
) {
    data class Slot(val name: String, val startSection: Int, val endSection: Int)

    /** [start]、[end] 解析不出为 null；没写结束时刻的考试当天不算考完。 */
    data class Exam(val name: String, val date: LocalDate, val start: LocalTime?, val end: LocalTime?, val place: String)

    /** [year] 从 1 起；[graduate] 是研究生。 */
    data class Stage(val year: Int, val total: Int, val graduate: Boolean)
}

object ChatterPool {

    const val MAX_CHARS = 14

    private fun ints(vararg ranges: IntRange): Set<Int> = buildSet { ranges.forEach { addAll(it) } }

    val lines: List<ChatterLine> = listOf(
        // 深夜
        ChatterLine("late_awake", "这个点还没睡啊", hours = ints(0..4)),
        ChatterLine("late_hate", "明天的你会恨现在", hours = ints(0..4)),
        ChatterLine("late_light", "宿舍灯还亮着", hours = ints(0..4)),
        ChatterLine("late_roll", "这个点还在卷啊", hours = ints(0..4)),
        ChatterLine("late_dawn", "别刷到天亮了", hours = ints(1..5)),
        ChatterLine("late_breakfast", "别把早饭睡过去", hours = ints(4..6)),
        // 早
        ChatterLine("am_ba", "早八是一种人格", hours = ints(6..8)),
        ChatterLine("am_soy", "食堂豆浆见", hours = ints(6..8)),
        ChatterLine("am_quilt", "别在被窝里看课表", hours = ints(6..8)),
        ChatterLine("am_bao", "豆浆配包子走起", hours = ints(6..9)),
        ChatterLine("am_pk", "彭康路梧桐在等", hours = ints(7..9)),
        ChatterLine("am_third", "第三节才是真困", hours = ints(9..11)),
        ChatterLine("am_pick", "去康桥还是梧桐", hours = ints(7..10)),
        // 午饭
        ChatterLine("noon_kq", "康桥队伍排到哪了", hours = ints(11..13)),
        ChatterLine("noon_milk", "饭点别只喝奶茶", hours = ints(11..13)),
        ChatterLine("noon_full", "康桥一层人满了", hours = ints(11..13)),
        ChatterLine("noon_lp", "凉皮夹馍先顶上", hours = ints(11..13)),
        ChatterLine("noon_hm", "和鸣苑午饭见", hours = ints(11..13)),
        ChatterLine("noon_hf", "惠风苑民族餐走起", hours = ints(11..13)),
        // 下午
        ChatterLine("pm_room", "空教室才是归宿", hours = ints(13..17)),
        ChatterLine("pm_walk", "站起来走两步", hours = ints(14..18)),
        ChatterLine("pm_exp", "实验课别摸鱼", hours = ints(13..18)),
        // 晚饭
        ChatterLine("eve_win", "晚饭窗口别犹豫", hours = ints(17..19)),
        ChatterLine("eve_card", "别把饭卡忘食堂", hours = ints(17..19)),
        ChatterLine("eve_wt2", "梧桐苑二楼见", hours = ints(17..19)),
        ChatterLine("eve_kq3", "康桥三楼有自助餐", hours = ints(17..19)),
        // 晚上
        ChatterLine("night_close", "图书馆该散了", hours = ints(22..23)),
        ChatterLine("night_ba", "明天的早八在盯你", hours = ints(22..23)),
        ChatterLine("night_bed", "别在床上改PPT", hours = ints(20..23)),
        ChatterLine("night_rpt", "报告还差一节", hours = ints(19..23)),
        // 四季（跨年/分段月份直接传多个区间，如 ints(11..12, 1..2)）
        ChatterLine("spr_fluff", "梧桐絮又开始下", months = ints(3..5)),
        ChatterLine("spr_pollen", "花粉战士集合", months = ints(4..5)),
        ChatterLine("sum_bath", "去洗个凉水澡！", months = ints(6..8)),
        ChatterLine("sum_junxun", "看看小登军训，嘿嘿", months = ints(8..9)),
        ChatterLine("sum_shade", "新港没有树荫啊", months = ints(6..8)),
        ChatterLine("aut_leaf", "期待金色梧桐节呀！", months = ints(10..11)),
        ChatterLine("aut_gold", "彭康路在铺金", months = ints(10..11)),
        ChatterLine("aut_pick", "去捡两片梧桐叶", months = ints(10..11)),
        // 春见樱花节：兴庆、雁塔，大约三月底到四月初（创新港没有樱花）
        ChatterLine("sakura_fest", "春见樱花节来了", months = ints(3..4)),
        ChatterLine("sakura_xq", "兴庆樱花开了没", months = ints(3..4)),
        ChatterLine("sakura_shot", "别只拍照，看看花", months = ints(3..4)),
        // 选课：学期初主峰，期中还有一轮改课
        ChatterLine("pick_fight", "选课像打仗", months = ints(2..3, 8..9)),
        ChatterLine("pick_pe", "体育课秒没了", months = ints(2..3, 8..9)),
        ChatterLine("pick_slip", "志愿填报别手滑", months = ints(2..3, 8..9)),
        ChatterLine("pick_add", "补退选开始了", months = ints(2..3, 8..9)),
        ChatterLine("pick_mid", "期中改课别错过", months = ints(4..5, 10..11)),
        // 保研、考研的句子不放：只有高年级用得上，对大一大二说就是说错了人
        // 考试月：春夏小学期尾、秋冬学期尾
        ChatterLine("exam_qt", "考试月钱图爆了", months = ints(6..7, 12..12, 1..1)),
        // 小学期：盛夏还在上课，不是假期
        ChatterLine("short_not", "小学期不是假期", months = setOf(7)),
        ChatterLine("short_july", "七月还在上课啊", months = setOf(7)),
        ChatterLine("short_lab", "小学期实验更狠", months = setOf(7)),
        // 学年节点：对谁都成立的说法（「毕业照拍了吗」只对毕业生成立，不用）
        ChatterLine("term_grad", "又到毕业季了", months = setOf(6)),
        ChatterLine("term_new", "新学期，你好", months = setOf(3, 9)),
        // 寒假
        ChatterLine("vac_count", "寒假倒计时开始", months = setOf(1)),
        ChatterLine("vac_train", "车票抢到了没", months = setOf(1)),
        ChatterLine("vac_heat", "宿舍暖气还在供", months = ints(1..2)),
        ChatterLine("win_main", "主楼暖气开得太大", months = ints(12..12, 1..2)),
        ChatterLine("win_two", "主楼里外两重天", months = ints(12..12, 1..2)),
        // 周节奏
        ChatterLine("mon_ba", "周一的早八最真", hours = ints(6..10), weekdays = setOf(DayOfWeek.MONDAY)),
        ChatterLine("wed_home", "周三晚上想回家", hours = ints(18..22), weekdays = setOf(DayOfWeek.WEDNESDAY)),
        ChatterLine("fri_fake", "周五的课像假的", hours = ints(8..17), weekdays = setOf(DayOfWeek.FRIDAY)),
        ChatterLine("sat_qt", "周六还来钱图啊", hours = ints(9..18), weekdays = setOf(DayOfWeek.SATURDAY)),
        ChatterLine("sun_last", "周末最后一晚，慢慢过", hours = ints(18..23), weekdays = setOf(DayOfWeek.SUNDAY)),
        ChatterLine("wkd_table", "周末还翻课表啊", hours = ints(8..18), weekdays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)),
        // 本 App：偏冷门、意想不到的能力
        ChatterLine("app_alarm", "问我能帮设闹钟"),
        ChatterLine("app_cal", "考试能丢进日历"),
        ChatterLine("app_yp", "黄页能查校内电话"),
        ChatterLine("app_qr", "电脑登录可扫这儿"),
        ChatterLine("app_book", "教材能在这儿读"),
        ChatterLine("app_pin", "长按图标有捷径"),
        ChatterLine("app_share", "通知能直接分享"),
        ChatterLine("app_color", "主题色能跟壁纸"),
        ChatterLine("app_code", "场馆验证码我会认"),
        ChatterLine("app_pay", "付款码就在这儿", hours = ints(7..13, 17..19)),
        ChatterLine("app_teacher", "按方向能搜老师"),
        ChatterLine("app_ask", "搜索栏直接问我"),
        ChatterLine("app_replay", "回放能下到本地"),
        ChatterLine("app_acct", "多账号互不串号"),
        ChatterLine("app_face", "刷脸流水在这能查"),
        ChatterLine("app_open", "全校开课都能搜"),
        ChatterLine("app_fit", "体测成绩藏这儿"),
        ChatterLine("app_adv", "导员电话在「我的」页"),
        ChatterLine("app_zy", "仲英资料能下载"),
        ChatterLine("app_tap", "点我不是摆设哦"),
        ChatterLine("app_seat", "图书馆座位能在这看"),
        ChatterLine("app_order", "场馆订单能取消"),
        ChatterLine("app_night", "网页能开夜间模式"),
        ChatterLine("app_judge", "评教入口在学业里", months = ints(6..7, 12..12, 1..1)),
        ChatterLine("app_coupon", "加餐券别忘领", months = ints(1..2, 4..5, 9..10)),
        ChatterLine("app_widget", "课表能放到桌面"),
        ChatterLine("app_widget_card", "余额小组件放桌面"),
        ChatterLine("app_widget_notice", "通知能放桌面组件"),
        ChatterLine("app_add_event", "要加日程跟我说"),
        ChatterLine("app_balance", "查余额直接问我"),
        ChatterLine("app_where", "问我下节课在哪"),
        ChatterLine("app_spend", "钱花哪了看消费分析"),
        ChatterLine("app_transcript", "成绩单能一键申请"),
        ChatterLine("app_leave", "请假在考勤页里"),
        ChatterLine("app_webvpn", "不在校园网就用WebVPN"),
        ChatterLine("app_exampaper", "历年卷去学辅站找", months = ints(5..7, 11..12)),
        ChatterLine("app_fresh", "刚解放的教室最空"),
        // ── 闲聊：不推荐功能、不提醒事务，就是搭句话 ──
        //
        // 补这一批的原因：原有 190 条生活句里，吃饭 / 自习 / 期末考研保研占了绝大多数，
        // 全是"事务性"的——它更像个待办提醒器，不像个会闲着没事贫两句的室友。
        // 下面这些刻意不带任何行动号召，也不指向 App 的任何功能。
        //
        // 另外这批**大量带 hours 限定**是有意的：无条件句会永远躺在候选池里，
        // 把有时段的生活句挤掉（这正是宣传句之前实际占比 30% 的原因）。
        ChatterLine("mood_hi", "欸，你来了"),
        ChatterLine("mood_here", "我一直在这儿"),
        ChatterLine("mood_nothing", "没事，打个招呼"),
        ChatterLine("mood_poke", "别老戳我头"),
        ChatterLine("mood_again", "又是你啊"),
        ChatterLine("mood_quiet", "今天话有点少"),
        ChatterLine("mood_hmm", "在想事情？"),
        ChatterLine("mood_water2", "水杯是不是空了"),

        ChatterLine("chat_morning", "早，睡够了吗", hours = ints(6..9)),
        ChatterLine("chat_slow_am", "今早不用太拼", hours = ints(6..9)),
        ChatterLine("chat_facewash", "洗把脸清醒点", hours = ints(6..9)),
        ChatterLine("chat_sun", "今天太阳挺好的", hours = ints(8..16)),
        ChatterLine("chat_window", "往窗外看两秒", hours = ints(8..17)),
        ChatterLine("chat_afternoon", "下午最难熬", hours = ints(14..16)),
        ChatterLine("chat_doze", "困了就趴会儿", hours = ints(13..15)),
        ChatterLine("chat_sleep", "早点睡，真的", hours = ints(22..23)),
        ChatterLine("chat_still_up", "还醒着呢", hours = ints(0..3)),
        ChatterLine("chat_quiet_night", "这会儿宿舍最静", hours = ints(0..3)),
        ChatterLine("chat_dawn2", "天快亮了", hours = ints(4..6)),
        ChatterLine("chat_earlybird", "起这么早啊", hours = ints(5..7)),

        ChatterLine("life_call", "多久没给家里打电话了"),
        ChatterLine("life_friend", "找个人说说话"),

        ChatterLine("mind_small", "先做最小的那件"),
        ChatterLine("mind_tired", "累就是累，别嘴硬"),

        // 随时 / 地点
        ChatterLine("any_eat", "精勤求学，先吃饭"),
        ChatterLine("any_drink", "饮水思源，先喝水"),
        ChatterLine("any_lang", "仲英连廊吹吹风"),
        ChatterLine("any_siyuan", "思源碑前站一会"),
        ChatterLine("any_square", "去四大发明广场转转"),
        ChatterLine("any_mail", "记得取快递！！"),
        ChatterLine("any_sp", "沙坡到了就是家"),
        ChatterLine("any_jg48", "巨构里别迷路"),
        // ── 屁岱自己的小性格：它是个会眨眼的小机器人，有点贫，有点黏人 ──
        ChatterLine("me_poke", "被你戳醒了"),
        ChatterLine("me_hungry", "我也想去吃梧桐", hours = ints(11..13)),
        ChatterLine("me_dinner", "我闻不到饭香，你替我吃", hours = ints(17..19)),
        ChatterLine("me_nosleep", "我不用睡觉，但你要", hours = ints(22..23, 0..3)),
        ChatterLine("me_duty", "今天我值班"),
        ChatterLine("me_blink", "我在练习眨眼"),
        ChatterLine("me_daze", "被你发现我在发呆"),
        ChatterLine("me_think", "我正在假装思考"),
        ChatterLine("me_legs", "我没有腿，但想去散步"),
        ChatterLine("me_battery", "我的电量永远满格"),
        ChatterLine("me_memory", "我记性可好了"),
        ChatterLine("me_nopeek", "课表的事随时问我"),
        ChatterLine("me_praise", "今天也想被你夸"),
        ChatterLine("me_either", "有事叫我，没事也行"),
        ChatterLine("me_obedient", "今天也是乖巧的一天"),
        ChatterLine("me_exam_q", "今天被问了好多次考试", months = ints(6..7, 12..12, 1..1)),
        ChatterLine("me_shy", "别盯着我看，怪害羞的"),
        ChatterLine("me_tired", "我想放假"),
        // ── 逗一下：有点欠，但不刻薄 ──
        ChatterLine("tease_fish", "摸鱼被我抓到了", hours = ints(9..17)),
        ChatterLine("tease_delay", "你是不是在拖延"),
        ChatterLine("tease_hw", "作业写完了吗，我不信", hours = ints(19..23)),
        ChatterLine("tease_back", "又来找我玩啦"),
        ChatterLine("tease_study", "看我干嘛，去学习", hours = ints(8..22)),
        ChatterLine("tease_again", "今天第几次戳我了"),
        ChatterLine("tease_bed", "躺床上说要学习的是你吧", hours = ints(21..23)),
        ChatterLine("tease_ddl", "ddl 是第一生产力对吧"),
        // ── 抛个问题，勾人点开对话 ──
        ChatterLine("ask_room", "猜猜今天空教室多吗", hours = ints(8..20)),
        ChatterLine("ask_week", "想知道这周还剩几节课吗"),
        ChatterLine("ask_hard", "问我点难的试试"),
        ChatterLine("ask_trivia", "考考我交大冷知识"),
        ChatterLine("ask_review", "要不要我帮你排复习", months = ints(5..7, 11..12)),
        ChatterLine("ask_where", "让我猜猜你下节课在哪"),
    )

    init {
        val dup = lines.groupingBy { it.id }.eachCount().filter { it.value > 1 }
        require(dup.isEmpty()) { "闲话 id 重复: $dup" }
        val dupText = lines.groupingBy { it.text }.eachCount().filter { it.value > 1 }
        require(dupText.isEmpty()) { "闲话文案重复: $dupText" }
        val long = lines.filter { it.text.length > MAX_CHARS }
        require(long.isEmpty()) { "闲话超 $MAX_CHARS 字: ${long.map { it.id to it.text.length }}" }
        val badHour = lines.filter { it.hours != null && (it.hours.isEmpty() || it.hours.any { h -> h !in 0..23 }) }
        require(badHour.isEmpty()) { "小时集合非法: ${badHour.map { it.id }}" }
        val badMonth = lines.filter { it.months != null && (it.months.isEmpty() || it.months.any { m -> m !in 1..12 }) }
        require(badMonth.isEmpty()) { "月份集合非法: ${badMonth.map { it.id }}" }
    }

    /** 当前主题自己带的闲话，交给 [pick] 和平时的句子混着说。 */
    fun themed(): List<ChatterLine> {
        val skin = com.xjtu.toolbox.ui.skin.AppSkins.current ?: return emptyList()
        return skin.copy.chatter.mapIndexed { i, text -> ChatterLine("skin_${skin.id}_$i", text) }
    }

    fun eligible(now: LocalDateTime, weather: WeatherReading? = null): List<ChatterLine> {
        val hour = now.hour
        val month = now.month.ordinal + 1
        val dow = now.dayOfWeek
        val seasonal = lines.filter { line ->
            (line.hours == null || hour in line.hours) &&
                (line.months == null || month in line.months) &&
                (line.weekdays == null || dow in line.weekdays)
        }
        val weatherLine = when {
            weather == null -> null
            weather.isRain -> ChatterLine("me_rain", "出门记得带伞")
            weather.code in setOf(71, 73, 75, 77, 85, 86) -> ChatterLine("win_snow", "下雪了，走路慢点")
            weather.temperature >= 32 && weather.code in 0..3 -> ChatterLine("wx_hot", "热得人不想动")
            weather.temperature in 16.0..26.0 && weather.code in 0..2 && hour in 8..17 ->
                ChatterLine("wx_nice", "这天气不出门可惜")
            else -> null
        }
        return seasonal + listOfNotNull(weatherLine)
    }

    /**
     * 情景闲话：按真实的课表、节假日说话。权重调高，有真事可说时优先于泛泛的句子。
     * 仍然不超过字数；读不到数据的那几类自然落选。
     */
    fun situational(
        now: LocalDateTime,
        nextCourseName: String?,
        minutesToClass: Long?,
        facts: ChatterFacts? = null,
    ): List<ChatterLine> = buildList {
        val w = 3.0
        if (minutesToClass != null && minutesToClass in 31..180) {
            add(ChatterLine("sit_soon", "下节课还早，先喘口气", weight = w))
        }
        if (minutesToClass != null && minutesToClass > 180) {
            add(ChatterLine("sit_later", "今天后面还有课"))
        }
        val weekday = now.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val today = facts?.today.orEmpty()
        if (facts != null && today.isEmpty() && facts.todayHoliday == null && weekday && now.hour in 8..21) {
            add(ChatterLine("sit_free", "今天没课？行啊", weight = w))
        }
        if (facts == null) return@buildList

        // 课表：节次换成钟点粗算，冬夏作息差半小时，这里只用来判断「还剩几节」够了
        val sectionNow = sectionAt(now)
        val remaining = today.filter { it.endSection >= sectionNow }
        if (today.any { "体育" in it.name } && remaining.any { "体育" in it.name } && now.hour in 6..17) {
            add(ChatterLine("sit_pe", "体育课别忘了带鞋", weight = w))
        }
        val afternoon = (5..8).all { s -> today.any { s in it.startSection..it.endSection } }
        if (afternoon && now.hour in 7..15) {
            add(ChatterLine("sit_pm4", "下午四节连上，撑住", weight = w))
        }
        val total = today.sumOf { it.endSection - it.startSection + 1 }
        if (total >= 8 && !afternoon && now.hour in 7..15) {
            add(ChatterLine("sit_full", "今天课排得好满", weight = w))
        }
        if (remaining.size == 1 && today.size >= 2 && now.hour in 12..20) {
            add(ChatterLine("sit_last", "就剩最后一节了", weight = w))
        }
        if (today.isNotEmpty() && remaining.isEmpty() && now.hour in 12..21) {
            // 上满一天、傍晚才下课的才说「收工」；只有一节早八的人沿用「上完了」
            val long = total >= 4 && today.maxOf { it.endSection } >= 8
            if (long) add(ChatterLine("sit_off", "最后一节下了，今天收工", weight = w))
            else add(ChatterLine("sit_done", "今天的课上完了", weight = w))
        }
        if (facts.tomorrowFirstSection == 1 && now.hour in 20..23) {
            add(ChatterLine("sit_tmr8", "明早第一节就有课", weight = w))
        }
        // 校园日历上的日子：只在那一两天说，权重同情景句
        if (now.month.ordinal + 1 == 4 && now.dayOfMonth == 8) add(ChatterLine("day_anniv", "今天校庆，交大生日快乐", weight = w))
        // 冬至在 12 月 21 或 22 日，逐年不同；说「前后」就不怕差一天
        if (now.month.ordinal + 1 == 12 && now.dayOfMonth in 20..23) add(ChatterLine("day_dongzhi", "冬至前后，吃顿饺子", weight = w))
        addAll(birthdayLines(now, facts, today.isNotEmpty(), w))
        addAll(stageLines(now, facts, w))
        addAll(examLines(now, facts, w))
        addAll(termLines(now, facts, w))
        addAll(solarTermLines(now.date, w))
        addAll(onceLines(now.date, facts))
        // 节假日
        facts.todayHoliday?.let { add(ChatterLine("sit_holiday", "${it}快乐，歇着吧".take(MAX_CHARS), weight = w)) }
        facts.nextHoliday?.let { (name, days) ->
            if (days == 1 && now.hour >= 12) add(ChatterLine("sit_hol_tmr", "明天放假，今晚随便", weight = w))
            if (days in 2..7) add(ChatterLine("sit_hol_soon", "离${name}还有${days}天".take(MAX_CHARS), weight = w))
        }
    }

    /**
     * 生日：当天一定要说（权重压过所有别的），按当天有没有课换说法；当天没打开，三天内补一句。
     * 不说岁数，不提前预告。档案上是公历生日，过农历生日的人会在「不对」的那天收到，可以接受。
     */
    private fun birthdayLines(now: LocalDateTime, facts: ChatterFacts, hasClass: Boolean, w: Double): List<ChatterLine> {
        val birth = facts.birthday ?: return emptyList()
        val today = now.date
        // 2 月 29 日生的人，平年在 2 月 28 日过
        fun on(year: Int) = runCatching { LocalDate(year, birth.month, birth.dayOfMonth) }.getOrElse { LocalDate(year, 2, 28) }
        // 最近一次已经到了的生日：今年的还没到就看去年的（12 月底生日、1 月初才打开也能补上）
        val last = on(today.year).let { if (it > today) on(today.year - 1) else it }
        if (last == facts.birthdayWished || isWishedNow(last)) return emptyList()
        val daysAfter = today.toEpochDays() - last.toEpochDays()
        val big = w * 20
        return when (daysAfter) {
            0L -> buildList {
                add(ChatterLine("bday_today", "生日快乐，今天你最大", weight = big, birthdayOf = last))
                if (now.hour in 6..18) {
                    if (hasClass) add(ChatterLine("bday_class", "生日还要上课，辛苦啦", weight = big, birthdayOf = last))
                    else add(ChatterLine("bday_free", "生日没课，好好玩", weight = big, birthdayOf = last))
                }
                facts.zodiac?.let { add(ChatterLine("bday_sign", "${it}的你，生日快乐".take(MAX_CHARS), weight = big, birthdayOf = last)) }
            }
            in 1L..3L -> listOf(ChatterLine(BDAY_LATE, "前两天生日？补句快乐", weight = big, birthdayOf = last))
            else -> emptyList()
        }
    }

    /**
     * 生日祝福真正展示出来时调用（自动气泡、点一下回话、首屏问候都算）。`:app` 接上去按账号落盘，
     * 下次读 [ChatterFacts.birthdayWished] 就知道这次生日已经祝过了。
     */
    var onBirthdayShown: (LocalDate) -> Unit = {}

    /**
     * 本进程里刚祝过的那一次生日（连同账号）。首屏的 [ChatterFacts] 是进页时读的快照，
     * 祝过之后再点头像还是旧值；每次选句都再看这一份，同一次生日不会祝第二遍。
     */
    private var wishedNow: Pair<String?, LocalDate>? = null

    private fun isWishedNow(birthday: LocalDate): Boolean =
        wishedNow == com.xjtu.toolbox.account.AccountContext.activeAccountId to birthday

    /** 记下本进程里这一次生日已经祝过（落盘由 [onBirthdayShown] 的接收方负责）。 */
    fun markBirthdayWished(birthday: LocalDate) {
        wishedNow = com.xjtu.toolbox.account.AccountContext.activeAccountId to birthday
    }

    /** 展示一句闲话后调用：是生日祝福、只说一次的句子就记下来。 */
    fun reportShown(line: ChatterLine) {
        line.birthdayOf?.let {
            markBirthdayWished(it)
            onBirthdayShown(it)
        }
        line.once?.let {
            markOnceShown(it)
            onOnceShown(it)
        }
    }

    /** 只说一次的句子展示出来时调用，`:app` 接上去落盘，下次读进 [ChatterFacts.onceShown]。 */
    var onOnceShown: (String) -> Unit = {}

    /** 本进程里刚说过的只说一次的句子：首屏的 [ChatterFacts] 是进页时的快照，靠这一份不说第二遍。 */
    private val onceShownNow = mutableSetOf<String>()

    fun markOnceShown(key: String) {
        onceShownNow += key
    }

    private const val BDAY_LATE = "bday_late"

    /** 一整个月都成立的阶段句只比平常略多一点；落在具体某一天的（一百天、周年）才用情景句的权重。 */
    private const val MONTH_WEIGHT = 1.5

    /**
     * 按年级和学制说话：新生、过半、毕业年、临毕业，研究生另有两句。
     * 读到第几年超出学制（延毕、休学、转过专业都有可能）就一句都不说，入学纪念日也不说——不替人假设经历。
     */
    private fun stageLines(now: LocalDateTime, facts: ChatterFacts, w: Double): List<ChatterLine> {
        val s = facts.stage
        if (s != null && s.year > s.total) return emptyList()
        val month = now.month.ordinal + 1
        val dated = facts.enrolledOn?.let { enrollmentLines(now.date, it, w) }.orEmpty()
        if (s == null || s.year < 1 || s.total < 1) return dated
        val staged = when {
            s.graduate -> graduateLines(s, month)
            else -> freshmanLines(s, month) + halfwayLines(s, month) + finalYearLines(s, month)
        }
        return dated + staged
    }

    /** 入学一百天、入学一周年：只在那一天说。 */
    private fun enrollmentLines(today: LocalDate, start: LocalDate, w: Double): List<ChatterLine> = buildList {
        val days = today.toEpochDays() - start.toEpochDays()
        if (days == 99L) add(ChatterLine("stage_d100", "来交大一百天了", weight = w))
        val anniversary = today.year == start.year + 1 && today.month == start.month && today.dayOfMonth == start.dayOfMonth
        if (anniversary) add(ChatterLine("stage_y1", "入学一周年", weight = w))
    }

    private fun graduateLines(s: ChatterFacts.Stage, month: Int): List<ChatterLine> = buildList {
        if (s.year == 1 && month == 9) add(ChatterLine("grad_start", "研究生活开始了", weight = MONTH_WEIGHT))
        if (s.year == s.total && month in 3..5) add(ChatterLine("grad_thesis", "论文加油", weight = MONTH_WEIGHT))
    }

    private fun freshmanLines(s: ChatterFacts.Stage, month: Int): List<ChatterLine> {
        if (s.year != 1) return emptyList()
        return when (month) {
            9 -> listOf(
                ChatterLine("fresh_hi", "欢迎来到交大", weight = MONTH_WEIGHT),
                ChatterLine("fresh_dorm", "宿舍住得惯吗", weight = MONTH_WEIGHT),
            )
            12, 1 -> listOf(
                ChatterLine("fresh_exam", "大学第一个期末，别慌", weight = MONTH_WEIGHT),
                ChatterLine("fresh_week", "第一次考试周，稳住", weight = MONTH_WEIGHT),
            )
            2 -> listOf(ChatterLine("fresh_break", "第一个寒假，好好歇", weight = MONTH_WEIGHT))
            else -> emptyList()
        }
    }

    /** 过半：学制偶数年在中间那年的秋季开头，奇数年在中间那年的春季开头。 */
    private fun halfwayLines(s: ChatterFacts.Stage, month: Int): List<ChatterLine> {
        val halfMonth = if (s.total % 2 == 0) 9 else 3
        if (s.year != s.total / 2 + 1 || month != halfMonth) return emptyList()
        return listOf(
            ChatterLine("half_way", "大学过半了", weight = MONTH_WEIGHT),
            ChatterLine("half_slow", "后半程，慢慢来", weight = MONTH_WEIGHT),
        )
    }

    /** 毕业前一年的暑假（预推免）和毕业年：推免、考研只对快毕业的人说。 */
    private fun finalYearLines(s: ChatterFacts.Stage, month: Int): List<ChatterLine> = buildList {
        if (s.year == s.total - 1 && month == 8) add(ChatterLine("bao_pre", "预推免开始了", weight = MONTH_WEIGHT))
        if (s.year != s.total) return@buildList
        when (month) {
            9 -> {
                add(ChatterLine("last_go", "最后一年，放手去做", weight = MONTH_WEIGHT))
                add(ChatterLine("last_run", "最后一年，往前冲", weight = MONTH_WEIGHT))
                add(ChatterLine("bao_nine", "九推别只刷群", weight = MONTH_WEIGHT))
            }
            10 -> {
                add(ChatterLine("last_go", "最后一年，放手去做", weight = MONTH_WEIGHT))
                add(ChatterLine("last_run", "最后一年，往前冲", weight = MONTH_WEIGHT))
                add(ChatterLine("kao_sign", "考研报名别忘了", weight = MONTH_WEIGHT))
            }
            12 -> {
                add(ChatterLine("kao_exam", "十二月初试加油", weight = MONTH_WEIGHT))
                add(ChatterLine("last_winter", "最后一个冬天的期末", weight = MONTH_WEIGHT))
            }
            5 -> {
                add(ChatterLine("last_walk", "再多走几遍彭康路", weight = MONTH_WEIGHT))
                add(ChatterLine("last_gown", "去拍张学位服照", weight = MONTH_WEIGHT))
            }
            6 -> {
                add(ChatterLine("last_walk", "再多走几遍彭康路", weight = MONTH_WEIGHT))
                add(ChatterLine("last_gown", "去拍张学位服照", weight = MONTH_WEIGHT))
                add(ChatterLine("last_bye", "毕业快乐，常回来看看", weight = MONTH_WEIGHT))
            }
        }
        if (month in 9..12) add(ChatterLine("kao_paper", "真题别只收藏"))
        if (month in 11..12) add(ChatterLine("kao_seat", "钱图考研位满了"))
    }

    /**
     * 考试：今天开考前报时间地点；考完一门、后面还有，当天和第二天说下一门哪天；最后一门考完两天内说全结束了。
     * 课名、地点放不下就换短说法，不截断。
     */
    private fun examLines(now: LocalDateTime, facts: ChatterFacts, w: Double): List<ChatterLine> {
        val exams = facts.exams
        if (exams.isEmpty()) return emptyList()
        val today = now.date
        fun ended(e: ChatterFacts.Exam) = e.date < today || (e.date == today && e.end != null && now.time > e.end)
        val (done, pending) = exams.partition(::ended)
        val next = pending.minWithOrNull(compareBy({ it.date }, { it.start }))
        val last = done.maxWithOrNull(compareBy({ it.date }, { it.end }))
        return buildList {
            pending.filter { it.date == today && it.start != null && now.time < it.start }
                .minByOrNull { it.start!! }
                ?.let { e ->
                    val at = clockWord(e.start!!)
                    val text = fit(
                        "${e.name}${at}开考，${e.place}".takeIf { e.place.isNotBlank() },
                        "${e.name}${at}开考",
                        "今天${at}有考试",
                    )
                    // id 带日期：昨天说过的那场还在「最近说过」里，不能挡住今天这场
                    add(ChatterLine("exam_today_$today", text, weight = w))
                }
            if (last == null) return@buildList
            val since = today.toEpochDays() - last.date.toEpochDays()
            if (next != null && next.date > today && since in 0L..1L) {
                val day = dayWord(next.date, today)
                add(ChatterLine("exam_next_${last.date}", fit("${last.name}考完了，下一门$day", "考完一门，下一门$day"), weight = w))
            }
            if (next == null && !facts.undatedExams && since in 0L..2L) {
                // 考试表只有排好的场次，分不清「就这几门」和「后面的还没排」。最后一门落在期末那几周才说「这学期」，
                // 学期中间考完（半学期课、期中）只说排好的那些考完了——后面再排出来也不算说错
                val final = facts.termFinalFrom?.let { last.date >= it } == true
                val text = if (final) "这学期的考试，全结束了" else "排好的考试，都考完了"
                add(ChatterLine("exam_all_done_${last.date}", text, weight = w))
            }
        }
    }

    /** 学期头一天、某门课最后一次、这周早八多：都只在那一天（那一周的工作日）说。 */
    private fun termLines(now: LocalDateTime, facts: ChatterFacts, w: Double): List<ChatterLine> = buildList {
        facts.termFirstCourse?.let { add(ChatterLine("term_first", fit("新学期第一节：$it", "新学期的课今天开始"), weight = w)) }
        facts.lastSessionToday.firstOrNull()?.let {
            add(ChatterLine("term_last_class_${now.date}", fit("${it}这学期最后一节了", "有门课今天是最后一节"), weight = w))
        }
        val n = facts.earlyEightsThisWeek
        if (n >= 4 && now.dayOfWeek !in WEEKEND) cnNumber(n)?.let { add(ChatterLine("week_ba", "这周早八有${it}个", weight = w)) }
    }

    /** 节气：立春、清明说「快到了」（前 3 天），夏至、大寒说「前后」（当天及前后一天）。 */
    private fun solarTermLines(today: LocalDate, w: Double): List<ChatterLine> = buildList {
        fun daysTo(term: SolarTerm): Long? = solarTermDate(today.year, term)?.let { it.toEpochDays() - today.toEpochDays() }
        if (daysTo(SolarTerm.LICHUN) in 1L..3L) add(ChatterLine("solar_lichun", "快立春了", weight = w))
        if (daysTo(SolarTerm.QINGMING) in 1L..3L) add(ChatterLine("solar_qingming", "清明快到了", weight = w))
        if (daysTo(SolarTerm.XIAZHI)?.let { abs(it) <= 1 } == true) add(ChatterLine("solar_xiazhi", "夏至前后，白天最长", weight = w))
        if (daysTo(SolarTerm.DAHAN)?.let { abs(it) <= 1 } == true) add(ChatterLine("solar_dahan", "大寒前后，一年最冷", weight = w))
    }

    /** 初次见面、安装满 N 年当天、隔了一周以上再打开：各只说一次，有就先说（见 [pick]）。 */
    private fun onceLines(today: LocalDate, facts: ChatterFacts): List<ChatterLine> = buildList {
        if (facts.firstChatter) add(ChatterLine("me_intro", "初次见面，我是小岱", once = "intro"))
        facts.installedOn?.let { d ->
            val years = today.year - d.year
            val sameDay = today.month == d.month && today.dayOfMonth == d.dayOfMonth
            val word = if (years == 2) "两" else cnNumber(years)
            if (years >= 1 && sameDay && word != null) add(ChatterLine("me_install", "装上岱宗盒子${word}年了", once = "install_$today"))
        }
        facts.daysSinceLastOpen?.takeIf { it >= 7 }?.let {
            add(ChatterLine("me_absent", "上次见还是${cnNumber(it) ?: it.toString()}天前", once = "absent_$today"))
        }
    }.filter { it.once !in facts.onceShown && it.once !in onceShownNow }

    /** 依次取第一个放得下的说法；最后一个必须保证放得下。 */
    private fun fit(vararg texts: String?): String = texts.filterNotNull().first { it.length <= MAX_CHARS }

    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    /** 0–99 的汉字写法（「十」「二十三」）；更大的返回 null，由调用方改用数字。 */
    internal fun cnNumber(n: Int): String? {
        val d = "零一二三四五六七八九"
        return when (n) {
            in 0..9 -> d[n].toString()
            10 -> "十"
            in 11..19 -> "十" + d[n - 10]
            in 20..99 -> d[n / 10] + "十" + (if (n % 10 == 0) "" else d[n % 10].toString())
            else -> null
        }
    }

    /** 开考时刻的说法：「九点」「九点半」「下午两点」；不是整点、半点的写数字。 */
    private fun clockWord(t: LocalTime): String {
        val prefix = when (t.hour) {
            in 13..17 -> "下午"
            in 18..23 -> "晚上"
            else -> ""
        }
        val h = if (t.hour > 12) t.hour - 12 else t.hour
        val hour = if (h == 2) "两" else cnNumber(h)
        return when (t.minute) {
            0 -> "$prefix${hour}点"
            30 -> "$prefix${hour}点半"
            else -> "${t.hour}:${t.minute.toString().padStart(2, '0')}"
        }
    }

    /** 下一门考试是哪天：明天、后天、一周内说周几，再远说几月几日。 */
    private fun dayWord(date: LocalDate, today: LocalDate): String {
        val diff = date.toEpochDays() - today.toEpochDays()
        return when (diff) {
            1L -> "明天"
            2L -> "后天"
            in 3L..6L -> "周" + "一二三四五六日"[date.dayOfWeek.ordinal]
            else -> "${date.month.ordinal + 1}月${date.dayOfMonth}日"
        }
    }

    enum class SolarTerm(val month: Int, val c: Double) {
        DAHAN(1, 20.12), LICHUN(2, 3.87), QINGMING(4, 4.81), XIAZHI(6, 21.37),
    }

    /**
     * 节气日期（21 世纪通用公式：⌊Y×0.2422 + C⌋ − ⌊Y/4⌋，一二月的节气闰年修正用 ⌊(Y−1)/4⌋）。
     * 2001–2099 年之外返回 null。大寒 2082 年公式差一天，单独修正。
     */
    fun solarTermDate(year: Int, term: SolarTerm): LocalDate? {
        if (year !in 2001..2099) return null
        val y = year % 100
        val leap = if (term.month <= 2) (y - 1) / 4 else y / 4
        var day = kotlin.math.floor(y * 0.2422 + term.c).toInt() - leap
        if (term == SolarTerm.DAHAN && year == 2082) day += 1
        return LocalDate(year, term.month, day)
    }

    /** 此刻大约在第几节（下课间隙算下一节）。只用来判断「还剩几节」，精度够用。 */
    private fun sectionAt(now: LocalDateTime): Int {
        val m = now.hour * 60 + now.minute
        val starts = listOf(480, 540, 610, 670, 840, 900, 970, 1030, 1150, 1210, 1270)
        return (starts.indexOfFirst { m < it + 50 } + 1).takeIf { it > 0 } ?: 12
    }

    /** 「本 App 会什么」这类自荐句的前缀。它们是宣传，不是闲话，得单独限额。 */
    private const val PROMO_PREFIX = "app_"

    /**
     * 宣传句在总量里只占 14%，听起来很克制——但它们几乎都**不带时间条件**，
     * 于是永远躺在候选池里；而生活句被小时/月份切掉大半。实测任一时刻的可选池里
     * 宣传句占到 28%~32%，也就是屁岱每开口三次就有一次在讲功能。这个比例太吵了。
     *
     * 所以抽签前先按前缀分成两组，用固定概率决定这次从哪组抽，让实际配比回到设计意图。
     */
    private const val PROMO_CHANCE = 0.15

    /** 合并重复文案时被移除或改名的旧 id -> 现用 id，兼容升级前持久化在 `chatter_recent` 里的记录。 */
    private val LEGACY_ID_ALIASES = mapOf(
        "app_coupon_a" to "app_coupon",
        "app_coupon_b" to "app_coupon",
        "app_coupon_c" to "app_coupon",
        "app_exampaper_b" to "app_exampaper",
        "app_judge_a" to "app_judge",
        "app_judge_b" to "app_judge",
        "app_judge_c" to "app_judge",
        "app_pay2" to "app_pay",
        "ask_review2" to "ask_review",
        "exam_qt_a" to "exam_qt",
        "exam_qt_b" to "exam_qt",
        "exam_qt_c" to "exam_qt",
        "me_exam_q2" to "me_exam_q",
        "me_exam_q3" to "me_exam_q",
        "me_nosleep2" to "me_nosleep",
        "pick_add_a" to "pick_add",
        "pick_add_b" to "pick_add",
        "pick_fight_a" to "pick_fight",
        "pick_fight_b" to "pick_fight",
        "pick_mid_a" to "pick_mid",
        "pick_mid_b" to "pick_mid",
        "pick_pe_a" to "pick_pe",
        "pick_pe_b" to "pick_pe",
        "pick_slip_a" to "pick_slip",
        "pick_slip_b" to "pick_slip",
        "term_new_a" to "term_new",
        "term_new_b" to "term_new",
        "win_main_a" to "win_main",
        "win_main_b" to "win_main",
        "win_snow_a" to "win_snow",
        "win_snow_b" to "win_snow",
        "win_two_a" to "win_two",
        "win_two_b" to "win_two",
        "wx_nice2" to "wx_nice",
    )

    fun pick(
        now: LocalDateTime,
        recentIds: List<String>,
        nextCourseName: String?,
        minutesToClass: Long?,
        facts: ChatterFacts? = null,
        /** 说不说介绍手机 App 功能的句子。 */
        promos: Boolean = true,
        /** 另外掺进来的句子，见 [themed]。由外面给：这里只管挑，不读设置。 */
        extra: List<ChatterLine> = emptyList(),
    ): ChatterLine? {
        val recent = recentIds.map { LEGACY_ID_ALIASES[it] ?: it }.toSet()
        val weather = CampusWeatherStore.cached(now.toInstant(CampusTimeZone))?.current
        val pool = (eligible(now, weather) + extra + situational(now, nextCourseName, minutesToClass, facts))
            .filter { promos || !it.id.startsWith(PROMO_PREFIX) }
        // 还没祝过的生日优先：不参加分组抽签，免得被宣传组或普通闲话抽走，当天只开一次就错过。
        // 祝没祝过按 ChatterFacts.birthdayWished 判断，不看 recentIds
        pool.filter { it.birthdayOf != null }.takeIf { it.isNotEmpty() }?.let { return weightedPick(it) }
        // 只说一次的句子同理：错过那一天就没了
        pool.firstOrNull { it.once != null }?.let { return it }
        val builtIn = pool.filter { it.id !in recent }.ifEmpty { pool }
        if (builtIn.isEmpty()) return null

        val (promo, life) = builtIn.partition { it.id.startsWith(PROMO_PREFIX) }
        // 想抽的那组空了就退回另一组，别因为限额把话说没了。
        val group = when {
            life.isEmpty() -> promo
            promo.isEmpty() -> life
            Random.nextDouble() < PROMO_CHANCE -> promo
            else -> life
        }
        if (group.isEmpty()) return null

        // 原来是 slot = (hour*60+min)/3 取模的**确定性**索引：同一个三分钟窗口里
        // 反复触发只会沿着列表顺序往下走，相邻的句子会连着蹦出来，很容易被看出规律。
        // 换成真随机；防重复交给上面的 recent 过滤，那才是它该负责的事。
        return weightedPick(group)
    }

    private fun weightedPick(lines: List<ChatterLine>): ChatterLine? {
        if (lines.isEmpty()) return null
        val total = lines.sumOf { it.weight.coerceAtLeast(0.0) }
        if (total <= 0.0) return lines.random()
        var slot = Random.nextDouble() * total
        for (line in lines) {
            slot -= line.weight.coerceAtLeast(0.0)
            if (slot <= 0.0) return line
        }
        return lines.last()
    }
}
