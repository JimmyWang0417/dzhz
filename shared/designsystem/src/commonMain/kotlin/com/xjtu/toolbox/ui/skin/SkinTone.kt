package com.xjtu.toolbox.ui.skin

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.xjtu.toolbox.ui.theme.contrast
import com.xjtu.toolbox.ui.theme.readableOn
import top.yukonga.miuix.kmp.theme.Colors

/**
 * 一套主题在某个明暗档下的全部颜色。作者只给主色和背景色，其余由 [deriveSkinTone] 推出来，
 * 承字的几个都保证和底色拉得开（见 [READABLE]）。红色不在这里：不及格、删除用系统的红，主题改不了。
 */
@Immutable
data class SkinTone(
    val dark: Boolean,
    /** 作者挑的主色，用在选中块、开关这类整块上色的地方。 */
    val accent: Color,
    val onAccent: Color,
    /** 当字、当按钮底用的主色：主色太浅时压深、太暗时提亮到看得清。 */
    val primary: Color,
    val background: Color,
    val card: Color,
    val ink: Color,
    val summary: Color,
    /** 卡片描边。 */
    val outline: Color,
) {
    /** 卡片画面底色上的小字：各张底色不同，取正文色打薄一点，比 [summary] 稳。 */
    val summaryOnScene: Color get() = ink.copy(alpha = 0.74f)
}

/** 当前主题的颜色；没选主题时为 null，各处照原来的样子画。 */
val LocalSkinTone = staticCompositionLocalOf<SkinTone?> { null }

/** 承字颜色和底色的最低对比度，比 WCAG AA 的 4.5 略高，留一点取整的余量。 */
internal const val READABLE = 4.6f

fun deriveSkinTone(accent: Color, background: Color, dark: Boolean): SkinTone {
    val card = if (dark) lerp(background, Color.White, 0.07f) else lerp(background, Color.White, 0.94f)
    val ink = if (dark) lerp(Color.White, accent, 0.12f) else accent.deepen(0.28f)
    return SkinTone(
        dark = dark,
        accent = accent,
        onAccent = readableOn(accent, preferred = if (dark) accent.deepen(0.22f) else ink),
        primary = accent.readable(against = listOf(card, background), dark = dark),
        background = background,
        card = card,
        ink = ink,
        summary = stepUntilReadable(lerp(ink, background, 0.42f), ink, listOf(card, background)),
        outline = if (dark) Color.White.copy(alpha = 0.10f) else lerp(background, accent, 0.34f),
    )
}

/** 色相不变，压到 [value] 这么亮、饱和度提到至少 0.5：直接混黑会发灰发脏。 */
private fun Color.deepen(value: Float): Color {
    val (h, s, _) = toHsv()
    return Color.hsv(h, if (s < 0.08f) s else s.coerceAtLeast(0.5f), value)
}

/** 沿着同一个色相压深（浅色）或提亮（深色），直到在 [against] 上都看得清。 */
private fun Color.readable(against: List<Color>, dark: Boolean): Color {
    if (against.all { contrast(this, it) >= READABLE }) return this
    if (dark) return stepUntilReadable(this, Color.White, against)
    val (h, s, v) = toHsv()
    val sat = if (s < 0.08f) s else s.coerceAtLeast(0.78f)
    var value = v
    while (value > 0.1f) {
        val c = Color.hsv(h, sat, value)
        if (against.all { contrast(c, it) >= READABLE }) return c
        value -= 0.02f
    }
    return Color.hsv(h, sat, 0.1f)
}

private fun stepUntilReadable(from: Color, toward: Color, against: List<Color>): Color {
    for (i in 0..20) {
        val c = lerp(from, toward, i / 20f)
        if (against.all { contrast(c, it) >= READABLE }) return c
    }
    return toward
}

internal fun Color.toHsv(): Triple<Float, Float, Float> {
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val d = max - min
    val h = when {
        d == 0f -> 0f
        max == red -> 60f * (((green - blue) / d) % 6f)
        max == green -> 60f * ((blue - red) / d + 2f)
        else -> 60f * ((red - green) / d + 4f)
    }
    return Triple((h + 360f) % 360f, if (max == 0f) 0f else d / max, max)
}

/** 深色底上系统的红太暗，提亮一档；浅色照旧。主题作者改不了红色。 */
private val ErrorOnDark = Color(0xFFFF8F80)

/** 灌进 MIUIX 的配色：用它的控件自动跟着变。 */
internal fun SkinTone.applyTo(base: Colors): Colors = base.copy(
    primary = primary,
    onPrimary = readableOn(primary, preferred = Color.White),
    error = if (dark) ErrorOnDark else base.error,
    primaryVariant = lerp(primary, ink, 0.22f),
    primaryContainer = primary,
    onPrimaryContainer = readableOn(primary, preferred = Color.White),
    background = background,
    onBackground = ink,
    onBackgroundVariant = summary,
    surface = background,
    onSurface = ink,
    surfaceVariant = card,
    onSurfaceSecondary = summary,
    onSurfaceVariantSummary = summary,
    onSurfaceVariantActions = summary,
    surfaceContainer = card,
    onSurfaceContainer = ink,
    onSurfaceContainerVariant = summary,
    surfaceContainerHigh = lerp(card, ink, 0.05f),
    onSurfaceContainerHigh = summary,
    surfaceContainerHighest = lerp(card, ink, 0.09f),
    onSurfaceContainerHighest = ink,
    secondaryContainer = lerp(background, ink, 0.06f),
    onSecondaryContainer = summary,
    outline = lerp(background, ink, 0.16f),
    dividerLine = ink.copy(alpha = 0.09f),
    sliderBackground = lerp(background, accent, 0.22f),
    // 点不了的主按钮、开关、滑条：主色往底色里收，不留 MIUIX 自己的蓝
    disabledPrimary = lerp(background, primary, 0.34f),
    disabledOnPrimary = lerp(background, ink, 0.42f),
    disabledPrimaryButton = lerp(background, primary, 0.26f),
    disabledOnPrimaryButton = lerp(background, ink, 0.46f),
    disabledPrimarySlider = lerp(background, primary, 0.34f),
    // 浅色底的提示块
    tertiaryContainer = lerp(card, accent, 0.16f),
    onTertiaryContainer = primary,
    tertiaryContainerVariant = lerp(card, accent, 0.24f),
)
