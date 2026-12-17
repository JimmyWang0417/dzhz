package com.xjtu.toolbox.library

import com.xjtu.toolbox.html.dom.HtmlDom
import kotlinx.io.IOException

/** The seat code supplies identifiers only. Neither client follows the original QR URL. */
object LibrarySeatPage {
    /** `/qavail/` 页面标题「西安交通大学图书馆图书预约系统」，座位不存在时也有。 */
    private const val PAGE_MARK = "图书馆图书预约系统"
    private val STATUS_RE = Regex("""座位号：\S+\s+预约状态:\s*(\S+)""")

    fun checked(html: String): LibrarySeatStatus {
        if (PAGE_MARK !in html) throw IOException("不是图书馆预约系统的页面")
        return parse(html)
    }

    internal fun parse(html: String): LibrarySeatStatus {
        if ("座位号" !in html) return LibrarySeatStatus.NotFound
        val text = HtmlDom.parseBody(html).text()
        val m = STATUS_RE.find(text) ?: return LibrarySeatStatus.NotFound
        return LibrarySeatStatus.Known(m.groupValues[1])
    }
}
