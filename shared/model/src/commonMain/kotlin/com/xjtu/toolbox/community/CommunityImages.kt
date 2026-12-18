package com.xjtu.toolbox.community

/** 插入图片的 Markdown 前先限定 URL，防止链接闭合后注入其他 Markdown。 */
fun communityImageMarkdown(url: String): String {
    val value = url.trim()
    require(value.matches(Regex("https://[^/?#]+(?:[/?#].*)?")) && value.length <= 4096 && value.none { it.isWhitespace() || it in "<>\\\"" }) { "请输入有效的 HTTPS 图片地址" }
    return "\n![图片](<${value}>)\n"
}

private val MD_IMAGE_REGEX = Regex("""!\[[^\]]*]\(\s*<?(https?://[^)\s>]+)>?(?:\s+["'][^"']*["'])?\s*\)""")
private val HTML_IMG_REGEX = Regex("""<img\b[^>]*\bsrc\s*=\s*["'](https?://[^"'\s>]+)["']""", RegexOption.IGNORE_CASE)

/** 从帖子 Markdown 正文提取图片 URL（跳过代码块，按出现顺序去重）。 */
fun communityImageUrls(markdown: String): List<String> {
    if (markdown.isBlank()) return emptyList()
    val result = LinkedHashSet<String>()
    var fenced = false
    for (line in markdown.lines()) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            fenced = !fenced
            continue
        }
        if (fenced) continue
        MD_IMAGE_REGEX.findAll(line).forEach { m -> result += m.groupValues[1] }
        HTML_IMG_REGEX.findAll(line).forEach { m -> result += m.groupValues[1] }
    }
    return result.toList()
}

/** 社区预览已单独展示缩略图，纯文本摘要可跳过相同的图片记号。 */
fun withoutCommunityImages(markdown: String): String =
    Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE).replace(MD_IMAGE_REGEX.replace(markdown, ""), "")
