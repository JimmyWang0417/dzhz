package com.xjtu.toolbox.main

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.browser.AlertClaim
import com.xjtu.toolbox.browser.ClipboardLinkHit
import com.xjtu.toolbox.browser.ClipboardSchoolLink
import com.xjtu.toolbox.browser.PendingRecheck
import com.xjtu.toolbox.browser.clipboardLinkMessage
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.overlay.OpenDrawers
import com.xjtu.toolbox.ui.overlay.OverlayHostState
import com.xjtu.toolbox.ui.overlay.rememberOverlayHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 剪贴板里的校园链接 → 提示用户（开关与判定见 [ClipboardSchoolLink]）。
 *
 * 挂在整个会话最外层而不是主界面里：主界面被压栈页盖住时会退出组合，挂在里面就收不到「切回盒子」那一下。
 * 检查永远在首帧之后、协程里做，不占启动路径；只在 App 在前台且窗口有焦点时读剪贴板。
 *
 * 提示分两种落点：
 * - **主界面露着**（底栏在、不在小岱页、大半屏小岱没开、也没有半屏抽屉盖着底栏）：小岱球头顶冒泡，
 *   点气泡进内置浏览器；别的气泡正在冒时先让位，等它冒完再冒；
 * - **不在主界面**（压栈子页、小岱页、大半屏小岱开着），或**主界面有半屏抽屉盖着底栏**
 *   （主页设置、通知来源、收纳设置……见 [com.xjtu.toolbox.ui.overlay.OpenDrawers]）：
 *   不用悬浮球冒泡，改在底部显示一条可点的消息条（见 [ClipboardLinkBarHost]），点消息条直接进内置浏览器。
 *   消息条画在页面的后面几层（根部覆盖层之外），MIUIX 的 OverlayBottomSheet 在页面的 Scaffold 里、在它下面，
 *   所以抽屉开着也看得到、点得到，抽屉里其它地方照样能点。
 *
 * 有两种盖子下面什么都看不见、也点不到的情况，提醒一律先留着（不记「已提醒」），盖子掀开再出：
 * - 主界面开着**自带独立窗口**的抽屉（`WindowBottomSheet`：「新建待办」「添加日程」）：主窗口里的气泡和
 *   消息条都会被那个窗口整个挡住（[OpenDrawers.anyWindowOpen]）；
 * - **根部覆盖层里有交互中的浮层**（同窗口的 `MorphSheet` 课程/考试详情、公告、更新说明，`MorphDialog` 确认框、
 *   两步验证，各类下拉菜单……）：它们画在全部页面内容之后，会把消息条盖住，并且自己吃掉全部触摸
 *   （[OverlayHostState.blocking]）。
 *
 * 通过系统「默认打开」把校园链接交给盒子时（`ACTION_VIEW` 的学校链接，冷启动和 `onNewIntent` 都算）：
 * 剪贴板里往往就是刚点的那条链接，这一趟不提醒它——启动入口带着闸门选定的路由地址置位抑制
 * （[ClipboardSchoolLink.suppressNextAlert]），监听器只压住剪贴板里**与它相同**的那次复制；
 * **导航真正落地后**才由 `LaunchRouteEffect` 调 [ClipboardSchoolLink.commitSuppressedLaunch] 记为已提醒（落盘），
 * 之后切回前台、重进盒子也不会再为它弹。导航没落地（被后来的启动替换、离线、维护没打开）则撤销抑制，
 * 同一次复制照常提醒；剪贴板里若是另一条链接，也照常提醒，不被这次无关的启动吞掉。
 *
 * 真正显示出去那一刻才标记「已提醒」（按剪贴板时间戳记这一次复制）：被挡下、或关掉开关的那次不算提醒过；
 * 同一次复制不会因为来回切前后台而反复提醒，重新复制一条才再提醒。
 * 延迟显示（等抽屉、等浮层、等别的气泡）之后、交给气泡或消息条之前会重读剪贴板复核：
 * 剪贴板已经清空或换成别的内容就不再拿旧目标冒充提醒，换成新的一次复制就按新的那条继续走。
 *
 * 实现拆成几段各自独立的小 effect（开关关掉时收回、默认打开抑制时收回、回前台读剪贴板、把待显示的提醒发布出去），
 * 发布流程本身在 [presentClipboardLink] 里按落点拆成小函数，避免一个组合函数塞进全部状态判断（CodeFactor 复杂度）。
 *
 * @param bubbleSlotReady 实时读取「主界面此刻露着、不在小岱页、大半屏小岱也没开」（小岱球头顶的气泡位本来就空着）。
 *   传读取函数而不是布尔快照：复核剪贴板要挂起在 IO 上，等它返回时调用方可能还没重组、旧布尔值已经过期，
 *   守卫必须每次现读此刻的状态（审核 #1131 三轮）。半屏抽屉盖没盖着底栏由本函数自己读 [OpenDrawers] 判定，
 *   调用方不用把它算进这个值——否则抽屉关掉的那一刻计数已归零、重组还没把新值交进来，会拿旧值误判落点。
 * @param focused 实时读取「窗口此刻有焦点」（默认读窗口信息；单测可直接传）。
 *   传读取函数而不是布尔快照：复核、发布都可能挂起在 IO 上，等它返回时窗口可能已经失焦，
 *   守卫必须每次现读此刻的焦点（审核 #1131 五轮）；函数本身被记住，读取的是 Compose 状态的当前值。
 */
@Composable
internal fun ClipboardLinkWatcher(
    bubbleSlotReady: () -> Boolean,
    focused: () -> Boolean = rememberWindowFocus(),
    window: Any? = LocalWindowInfo.current,
    recheck: suspend (Context, ClipboardLinkHit) -> PendingRecheck = { context, hit -> recheckPending(context, hit) },
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val overlayHost = rememberOverlayHost()
    var pending by remember { mutableStateOf<ClipboardLinkHit?>(null) }
    // 组合期读一次作为重组 key（失焦 / 回前台要重启扫描与展示）；守卫与 IO 回调里一律现读 focused()
    val focusedNow = focused()

    LaunchedEffect(Unit) { ClipboardSchoolLink.load(context) }
    val enabled = ClipboardSchoolLink.enabled
    val loaded = ClipboardSchoolLink.loaded
    // 按「抑制的是哪一条」做 key：抑制目标换了也要重新处理，不能只看有没有抑制
    val suppressedTarget = ClipboardSchoolLink.suppressedTarget

    WithdrawWhenDisabled(loaded, enabled) { pending = null }
    WithdrawSuppressed(suppressedTarget)
    ScanClipboardOnResume(context, enabled, focusedNow, focused, lifecycle) { hit -> if (hit != null) pending = hit }
    // 注意不把 suppressedTarget 放进 key：抑制在导航落地时被清掉、或新一次默认打开置位，都不该重启这个显示流程。
    // 待显示的是否被抑制由循环里现读（recheckPending 在同一把锁里判断），新抑制到来时上面的 effect 会作废匹配的 pending。
    PresentPendingReminder(
        pending = pending,
        enabled = enabled,
        focused = focusedNow,
        focusNow = focused,
        context = context,
        bubbleSlotReady = bubbleSlotReady,
        overlayHost = overlayHost,
        window = window,
        recheck = recheck,
        onPendingChange = { pending = it },
    )
}

/** 窗口焦点的实时读取函数（记住同一个 lambda，读取的是窗口信息状态的当前值，不随重组换新对象）。 */
@Composable
private fun rememberWindowFocus(): () -> Boolean {
    val info = LocalWindowInfo.current
    return remember(info) { { info.isWindowFocused } }
}

/**
 * 开关关掉：已经冒出来的气泡、正在显示的底部消息条一并收回，待显示的也作废。
 * 还没读完盘时 enabled 只是默认的 false，别把「还没读」当成「关着」去清掉刚进来的默认打开抑制。
 */
@Composable
private fun WithdrawWhenDisabled(loaded: Boolean, enabled: Boolean, onClearPending: () -> Unit) {
    LaunchedEffect(loaded, enabled) {
        if (!loaded || enabled) return@LaunchedEffect
        onClearPending()
        ClipboardSchoolLink.clearSuppressed()
        if (ProactiveBubbleHost.message?.id == ClipboardSchoolLink.MESSAGE_ID) ProactiveBubbleHost.clear()
        if (ClipboardLinkBar.target != null) ClipboardLinkBar.clear()
    }
}

/**
 * 系统「默认打开」把校园链接交给盒子这一趟：不冒任何剪贴板提醒（气泡、消息条都不冒）。
 * 已经冒出来的、正是刚打开那条的剪贴板提醒收回（盒子本来就在前台时可能刚冒出来）；别的链接的提醒不动。
 * 还没显示出去的待提醒不在这里丢掉：显示循环会等这次抑制结束（落地记已提醒 → 作废；撤销 → 照常提醒）。
 * 抑制被导航落地清掉（suppressedTarget 变 null）时不在这里做任何事：那是恢复正常的信号，不是要收回提醒。
 */
@Composable
private fun WithdrawSuppressed(suppressedTarget: String?) {
    LaunchedEffect(suppressedTarget) {
        val target = suppressedTarget ?: return@LaunchedEffect
        if (shownClipboardBubbleTarget()?.let(ClipboardSchoolLink::isSuppressedTarget) == true) ProactiveBubbleHost.clear()
        if (ClipboardLinkBar.target?.let(ClipboardSchoolLink::isSuppressedTarget) == true) ClipboardLinkBar.clear()
    }
}

/**
 * 每次回到前台（RESUMED）且窗口有焦点读一次；开关一打开也立刻读一次。
 * 离开前台时 repeatOnLifecycle 把里面的协程取消，下次回前台再从头执行——这期间不读剪贴板。
 */
@Composable
private fun ScanClipboardOnResume(
    context: Context,
    enabled: Boolean,
    focused: Boolean,
    focusNow: () -> Boolean,
    lifecycle: Lifecycle,
    onHit: (ClipboardLinkHit?) -> Unit,
) {
    LaunchedEffect(enabled, focused, lifecycle) {
        if (!enabled || !focused) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                // 等这一帧画完再读：剪贴板检查不抢启动
                withFrameNanos { }
                // 上次「默认打开」的浏览器页已落地、只差前台补结清的抑制：这次前台有焦点的扫描先把它结清
                // （记已提醒并解除抑制，或确定不在剪贴板里只解除）。读不成时抑制保留，下次前台再试。
                // 传实时焦点谓词：这次扫描等帧 / 在 IO 上挂起期间可能已经失焦，失焦时一次也不读剪贴板（审核 #1131 五轮）。
                withContext(Dispatchers.IO) {
                    ClipboardSchoolLink.settleLandedLaunch(
                        context,
                        canRead = { focusNow() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
                    )
                }
                // 读到的这次复制先都放进 pending（包括正被默认打开抑制着的那条）：
                // 是否显示由显示循环现读抑制状态决定——落地记了已提醒就作废，撤销抑制后照常提醒，
                // 别的链接不受这次默认打开影响。
                onHit(withContext(Dispatchers.IO) { ClipboardSchoolLink.findNew(context) })
                // 留在 RESUMED 里；下一次回前台由 repeatOnLifecycle 重新执行本块
                awaitCancellation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 剪贴板读取失败（厂商限制等）不影响盒子，也不记成「提醒过」
                Log.w("ClipboardLink", "检查剪贴板失败", e)
            }
        }
    }
}

/** 有待显示的提醒、开关开着、窗口有焦点：把它发布到此刻该去的落点。 */
@Composable
private fun PresentPendingReminder(
    pending: ClipboardLinkHit?,
    enabled: Boolean,
    focused: Boolean,
    focusNow: () -> Boolean,
    context: Context,
    bubbleSlotReady: () -> Boolean,
    overlayHost: OverlayHostState?,
    window: Any?,
    recheck: suspend (Context, ClipboardLinkHit) -> PendingRecheck,
    onPendingChange: (ClipboardLinkHit?) -> Unit,
) {
    LaunchedEffect(pending, enabled, focused) {
        val hit = pending ?: return@LaunchedEffect
        if (!enabled) {
            onPendingChange(null)
            return@LaunchedEffect
        }
        if (!focused) return@LaunchedEffect
        presentClipboardLink(
            hit = hit,
            context = context,
            bubbleSlotReady = bubbleSlotReady,
            overlayHost = overlayHost,
            window = window,
            recheck = recheck,
            focused = focusNow,
            // 实时读取：挂起（复核 / 等抽屉 / 等别的气泡）期间开关可能关了、窗口可能失焦
            active = { ClipboardSchoolLink.enabled && focusNow() },
            onPendingChange = onPendingChange,
        )
    }
}

/** 发布流程的下一步：回到循环顶部重选落点，或这次待提醒已经处理完（显示了 / 作废了 / 换成新的复制）。 */
private enum class PresentStep { Retry, Finished }

/**
 * 发布一条待提醒的链接：落点不是一次定死的，等的时候抽屉、浮层、别的气泡、默认打开抑制都可能变化，
 * 每次循环按此刻的状态重选落点，直到真正显示出去、或复核发现这次复制已经不值得提醒。
 *
 * @param active 此刻是否仍该显示（开关开着且窗口有焦点）；变了立即收手，不记「已提醒」。
 */
private suspend fun presentClipboardLink(
    hit: ClipboardLinkHit,
    context: Context,
    bubbleSlotReady: () -> Boolean,
    overlayHost: OverlayHostState?,
    window: Any?,
    recheck: suspend (Context, ClipboardLinkHit) -> PendingRecheck,
    focused: () -> Boolean,
    active: () -> Boolean,
    onPendingChange: (ClipboardLinkHit?) -> Unit,
) {
    while (true) {
        if (!active()) return
        if (!awaitUncovered(overlayHost, active)) return
        // 有没有半屏抽屉盖着底栏以此刻的计数为准（不读调用方传进来的旧布尔值）
        val step = if (!bubbleSlotReady() || OpenDrawers.anyOpen) {
            // 主界面有半屏抽屉盖着底栏 / 不在主界面（压栈子页 / 小岱页 / 大半屏小岱）：底部消息条，不等气泡位
            presentInBottomBar(hit, context, window, overlayHost, bubbleSlotReady, recheck, active, onPendingChange)
        } else {
            presentOnBubbleSlot(hit, context, overlayHost, bubbleSlotReady, recheck, focused, active, onPendingChange)
        }
        if (step == PresentStep.Finished) return
    }
}

/**
 * 等两种「下面什么都看不见」的盖子收起：
 * - 自带独立窗口的抽屉（WindowBottomSheet）：主窗口里的气泡和消息条都会被它整个挡住；
 * - 同窗口根部覆盖层里的交互浮层（MorphSheet / MorphDialog / 菜单）：画在消息条和气泡之上并吃掉全部触摸。
 * 等的时候不显示、也不记「已提醒」，宁可晚一拍，也别让提醒没人看见。
 *
 * @return false = 等待期间已经不该显示（开关关了 / 失焦），调用方直接收手。
 */
private suspend fun awaitUncovered(overlayHost: OverlayHostState?, active: () -> Boolean): Boolean {
    if (OpenDrawers.anyWindowOpen) {
        snapshotFlow { !OpenDrawers.anyWindowOpen }.first { it }
        if (!active()) return false
    }
    if (overlayHost != null && overlayHost.blocking) {
        snapshotFlow { overlayHost.blocking }.first { !it }
        // 等它收起后宿主会重组；先让出一帧再决定落点，别拿浮层还开着时的旧 bubbleSlotReady
        withFrameNanos { }
        if (!active()) return false
    }
    return true
}

/** 底部消息条这一路：复核通过后按此刻状态再核一次，确认它仍该走消息条才发布。 */
private suspend fun presentInBottomBar(
    hit: ClipboardLinkHit,
    context: Context,
    window: Any?,
    overlayHost: OverlayHostState?,
    bubbleSlotReady: () -> Boolean,
    recheck: suspend (Context, ClipboardLinkHit) -> PendingRecheck,
    active: () -> Boolean,
    onPendingChange: (ClipboardLinkHit?) -> Unit,
): PresentStep = when (val check = recheck(context, hit)) {
    is PendingRecheck.Changed -> replacePending(check.next, onPendingChange)
    PendingRecheck.Deferred -> awaitSuppressionThenRetry(hit)
    PendingRecheck.Done -> replacePending(null, onPendingChange)
    PendingRecheck.Current -> publishBottomBar(hit, context, window, overlayHost, bubbleSlotReady, active, onPendingChange)
}

private suspend fun publishBottomBar(
    hit: ClipboardLinkHit,
    context: Context,
    window: Any?,
    overlayHost: OverlayHostState?,
    bubbleSlotReady: () -> Boolean,
    active: () -> Boolean,
    onPendingChange: (ClipboardLinkHit?) -> Unit,
): PresentStep {
    // 复核是 IO 挂起调用：等它返回的这段时间里状态可能又变了（抽屉关了 / 浮层或独立窗口抽屉又开了 / 焦点丢了）。
    // 发布之前按此刻的状态再核一次，别把消息条画在刚打开的浮层下面、或记成已提醒却看不见。
    if (!active()) return PresentStep.Finished
    val stillBottomBar = !OpenDrawers.anyWindowOpen && overlayHost?.blocking != true &&
        !(bubbleSlotReady() && !OpenDrawers.anyOpen)
    if (!stillBottomBar) return PresentStep.Retry
    // 在同一把锁里认领这次复制：既看抑制（新一次默认打开可能刚置位），也看已提醒记录
    // （别的组件可能刚把同一次复制记为已提醒并清掉抑制）——别抢在默认打开前冒出来，也别重复提醒（审核 #1131 五轮）。
    return when (ClipboardSchoolLink.claimAlerted(context, hit)) {
        AlertClaim.Suppressed -> awaitSuppressionThenRetry(hit)
        AlertClaim.AlreadyDone -> replacePending(null, onPendingChange)
        AlertClaim.Granted -> {
            // 带上本窗口的身份：消息条只在叫出它的这个窗口里画（主界面与独立页各挂一个宿主）
            ClipboardLinkBar.show(hit.target, window)
            onPendingChange(null)
            PresentStep.Finished
        }
    }
}

/**
 * 主界面气泡这一路：小岱球头顶冒泡；别的气泡在冒时先让位，等它冒完。
 * 等的时候也盯抽屉：抽屉一开气泡位就没了，这时不再干等抽屉关，而是回到循环顶部改走底部消息条；
 * 只有气泡位仍然可用时才继续等别的气泡。
 * 这里不盯 lifecycle 状态（读它会让本层随前后台重组）；回到前台时上面的读剪贴板协程会重新跑。
 * 默认打开的抑制不在这里等：下面复核（recheck）返回 Deferred 时挂起等这次抑制结束，抑制期间同样不占气泡位。
 */
private suspend fun presentOnBubbleSlot(
    hit: ClipboardLinkHit,
    context: Context,
    overlayHost: OverlayHostState?,
    bubbleSlotReady: () -> Boolean,
    recheck: suspend (Context, ClipboardLinkHit) -> PendingRecheck,
    focused: () -> Boolean,
    active: () -> Boolean,
    onPendingChange: (ClipboardLinkHit?) -> Unit,
): PresentStep {
    val toBottomBar = snapshotFlow { bubbleWaitState(bubbleSlotReady, overlayHost, focused) }.first { it != null }!!
    if (!active()) return PresentStep.Finished
    if (toBottomBar) return PresentStep.Retry
    return when (val check = recheck(context, hit)) {
        is PendingRecheck.Changed -> replacePending(check.next, onPendingChange)
        PendingRecheck.Deferred -> awaitSuppressionThenRetry(hit)
        PendingRecheck.Done -> replacePending(null, onPendingChange)
        PendingRecheck.Current -> publishBubble(hit, context, overlayHost, bubbleSlotReady, active, onPendingChange)
    }
}

/**
 * 等别的气泡让位 / 气泡位被占时 snapshotFlow 的判据：
 * true = 改走底部消息条；false = 气泡位空着可以冒；null = 继续等。
 */
private fun bubbleWaitState(
    bubbleSlotReady: () -> Boolean,
    overlayHost: OverlayHostState?,
    focused: () -> Boolean,
): Boolean? {
    val barNow = !bubbleSlotReady() || OpenDrawers.anyOpen
    val bubbleFree = focused() && !OpenDrawers.anyWindowOpen && overlayHost?.blocking != true &&
        ProactiveBubbleHost.message == null && !ProactiveBubbleHost.autoSuppressed
    return when {
        barNow -> true
        bubbleFree -> false
        else -> null
    }
}

private suspend fun publishBubble(
    hit: ClipboardLinkHit,
    context: Context,
    overlayHost: OverlayHostState?,
    bubbleSlotReady: () -> Boolean,
    active: () -> Boolean,
    onPendingChange: (ClipboardLinkHit?) -> Unit,
): PresentStep {
    // 复核返回后再按此刻的状态确认「气泡位仍然可用」才发布；变了就回到循环顶部重选落点
    if (!active()) return PresentStep.Finished
    val stillBubble = bubbleSlotReady() && !OpenDrawers.anyOpen && !OpenDrawers.anyWindowOpen &&
        overlayHost?.blocking != true && ProactiveBubbleHost.message == null && !ProactiveBubbleHost.autoSuppressed
    if (!stillBubble) return PresentStep.Retry
    // 同一把锁里认领这次复制：抑制与已提醒记录都要现核（审核 #1131 五轮）
    return when (ClipboardSchoolLink.claimAlerted(context, hit)) {
        AlertClaim.Suppressed -> awaitSuppressionThenRetry(hit)
        AlertClaim.AlreadyDone -> replacePending(null, onPendingChange)
        AlertClaim.Granted -> {
            ProactiveBubbleHost.message = clipboardLinkMessage(hit.target)
            onPendingChange(null)
            PresentStep.Finished
        }
    }
}

/** 复核发现剪贴板换成了新的一次复制（或 null 作废）：换成新的继续走 / 清掉待提醒，本次流程结束。 */
private fun replacePending(next: ClipboardLinkHit?, onPendingChange: (ClipboardLinkHit?) -> Unit): PresentStep {
    onPendingChange(next)
    return PresentStep.Finished
}

/** 这份复制正被默认打开抑制着：挂起等抑制结束（落地记已提醒 / 撤销 / 关开关），再回到循环顶部复核。 */
private suspend fun awaitSuppressionThenRetry(hit: ClipboardLinkHit): PresentStep {
    awaitSuppressionChanged(hit)
    return PresentStep.Retry
}

/**
 * 挂起直到「这次复制（[hit] 的地址 + 时间戳）不再被默认打开抑制」：导航落地记了已提醒 / 导航失败被撤销 / 开关关掉，
 * 或者抑制被换成了**别的地址**的新启动（A 的抑制已被撤销，只是单例里还留着 B 的抑制在等 B 自己结清——
 * 不能因为 B 还没结清就压着 A 的提醒，审核 #1131 四轮）。
 * 已落地待补结清的启动同样压着**它启动时的那份复制**（按启动边界，见 [ClipboardSchoolLink.isSuppressedCopy]）：
 * A 落地后还没补结清时 B 来了，剪贴板里仍是 A 时先等 A 补记完，而不是抢在补结清前把 A 再提醒一遍（审核 #1131 五轮）。
 * 启动之后用户重新复制的同一条（时间戳晚于启动边界）不属于那次启动打开的那份复制，不在这里等：
 * 复核读到它时已顺手把待结清项结清（[ClipboardSchoolLink.recheckPending]），它该照常提醒。
 * 返回后调用方回到循环顶部，按同一把锁里的复核结果决定照常显示还是作废。
 */
private suspend fun awaitSuppressionChanged(hit: ClipboardLinkHit) {
    snapshotFlow { ClipboardSchoolLink.isSuppressedCopy(hit.target, hit.stamp) }.first { !it }
}

/** 正在冒的剪贴板气泡说的是哪条链接；不是剪贴板气泡（或没在冒）返回 null。 */
private fun shownClipboardBubbleTarget(): String? =
    ProactiveBubbleHost.message
        ?.takeIf { it.id == ClipboardSchoolLink.MESSAGE_ID }
        ?.let { (it.openRoute as? AppRoute.Browser)?.url }

/**
 * 展示前复核：延迟显示的提醒可能已经过期（等抽屉、等浮层、等别的气泡期间，剪贴板被清空或换成别的内容）。
 * 在 [ClipboardSchoolLink] 的同一把锁里重读剪贴板并核对开关与抑制状态：还是同一次复制且没被默认打开压住才放行；
 * 换成了新的一次复制就换成新的继续走；已经不再值得提醒或已被默认打开记为已提醒就作废。
 * 宁可晚一拍，也不拿旧目标冒充「剪贴板里的链接」。
 */
private suspend fun recheckPending(context: Context, hit: ClipboardLinkHit): PendingRecheck {
    return withContext(Dispatchers.IO) { ClipboardSchoolLink.recheckPending(context, hit) }
}
