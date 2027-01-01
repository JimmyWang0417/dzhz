package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.decodeUrlComponentOrNull

/** 前面可以带 86。 */
private val PHONE = Regex("""(?<!\d)(?:(?:00)?86)?1[3-9]\d{9}(?!\d)""")

/** 中间八位得是真日期，不然动态、文章的长编号也会算进来。 */
private val ID_CARD = Regex("""(?<!\d)[1-9]\d{5}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx](?!\d)""")

/** 10 位、以年级开头；秒级时间戳以 17 开头，不会误报。 */
private val STUDENT_ID = Regex("""(?<!\d)[2-4]\d{9}(?!\d)""")

/** 一段文字里疑似的个人信息，只看样子。 */
fun personalDataHints(text: String): List<String> = listOfNotNull(
    "手机号".takeIf { PHONE.containsMatchIn(text) },
    "身份证号".takeIf { ID_CARD.containsMatchIn(text) },
    "学号".takeIf { STUDENT_ID.containsMatchIn(text) },
)

/** 本人的学号和真实姓名，用来认出它们有没有被写进网址；不知道的留空。 */
class OwnIdentity(val studentId: String = "", val name: String = "") {
    companion object {
        /** [numbers] 是学籍、校园卡上的学号。都没有才用登录名 [account]，它也可能是手机号，那样就不当学号。 */
        fun of(account: String, name: String, vararg numbers: String?) =
            OwnIdentity(numbers.firstOrNull { !it.isNullOrBlank() } ?: account.takeUnless { PHONE.matches(it) }.orEmpty(), name)
    }
}

/**
 * [url] 里带着本人的哪几样信息：学号、姓名按 [own] 比，手机号、身份证号只能看样子，所以写「疑似」，[recorded] 是这次对话读出来过的个人资料（值到栏目名）。
 * 学号不看样子：网页编号也常是十位数字。转义过几层的都解开再看。
 */
fun personalDataInUrl(url: String, own: OwnIdentity, recorded: Map<String, String> = emptyMap()): List<String> {
    val layers = generateSequence(url, ::unescapeOnce).take(MAX_ESCAPES + 1).toList()
    // 参数里的空格常写成加号
    val seen = (layers + layers.last().replace('+', ' ')).joinToString("\n")
    fun has(value: String, least: Int) = value.trim().let { it.length >= least && seen.contains(it, ignoreCase = true) }
    return buildList {
        if (has(own.studentId, 2)) add("学号")
        if (hasName(seen, own.name.trim())) add("姓名")
        (personalDataHints(seen) - "学号").forEach { add("疑似$it") }
        recorded.forEach { (value, label) -> if (has(value, LEAST_RECORDED)) add(label) }
    }.distinct()
}

/** 打开 [url] 前要不要问：只在里面带着本人信息时问，别的网址都直接打开。 */
fun pageApproval(url: String, own: OwnIdentity): ToolApproval? {
    val found = personalDataInUrl(url, own, StudentInfoMasking.recorded())
    if (found.isEmpty()) return null
    return ToolApproval("允许小岱打开这个网页？", "网址：$url\n里面带有：${found.joinToString("、")}。", ToolApproval.Kind.OUTBOUND)
}

/** 字母写的姓名前后得断开，太短的不比：「ALI」不能算进 alibaba.com。 */
private fun hasName(text: String, name: String): Boolean = when {
    name.length < 2 -> false
    name.any { it.code >= 0x2E80 } -> name in text
    name.length < 4 -> false
    else -> Regex("(?<![A-Za-z])${Regex.escape(name)}(?![A-Za-z])", RegexOption.IGNORE_CASE).containsMatchIn(text)
}

/** 资料里的短值多是地名、民族这类常用词，出现在网址里说明不了什么。 */
private const val LEAST_RECORDED = 4
private const val MAX_ESCAPES = 4
private val ESCAPED = Regex("(?:%[0-9A-Fa-f]{2})+")

/** 解一层百分号转义，写坏的那几个照原样留着；没有可解的返回 null。 */
private fun unescapeOnce(text: String): String? =
    text.replace(ESCAPED) { decodeUrlComponentOrNull(it.value) ?: it.value }.takeIf { it != text }
