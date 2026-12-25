// 两种首页（经典布局 HomeClassicScreen、卡片组 HomeCardGroupScreen）共用的部分：
// 头图外观（HeroLook）、入口行（HomeServiceRow）、
// 配色与几个尺寸常量。经典布局独有的版面在 HomeClassicScreen.kt。
package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.skin.SkinHero
import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.HeroAppearance
import com.xjtu.toolbox.ui.components.HeroAppearanceDialog
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.heroInk
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.serviceColor
import com.xjtu.toolbox.ui.theme.serviceColorOverride
import kotlinx.datetime.LocalDateTime

/** 头卡的外观与配色：设置页与首页各读一份，靠 revision / 深浅模式在别处改完之后重新读盘。 */
internal class HeroLook(
    val store: SettingsStore,
    val dark: Boolean,
    val appearance: HeroAppearance,
    val ink: Color,
    val muted: Color,
    /** 主题自带的头图；用户自己挑过头图时为 null。 */
    val skin: SkinHero? = null,
) {
    /** 用户选了「无」：不画头图，整页背景铺到顶。 */
    val none: Boolean get() = skin == null && appearance.background == "none"
}

@Composable
internal fun rememberHeroLook(): HeroLook {
    val store = remember { SettingsStore() }
    val dark = LocalIsDarkTheme.current
    val appearance = remember(HeroAppearanceRevision.current, dark) { HeroAppearance.read(store, dark) }
    val skin = AppSkins.current?.hero?.takeIf { remember(HeroAppearanceRevision.current) { store.skinHero } }
    val ink = heroInk(appearance, skin)
    return HeroLook(store, dark, appearance, ink, muted = ink.copy(alpha = 0.78f), skin = skin)
}

/** 头卡「设置首页头图」弹窗：应用后落盘，并可转去主页设置。 */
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

/** 液体卡上的暖色点缀，只用在小圆点和考试图标上，不承字。 */
internal val LiquidCardAccent = Color(0xFFFFB4A6)

/** 杂志版式的卡片圆角。 */
internal val EDITORIAL_RADIUS = 24.dp

/** 教学周超过这个数就不显示（假期或学期没对上）。 */
internal const val MAX_TEACHING_WEEK = 25

/** `¥42.50` / `¥-1.00` —— 自己拼两位小数（兼容负余额）。 */
internal fun yuanText(value: Float): String {
    val cents = kotlin.math.round(kotlin.math.abs(value.toDouble()) * 100.0).toLong()
    val sign = if (value < 0f && cents > 0L) "-" else ""
    return "¥$sign${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}
