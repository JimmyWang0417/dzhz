package com.xjtu.toolbox.profile

/**
 * 个人档案页学生资料的字段分级（#721）。分级按字段名写死，默认从严：
 * 学校新增的、认不出的字段一律按「敏感」处理——宁可多藏一行，也不能把隐私漏出去。
 */
enum class StudentFieldLevel {
    /** 公开：学院、专业、班级、年级、辅导员等，直接显示，小岱可读。 */
    PUBLIC,

    /** 个人：手机号、邮箱、宿舍、生源地等，遮挡显示（138\*\*\*\*1234），点一下看完整。 */
    PERSONAL,

    /** 敏感：身份证号、家庭住址、父母姓名与电话等，默认不显示，系统验证后才看、60 秒自动隐藏。 */
    SENSITIVE,
}

/** ss「基本信息」里分栏的口径：家庭成员、教育经历整栏从严。 */
enum class StudentInfoPartScope {
    /** 基本信息栏目：按字段名分级。 */
    BASE,

    /** 家庭成员、教育经历：整栏都按敏感处理（父母的姓名电话、就读经历都是家庭隐私）。 */
    RESTRICTED,
}

/**
 * 字段名 → 分级的匹配表。匹配的是学校表单里配置的栏目名（caption）：
 * 先按敏感关键词从严（「父亲姓名」「家长电话」这类复合字段不管带什么字眼都算敏感），
 * 再放行「辅导员/班主任」这个公开例外（他们的名字与联系方式跟着头衔走），
 * 然后才是个人、公开；都没匹配上就落在默认的敏感。
 */
internal object StudentInfoPrivacy {

    /** 公开字段：学籍结构与人。 */
    private val publicKeywords = listOf(
        "学院", "院系", "系别", "专业", "班级", "年级", "书院", "学制", "校区", "入学",
        "辅导员", "班主任", "姓名", "学号", "培养方案",
        "学籍", "类别", "层次", "性别", "邮政编码", "邮编",
    )

    /** 个人字段：只定位到本人的联系方式与住处，值会先遮挡。 */
    private val personalKeywords = listOf(
        "手机", "电话", "邮箱", "信箱", "邮件", "email", "宿舍", "寝室", "公寓", "床位", "生源地", "qq", "微信",
    )

    /** 敏感字段：验证后才显示；导出直接不进。 */
    private val sensitiveKeywords = listOf(
        "身份证", "证件", "护照", "户口", "户籍", "籍贯", "出生", "住址", "地址",
        "血型", "政治面貌", "民族", "宗教", "婚姻", "兵役", "家庭", "父母", "父亲", "母亲", "家长",
        "病史", "健康", "残疾", "照片", "履历", "经历",
    )

    /** [caption] 是学校返回的栏目名，[code] 是字段码（如 XSBH），认不出的一律敏感。 */
    fun levelOf(caption: String, scope: StudentInfoPartScope = StudentInfoPartScope.BASE): StudentFieldLevel {
        if (scope == StudentInfoPartScope.RESTRICTED) return StudentFieldLevel.SENSITIVE
        val text = caption.trim()
        if (text.isEmpty()) return StudentFieldLevel.SENSITIVE
        val lower = text.lowercase()
        // 敏感优先：「父亲姓名」不能因为带「姓名」漏成公开，「家庭联系电话」不能因为带「电话」漏成个人
        if (sensitiveKeywords.any { text.contains(it, ignoreCase = true) || lower.contains(it) }) return StudentFieldLevel.SENSITIVE
        // 公开例外：辅导员/班主任的名字与联系方式跟着头衔走
        if ("辅导员" in text || "班主任" in text) return StudentFieldLevel.PUBLIC
        if (personalKeywords.any { text.contains(it, ignoreCase = true) || lower.contains(it) }) return StudentFieldLevel.PERSONAL
        if (publicKeywords.any { text.contains(it, ignoreCase = true) || lower.contains(it) }) return StudentFieldLevel.PUBLIC
        return StudentFieldLevel.SENSITIVE
    }

    /**
     * 个人级值的遮挡。手机号保前 3 后 2（138\*\*\*\*1234），邮箱保前两位和域名，
     * 其余只留前两位——住址、生源地这类后半截就是定位信息，一律不露。
     */
    fun maskValue(value: String): String {
        val v = value.trim()
        if (v.isEmpty()) return v
        val digits = v.filter { it.isDigit() }
        if (digits.length >= 7 && digits.length * 2 >= v.length) {
            // 按「数字在原串里的位置」逐个遮挡：前 3 后 2 保留，中间全打星。
            // 不能用去空格后的连续数字去 replace——「138-1234-5678」里没有这个连续子串。
            val maskedDigits = buildString {
                digits.forEachIndexed { i, c ->
                    append(if (i < 3 || i >= digits.length - 2) c else '*')
                }
            }
            var di = 0
            return buildString {
                v.forEach { ch ->
                    if (ch.isDigit()) append(maskedDigits[di++]) else append(ch)
                }
            }
        }
        val at = v.indexOf('@')
        if (at > 0) {
            val local = v.take(at)
            return if (local.length <= 2) "${local.take(1)}**${v.substring(at)}" else "${local.take(2)}***${v.substring(at)}"
        }
        return if (v.length <= 2) "**" else v.take(2) + "****"
    }
}
