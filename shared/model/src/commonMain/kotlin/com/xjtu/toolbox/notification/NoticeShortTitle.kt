package com.xjtu.toolbox.notification

import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate

/**
 * 学校通知的短标题：首页卡片、小组件、推送、「消息」页这类只放得下半行的地方用（#1204）。通知列表和详情仍用原标题。
 *
 * 去掉的：开头的「关于公布 / 做好 / 开展 / 统计…」，结尾的「的通知」「工作」，校名，本学期、本学年、今年，研究生院标题前的【栏目名】。
 * 留着的：学院、年级、「公示」「名单」「报名」「截止」这类词，以及「申报」「征集」、要交材料的「提交」这种说明要做什么的动词。
 * 不是本学期的写成「下学期」「上学期」，隔得更远的保留原来的写法。书名号和引号里的字不动。
 * 拿不准就原样返回：认不出格式、去完太短、丢了要留的词、括号不成对。
 *
 * 「下学期」「今年」都相对 [today] 而言，显示时现算，不要把结果存下来。
 *
 * @param currentTerm 当前学期代码（`2026-2027-1`）。暑假按日期分不清学期时为 null，这时只认得出「下学期」。
 * @param source 通知来源。研究生院习惯在标题前加【C3创新型项目】这种栏目名，知道来源才去掉；别的来源的【】留着。
 */
fun noticeShortTitle(
    title: String,
    today: LocalDate = todayOnCampus(),
    currentTerm: String? = XjtuTime.expectedTermCode(today),
    source: NotificationSource? = null,
): String {
    val original = title.replace(INVISIBLE, "").replace(SPACES, " ").trim()
    val untagged = if (source == NotificationSource.GS) original.dropGraduateSchoolTags() else original
    // 「【竞赛通知】关于…」「军训通知（二）丨关于…」：前面的栏目名留着，只处理后面那段。
    val head = COLUMN.find(untagged)?.value.orEmpty()
    val body = untagged.substring(head.length)
    val short = (head + shortenBody(body, NoticeClock(today, currentTerm))).trim()
    return if (short != original && isTrustworthy(original, short)) short else title
}

/** 去掉「【C3创新型项目】丨」「【一流学者】丨G5:」；【名单】【截止】这种带要紧词的留着。 */
private fun String.dropGraduateSchoolTags(): String {
    val tags = GRADUATE_SCHOOL_TAGS.find(this)?.value ?: return this
    val kept = TAG.findAll(tags).map { it.value }.filter { MUST_KEEP.containsMatchIn(it) }.joinToString("")
    return kept + substring(tags.length)
}

private fun shortenBody(body: String, clock: NoticeClock): String {
    FORWARDED.matchEntire(body)?.let { return shortenBody(it.groupValues[1].trim(), clock) }
    // 「公示：关于…」「新学期第一课——关于…」：冒号前的小标签留着，只有「通知：」是空话。
    val label = LABEL.find(body)?.value.orEmpty()
    if (label.isNotEmpty()) {
        val rest = shortenBody(body.substring(label.length), clock)
        return if (label.startsWith("通知")) rest else label + rest
    }
    return body.stripFrame().localizeTime(clock).dropSchool().dropTrailingWork().trim(*EDGE)
}

// ==================== 开头和结尾 ====================

/** 去掉「关于…的通知」这层壳。「公示」是通知的性质，从开头挪到结尾，不能丢。 */
private fun String.stripFrame(): String {
    val note = TRAILING_NOTE.find(this)?.value.orEmpty() // 「…报名的通知（第二轮）」的括号
    var t = removeSuffix(note).trim()
    val truncated = t.endsWith("...") || t.endsWith("…")

    val looksLikeNotice = truncated || NOTICE_TAIL.containsMatchIn(t) || KIND_TAIL.containsMatchIn(t)
    t = t.replace(PUBLICIZE_TAIL, "$1公示").replace(NOTICE_TAIL, "").replace(KIND_TAIL, "$1")

    // 开头像「关于」、结尾却不像通知的，多半是推文标题，不动。
    val about = ABOUT.find(t) ?: return t + note
    var rest = t.substring(about.range.last + 1)
    val publicize = PUBLICIZE_HEAD.find(rest)
    val verb = VERB.matchAt(rest, 0)
    if (!looksLikeNotice && publicize == null && verb == null) return t + note
    when {
        // 学校网站自己截断的标题看不到结尾，开头的动词是唯一的线索，留着。
        truncated -> Unit
        publicize != null -> {
            rest = rest.substring(publicize.value.length)
            if ("公示" !in rest) rest += "公示"
        }
        verb != null -> rest = rest.substring(verb.value.length)
    }
    return about.groupValues[1] + rest + note
}

/** 「还款确认工作」去掉「工作」；「学生工作」「教学工作」本身就是名词，不去。 */
private fun String.dropTrailingWork(): String {
    val note = TRAILING_NOTE.find(this)?.value.orEmpty()
    return removeSuffix(note).trim().replace(RELATED_WORK, "").replace(TRAILING_WORK, "$1") + note
}

// ==================== 时间 ====================

private class NoticeClock(val today: LocalDate, currentTerm: String?) {
    private val parts = currentTerm?.split("-")?.mapNotNull { it.toIntOrNull() }.orEmpty()
    private val known = parts.size == 3 && parts[2] in 1..2
    val academicYear: Int = if (known) parts[0] else XjtuTime.currentAcademicYear(today)
    private val now: Int? = if (known) indexOf(parts[0], parts[2]) else null

    /** 学期相对现在的叫法：本学期是空串，隔得远或说不准是 null。 */
    fun nameOf(startYear: Int, semester: Int): String? {
        val index = indexOf(startYear, semester)
        // 暑假：春季学期可能刚考完、也可能还在补考，说不准；秋季学期一定是下学期。
        if (now == null) return if (index == indexOf(academicYear + 1, 1)) "下学期" else null
        return when (index - now) {
            0 -> ""
            1 -> "下学期"
            -1 -> "上学期"
            else -> null
        }
    }

    private fun indexOf(startYear: Int, semester: Int) = startYear * 2 + semester - 1
}

private fun String.localizeTime(clock: NoticeClock): String {
    var t = replaceUnquoted(TERM) { m ->
        val start = m.groupValues[1].toInt()
        val semester = if (m.groupValues.drop(3).any { it.isNotEmpty() && it in FIRST_SEMESTER }) 1 else 2
        if (m.groupValues[2].toInt() != start + 1) m.value else clock.nameOf(start, semester) ?: m.value
    }
    t = t.replaceUnquoted(SEASON) { m ->
        val year = m.groupValues[1].toInt()
        val name = if (m.groupValues[2] == "秋") clock.nameOf(year, 1) else clock.nameOf(year - 1, 2)
        when {
            name == null -> m.value
            m.groupValues[3].isNotEmpty() -> name
            // 「2026年秋季体质测试」的「秋季」不是学期，只在就是这一季时去掉年份。
            name.isEmpty() -> "${m.groupValues[2]}季"
            else -> m.value
        }
    }
    t = t.replaceUnquoted(ACADEMIC_YEAR) { m ->
        val start = m.groupValues[1].toInt()
        when {
            m.groupValues[2].toInt() != start + 1 -> m.value
            start == clock.academicYear -> ""
            start == clock.academicYear + 1 -> "下学年"
            else -> m.value
        }
    }
    return t.replaceUnquoted(YEAR) { m ->
        val month = m.groupValues[2].toIntOrNull()
        when {
            m.groupValues[1].toInt() != clock.today.year -> m.value
            month == null -> ""
            // 12 月里看到「3月等级考试报名」会以为是明年 3 月，已经过去的月份留着年份。
            month < clock.today.month.ordinal + 1 -> m.value
            else -> m.value.substringAfter("年").trimStart()
        }
    }
}

private fun String.dropSchool(): String = replaceUnquoted(SCHOOL) { "" }

// ==================== 兜底检查 ====================

private fun isTrustworthy(original: String, short: String): Boolean {
    val core = short.filter { it.isLetterOrDigit() }
    if (core.length < 4 || HOLLOW.matches(core)) return false
    if (short.first() in BAD_START || short.last() in BAD_END) return false
    // 官网标题自己就有不成对的括号，只管原来成对、去完反而不成对的。
    if (original.bracketsPaired() && !short.bracketsPaired()) return false
    // 「关于」没拆干净，说明句子结构没认出来，去掉结尾反而读不通。
    if ("关于" in short.replace(QUOTED, "")) return false
    return MUST_KEEP.findAll(original).all { it.value in short }
}

private fun String.bracketsPaired(): Boolean =
    BRACKETS.all { (open, close) -> count { it == open } == count { it == close } }

/** 只替换书名号、引号外面的，里面的是别人的名字，原样留着。 */
private fun String.replaceUnquoted(regex: Regex, transform: (MatchResult) -> String): String {
    val quoted = QUOTED.findAll(this).map { it.range }.toList()
    return replace(regex) { m -> if (quoted.any { m.range.first in it }) m.value else transform(m) }
}

private val INVISIBLE = Regex("[\\u200B-\\u200D\\uFEFF]")
private val SPACES = Regex("""[\s\u00A0\u3000]+""")
private val EDGE = charArrayOf(' ', '，', ',', '、', '：', ':', '-', '—')

/** 栏目名：一串【…】，或「军训通知（二）丨」这种竖线前的短语；后面要跟着「关于」或「通知：」才算。 */
private val COLUMN = Regex("""^(?:(?:【[^】]*】\s*)+[|｜丨]?\s*|[^|｜丨]{2,16}[|｜丨]\s*)(?=\S*?(?:关于|通知))""")

private val TAG = Regex("""【[^】]*】""")
private val GRADUATE_SCHOOL_TAGS = Regex("""^(?:【[^】]*】\s*)+(?:[|｜丨]\s*)?(?:[A-Z]\d+[：:]\s*)?""")

private val LABEL = Regex("""^[^：:—\s]{1,8}(?:[：:]|——)\s*(?=关于)|^通知[：:]\s*""")

private val TRAILING_NOTE = Regex("""\s*[（(][^（）()]*[）)]$""")
private val NOTICE_TAIL = Regex("""(?:的\s*)?(?<!预)(?<!补充)(?<!紧急)(?<!更正)(?<!重要)通知$""")
private val KIND_TAIL =
    Regex("""的\s*((?:预|补充|紧急|更正|重要)通知|公示|公告|通告|通知|安排|说明|预告|(?:温馨|安全)?(?:提示|提醒))$""")
private val PUBLICIZE_TAIL = Regex("""对(.+?)(?:进行)?公示的(?:公告|通知)$""")

/** 「关于」前面只允许空着，或是「钱学森学院」这种单位名。 */
private val ABOUT =
    Regex("""^((?:[一-龥、]{0,16}?(?:学院|书院|学部|部|处|中心|医院|工会|研究院|科研院|研究生院|委员会|协会|学会|联盟|司|厅|基金会|基金委|办公室|学科办|馆|大学|中学|小学)(?:（[^（）]*）)?)?)\s*关于\s*""")
private val PUBLICIZE_HEAD = Regex("""^公示\s*(?!栏|期)""")

/**
 * 只起连接作用的动词；「申报」「征集」说的是要做的事，不在内。
 * 「提交」后面是要交的东西时留着，去掉就看不出要交材料了。
 */
private const val SUBMISSIONS =
    "材料|报告|资料|文件|申请|论文|作品|成果|总结|方案|计划|教案|课件|表|书|证明|证书|清单|名单|信息|数据|照片|凭证|单据|意见|反馈"
private val VERB = Regex(
    """(?:继续|进一步)?(?:""" +
        """组织(?!部|工作|机构|关系|生活|委员|架构|、|和|与|及)(?:实施|开展|参加|做好)?""" +
        """|(?:常态化)?开展(?!情况|、|和|与|及)|做好|公布(?!栏|、|和|与|及)|发布(?!会|、|和|与|及)""" +
        """|启动(?!仪式|会|、|和|与|及)|举办(?!地|方|单位|、|和|与|及)|举行|召开""" +
        """|实施(?!方案|细则|办法|意见|情况|、|和|与|及)""" +
        """|统计(?!学|建模|年鉴|数据|报表|局|处|工作|、|和|与|及|并)""" +
        """|提交(?!、|和|与|及|并|.*(?:$SUBMISSIONS)))\s*""",
)
private val FORWARDED = Regex("""^(?:关于)?转发\s*《([^《》]*(?:《[^《》]*》[^《》]*)*)》(?:的通知)?$""")

private const val ACTIONS =
    "确认|申报|申请|报名|选拔|评选|认定|统计|招生|推荐|遴选|征集|考核|检查|验收|结题|结项|立项|开题|采集|登记|填报|" +
        "审核|审查|复核|代偿|资助|评定|评审|答辩|核对|选课|评价|核验|备案|办理|安装|转接|接种|培训|授课|说课|录取|复试|发放|安排"
private val TRAILING_WORK = Regex("""($ACTIONS)的?工作$""")
private val RELATED_WORK = Regex("""(?:的|及|及其)?相关工作$""")

private const val SPAN = """(20\d{2})\s*[-－–—~～至]+\s*(20\d{2})"""
private const val FIRST_SEMESTER = "一1１上秋"
private val TERM =
    Regex("""$SPAN\s*(?:学?年度?)?\s*[，,]?\s*(?:第?\s*([一二12１２上下])\s*学期|([春秋])季学期|[（(]\s*([12１２])\s*[）)])(?!\s*[和与及、至]\s*第)""")
private val SEASON = Regex("""(?<![\d\-－–—~～至])(20\d{2})\s*年?\s*([春秋])季(学期)?""")
private val ACADEMIC_YEAR = Regex("""$SPAN\s*学年度?(?!\s*(?:第|[上下]学期|[春夏秋]季|[和与及、至]))""")

/** 今年的「2026年」「2026年度」。并列的年份、寒假元旦（容易当成明年的）和分学期的不去。 */
private val YEAR = Regex(
    """(?<![\d\-－–—~～至、和与及])(20\d{2})\s*年(?:\s*(\d{1,2})\s*月|度)?""" +
        """(?!\s*(?:度|[、和与及至\-－–—~～（(\d]|底|末|初|以|前|后|内|第?[一二12上下]学期|[春夏秋]季|上半年|寒假|元旦|春节|清明|级|届))""",
)

/** 校名：和别的单位并列、是另一个机构的名字、或在句子里当宾语时不去。 */
private val SCHOOL = Regex(
    """(?<![\-－–—~～·、和与及到进入在向为赴对（(@])(?<![\-－–—~～·、和与及] )西安交通大学""" +
        """(?!\s*(?:[\-－–—~～·、和与及）)]|出版社|学报|附属|第一附属|第二附属|口腔|校友|教育基金|$))\s*""",
)

private val QUOTED = Regex("""《[^《》]*(?:《[^《》]*》[^《》]*)*》|“[^“”]*”|「[^「」]*」""")

private val MUST_KEEP = Regex(
    """公示|名单|报名|截止|20\d{2}级|\d{2}级|20\d{2}届|学院|书院|预通知|补充|更正""" +
        """|延期|延长|推迟|取消|暂停|暂缓|停课|停开|调整|变更|第[一二三四五六七八九十\d]+[批轮期]""",
)
private val HOLLOW = Regex("""(?:下学期|上学期|下学年)?(?:有关|相关)?(?:工作|事项|安排|事宜|情况|活动|要求|说明)*""")
private const val BAD_START = "的、和与及并之）)】》”"
private const val BAD_END = "的、和与及并于（(【《“"
private val BRACKETS = listOf('（' to '）', '(' to ')', '《' to '》', '“' to '”', '【' to '】')
