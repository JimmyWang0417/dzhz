// l10n-ignore-file — 生成中文手账文档的 HTML 模板，正文与历史手账使用相同语言。
package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

/** "2025-09" → 「9 月」 */
internal fun monthName(ym: String) = "${ym.takeLast(2).trimStart('0')} 月"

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
            // 数字落定那一下，从它身后扩散一圈光环，再用笔随手圈一下
            val ringed = html.removeSuffix("</div>") + HAND_RING + "</div>"
            sb.append("<div class=\"r rv\" style=\"transition-delay:${n * 75}ms;--land:${n * 75 + 650}ms\"><i class=\"burst\"></i>").append(ringed).append("</div>")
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
        raw("<div class=\"quote\">${if (gpaDelta) sensDecimals(esc(t)) else sensHtml(t)}$HAND_UNDERLINE</div>")
    /** 一句引文：手写体，后面跟作者和出处。每页最多一句，放在场景描写之后，不放进框里。 */
    fun cite(q: Pair<String, String>) = cite(q.first, q.second)
    fun cite(text: String, by: String) =
        raw("<figure class=\"cite\"><blockquote class=\"hand\">${esc(text)}</blockquote><figcaption>—— ${esc(by)}</figcaption></figure>")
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
            append("M0 %.1f".formatReportFields(h))
            dates.forEachIndexed { i, d -> append(" L%.1f %.1f L%.1f %.1f".formatReportFields(x(d), y(i), x(d), y(i + 1))) }
            append(" L%.1f %.1f".formatReportFields(w, y(dates.size)))
        }
        val dots = marks.filter { it in 1..dates.size }.joinToString("") { n ->
            val cx = x(dates[n - 1]); val cy = y(n)
            "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\" class=\"mk\"/><text x=\"%.1f\" y=\"%.1f\" text-anchor=\"%s\">$n</text>".formatReportFields(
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
            val a = (h / 24.0 * 360 - 90) * kotlin.math.PI / 180.0
            return cx + rr * kotlin.math.cos(a) to cy + rr * kotlin.math.sin(a)
        }
        val span = ((to - from) % 24 + 24) % 24
        val (x1, y1) = pt(from)
        val (x2, y2) = pt(from + span)
        val large = if (span > 12) 1 else 0
        val ticks = (0 until 24).joinToString("") { h ->
            val (ax, ay) = pt(h.toFloat(), r + 10)
            val (bx, by) = pt(h.toFloat(), r + if (h % 6 == 0) 15 else 12)
            "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" class=\"tick${if (h % 6 == 0) " major" else ""}\"/>".formatReportFields(ax, ay, bx, by)
        }
        val nums = listOf(0, 6, 12, 18).joinToString("") { h ->
            val (x, y) = pt(h.toFloat(), r - 14)
            "<text x=\"%.1f\" y=\"%.1f\">$h</text>".formatReportFields(x, y + 4)
        }
        val dot = { x: Double, y: Double, cls: String -> "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"5.5\" class=\"$cls\"/>".formatReportFields(x, y) }
        raw(
            "<div class=\"clockrow\"><svg class=\"clock\" viewBox=\"0 0 140 140\"><circle cx=\"70\" cy=\"70\" r=\"52\" class=\"face\"/>$ticks$nums" +
                "<path pathLength=\"100\" class=\"arc\" d=\"M%.1f %.1fA52 52 0 $large 1 %.1f %.1f\"/>".formatReportFields(x1, y1, x2, y2) +
                dot(x1, y1, "d1") + (if (toLabel.isNotEmpty()) dot(x2, y2, "d2") else "") +
                "</svg><div><div class=\"ctime\">${esc(fromLabel)}${if (toLabel.isNotEmpty()) "<span> → </span>${esc(toLabel)}" else ""}</div>" +
                "<div class=\"small\">${esc(caption)}</div></div></div>",
        )
    }

    /** 雷达图：各维度 0–1。 */
    fun radar(axes: List<Pair<String, Float>>) {
        val cx = 130.0; val cy = 112.0; val r = 76.0
        fun pt(i: Int, v: Double): Pair<Double, Double> {
            val a = kotlin.math.PI * 2 * i / axes.size - kotlin.math.PI / 2
            return cx + r * v * kotlin.math.cos(a) to cy + r * v * kotlin.math.sin(a)
        }
        fun poly(v: (Int) -> Double) = axes.indices.joinToString(" ") { i -> pt(i, v(i)).let { (x, y) -> "%.1f,%.1f".formatReportFields(x, y) } }
        val grid = listOf(0.33, 0.66, 1.0).joinToString("") { s -> "<polygon class=\"grid\" points=\"${poly { s }}\"/>" }
        val spokes = axes.indices.joinToString("") { i -> pt(i, 1.0).let { (x, y) -> "<line class=\"grid\" x1=\"$cx\" y1=\"$cy\" x2=\"%.1f\" y2=\"%.1f\"/>".formatReportFields(x, y) } }
        val labels = axes.withIndex().joinToString("") { (i, a) ->
            val (x, y) = pt(i, 1.22)
            "<text x=\"%.1f\" y=\"%.1f\">${esc(a.first)}</text>".formatReportFields(x, y + 4)
        }
        val dots = axes.withIndex().joinToString("") { (i, a) ->
            pt(i, a.second.toDouble()).let { (x, y) -> "<circle class=\"pt\" cx=\"%.1f\" cy=\"%.1f\" r=\"3.5\"/>".formatReportFields(x, y) }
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
    /** 画在背景层里的装饰（年度总结季节页的花瓣、落叶、雪），不占内容的排版。 */
    decor: String = "",
    /** 一屏放不下时，页面脚本按优先级藏掉次要内容（见 JS 里的 fitSlides），保证一页就是一屏。 */
    fit: Boolean = false,
    build: SlideBuilder.() -> Unit,
): String {
    val builder = SlideBuilder().apply { build() }
    val art = hero?.takeIf { builder.items <= 8 }
    val content = builder.apply { flush() }.sb
    val idAttr = id?.let { " id=\"${esc(it)}\"" }.orEmpty() + (if (builder.celebrate) " data-celebrate=\"1\"" else "") +
        if (fit) " data-fit=\"1\"" else ""
    return "<section$idAttr data-toc=\"${esc(toc)}\" style=\"background:linear-gradient(165deg,$from,$to);--a:$accent\">" +
        "<div class=\"bg\"><b class=\"glow g1\"></b><b class=\"glow g2\"></b>$decor</div>" +
        "<div class=\"wrap\">${art?.let { "<div class=\"r hero\">${it.svg}</div>" }.orEmpty()}$content</div></section>"
}
