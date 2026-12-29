package com.xjtu.toolbox.main

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.overlay.LocalElementAnchor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.nav.ZoomOrigin
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.controls.ScanIcon
import io.github.dzhz.ui.glass.GlassPageTopAppBar
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.LocalGlassPageBackdrop
import io.github.dzhz.ui.glass.LocalOnGlassBar

/** 主界面顶栏：glass 风格下由 COUI 顶栏表面采样这一页正文（主 tab 大字、小岱钉死小标题）。 */
@Composable
internal fun MainTopBar(
    /** null = 选中的是放上来的子页（自带顶栏）。 */
    selectedTab: BottomTab?,
    glassStyle: Boolean,
    /** COUI 折叠行为：主 tab 的 COUI 大字顶栏用它（首页/子页不用）。 */
    couiScrollBehavior: GlassTopBarScrollBehavior?,
    agent: AgentPageHeader,
    schedule: SchedulePageHeader,
    /** 学辅 tab：标题下面挂常驻搜索 + 排序胶囊（与日程的分段控件同一个槽位）。 */
    toolsSearchBar: (@Composable () -> Unit)?,
    onScan: (ZoomOrigin) -> Unit,
    onSettings: () -> Unit,
) {
    val color = if (glassStyle) Color.Transparent else DzhzTheme.colors.page
    // 首页没有顶栏（标题「岱宗盒子」没有信息量）：按钮挪进首页内容里，状态栏留白由 Scaffold 的 insets 给；
    // 放到底栏上的子页自带顶栏
    if (selectedTab == null || selectedTab == BottomTab.HOME) return
    if (selectedTab == BottomTab.PIDAI) {
        GlassPageTopAppBar(
            title = agent.title,
            // 没有标题（新对话）时钉成收起态：大标题那一行是空的，展开只是多一行空白
            pinned = agent.title.isBlank(),
            scrollBehavior = couiScrollBehavior,
            color = color,
            pageBackdrop = LocalGlassPageBackdrop.current,
            navigationIcon = { agent.navIcon?.invoke() },
            actions = { agent.actions?.invoke(this) },
        )
        return
    }
    val title = when (selectedTab) {
        BottomTab.PIDAI -> agent.title
        BottomTab.TOOLS -> zyxfTitle()
        else -> selectedTab.label
    }
    // 学辅：和日程/我的同一个大标题顶栏，只是 bottomContent 里放的是常驻搜索 + 排序胶囊；
    // 上滑后标题收起，搜索和排序一起悬浮在页面顶部。
    if (selectedTab == BottomTab.TOOLS && toolsSearchBar != null) {
        GlassPageTopAppBar(
            title = title,
            largeTitle = title,
            color = color,
            scrollBehavior = couiScrollBehavior,
            pageBackdrop = LocalGlassPageBackdrop.current,
            bottomContent = {
                CompositionLocalProvider(LocalOnGlassBar provides glassStyle) {
                    toolsSearchBar()
                }
            },
        )
        return
    }
    // 日程：和其它主 tab 一样的可折叠大标题，COUI 分段切换条（今日 / 第N周 / 学期）挂在顶栏底槽里
    if (selectedTab == BottomTab.COURSES) {
        val pageBackdrop = LocalGlassPageBackdrop.current
        GlassPageTopAppBar(
            title = title,
            largeTitle = title,
            color = color,
            scrollBehavior = couiScrollBehavior,
            pageBackdrop = pageBackdrop,
            actions = { schedule.actions?.invoke(this) },
            bottomContent = {
                // 分段条和顶栏是一整块玻璃，走顶栏采样源
                CompositionLocalProvider(LocalOnGlassBar provides (pageBackdrop != null)) {
                    schedule.bottomContent?.invoke()
                }
            },
        )
        return
    }
    // 「我的」右上角放扫一扫和设置：扫的是电脑端登录码 / 图书馆座位码，放在账号这一页更好找。
    GlassPageTopAppBar(
        color = color,
        title = title,
        largeTitle = title,
        scrollBehavior = couiScrollBehavior,
        pageBackdrop = LocalGlassPageBackdrop.current,
        actions = {
            if (selectedTab == BottomTab.PROFILE) {
                ScanAction(onScan = onScan)
                HomeRoundAction(onClick = onSettings) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = CommonStrings.current.settings,
                        tint = DzhzTheme.colors.ink,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
    )
}

/** 顶栏的「扫一扫」圆钮。[onScan] 收到这颗圆钮，扫码页从它长出来。 */
@Composable
private fun ScanAction(onScan: (ZoomOrigin) -> Unit) {
    val tint = DzhzTheme.colors.ink
    val source = rememberZoomOrigin(CircleShape, round = true)
    HomeRoundAction(onClick = { onScan(source) }, source = source) {
        // 图标与图书馆页顶栏那颗「扫座位码」是同一份矢量（`ScanIcon`）：同一件事不画两个样子
        Icon(
            ScanIcon,
            contentDescription = CoreStrings.current.actionScan,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** 首页顶栏圆钮的视觉直径：COUI 顶栏按钮是 40dp 圆（外加 48dp 最小交互尺寸）。 */
internal val HomeTopActionSize = 40.dp

/**
 * 顶栏圆钮：COUI-Kit `TopAppBarButton` 原样——40dp 圆形视觉 + 48dp 交互尺寸、AGSL 浮层材质
 * （边缘光、内光晕、轮廓投影、跟手形变与按压弹簧）。材质采的是首页顶栏表面录下的那一层
 * （`LocalCouiToolbarBackdrop`），**两套首页布局下是同一颗钮**，切换功能区不会换材质。
 *
 * [source] 只用于「覆盖层从这颗钮长出来」的一镜到底起点。
 */
@Composable
internal fun HomeRoundAction(
    onClick: () -> Unit,
    /** 记下这颗圆钮的位置：点开的页面从它长出来。 */
    source: ZoomOrigin? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.then(source?.modifier ?: Modifier)) {
        // 按钮把自己的玻璃交给锚点，长成页面时画的就是这一块
        CompositionLocalProvider(LocalElementAnchor provides source?.anchor) { GlassToolbarActionButton(onClick = onClick, content = content) }
    }
}
