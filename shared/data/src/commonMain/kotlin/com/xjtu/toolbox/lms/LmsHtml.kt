package com.xjtu.toolbox.lms

import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.html.dom.HtmlText

/** 零宽空格、软连字符：看不见，留着会让空段落不算空。 */
private val INVISIBLE = Regex("[\u200B\u00AD]")

/** 沿用正文换行规则，忽略 HTML 源码缩进，只在换行标签和块级元素后换行。 */
fun htmlToPlainText(html: String): String {
    val blocks = setOf("br", "p", "div", "li", "h1", "h2", "h3", "h4", "h5", "h6", "tr", "blockquote")
    val text = StringBuilder()
    // 不在 UI 线程递归深层嵌套的富文本。
    val root = HtmlDom.parseBody(html)
    val stack = ArrayDeque(listOf(root to root.childNodes().iterator()))
    while (stack.isNotEmpty()) {
        val (element, children) = stack.last()
        if (!children.hasNext()) {
            if (element.tag in blocks) text.append('\n')
            stack.removeLast()
            continue
        }
        when (val node = children.next()) {
            is HtmlText -> text.append(node.text())
            is HtmlElement -> stack.addLast(node to node.childNodes().iterator())
        }
    }
    return text.replace(INVISIBLE, "").lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
}
