package com.xjtu.toolbox.ui.glass

import com.xjtu.toolbox.ui.input.LocalInputProfile
import com.xjtu.toolbox.ui.components.RefreshActionButton
import com.xjtu.toolbox.ui.components.PageRefresh
import com.xjtu.toolbox.ui.components.LocalPageRefresh
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.xjtu.toolbox.ui.components.BackButton
import com.xjtu.toolbox.ui.components.AppPageScaffold

/** 顶栏那几个槽里判断「这一页是玻璃吗」用的（正文拿 `page.glass`，槽里读这个）。 */
val LocalPageGlassPresent = staticCompositionLocalOf { false }

/**
 * [PageScaffold] 正文的默认要让出的窗格。
 *
 * - **推入页面**（不在壳里）：系统栏加挖孔。这类页上面没有别人替它让，
 *   不设的话列表最后一项会压到导航条底下、横屏时压到挖孔里。
 * - **壳里的底栏页**：传零。底部由壳的底栏自己垫（`ShellBarPage` / `AppShell` 已经把
 *   insets 算进 `bottomInset` 了），这里再来一次就多重一截导航栏；
 *   玻璃底栏模式下壳传给标签页的底部留白本来就是零，恢复成非零会改变这些页的观感。
 *
 * 判据用 [LocalTabRoot] —— 壳的底栏根页会提供 `true`，往里走的那几层被摘成 `false`
 * （见 `CommunityPage`、`LmsScreen` 的覆盖），所以推入页仍然拿到真正的 insets。
 */
private val DefaultPageWindowInsets: WindowInsets
    @Composable get() =
        if (LocalTabRoot.current) WindowInsets(0, 0, 0, 0)
        else WindowInsets.systemBars.union(WindowInsets.displayCutout)

/**
 * 一页顶栏要画什么。**只有 [ShellTopBar] 读它**，页面通过 [PageScaffold] 的参数间接交上来。
 *
 * 这里面没有「版式」这一项——正因为没有，才不可能出现第二种顶栏。
 */
private class PageTopBarSpec(
    val title: String,
    val largeTitle: String,
    val subtitle: String?,
    val onBack: (() -> Unit)?,
    val navigationIcon: (@Composable () -> Unit)?,
    val actions: (@Composable RowScope.() -> Unit)?,
    val bottomContent: (@Composable () -> Unit)?,
    val titleTabs: (@Composable () -> Unit)?,
    val scrollBehavior: CouiTopBarScrollBehavior,
    val pinned: Boolean,
    val titleSize: TextUnit?,
    val titleModifier: Modifier,
    val refresh: PageRefresh?,
)

/**
 * **全仓唯一的顶栏绘制入口**（`private`：只有下面的 [PageScaffold] 能调）。
 *
 * 不判断「这是第几种样式」：传了返回键就有返回键、标题让到它右边；没传就没有这一格。
 * 传了折叠行为就上滑收成大标题，没传就钉住——都是同一套测量本来就能表达的位置差异。
 */
@Composable
private fun ShellTopBar(spec: PageTopBarSpec, glass: LayerBackdrop?) {
    CouiPageTopAppBar(
        title = spec.title,
        largeTitle = spec.largeTitle,
        subtitle = spec.subtitle,
        scrollBehavior = spec.scrollBehavior,
        pageBackdrop = couiPageBackdropFor(glass),
        // 折不折叠只看页面交没交 behavior：没交就钉住（棋牌、阅读器那类小标题页），
        // 交了才上滑收。**与有没有返回键无关**——那几个自定义导航按钮的页
        // （GoScreen / MergeGame / QrLogin / Jiaocai1Reader …）都没有 onBack，
        // 若按「有返回键才钉住」判，它们会突然变成可折叠的大标题。
        pinned = spec.pinned,
        titleSize = spec.titleSize,
        navigationIcon = {
            val custom = spec.navigationIcon
            if (custom != null) {
                custom()
            } else {
                val back = spec.onBack
                if (back != null) BackButton(back)
            }
        },
        actions = {
            // 键鼠拉不动列表：能刷新的页在最左边多一颗刷新按钮（触屏档 refresh 恒为 null）
            spec.refresh?.action?.let { RefreshActionButton(it) }
            spec.actions?.invoke(this)
        },
        bottomContent = { spec.bottomContent?.invoke() },
        titleTabs = spec.titleTabs,
        titleModifier = spec.titleModifier,
    )
}

/**
 * **全仓唯一的页面骨架，也是唯一把顶栏画上屏的地方**（它内部调 [ShellTopBar]，别处不许调）。
 *
 * 页面只交内容，版式一律不选：
 *
 * - [title] / [largeTitle] / [subtitle]：标题本身。
 * - [onBack]：传了就有返回键，标题让到它右边居左；不传就是底栏上的一格，没有上一级。
 * - [actions] / [bottomContent]：交 lambda，所以依赖页面局部状态的按钮（校园卡的时间范围菜单、
 *   成绩页的选择态）留在页面自己的作用域里，不必上抛。
 * - [scrollBehavior]：正文接了这一份折叠行为，上滑就把大标题收成居中小标题；不传就钉住不动。
 *   **折不折叠只有这一个判据，没有开关、没有第二种版式**——棋牌、阅读器那些钉住的页不传它。
 *
 * 玻璃这一层也在这里配平：顶栏采的是正文这层（[glassSource]），正文的顶部留白按「见过的最高顶栏」
 * 给（[glassTop]），折叠时在布局阶段补位移。这三件事本来是一对，分开写必然对不上，所以只在这里做一次。
 * 位移只由 [glassSource] 内部那一份补，页面不要再自己补（补了就是两倍，见正文里的注释）。
 *
 * 首页那行问候是唯一自绘例外：它不是顶栏，用不上这里。
 */
@Composable
fun PageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    largeTitle: String = title,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    bottomContent: (@Composable () -> Unit)? = null,
    /** 标签当标题（`TitleTabs`）：顶栏钉成一行、标签居中，没有大标题。 */
    titleTabs: (@Composable () -> Unit)? = null,
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    titleSize: TextUnit? = null,
    /// 只挂在标题那一小块上（一镜到底：卡片上的名字飞成这里的大标题，见 `Modifier.sharedText`）。
    titleModifier: Modifier = Modifier,
    /// 不画顶栏，正文铺满（横屏的座位图、点一下收起顶栏的阅读器）。
    /// 可以随时切换：采样层不随它重建，只是隐藏时不挂。
    showTopBar: Boolean = true,
    /// 页面自己的 snackbar 宿主。底部让位由骨架统一加（见 tabContentBottomPadding），
    /// 迁移时把页面里那份让位 modifier 删掉，避免叠加。
    snackbarHost: (@Composable () -> Unit)? = null,
    /// 贴在页面底部、占掉正文高度的常驻操作区（回帖输入框、批量删除条、表单提交按钮）。
    /// 和 [bottomContent] 不是一回事：那个在**顶栏**里，跟着顶栏折叠；这个在屏幕底部。
    /// 骨架会把它让出的高度自动算进正文，页面不必再自己避让。
    bottomBar: (@Composable () -> Unit)? = null,
    /// 浮在正文右下角的按钮。
    floatingActionButton: (@Composable () -> Unit)? = null,
    /// 正文要让出的系统窗格。
    ///
    /// 默认是「状态栏 / 导航栏 / 挖孔」那一套：**推入页面**（不在壳里、上面没有别人替它让）
    /// 靠它避开导航栏和挖孔，不设就的话列表最后一项会压到导航条底下。
    /// 壳里的底栏页会显式传零——那边底部由壳的底栏自己垫，这里再来一次就多重了。
    contentWindowInsets: WindowInsets = DefaultPageWindowInsets,
    content: @Composable (PageContentPadding) -> Unit,
) {
    // 先建再挑：放进 if 里的话每切一次顶栏就重建一次采样层
    val glass = rememberPageGlass().takeIf { showTopBar }
    // 页面没交折叠行为也备一份：钉住的顶栏不折叠，但起不起雾（玻璃底、往下延伸的那截渐隐）
    // 要看正文有没有压到栏下面。没有这一份，雾就一直满着，盖住棋盘、2048 这类不滚的正文顶部
    val ownBehavior = rememberCouiTopAppBarScrollBehavior()
    val behavior = scrollBehavior ?: ownBehavior
    val pointer = LocalInputProfile.current.isPointer
    val refresh = remember(pointer) { if (pointer) PageRefresh() else null }
    // 顶栏那几个槽（尤其是 bottomContent）要在正文的 `page ->` 作用域外面求值，
    // 拿不到 page.glass，所以玻璃有没有也走 Local：槽里要按玻璃与否调整观感时读它。
    val spec = PageTopBarSpec(
        title = title,
        largeTitle = largeTitle,
        subtitle = subtitle,
        onBack = onBack,
        navigationIcon = navigationIcon,
        actions = actions,
        bottomContent = bottomContent,
        titleTabs = titleTabs,
        scrollBehavior = behavior,
        pinned = scrollBehavior == null,
        titleSize = titleSize,
        titleModifier = titleModifier,
        refresh = refresh,
    )
    AppPageScaffold(
        modifier = modifier,
        contentWindowInsets = contentWindowInsets,
        // 底部让位在这里加一次：页面原来各自写 Modifier.tabContentBottomPadding()，
        // 收进骨架后页面那份要删掉，免得叠成两倍。
        snackbarHost = { Box(Modifier.tabContentBottomPadding()) { snackbarHost?.invoke() } },
        topBar = {
            if (showTopBar) {
                CompositionLocalProvider(LocalPageGlassPresent provides (glass != null)) {
                    ShellTopBar(spec, glass)
                }
            }
        },
        // 这两个槽必须原样转发：MIUIX Scaffold 会把 bottomBar 占的高度算进正文的 padding，
        // 收了不传 = 按钮画不出来、正文还当它不存在。
        bottomBar = { bottomBar?.invoke() },
        floatingActionButton = { floatingActionButton?.invoke() },
    ) { padding ->
        val top = padding.glassTop(glass)
        // 页面经 reportScrollToTopBar 登记「正文滚不滚得动」：骨架这一份在外层、先收到滚动，
        // 不按它放行的话，滚不动的页上滑也会把标题收起来
        val gate = remember { TopBarScrollGate() }
        // 顶栏隐藏时不接：否则上滑先被拿去折叠一块看不见的顶栏（图书馆横屏座位图的侧栏）
        val connection = remember(behavior, gate, showTopBar) {
            behavior.nestedScrollConnection.takeIf { showTopBar }?.let(gate::wrap)
        }
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding.withoutTop(glass))
                // 扣掉的就算用掉了：正文里的悬浮条再写 navigationBarsPadding() 不会再让一遍导航栏
                .consumeWindowInsets(padding.withoutTop(glass))
                .glassSource(glass)
                .then(
                    // 折叠行为一律要接，否则大标题收不起来。
                    // **玻璃时的位移补偿不要在这里再加一次**：glassSource 内部已经
                    // shiftUpBy(stable - current)，那个位移就是「按见过最高的顶栏排版、
                    // 顶栏矮多少往上挪多少」，页面或这里再补一次就会叠成两倍
                    // （正文比顶栏高出一个折叠量，折叠后内容顶到顶栏底下）。
                    if (connection == null) Modifier else Modifier.nestedScroll(connection),
                ),
        ) {
            // remaining = 还没被外层扣掉的部分。外层的 withoutTop 已经把「横向 + 底部」都扣了
            // （经典风格连顶部也扣了，那时 top 为 0），所以全是 0：再给底部，底栏 80dp 就会避让成 160dp
            // 正文里的列表（名片墙、ReportScrollPosition）把真实位置报给顶栏，起不起雾按真实位置算，
            // 而不是靠滚动增量（有上限，滚深了再往回滑一点就会误判回到顶部、雾没了）。
            // 钉住的页报给骨架这份；页面自己交了折叠行为的，外面已有接收方（下拉刷新、分栏）就交给它，
            // 没有就报给这一页自己的顶栏——以前这种情况没人接，思源等页往回滑时顶栏模糊会丢
            val reporter = if (scrollBehavior == null) behavior else LocalCouiScrollReporter.current ?: behavior
            CompositionLocalProvider(
                LocalTopBarScrollGate provides gate,
                LocalCouiScrollReporter provides reporter,
                LocalPageRefresh provides refresh,
            ) {
                content(
                    PageContentPadding(
                        top = top,
                        glass = glass,
                        scaffold = padding,
                        remaining = PaddingValues(0.dp),
                    )
                )
            }
        }
    }
}

/**
 * 页面正文要用的留白。
 *
 * **先读这段再用**：骨架已经在正文外层用 `padding.withoutTop(glass)` 把「横向 + 底部」
 * 扣掉了，正文是从顶栏下面那个 Box 里开始的。所以：
 *
 * - [top]：顶部那一截，**还没扣过**，填列表的 `contentPadding.top` 就该用它；
 * - [remaining]：还没扣过的部分。骨架已经扣完横向与底部，现在恒为 0，留着给页面按统一写法取；
 * - [scaffold]：Scaffold 量出来的**原始值**，含已经被外层扣掉的那部分。
 *   `Modifier.padding(scaffold)` 会让底部避让算两遍（底栏 80dp 就变 160dp），
 *   除非你确实要「从屏幕边缘算起」的原始测量，否则用 [remaining]。
 */
class PageContentPadding(
    /** 正文顶部留白，尚未应用。玻璃时是「见过的最高顶栏」。 */
    val top: Dp,
    /** 采样源；经典风格为 null。极少数页要自己再挂 `glassSource` 时才用得上。 */
    val glass: LayerBackdrop?,
    /** Scaffold 原始那份（含外层已扣掉的横向与底部）。 */
    val scaffold: PaddingValues,
    /** 还没被外层扣掉的那部分；外层已扣完横向与底部，恒为 0。 */
    val remaining: PaddingValues,
)

/**
 * 顶部换成骨架配好的那一截，其余用**尚未扣过**的部分。
 *
 * 别再手动拼 `scaffold`：它含外层已扣掉的横向与底部，直接用会让底部避让翻倍。
 */
@Composable
fun PageContentPadding.toPaddingValues(): PaddingValues {
    val dir = LocalLayoutDirection.current
    return PaddingValues(
        start = remaining.calculateStartPadding(dir),
        top = top,
        end = remaining.calculateEndPadding(dir),
        bottom = remaining.calculateBottomPadding(),
    )
}
