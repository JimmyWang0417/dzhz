package com.xjtu.toolbox.ui.markdown

internal fun htmlAttr(attrs: String, name: String): String? =
    Regex("""\b$name\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)

private val HTML_COMMENT = Regex("""<!--.*?-->""")
internal val HTML_IMG = Regex("""<img\b([^>]*?)/?>""", RegexOption.IGNORE_CASE)
private val HTML_LINK = Regex("""<a\b([^>]*)>(.*?)</a\s*>""", RegexOption.IGNORE_CASE)
private val HTML_HEADING_START = Regex("""^((?:\s*>)*\s*)<h([1-6])\b[^>]*>""", RegexOption.IGNORE_CASE)
private val HTML_HR_LINE = Regex("""^((?:\s*>)*\s*)<hr\b[^>]*>\s*$""", RegexOption.IGNORE_CASE)
private val HTML_LIST_ITEM = Regex("""<li\b[^>]*>""", RegexOption.IGNORE_CASE)
private val HTML_CELL = Regex("""<(?:td|th)\b[^>]*>""", RegexOption.IGNORE_CASE)
private val HTML_SUMMARY = Regex("""<summary\b[^>]*>""", RegexOption.IGNORE_CASE)
private val HTML_INLINE = Regex("""</?(b|strong|i|em|code|kbd|tt|s|del|strike|br)\b[^>]*>""", RegexOption.IGNORE_CASE)
// 只有排版作用、去掉标签留文字的
private val HTML_DROP_TAG = Regex(
    """</?(?:details|summary|div|p|center|span|font|sub|sup|small|big|u|ins|mark|abbr|cite|q|samp|var|dfn|picture|source|video|audio|""" +
        """table|thead|tbody|tfoot|tr|td|th|caption|colgroup|col|ul|ol|li|dl|dt|dd|pre|blockquote|section|article|header|footer|figure|figcaption|""" +
        """a|h[1-6]|hr|img|wbr)\b[^>]*>""",
    RegexOption.IGNORE_CASE,
)
private val HTML_ENTITY = Regex("""&(?:#(\d{1,7})|#[xX]([0-9a-fA-F]{1,6})|([a-zA-Z]+));""")
private val EMOJI_CODE = Regex("""(?<![\w:]):([a-z0-9_+-]{1,40}):(?![\w:])""")
private val LINE_QUOTE_PREFIX = Regex("""^\s*(?:>\s?)*""")

private val HTML_NAMED_ENTITIES = mapOf(
    "lt" to "<",
    "gt" to ">",
    "amp" to "&",
    "quot" to "\"",
    "apos" to "'",
    "nbsp" to "\u00A0",
)

/**
 * 渲染库不认 HTML：行内标签被吞掉，块级 HTML（如 `<details>`）连同同一行的文字整块不显示。
 * 这里把 GitHub 帖子常见的写法换成等价 Markdown：`<b>`/`<i>`/`<code>`/`<kbd>`/`<del>` 换成对应记号，
 * `<a>`/`<img>` 换成链接和图片，`<h1>`~`<h6>`/`<hr>`/`<br>`/`<li>` 换成标题、分隔线、换行、列表点，
 * 其余排版标签去掉留文字，注释删掉，HTML 实体和常用 emoji 短码解码。行首的 `<details>` 由
 * [splitPostParts] 切成折叠卡片，这里只兜底处理夹在别处的摘要。
 */
fun githubHtmlToMarkdown(markdown: String): String {
    if ('<' !in markdown && '&' !in markdown && ':' !in markdown) return markdown
    return mapOutsideCodeIn(markdown) { text, line -> convertHtmlFragment(text, line) }
}

private fun convertHtmlFragment(text: String, line: String): String {
    var s = HTML_COMMENT.replace(text, "")
    s = HTML_HR_LINE.replace(s) { "${it.groupValues[1]}***" }
    s = HTML_HEADING_START.replace(s) { "${it.groupValues[1]}${"#".repeat(it.groupValues[2].toInt())} " }
    s = HTML_IMG.replace(s, ::replaceHtmlImg)
    s = HTML_LINK.replace(s, ::replaceHtmlLink)
    s = HTML_LIST_ITEM.replace(s, "• ")
    s = HTML_CELL.replace(s, " ")
    s = HTML_SUMMARY.replace(s, "▸ ")
    val isTable = line.replace(LINE_QUOTE_PREFIX, "").trimStart().startsWith("|")
    val quotePrefix = LINE_QUOTE_PREFIX.find(line)?.value.orEmpty()
    s = HTML_INLINE.replace(s) { inlineTagMarker(it.groupValues[1], isTable, quotePrefix) }
    s = HTML_DROP_TAG.replace(s, "")
    s = EMOJI_CODE.replace(s) { m -> EMOJI[m.groupValues[1]] ?: m.value }
    return HTML_ENTITY.replace(s) { m -> decodeEntity(m) ?: m.value }
}

private fun replaceHtmlImg(m: MatchResult): String {
    val src = htmlAttr(m.groupValues[1], "src")?.takeIf { it.startsWith("https://") } ?: return ""
    return "![${escapeMarkdown(htmlAttr(m.groupValues[1], "alt").orEmpty())}]($src)"
}

private fun replaceHtmlLink(m: MatchResult): String {
    val href = htmlAttr(m.groupValues[1], "href")?.takeIf { it.isNotBlank() && ' ' !in it }
    val label = m.groupValues[2].trim().ifEmpty { href.orEmpty() }
    return if (href == null) label else "[$label]($href)"
}

private fun inlineTagMarker(tag: String, isTable: Boolean, quotePrefix: String): String = when (tag.lowercase()) {
    "b", "strong" -> "**"
    "i", "em" -> "*"
    "code", "kbd", "tt" -> "`"
    "s", "del", "strike" -> "~~"
    // 表格一行不能断开；别处换成真换行，续上这一行的引用前缀
    else -> if (isTable) " " else "\n$quotePrefix"
}

/** GitHub 常用的 emoji 短码；不认识的照原样留着（`:core:` 这类模块名也不会被误换）。 */
private val EMOJI = mapOf(
    "+1" to "👍", "-1" to "👎", "thumbsup" to "👍", "thumbsdown" to "👎", "smile" to "😄", "smiley" to "😃",
    "grinning" to "😀", "grin" to "😁", "laughing" to "😆", "joy" to "😂", "rofl" to "🤣", "wink" to "😉", "blush" to "😊",
    "slightly_smiling_face" to "🙂", "upside_down_face" to "🙃", "innocent" to "😇", "heart_eyes" to "😍",
    "star_struck" to "🤩", "sunglasses" to "😎", "partying_face" to "🥳", "thinking" to "🤔", "confused" to "😕",
    "sweat_smile" to "😅", "sweat" to "😓", "cry" to "😢", "sob" to "😭", "rage" to "😡", "scream" to "😱",
    "see_no_evil" to "🙈", "facepalm" to "🤦", "shrug" to "🤷", "heart" to "❤️", "broken_heart" to "💔",
    "rocket" to "🚀", "tada" to "🎉", "fire" to "🔥", "star" to "⭐", "star2" to "🌟", "sparkles" to "✨", "eyes" to "👀",
    "pray" to "🙏", "clap" to "👏", "ok_hand" to "👌", "muscle" to "💪", "raised_hands" to "🙌", "wave" to "👋",
    "point_right" to "👉", "point_up" to "☝️", "100" to "💯", "bug" to "🐛", "beetle" to "🐞", "warning" to "⚠️",
    "x" to "❌", "white_check_mark" to "✅", "heavy_check_mark" to "✔️", "question" to "❓", "exclamation" to "❗",
    "bulb" to "💡", "memo" to "📝", "pencil2" to "✏️", "wrench" to "🔧", "hammer" to "🔨", "construction" to "🚧",
    "zap" to "⚡", "boom" to "💥", "coffee" to "☕", "lock" to "🔒", "unlock" to "🔓", "key" to "🔑", "link" to "🔗",
    "calendar" to "📅", "book" to "📖", "books" to "📚", "mag" to "🔍", "gift" to "🎁", "trophy" to "🏆", "medal" to "🏅",
    "bell" to "🔔", "pushpin" to "📌", "chart_with_upwards_trend" to "📈", "recycle" to "♻️", "art" to "🎨",
    "package" to "📦", "hourglass" to "⌛", "alarm_clock" to "⏰", "moon" to "🌙", "sunny" to "☀️", "rainbow" to "🌈",
    "cat" to "🐱", "dog" to "🐶", "new" to "🆕", "sos" to "🆘", "no_entry" to "⛔", "information_source" to "ℹ️",
)

private fun decodeEntity(m: MatchResult): String? {
    val (dec, hex, name) = m.destructured
    val code = dec.toIntOrNull() ?: hex.toIntOrNull(16)
    val text = if (code != null) decodeCodePoint(code) else HTML_NAMED_ENTITIES[name.lowercase()]
    text ?: return null
    // 解出来的是 Markdown / HTML 记号就转义，免得 `&lt;b&gt;` 又变回标签
    return if (text.length == 1 && text[0] in "<>&\\`*_[]") "\\$text" else text
}

private fun decodeCodePoint(code: Int): String? = when (code) {
    in 1..0xFFFF -> code.toChar().toString()
    in 0x10000..0x10FFFF -> {
        val offset = code - 0x10000
        charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
    }
    else -> null
}

internal fun escapeMarkdown(text: String): String =
    text.replace(Regex("""[\\`*_\[\]<>]""")) { "\\" + it.value }
