// 两种首页（经典布局 HomeClassicScreen、卡片组 HomeCardGroupScreen）共用的部分：
// 头图与外观（HeroWallpaper / HeroLook）、入口行（HomeServiceRow）、
// 配色与几个尺寸常量。经典布局独有的版面在 HomeClassicScreen.kt。
package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.skin.SkinHeroPicture
import com.xjtu.toolbox.ui.skin.SkinHero
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.HeroAppearance
import com.xjtu.toolbox.ui.components.HeroAppearanceDialog
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.HeroCustomBackground
import com.xjtu.toolbox.ui.components.HeroCustomScrim
import com.xjtu.toolbox.ui.components.HeroForestBackground
import com.xjtu.toolbox.ui.components.HeroForestScrim
import com.xjtu.toolbox.ui.components.HeroPixelBackground
import com.xjtu.toolbox.ui.components.HeroPixelScrim
import com.xjtu.toolbox.ui.components.LiquidBackground
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.serviceColor
import com.xjtu.toolbox.ui.theme.serviceColorOverride
import kotlinx.datetime.LocalDateTime
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 头卡的外观与配色：设置页与首页各读一份，靠 revision / 深浅模式在别处改完之后重新读盘。 */
internal class HeroLook(
    val store: SettingsStore,
    val dark: Boolean,
    val appearance: HeroAppearance,
    val ink: Color,
    val muted: Color,
    /** 主题自带的头图；用户自己挑过头图时为 null。 */
    val skin: SkinHero? = null,
)

@Composable
internal fun rememberHeroLook(): HeroLook {
    val store = remember { SettingsStore() }
    val dark = LocalIsDarkTheme.current
    val appearance = remember(HeroAppearanceRevision.current, dark) { HeroAppearance.read(store, dark) }
    val skin = AppSkins.current?.hero?.takeIf { remember(HeroAppearanceRevision.current) { store.skinHero } }
    val tone = LocalSkinTone.current
    if (skin != null && tone != null) return HeroLook(
        store, dark, appearance, tone.ink,
        muted = tone.ink.copy(alpha = 0.78f),
        skin = skin,
    )
    // 纯色模式没挑过色时铺的就是主题色，所以字色也得按「实际那个底」算
    val ink = appearance.contentColorOn(MiuixTheme.colorScheme.primary)
    return HeroLook(
        store, dark, appearance, ink,
        muted = ink.copy(alpha = 0.78f),
    )
}

/** 头卡「设置卡片外观」弹窗：应用后落盘，并可转去主页设置。 */
@Composable
internal fun HeroAppearanceDialogHost(
    host: HomeHost,
    look: HeroLook,
    nextStartAt: LocalDateTime?,
    examSoon: Boolean,
    onDismiss: () -> Unit,
) {
    HeroAppearanceDialog(
        current = look.appearance,
        nextStartAt = nextStartAt,
        examSoon = examSoon,
        onDismiss = onDismiss,
        onApply = {
            it.save(look.store, look.dark)
            onDismiss()
        },
        // 经典布局没有长按进主页设置的入口，从这里转过去（#434）：这边立刻关，那边立刻开
        onOpenHomeSettings = if (host.hasHomeSettings) {
            {
                onDismiss()
                host.onOpenHomeSettings()
            }
        } else {
            null
        },
    )
}

/** 头卡的背景（含承字的暗色罩）；小组件的玻璃壁纸也用它，两处始终同款。 */
@Composable
internal fun HeroWallpaper(
    appearance: HeroAppearance,
    mood: com.xjtu.toolbox.ui.components.LiquidMood,
    animated: Boolean,
    modifier: Modifier = Modifier,
    skin: SkinHero? = null,
    /** 大卡上沿在图里的高度（px），主题的主体站在那里。 */
    cardTop: () -> Float = { 0f },
) {
    Box(modifier) {
        if (skin != null) SkinHeroPicture(skin, LocalIsDarkTheme.current, cardTop, Modifier.matchParentSize()) else when (appearance.background) {
            "solid" -> Box(Modifier.matchParentSize().background(appearance.solidColorOn(MiuixTheme.colorScheme.primary)))
            "forest" -> {
                HeroForestBackground(Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(HeroForestScrim))
            }
            "pixel" -> {
                HeroPixelBackground(Modifier.matchParentSize(), animated = animated)
                Box(Modifier.matchParentSize().background(HeroPixelScrim))
            }
            "custom" -> {
                HeroCustomBackground(
                    imageData = appearance.imageData,
                    modifier = Modifier.matchParentSize(),
                    blur = appearance.imageBlur,
                    brightness = appearance.imageBrightness,
                )
                Box(Modifier.matchParentSize().background(HeroCustomScrim))
            }
            else -> {
                LiquidBackground(
                    colors = mood.colors, seed = mood.seed, speed = mood.speed, crease = mood.crease,
                    animated = mood.animated && animated,
                    modifier = Modifier.matchParentSize(),
                )
                Box(Modifier.matchParentSize().background(LiquidCardScrim))
            }
        }
    }
}

/** 首页服务条目。 */
@androidx.compose.runtime.Immutable
internal data class HomeServiceRow(
    val key: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String = "",
    val color: Color,
    val onClick: () -> Unit,
    /** 这一块的几何起点交给宿主：ROM 支持 SharedViewKit 时走独立 Activity 的系统转场。 */
    val onSeamlessClick: ((SeamlessCardSource) -> Unit)? = null,
    val stat: String? = null,
    val statDetail: String? = null,
    val tone: HomeTone = HomeTone.NORMAL,
    /** 大尺寸小组件里列的明细（最近几笔、今天的课……）。 */
    val lines: List<HomeLine> = emptyList(),
    /** 点明细里带链接的一条（网址、`tel:`、`app:`、`agent:`）；null = 明细不可点。 */
    val onLink: ((String) -> Unit)? = null,
    /**
     * 卡片上那行大字用 [title] 而不是 [subtitle]。
     *
     * 内置功能是「小字名字 + 大字状态/说明」；插件页没有状态可给，大字就该是**页面标题**，
     * 小字写插件名（见 `HomeTileBoard` 的 TileHero）。
     */
    val heroIsTitle: Boolean = false,
) {
    /**
     * 卡片上那行小字。内置功能放名字；插件页放插件名——大字已经让给页面标题了，
     * 小字再写一遍页面名就成了「文字与样式 / 文字与样式」。
     */
    val labelText: String get() = if (heroIsTitle) subtitle else title
}

/**
 * 一个入口的配色：插件页自己声明了 `iconColor` 就用它，否则按路由取默认
 * （插件 dex 橙 / web 蓝，内置功能各有一色）。
 */
@Composable
internal fun serviceTint(service: AppService): Color =

    serviceColorOverride(service.colorHex) ?: serviceColor(service.route.id)

/** 首页各卡之间统一的间距。 */
internal val SECTION_GAP = 14.dp

/** 液体卡上承托白字的暗色罩：顶部稍重、中间最透、底部再压回来。 */
internal val LiquidCardScrim = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.34f),
    0.45f to Color.Black.copy(alpha = 0.22f),
    1f to Color.Black.copy(alpha = 0.38f),
)

/** 液体卡上的暖色点缀，只用在小圆点和考试图标上，不承字。 */
internal val LiquidCardAccent = Color(0xFFFFB4A6)

/** 杂志版式的卡片圆角。 */
internal val EDITORIAL_RADIUS = 24.dp

/** 教学周超过这个数就不显示（假期或学期没对上）。 */
internal const val MAX_TEACHING_WEEK = 25

/** `¥42.50` —— 自己拼两位小数。 */
internal fun yuanText(value: Float): String {
    val cents = (value * 100 + 0.5).toLong()
    return "¥${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}
