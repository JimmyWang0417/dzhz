package com.xjtu.toolbox.ui.heroart

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.datetime.LocalDateTime

/** 液体头图的参数，对应 `LiquidBackground` 的同名参数。 */
@Immutable
data class LiquidMood(val colors: LiquidColors, val seed: Float, val speed: Float, val crease: Float, val animated: Boolean = true) {
    companion object {
        /**
         * 跟着时间走的一份：颜色以一天时段的配色为底、掺一部分 [primary]，再按深浅模式和天色明暗压；形状每天换一种。
         * [tension] 是手头的事有多急（0 从容 → 1 马上开始），越急流得越快、折痕越深。
         */
        fun at(now: LocalDateTime, primary: Color, dark: Boolean, tension: Float = 0f): LiquidMood {
            val hour = now.hour + now.minute / 60f
            // 6 点到 22 点之间按正弦升落，正午 1，夜里 0
            val daylight = sin((hour - 6f) / 16f * PI).toFloat().coerceIn(0f, 1f)
            val day = Random(now.date.toEpochDays())
            val shade = (if (dark) 0.4f else 0.2f) + 0.25f * (1f - daylight)
            val base = paletteAt(hour)
            // 主题色只掺一部分，份量每天略有不同；底色跟着一天的时段走
            val tint = 0.25f + 0.2f * day.nextFloat()
            fun mix(c: Color) = lerp(c, primary, tint)
            return LiquidMood(
                LiquidColors(
                    dark = lerp(mix(base.dark), Color.Black, 0.3f + 0.4f * shade),
                    mid = lerp(mix(base.mid), Color.Black, shade).capLuminance(0.2f),
                    // 白字压在最亮处也要立得住
                    light = lerp(mix(base.light), Color.Black, 0.5f * shade).capLuminance(0.36f),
                ),
                seed = day.nextFloat() * 20f,
                speed = (0.55f + 0.35f * daylight + 0.6f * tension) * (0.9f + 0.2f * day.nextFloat()),
                crease = 0.5f + 0.9f * tension,
            )
        }

        /** 自选的一组颜色，压暗到白字看得清。`LiquidPalettes.ClassicMidnight` 已经按白字校过，直接用，不要再压。 */
        fun readable(colors: LiquidColors) =
            LiquidColors(colors.dark.capLuminance(0.06f), colors.mid.capLuminance(0.2f), colors.light.capLuminance(0.36f))
    }
}

/** 一天里的底色：夜里午夜蓝，清晨蜜橙，上午湖绿，午后回到蓝，傍晚粉，入夜紫。相邻两档之间渐变。 */
private val DayPalettes = listOf(
    0f to LiquidPalettes.Midnight, 6f to LiquidPalettes.Honey, 9f to LiquidPalettes.Lagoon,
    14f to LiquidPalettes.Midnight, 18f to LiquidPalettes.Blossom, 21f to LiquidPalettes.Orchid,
    24f to LiquidPalettes.Midnight,
)

private fun paletteAt(hour: Float): LiquidColors {
    val i = DayPalettes.indexOfLast { it.first <= hour }.coerceIn(0, DayPalettes.lastIndex - 1)
    val (h0, a) = DayPalettes[i]
    val (h1, b) = DayPalettes[i + 1]
    val t = ((hour - h0) / (h1 - h0)).coerceIn(0f, 1f)
    return LiquidColors(lerp(a.dark, b.dark, t), lerp(a.mid, b.mid, t), lerp(a.light, b.light, t))
}

private fun Color.capLuminance(max: Float): Color {
    var c = this
    repeat(8) { if (c.luminance() > max) c = lerp(c, Color.Black, 0.15f) }
    return c
}
