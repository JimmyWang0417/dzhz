package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.inbox.InboxBell
import com.xjtu.toolbox.nav.ZoomOrigin
import com.xjtu.toolbox.nav.rememberZoomOrigin
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.ui.glass.LocalCouiPageBackdrop
import com.xjtu.toolbox.ui.glass.LocalGlassHostTransform
import com.xjtu.toolbox.ui.glass.LocalOnGlassBar
import com.xjtu.toolbox.ui.glass.ProvideGlassHostTransform
import com.xjtu.toolbox.ui.overlay.anchorCompanion
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

const val ZYXF_TITLE = "仲英学辅资料站"

/** 顶栏的「扫一扫」圆钮。[onScan] 收到这颗圆钮，覆盖层从它长出来。 */
@Composable
private fun ScanAction(onScan: (ZoomOrigin) -> Unit) {
    val tint = MiuixTheme.colorScheme.onSurface
    val source = rememberZoomOrigin(CircleShape, round = true)
    HomeRoundAction(onClick = { onScan(source) }, source = source) {
        // 图标与图书馆页顶栏那颗「扫座位码」是同一份矢量（`ScanIcon`）：同一件事不画两个样子
        Icon(
            com.xjtu.toolbox.ui.components.ScanIcon,
            contentDescription = "扫一扫",
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** 首页顶栏右上角那一排圆钮：可展开搜索、消息。 */
@Composable
fun HomeTopActions(
    onInbox: (ZoomOrigin) -> Unit,
    progress: () -> Float,
    searchButton: @Composable () -> Unit,
    /** 搜索是否处于展开态：动作区的布局宽度要在第一帧就让到位，见下面的注释。 */
    searching: Boolean,
    showInboxBadge: Boolean,
) {
    // 圆钮本身是玻璃、只有一圈白色微光：面板从透明长起，贴近按钮时不带深色投影
    val inboxSource = rememberZoomOrigin(CircleShape, round = true, restFill = Color.Transparent, restShadow = false)
    val density = LocalDensity.current
    val actionFullWidth = with(density) { 48.dp.roundToPx() }
    // 融球展开/收起同一条进度：0 = 圆钮，1 = 搜索框 + 取消胶囊。
    val searchProgress = progress().coerceIn(0f, 1f)
    Row(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 搜索圆钮是融球的起点：展开时和头像一样**当帧**让出宽度。
        // 让位不能跟着 progress 慢慢来：搜索槽的终边如果还在动画里继续右移，
        // 搜索框的右边缘就会先向左再回来（宽度增长落后于左端点的左移）。
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val width = if (searching) 0 else (actionFullWidth * (1f - searchProgress)).roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                    layout(width, placeable.height) { placeable.place(0, 0) }
                },
        ) {
            // 渐小、渐淡交给圆钮自己画（见 GlassHostTransform）：外面套图层透明度会把投影裁成矩形
            ProvideGlassHostTransform(scale = { 1f - progress().coerceIn(0f, 1f) }, alpha = { 1f - progress().coerceIn(0f, 1f) }) {
                searchButton()
            }
        }
        // 右侧铃铛也给取消胶囊让位：布局宽度当帧交还（同搜索圆钮），
        // 缩放/透明度仍跟融球同一条进度。内容固定按 48dp 量、右边缘钉在动作区末端，
        // 所以布局让位时铃铛画在原位，不会跟着布局一起缩走。
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val width = if (searching) 0 else (actionFullWidth * (1f - searchProgress)).roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(actionFullWidth, constraints.maxHeight))
                    // 渐小交给渲染器画，点击区不再跟着图层缩小：缩没了就不摆，免得看不见的铃铛压在取消胶囊上抢点击
                    layout(width, placeable.height) { if (searchProgress < 1f) placeable.place(width - placeable.width, 0) }
                },
        ) {
            // 视觉宽度始终不超过布局宽度，避免和分裂中的取消胶囊重叠。
            // 玻璃圆钮的渐小、渐淡交给它自己画（见 GlassHostTransform）。角标离铃铛中心有段距离，
            // 要绕铃铛中心缩，所以单独套一层、把外层（编辑态切换）交下来的宿主变换一并乘进去，里面不再重复乘
            val shrink = { 1f - progress().coerceIn(0f, 1f) }
            val outerHost = LocalGlassHostTransform.current
            Box {
                ProvideGlassHostTransform(scale = shrink, alpha = shrink) {
                    HomeRoundAction(
                        onClick = { onInbox(inboxSource) },
                        source = inboxSource,
                    ) {
                        InboxBell(
                            {},
                            clickable = false,
                            iconSize = 24.dp,
                            containerSize = HomeTopActionSize,
                            showBadge = false,
                        )
                    }
                }
                if (showInboxBadge) Box(
                    // 和圆钮同一块大小、同一个缩放中心
                    Modifier.matchParentSize().graphicsLayer {
                        val f = shrink()
                        val k = f * (outerHost?.scale?.invoke() ?: 1f)
                        alpha = f * (outerHost?.alpha?.invoke() ?: 1f)
                        scaleX = k
                        scaleY = k
                    },
                ) {
                    CompositionLocalProvider(LocalGlassHostTransform provides null) {
                        com.xjtu.toolbox.inbox.InboxUnreadBadge(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-2).dp, y = 8.dp)
                                .anchorCompanion(inboxSource.anchor),
                        )
                    }
                }
            }
        }
    }
}

/** 首页顶栏圆钮的视觉直径：COUI 顶栏按钮是 40dp 圆（外加 48dp 最小交互尺寸）。 */
private val HomeTopActionSize = 40.dp

/**
 * 顶栏圆钮：COUI-Kit `TopAppBarButton` 原样——40dp 圆形视觉 + 48dp 交互尺寸、AGSL 浮层材质
 * （边缘光、内光晕、轮廓投影、跟手形变与按压弹簧）。材质采的是首页顶栏表面录下的那一层
 * （`LocalCouiToolbarBackdrop`），**两套首页布局下是同一颗钮**，切换功能区不会换材质。
 *
 * [source] 只用于「覆盖层从这颗钮长出来」的一镜到底起点。
 */
@Composable
private fun HomeRoundAction(
    onClick: () -> Unit,
    /** 记下这颗圆钮的位置：点开的页面 / 覆盖层从它长出来。 */
    source: ZoomOrigin? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.then(source?.modifier ?: Modifier)) {
        CouiToolbarActionButton(onClick = onClick, content = content)
    }
}

/** 主界面顶栏：glass 风格下由 COUI 顶栏表面采样这一页正文（主 tab 大字、小岱钉死小标题）。 */
@Composable
fun MainTopBar(
    /** null = 选中的是放上来的子页（自带顶栏）。 */
    selectedTab: BottomTab?,
    glassStyle: Boolean,
    /** COUI 折叠行为：主 tab 的 COUI 大字顶栏用它（首页/子页不用）。 */
    couiScrollBehavior: CouiTopBarScrollBehavior?,
    agentTitle: String,
    agentNavIcon: (@Composable () -> Unit)?,
    agentActions: (@Composable RowScope.() -> Unit)?,
    courseActions: (@Composable RowScope.() -> Unit)?,
    courseBottomContent: (@Composable () -> Unit)?,
    /** 学辅 tab：标题下面挂常驻搜索 + 排序胶囊（与日程的分段控件同一个槽位）。 */
    toolsSearchBar: (@Composable () -> Unit)?,
    onScan: ((ZoomOrigin) -> Unit)?,
    onSettings: () -> Unit,
) {
    val color = if (glassStyle) Color.Transparent else MiuixTheme.colorScheme.surface
    // 标题上左右滑换模块不在这里挂：`CouiPageTopAppBar` 内部按 `LocalShellTabPage`
    // 自己判断（底栏上的一格才挂，压栈页不挂），见 `Modifier.tabTitleSwipe`。
    // 这样原生四格和用户从首页挑进底栏的任意子页走的是同一条路，不会漏。
    // 首页没有顶栏（标题「岱宗盒子」没有信息量）：按钮挪进首页内容里，状态栏留白由 Scaffold 的 insets 给；
    // 放到底栏上的子页自带顶栏
    if (selectedTab == null || selectedTab == BottomTab.HOME) return
    if (selectedTab == BottomTab.PIDAI) {
        CouiPageTopAppBar(
            title = agentTitle,
            // 没有标题（新对话）时钉成收起态：大标题那一行是空的，展开只是多一行空白
            pinned = agentTitle.isBlank(),
            scrollBehavior = couiScrollBehavior,
            color = color,
            pageBackdrop = LocalCouiPageBackdrop.current,
            navigationIcon = { agentNavIcon?.invoke() },
            actions = { agentActions?.invoke(this) },
        )
        return
    }
    val title = when (selectedTab) {
        BottomTab.PIDAI -> agentTitle
        BottomTab.TOOLS -> ZYXF_TITLE
        else -> selectedTab.label
    }
    // 学辅：和日程/我的同一个大标题顶栏，只是 bottomContent 里放的是常驻搜索 + 排序胶囊；
    // 上滑后标题收起，搜索和排序一起悬浮在页面顶部。
    if (selectedTab == BottomTab.TOOLS && toolsSearchBar != null) {
        CouiPageTopAppBar(
            title = title,
            largeTitle = title,
            color = color,
            scrollBehavior = couiScrollBehavior,
            pageBackdrop = LocalCouiPageBackdrop.current,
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
        val pageBackdrop = LocalCouiPageBackdrop.current
        CouiPageTopAppBar(
            title = title,
            largeTitle = title,
            color = color,
            scrollBehavior = couiScrollBehavior,
            pageBackdrop = pageBackdrop,
            actions = { courseActions?.invoke(this) },
            bottomContent = {
                // 分段条和顶栏是一整块玻璃，走顶栏采样源
                CompositionLocalProvider(com.xjtu.toolbox.ui.glass.LocalOnGlassBar provides (pageBackdrop != null)) {
                    courseBottomContent?.invoke()
                }
            },
        )
        return
    }
    // 其余主 tab 的大字顶栏就是 COUI 原版 LargeTopAppBar：110dp → 52dp、原版 AppBarLayout 测量与
    // CouiTopAppBarSurface 渐变模糊；折叠进度由 COUI 自己的 scrollBehavior 驱动。
    // 「我的」右上角放扫一扫和设置：扫的是电脑端登录码 / 图书馆座位码，放在账号这一页更好找。
    CouiPageTopAppBar(
        color = color,
        title = title,
        largeTitle = title,
        scrollBehavior = couiScrollBehavior,
        pageBackdrop = LocalCouiPageBackdrop.current,
        actions = {
            if (selectedTab == BottomTab.PROFILE) {
                if (onScan != null) ScanAction(onScan = onScan)
                HomeRoundAction(onClick = onSettings) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = "设置",
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
    )
}
