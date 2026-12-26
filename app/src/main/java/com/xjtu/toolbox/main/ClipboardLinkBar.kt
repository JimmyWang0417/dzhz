package com.xjtu.toolbox.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.browser.CLIPBOARD_LINK_PROMPT
import com.xjtu.toolbox.browser.clipboardLinkDisplay
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.BottomDock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 剪贴板校园链接的底部消息条：**不在主界面时**（压栈子页、小岱页、大半屏小岱开着），
 * 或**主界面有半屏抽屉盖着底栏时**（见 [com.xjtu.toolbox.ui.overlay.OpenDrawers]）用它，
 * 不用子页的悬浮小岱球冒泡——球是页面的助手，不是通知位。小岱页、半屏小岱里的输入栏会经
 * [BottomDock] 上报自己的顶边，消息条按同一窗口里最高的那条抬到输入栏上方，不压输入框和发送键。
 * 主界面开着半屏抽屉时气泡位就在小岱球头顶、已经被抽屉盖住，所以同样换成这条消息条。
 * 消息条就画在 [AppRoot] 的最后几层（页面、小岱面板之后）：MIUIX 的 OverlayBottomSheet 画在页面的
 * Scaffold 里、在它之前，所以消息条在上面，看得到也点得到，而且不拦其它位置的触摸。
 *
 * **别把它挪进 `OverlayHost` 的根部覆盖层**：`OverlayLayer(interactive = false)` 的穿透只对「下面的兄弟」
 * 生效，它自己里面的可点内容拿不到点击（点击要么丢、要么落到下层页面被下层吃掉）。之前在抽屉上就是这么
 * 翻车的：抽屉里和消息条上点哪都没反应。同窗口的 MorphSheet / MorphDialog 这类画在根部覆盖层的交互浮层
 * 开着时，由 [com.xjtu.toolbox.main.ClipboardLinkWatcher] 把提醒留到它们关了再出，不在这里硬叠。
 *
 * 一条消息条只说一件事：左边是链接图标，中间是「剪贴板校园链接：域名…」（只露域名，不露路径和参数），
 * 右边一个箭头表示可点。点文字区直接进内置浏览器（external，带统一认证登录态），和主界面小岱气泡同一去处；
 * 右边的 × 直接关掉，也可以左右横滑把它滑走（见 [ClipboardLinkBarHost]）。
 * 几秒后自己收起；关掉 / 滑走 / 超时都算这一次复制已经提醒过（去重记在 [ClipboardSchoolLink]）。
 */
@Stable
internal object ClipboardLinkBar {
    /** 正在显示的那条链接（解析后的目标地址）；null = 没显示。 */
    var target by mutableStateOf<String?>(null)
        private set

    /** 第几次显示：同一条链接再次触发时也能重新计时、重播进场动画；[clear] 也递增，旧内容据此认出自己已过期。 */
    var serial by mutableStateOf(0)
        private set

    /**
     * 这条消息条是哪个窗口叫出来的（宿主所在窗口的 `LocalWindowInfo` 令牌，见 [ClipboardLinkBarHost]）。
     * 主界面与一镜到底的独立页是两个窗口、各挂一个宿主，却共用这一份状态：只有叫出它的那个窗口才画、才计时。
     * null = 不限定窗口（单测直接调 [show] 时），前台窗口的宿主照常显示。
     */
    private var shownIn by mutableStateOf<Any?>(null)

    /**
     * 消息条当前状态的只读快照：目标、所属窗口、显示序号。
     * 宿主在组合里读整个快照（而不是只读目标）：同一条链接由另一个窗口再次叫出时目标字符串没变，
     * 但窗口 / 序号变了也要让新窗口的宿主重组、重新显示并重新计时（审核 #1131 三轮）。
     */
    internal data class Snapshot(val target: String?, val window: Any?, val serial: Int)

    /** 在组合里读它：任何一项变化（三项都是可观察状态）都会让读取它的宿主重组。 */
    internal val snapshot: Snapshot get() = Snapshot(target, shownIn, serial)

    fun show(link: String, window: Any? = null) {
        target = link
        shownIn = window
        serial++
    }

    fun clear() {
        target = null
        shownIn = null
        serial++
    }
}

/** 消息条在屏幕上停多久：比小岱气泡（8 秒）短一点，够看清域名并点一下。 */
internal const val CLIPBOARD_LINK_BAR_MS = 6_000L

/**
 * 底部消息条宿主：盖在所有页面之上、底部对齐（避开系统导航条与输入法）。
 * [onOpen] 收到点按的链接，由宿主交给路由打开内置浏览器。
 *
 * 只在当前窗口是前台窗口、且这条消息条是它自己叫出来的（[ClipboardLinkBar.snapshot] 的窗口令牌）时显示：
 * 一镜到底的独立窗口是另一个 Activity，两个窗口的宿主都挂在整个会话外层，
 * 不这样让位的话，它会在被压在后面的那个窗口里显示、计时、还被记成已提醒。
 * 关掉的方式有三种：到点自动收起、点右侧的 ×、左右横滑。
 * 横滑时条跟手平移并渐隐；松手时滑过阈值（[SWIPE_DISMISS_DP]）或甩得够快就顺势滑出屏幕再收起，
 * 没滑够就弹回原位、不误关。竖滑不拦，留给下面的页面滚动。
 */
@Composable
internal fun ClipboardLinkBarHost(onOpen: (String) -> Unit, window: Any? = LocalWindowInfo.current) {
    val focused = LocalWindowInfo.current.isWindowFocused
    if (!focused) return
    val snapshot = ClipboardLinkBar.snapshot
    if (snapshot.target == null) return
    if (snapshot.window != null && snapshot.window !== window) return
    // 同一条链接再次 show（哪怕目标字符串没变）也是一次新的显示：按显示序号重建内容、重新计时
    // 同一窗口里有贴底的输入栏（小岱页、半屏小岱的对话 / 面板输入框）时，消息条抬到它上方
    ClipboardLinkBarContent(onOpen, snapshot.serial, dockTopPx = BottomDock.topIn(window))
}

/**
 * 点了底部消息条（或主界面小岱气泡）里的剪贴板校园链接：
 * 先收起半屏小岱，再进内置浏览器（external，带统一认证登录态）。
 *
 * 半屏小岱开着时底部消息条就画在它面板上面，不先收掉的话浏览器页会被半屏小岱压在后面；
 * 别处（压栈子页、小岱整页）点开时半屏小岱本来就没开，置 false 也无副作用。
 */
internal fun openClipboardLink(link: String, collapsePidai: () -> Unit, open: (AppRoute) -> Unit) {
    ClipboardLinkBar.clear()
    collapsePidai()
    open(AppRoute.Browser(link, external = true))
}

@Composable
private fun ClipboardLinkBarContent(onOpen: (String) -> Unit, displaySerial: Int, dockTopPx: Int?) {
    val link = ClipboardLinkBar.target ?: return
    val serial = displaySerial
    val displayText = "$CLIPBOARD_LINK_PROMPT：${clipboardLinkDisplay(link)}"
    BottomActionPillBar(
        displayKey = link to serial,
        durationMs = CLIPBOARD_LINK_BAR_MS,
        dockTopPx = dockTopPx,
        leadingIcon = Icons.Default.Language,
        text = displayText,
        actionDescription = "打开剪贴板里的校园链接：$displayText",
        closeDescription = CLIPBOARD_LINK_BAR_CLOSE_DESC,
        showChevron = true,
        onAction = { onOpen(link) },
        onDismissed = {
            // 只收自己这条：期间换了新链接就不动它
            if (ClipboardLinkBar.target == link && ClipboardLinkBar.serial == serial) ClipboardLinkBar.clear()
        },
    )
}

/** 底部可滑动收起的动作胶囊条（剪贴板校园链接提醒与外放熔断回跳提示共用）。 */
@Composable
internal fun BottomActionPillBar(
    displayKey: Any,
    durationMs: Long,
    dockTopPx: Int?,
    leadingIcon: ImageVector,
    text: String,
    actionDescription: String,
    closeDescription: String,
    showChevron: Boolean,
    onAction: () -> Unit,
    onDismissed: () -> Unit,
) {
    var visible by remember(displayKey) { mutableStateOf(false) }
    val latestKey by rememberUpdatedState(displayKey)
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissDistance = with(density) { SWIPE_DISMISS_DP.dp.toPx() }
    val flingVelocity = with(density) { SWIPE_FLING_VELOCITY_DP.dp.toPx() }
    val dockGapPx = with(density) { DOCK_GAP_DP.dp.toPx() }
    // 消息条默认落点（让过输入法、导航条和自身外边距之后）的窗口底边（px），随输入法、导航条实时变化
    var areaBottomPx by remember { mutableFloatStateOf(0f) }

    // 到点自动收起（只收自己这条：期间换了新内容会由 displayKey 重启）
    LaunchedEffect(displayKey) {
        visible = true
        delay(durationMs)
        visible = false
        delay(180)
        currentOnDismissed()
    }
    // 手动关掉（× 或横滑）：绑定到被关闭那一条的键和回调，避免 180ms 退场期间的新提示被误关
    val close: () -> Unit = {
        val dismissedKey = displayKey
        val dismissedAction = currentOnDismissed
        scope.launch {
            if (latestKey == dismissedKey) visible = false
            delay(180)
            if (latestKey == dismissedKey) dismissedAction()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .imePadding()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // 铺满可摆放区域的锚点：只用来量默认落点的底边，消息条自己带着上抬的位移，不会量到被抬起后的位置
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { areaBottomPx = it.boundsInWindow().bottom },
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
                exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset {
                        // 输入栏顶边高于消息条默认落点时往上抬，停在输入栏上方留一点缝；没有输入栏 / 输入栏在下面则原位
                        val bottom = areaBottomPx
                        val lift = if (dockTopPx != null && bottom > 0f) {
                            (bottom - dockTopPx + dockGapPx).coerceAtLeast(0f)
                        } else 0f
                        IntOffset(0, -lift.roundToInt())
                    },
            ) {
                val shape = RoundedCornerShape(18.dp)
                val dark = MiuixTheme.colorScheme.background.luminance() < 0.5f
                var dragX by remember(displayKey) { mutableFloatStateOf(0f) }
                var barWidth by remember { mutableIntStateOf(0) }
                val dragState = rememberDraggableState { delta ->
                    val max = barWidth.coerceAtLeast(1).toFloat()
                    dragX = (dragX + delta).coerceIn(-max, max)
                }
                Row(
                    Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .onSizeChanged { barWidth = it.width }
                        // 图层要在投影、裁剪、底色之前：平移和渐隐作用于整块消息条（底板和阴影一起跟手），
                        // 排在它们后面的话只有图标和文字在动，滑出后原地剩一条空底板（审核 #1131）
                        .graphicsLayer {
                            translationX = dragX
                            // 越滑越淡，松手弹回时跟着回来
                            val fraction = abs(dragX) / barWidth.coerceAtLeast(1).toFloat()
                            alpha = 1f - fraction.coerceIn(0f, 0.6f)
                        }
                        .shadow(12.dp, shape)
                        .clip(shape)
                        .background(if (dark) MiuixTheme.colorScheme.surfaceContainerHighest else MiuixTheme.colorScheme.surfaceContainerHigh)
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Horizontal,
                            onDragStopped = { velocity ->
                                val width = barWidth.coerceAtLeast(1).toFloat()
                                val x = dragX
                                if (abs(x) >= dismissDistance || abs(velocity) >= flingVelocity) {
                                    // 滑够了：顺着滑的方向（没位移就看甩的方向）滑出屏幕再收起
                                    val dir = swipeExitDirection(x, velocity)
                                    animate(initialValue = x, targetValue = dir * width, animationSpec = tween(160)) { value, _ -> dragX = value }
                                    close()
                                } else {
                                    // 没滑够：弹回原位，不算关掉
                                    animate(initialValue = x, targetValue = 0f, animationSpec = tween(180)) { value, _ -> dragX = value }
                                }
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 文字区整块可点：执行对应动作
                    Row(
                        Modifier
                            .weight(1f)
                            .clickable(role = Role.Button, onClick = onAction)
                            .semantics { contentDescription = actionDescription }
                            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            leadingIcon,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text,
                            style = MiuixTheme.textStyles.body2,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (showChevron) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    // 关闭的叉：独立于文字区，点了只关掉消息条，不触发主动作
                    Box(
                        Modifier
                            .size(48.dp)
                            .clickable(role = Role.Button, onClick = close)
                            .semantics { contentDescription = closeDescription },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun swipeExitDirection(dragX: Float, velocity: Float): Float = when {
    abs(dragX) > 1f -> sign(dragX)
    velocity != 0f -> sign(velocity)
    else -> 1f
}

/** 横滑多远才算要关掉（松手时条的位移超过它就滑出去，否则弹回）。 */
private const val SWIPE_DISMISS_DP = 72f

/** 横甩多快算要关掉（dp/s）：轻轻一甩即使没滑够距离也顺势关掉。 */
private const val SWIPE_FLING_VELOCITY_DP = 700f

/** 消息条抬到输入栏上方时和输入栏顶边留的缝（dp）。 */
private const val DOCK_GAP_DP = 12f

/** 关闭按钮的无障碍描述（测试也按它找）。 */
internal const val CLIPBOARD_LINK_BAR_CLOSE_DESC = "关闭提醒"
