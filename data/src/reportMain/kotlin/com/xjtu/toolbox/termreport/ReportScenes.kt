package com.xjtu.toolbox.termreport

/**
 * 手账里的场景插画：入学、搂肩、抛帽、深夜的窗、节日的一碗面、离校、信封。
 * 年度手账用其中大部分；毕业那学期的学期手账用抛帽和搂肩（见 [Farewell]）。
 *
 * 画法守几条：
 * - 人只画背影，不画脸：谁看都能把自己放进去；
 * - 平涂、纸色，和年历主题一个调子；
 * - 动画只播一次、慢、缓出，停在最后一帧。写法是元素本身就是最后的样子，动画只写「从哪来」（`from`），
 *   所以导出定格（时长归零）和「减弱动态效果」（动画关掉）看到的都是完整的画；
 * - 都包在页面的逐块入场（`.r`）里：入场前整块透明，不会先闪一下终态。
 */
internal object ReportScene {
    private fun svg(kind: String, body: String) =
        """<svg class="yr-scene $kind" viewBox="0 0 320 180" aria-hidden="true">$body</svg>"""

    /** 抛帽：三个穿学位服的背影，帽子飞上天，彩纸落下。毕业学期的「毕业」页、年度手账明年毕业的「写给明年」页用。 */
    fun graduate(): String {
        fun person(x: Int, armL: Boolean, armR: Boolean) = buildString {
            if (armL) append("""<path d="M${x - 10} 142L${x - 22} 104" stroke="#2F3A5C" stroke-width="7" stroke-linecap="round"/>""")
            if (armR) append("""<path d="M${x + 10} 142L${x + 22} 104" stroke="#2F3A5C" stroke-width="7" stroke-linecap="round"/>""")
            append("""<path d="M${x - 21} 180L${x - 15} 138Q$x 128 ${x + 15} 138L${x + 21} 180Z" fill="#2F3A5C"/>""")
            append("""<path d="M${x - 8} 135L$x 154L${x + 8} 135" fill="none" stroke="#C0463F" stroke-width="3.5" stroke-linejoin="round"/>""")
            append("""<circle cx="$x" cy="122" r="11" fill="#2B2622"/>""")
        }
        fun cap(x: Int, y: Int, r: Int, i: Int, fx: Int, fr: Int) =
            """<g transform="translate($x $y) rotate($r)"><g class="sc-cap" style="--i:$i;--fx:${fx}px;--fr:${fr}deg">""" +
                """<path d="M-17 0L0-6.5L17 0L0 6.5Z" fill="#2B2622"/><path d="M-8 3h16v6h-16z" fill="#2B2622"/>""" +
                """<path d="M8 0q5 4 4 12" fill="none" stroke="#D9A21B" stroke-width="1.8" stroke-linecap="round"/></g></g>"""
        val confetti = listOf(
            Triple(70, 50, "#D9534F"), Triple(118, 30, "#2F80C8"), Triple(150, 62, "#D9A21B"), Triple(196, 26, "#2F9E6E"),
            Triple(236, 70, "#7D52C2"), Triple(270, 34, "#E07B39"), Triple(96, 84, "#2F9E6E"), Triple(214, 88, "#D9534F"),
        ).mapIndexed { i, (x, y, c) ->
            if (i % 2 == 0) """<rect class="sc-cf" style="--i:$i" x="$x" y="$y" width="6" height="3.5" rx="1" fill="$c" transform="rotate(${i * 37 % 90} $x $y)"/>"""
            else """<circle class="sc-cf" style="--i:$i" cx="$x" cy="$y" r="2.6" fill="$c"/>"""
        }.joinToString("")
        return svg("grad", """<rect width="320" height="180" fill="#FBEFD9"/>""" +
            """<circle cx="256" cy="46" r="30" fill="#F5C46B" opacity=".5"/>""" +
            """<path d="M0 128h40v-14h26v8h30v-18h22v24h84v-12h30v6h40v-10h48v52H0z" fill="#EBDDC2"/>""" +
            """<rect y="164" width="320" height="16" fill="#E4D3B4"/>""" +
            cap(104, 66, -18, 0, -16, -220) + cap(160, 44, 12, 1, 4, 260) + cap(214, 62, 24, 2, 18, -180) + confetti +
            person(110, armL = false, armR = true) + person(160, armL = true, armR = true) + person(210, armL = true, armR = false))
    }

    /** 入学：晨光里，一个拖着行李箱的背影走向校门。 */
    fun freshman(): String = svg("fresh", """<rect width="320" height="180" fill="#FDF3E1"/>""" +
        """<circle class="sc-rise" style="--dy:16px" cx="160" cy="58" r="30" fill="#F6C878" opacity=".75"/>""" +
        """<circle cx="56" cy="112" r="24" fill="#B9CC86"/><circle cx="34" cy="122" r="18" fill="#A7BE72"/>""" +
        """<circle cx="266" cy="112" r="24" fill="#B9CC86"/><circle cx="290" cy="122" r="18" fill="#A7BE72"/>""" +
        """<rect y="138" width="320" height="42" fill="#EADCC0"/>""" +
        """<path d="M128 180h64l-20-42h-24z" fill="#DCCBA8"/>""" +
        """<rect x="110" y="72" width="13" height="68" fill="#8C6146"/><rect x="197" y="72" width="13" height="68" fill="#8C6146"/>""" +
        """<rect x="102" y="64" width="116" height="12" rx="2" fill="#6E4B36"/>""" +
        """<rect x="138" y="50" width="44" height="14" rx="2" fill="#6E4B36"/><path d="M146 57h28" stroke="#F3E2BE" stroke-width="2" stroke-linecap="round"/>""" +
        """<g class="sc-walk"><path d="M152 168l2-22q6-5 12 0l2 22z" fill="#2B2622"/><circle cx="160" cy="138" r="7" fill="#2B2622"/>""" +
        """<path d="M155 148h10v11h-10z" fill="#7FA83A"/>""" +
        """<rect x="170" y="154" width="11" height="14" rx="2" fill="#D9534F"/><path d="M172 154v-5h7v5" fill="none" stroke="#2B2622" stroke-width="1.6"/></g>""")

    /** 深夜：整栋宿舍楼只有一扇窗亮着。 */
    fun night(): String {
        val windows = buildString {
            for (r in 0 until 4) for (c in 0 until 5) {
                if (r == 1 && c == 2) continue
                append("""<rect x="${82 + c * 34}" y="${70 + r * 26}" width="20" height="14" rx="1.5" fill="#2A2E43"/>""")
            }
        }
        val stars = listOf(30 to 26, 74 to 16, 118 to 34, 196 to 18, 230 to 54, 300 to 22, 286 to 70, 20 to 64)
            .mapIndexed { i, (x, y) -> """<circle class="sc-tw" style="--i:$i" cx="$x" cy="$y" r="${if (i % 3 == 0) 1.6 else 1.1}" fill="#F4E7C3"/>""" }
            .joinToString("")
        return svg("night", """<rect width="320" height="180" fill="#23273A"/>$stars""" +
            """<circle cx="262" cy="38" r="14" fill="#F4E7C3"/><circle cx="269" cy="33" r="13" fill="#23273A"/>""" +
            """<rect x="60" y="50" width="200" height="6" fill="#2B2F45"/><rect x="64" y="56" width="192" height="124" fill="#33374F"/>""" +
            windows +
            // 亮着的那扇：一圈暖光晕，窗里是灯光和伏案的小小侧影（人影要小，别把光挡住）
            """<g class="sc-lit"><rect x="136" y="82" width="48" height="42" rx="12" fill="#F2C76B" opacity=".16"/>""" +
            """<rect x="143" y="89" width="34" height="28" rx="8" fill="#F2C76B" opacity=".24"/>""" +
            """<rect x="150" y="96" width="20" height="14" rx="1.5" fill="#FFE7A3"/>""" +
            """<circle cx="155.5" cy="104.5" r="1.6" fill="#8C6146"/><path d="M153 110q2.5-4.5 5 0z" fill="#8C6146"/>""" +
            """<path d="M166 110v-5l2.5-1.5" fill="none" stroke="#8C6146" stroke-width="1"/><circle cx="168.5" cy="103.5" r="1.2" fill="#FFF6D8"/></g>""")
    }

    /** 节日留校：一碗冒热气的面；窗外中秋是月亮，过年是烟花。 */
    fun festival(moon: Boolean): String {
        val sky = if (moon) {
            """<circle class="sc-rise" style="--dy:26px" cx="222" cy="60" r="18" fill="#F4E7C3"/>""" +
                """<path d="M250 84q8-8 18-2q8-2 12 4z" fill="#3B486E"/>"""
        } else {
            fun burst(cx: Int, cy: Int, color: String, i: Int) =
                """<g class="sc-fw" style="--i:$i">""" + (0 until 10).joinToString("") { k ->
                    val a = k * 36.0 * kotlin.math.PI / 180.0
                    val x1 = cx + 5 * kotlin.math.cos(a); val y1 = cy + 5 * kotlin.math.sin(a)
                    val x2 = cx + 15 * kotlin.math.cos(a); val y2 = cy + 15 * kotlin.math.sin(a)
                    """<path d="M${x1.f()} ${y1.f()}L${x2.f()} ${y2.f()}" stroke="$color" stroke-width="2" stroke-linecap="round"/>"""
                } + "</g>"
            burst(214, 54, "#F2C76B", 0) + burst(262, 76, "#F08A7E", 1) + burst(250, 42, "#F6D58A", 2)
        }
        val bowl = if (moon) "#3F6FA8" else "#C0463F"
        val lantern = if (moon) "" else
            """<path d="M140 0v26" stroke="#8C6146" stroke-width="1.5"/><ellipse cx="140" cy="38" rx="13" ry="12" fill="#D9534F"/>""" +
                """<rect x="135" y="49" width="10" height="4" fill="#D9A21B"/><path d="M140 53v8" stroke="#D9A21B" stroke-width="1.5"/>"""
        return svg("fest", """<rect width="320" height="180" fill="#FBF3E4"/>""" +
            """<rect x="182" y="22" width="112" height="88" rx="6" fill="#2F3A5C"/>$sky""" +
            """<rect x="236" y="22" width="4" height="88" fill="#FBF3E4"/><rect x="182" y="22" width="112" height="88" rx="6" fill="none" stroke="#E7D3B0" stroke-width="4"/>""" +
            lantern +
            """<rect y="140" width="320" height="40" fill="#E7D3B0"/><rect y="140" width="320" height="3" fill="#DAC39C"/>""" +
            """<g fill="none" stroke="#B9AE9C" stroke-width="2.5" stroke-linecap="round">""" +
            """<path class="sc-steam" style="--i:0" pathLength="100" d="M132 118q-6-8 0-16t0-16"/>""" +
            """<path class="sc-steam" style="--i:1" pathLength="100" d="M150 114q-6-8 0-16t0-16"/>""" +
            """<path class="sc-steam" style="--i:2" pathLength="100" d="M168 118q-6-8 0-16t0-16"/></g>""" +
            """<path d="M104 128h92q-4 32-46 32t-46-32z" fill="$bowl"/><path d="M110 138h80" stroke="#FBF3E4" stroke-width="2" opacity=".5"/>""" +
            """<ellipse cx="150" cy="128" rx="46" ry="8" fill="#F3E2BE"/>""" +
            """<path d="M124 128q8-4 16 0t16 0 16 0" stroke="#E0B85A" stroke-width="3" fill="none"/>""" +
            """<path d="M200 124l42-36M206 128l42-36" stroke="#8C6146" stroke-width="3" stroke-linecap="round"/>""")
    }

    /** 离校与返校：脚印一路走到远处，地平线上一列火车开过。 */
    fun trip(): String {
        val steps = listOf(66 to 172, 84 to 164, 100 to 158, 118 to 150, 134 to 146, 150 to 140, 164 to 137, 178 to 133, 190 to 130)
            .mapIndexed { i, (x, y) ->
                val s = 1.0 - i * 0.07
                """<ellipse class="sc-fp" style="--i:$i" cx="${x + if (i % 2 == 0) -4 else 4}" cy="$y" rx="${(3.4 * s).f()}" ry="${(2 * s).f()}" fill="#B69C74"/>"""
            }.joinToString("")
        return svg("trip", """<rect width="320" height="180" fill="#F7E9D2"/>""" +
            """<circle cx="250" cy="104" r="24" fill="#F0A35E" opacity=".8"/>""" +
            """<path d="M0 110q40-14 80-4t90-6 80 4 70 2v14H0z" fill="#E6D2AE"/>""" +
            """<g class="sc-train"><rect x="40" y="104" width="34" height="12" rx="3" fill="#47546A"/><rect x="76" y="104" width="34" height="12" rx="3" fill="#47546A"/>""" +
            """<rect x="112" y="104" width="30" height="12" rx="3" fill="#47546A"/><path d="M142 104h8q6 0 6 6v6h-14z" fill="#47546A"/>""" +
            (0 until 9).joinToString("") { """<rect x="${44 + it * 12}" y="107" width="7" height="4" rx="1" fill="#F7E9D2"/>""" } + "</g>" +
            """<rect y="118" width="320" height="62" fill="#E8D7B6"/>""" + steps +
            """<g><path d="M198 128l1.5-13q3-3 6 0l1.5 13z" fill="#2B2622"/><circle cx="202.5" cy="111" r="4" fill="#2B2622"/>""" +
            """<rect x="208" y="121" width="6" height="7" rx="1" fill="#D9534F"/></g>""")
    }

    /** 两个人搂着肩坐在台阶上，远处是塔，夕阳落下去。毕业学期的「最后一次」、年度手账明年毕业的「你和这些同学」用。 */
    fun friends(): String = svg("friends", """<rect width="320" height="180" fill="#F7DFC2"/>""" +
        """<circle class="sc-rise" style="--dy:-18px" cx="232" cy="94" r="30" fill="#E58B4A" opacity=".85"/>""" +
        """<path class="sc-bird" d="M86 40q5-5 9 0q4-5 9 0" fill="none" stroke="#8C6146" stroke-width="1.6" stroke-linecap="round"/>""" +
        """<path class="sc-bird" style="animation-delay:.7s" d="M112 28q4-4 7 0q3-4 7 0" fill="none" stroke="#8C6146" stroke-width="1.4" stroke-linecap="round"/>""" +
        """<rect y="116" width="320" height="64" fill="#E6CCA6"/>""" +
        """<g fill="#A9805C"><rect x="214" y="52" width="9" height="66"/><path d="M211 54l7.5-20 7.5 20z"/>""" +
        """<rect x="30" y="96" width="62" height="22"/><rect x="40" y="88" width="20" height="8"/><rect x="252" y="100" width="58" height="18"/></g>""" +
        """<rect x="58" y="146" width="204" height="9" fill="#D8BE98"/><rect x="46" y="155" width="228" height="11" fill="#CDB089"/>""" +
        """<rect x="34" y="166" width="252" height="14" fill="#C4A57D"/>""" +
        """<g fill="#2B2622"><circle cx="142" cy="116" r="10"/><path d="M125 147q2-26 17-26t17 26z"/>""" +
        """<circle cx="176" cy="118" r="9.5"/><path d="M160 147q2-24 16-24t16 24z"/>""" +
        """<path d="M150 131q14-9 29-1l-1.5 5q-13-7-26 1z"/></g>""")

    /** 写给你：信封打开，信纸滑出来，字一行行写上。 */
    fun letter(): String {
        val lines = listOf(62, 74, 86, 98).mapIndexed { i, y ->
            """<path class="sc-ln" style="--i:$i" pathLength="100" d="M118 $y h${if (i == 3) 52 else 84}" stroke="#C9B48E" stroke-width="2.4" stroke-linecap="round"/>"""
        }.joinToString("")
        return svg("letter", """<rect width="320" height="180" fill="#FBF5EA"/>""" +
            """<path d="M246 40q14 8 10 26q-12-4-14-18z" fill="#B9CC86"/><path d="M247 41q6 10 8 24" stroke="#8FA65A" stroke-width="1.2" fill="none"/>""" +
            """<path d="M92 94L160 58L228 94Z" fill="#E2CFAE"/><rect x="92" y="94" width="136" height="72" rx="4" fill="#E9D9BC"/>""" +
            """<g class="sc-sheet"><rect x="106" y="44" width="108" height="96" rx="4" fill="#FFFDF8" stroke="#E2D4BA"/>$lines""" +
            """<path class="sc-ln" style="--i:4" pathLength="100" d="M176 116q6-6 10 0t10-2" stroke="#D9534F" stroke-width="2" fill="none" stroke-linecap="round"/></g>""" +
            """<path d="M92 112L160 142L228 112V166H92Z" fill="#F1E3C8"/><path d="M92 166L150 132M228 166L170 132" stroke="#E2CFAE" stroke-width="1.5"/>""" +
            """<circle cx="160" cy="142" r="7" fill="#D9534F"/><path d="M157 141.5q1.5-2.5 3 0q1.5-2.5 3 0q-1.5 3-3 4.5q-1.5-1.5-3-4.5z" fill="#FFFDF8"/>""")
    }

    private fun Double.f() = reportDecimal(this, 1)

    /** 插画的样式：大小随屏高收一收；动画都只写起点（见上面的说明）。 */
    const val CSS = """
.yr-scene{display:block;width:100%;max-width:340px;height:auto;margin:0 auto 14px;border-radius:20px;overflow:hidden;box-shadow:0 10px 28px rgba(80,60,30,.12)}
@media (max-height:760px){.yr-scene{max-width:280px;margin-bottom:10px}}
@media (max-height:660px){.yr-scene{max-width:220px;margin-bottom:6px}}
.yr-scene *{transform-box:fill-box;transform-origin:center}
.yr-scene .sc-steam,.yr-scene .sc-ln{stroke-dasharray:100;stroke-dashoffset:0}
section.on .yr-scene .sc-cap{animation:sc-cap 1.8s cubic-bezier(.18,.9,.32,1) calc(.35s + var(--i,0) * .12s) both}
@keyframes sc-cap{from{transform:translate(var(--fx,0px),90px) rotate(var(--fr,0deg));opacity:0}}
section.on .yr-scene .sc-cf{animation:sc-pop .55s cubic-bezier(.2,1.6,.4,1) calc(1.4s + var(--i,0) * .07s) both}
@keyframes sc-pop{from{transform:scale(0);opacity:0}}
section.on .yr-scene .sc-rise{animation:sc-rise 2.6s cubic-bezier(.2,.8,.3,1) .2s both}
@keyframes sc-rise{from{transform:translateY(var(--dy,18px));opacity:.25}}
section.on .yr-scene .sc-walk{animation:sc-walk 2s cubic-bezier(.2,.8,.3,1) .4s both}
@keyframes sc-walk{from{transform:translateY(26px) scale(1.3);opacity:0}}
section.on .yr-scene .sc-lit{animation:sc-lit 1.5s ease 1s both}
@keyframes sc-lit{0%{opacity:.05}35%{opacity:.6}50%{opacity:.2}100%{opacity:1}}
section.on .yr-scene .sc-tw{animation:sc-fade 1.4s ease calc(var(--i,0) * .16s) both}
@keyframes sc-fade{from{opacity:0}}
section.on .yr-scene .sc-steam{animation:sc-draw 1.8s ease calc(.7s + var(--i,0) * .35s) both}
@keyframes sc-draw{from{stroke-dashoffset:100;opacity:0}}
section.on .yr-scene .sc-fw{animation:sc-burst 1s cubic-bezier(.2,1.2,.4,1) calc(.6s + var(--i,0) * .5s) both}
@keyframes sc-burst{from{transform:scale(.1);opacity:0}}
section.on .yr-scene .sc-train{animation:sc-train 2.8s cubic-bezier(.3,.7,.3,1) .3s both}
@keyframes sc-train{from{transform:translateX(-110px)}}
section.on .yr-scene .sc-fp{animation:sc-fade .4s ease calc(.5s + var(--i,0) * .16s) both}
section.on .yr-scene .sc-sheet{animation:sc-sheet 1.5s cubic-bezier(.2,.9,.3,1) .5s both}
@keyframes sc-sheet{from{transform:translateY(56px)}}
section.on .yr-scene .sc-ln{animation:sc-draw .7s ease calc(1.6s + var(--i,0) * .2s) both}
section.on .yr-scene .sc-bird{animation:sc-bird 3s ease-out .5s both}
@keyframes sc-bird{from{transform:translate(-30px,10px);opacity:0}}
"""
}
