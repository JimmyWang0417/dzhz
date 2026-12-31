// 两种首页（经典布局 HomeClassicScreen、卡片组 HomeCardGroupScreen）共用的页面片段（#987）：
// 功能目录与配色、入口点击、入口行骨架、顶栏折叠进度、白卡纸面。
// 头部（头图、问好、大卡）在 HomeHead.kt，更底层的外观与常量在 HomeEditorial.kt。
package com.xjtu.toolbox.home

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.overlay.SmoothRoundedShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import io.github.dzhz.ui.board.BOARD_BAR_HEIGHT
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.cardSource
import io.github.dzhz.ui.nav.ZoomOrigin
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.appCardShadow
import io.github.dzhz.ui.theme.LocalIsDarkTheme

// ── 功能目录、配色与点击 ──

/** 首页用的功能目录全量：图标配色按它在目录里的下标取，过滤会让配色挪位。 */
@Composable
internal fun rememberHomeCatalog(host: HomeHost): List<AppService> =
    remember(host.audience, host.extraServices, com.xjtu.toolbox.l10n.AppLocale.current) {
        AppServices.homeFor(host.audience) + host.extraServices
    }

/** 每个入口的配色。随应用主题变化，不能放进 remember。 */
@Composable
internal fun serviceTints(catalog: List<AppService>): Map<String, Color> =
    catalog.associate { it.route.id to serviceTint(it) }

/** 每个入口的两种打开方式，按入口建一次，卡面数据刷新时沿用同一组闭包。 */
internal class TileClicks(
    val open: () -> Unit,
    /** 一镜到底：把「从这一块出发」的矩形交给宿主，ROM 支持 SharedViewKit 时走系统转场，不支持就落回 [open]。 */
    val openFrom: (SeamlessCardSource) -> Unit,
) {
    // CardFace 按值比较回调。跟入口一起创建转换闭包，避免刷新一张卡时让所有卡面失效。
    val openCard: (ZoomOrigin) -> Unit = { zoom -> zoom.cardSource()?.let(openFrom) ?: open() }

    companion object {
        fun of(host: HomeHost, service: AppService): TileClicks = TileClicks(
            open = { host.onRoute(service.route) },
            openFrom = { source -> host.onRouteSeamless(service.route, source) },
        )
    }
}

/**
 * 目录里每个入口的点击闭包，按目录建一次。
 *
 * 宿主每次重组都可能是新对象：闭包统一经它的最新值转一手，引用就固定下来，
 * 数据没变的卡才能跳过重组（[HomeServiceRow] 按值比较，里面的 lambda 也算在内）。
 */
@Composable
internal fun rememberTileClicks(host: HomeHost, catalog: List<AppService>): Map<String, TileClicks> {
    val current by rememberUpdatedState(host)
    return remember(catalog) {
        catalog.associate { service ->
            service.route.id to TileClicks(
                open = { current.onRoute(service.route) },
                openFrom = { source -> current.onRouteSeamless(service.route, source) },
            )
        }
    }
}

/** 入口行的骨架（名字、图标、配色、点击）；状态、明细、语气由各布局按自己的规则补。 */
internal fun serviceRow(service: AppService, color: Color?, click: TileClicks): HomeServiceRow = HomeServiceRow(
    key = service.route.id,
    icon = HomeIcons.of(service.route, service.iconName),
    title = service.title,
    subtitle = service.subtitle,
    color = color ?: Color.Unspecified,
    onClick = click.open,
    onSeamlessClick = click.openFrom,
    // 插件页没有状态可给：大字放页面标题，小字放插件名
    heroIsTitle = service.pluginPage,
)

// ── 顶栏折叠进度 ──

/** 顶栏的折叠进度：滑过一栏高度就算折叠完成。 */
internal fun collapseProgress(scroll: ScrollState, barPx: Float): () -> Float = { (scroll.value / barPx).coerceIn(0f, 1f) }

@Composable
internal fun rememberCollapseProgress(scroll: ScrollState): () -> Float {
    val barPx = with(LocalDensity.current) { BOARD_BAR_HEIGHT.toPx() }
    return remember(scroll, barPx) { collapseProgress(scroll, barPx) }
}

/** 经典布局的白卡纸面：白色卡面、细描边与柔和投影；[tinted] 为今日安排的蓝色底。 */
@Composable
internal fun Modifier.editorialPaper(
    radius: Dp = EDITORIAL_RADIUS,
    tinted: Boolean = false,
): Modifier {
    val dark = LocalIsDarkTheme.current
    val base = AppCardColor
    val fill = when {
        dark && tinted -> lerp(base, Color(0xFFA0B9FB), 0.22f)
        dark -> base
        tinted -> Color(0xFFA0B9FB)
        else -> base
    }
    val border = DzhzTheme.colors.ink.copy(alpha = if (dark) 0.09f else 0.065f)
    return this
        .then(if (dark) Modifier else Modifier.appCardShadow(shape = RoundedCornerShape(radius)))
        .clip(SmoothRoundedShape(radius))
        .background(fill)
        .border(0.6.dp, border, SmoothRoundedShape(radius))
}
