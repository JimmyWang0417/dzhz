@file:OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package com.xjtu.toolbox.agent

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.fields.SendKey
import io.github.dzhz.ui.fields.MessageField
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.HoldPhase
import io.github.dzhz.ui.controls.HoldKey
import io.github.dzhz.ui.controls.CornerClose
import androidx.compose.ui.graphics.Color
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.page.ownsHorizontalDrag
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import io.github.dzhz.ui.page.reportBottomDock
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import io.github.dzhz.ui.glass.GlassPanel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Mic
import io.github.dzhz.ui.platform.decodeImageFull
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/**
 * 对话输入栏：输入区和发送键同处一个圆角胶囊，发送键是容器内的实心圆。
 * 用 BasicTextField 自己画占位符，不用 miuix TextField——那是带浮动 label 的表单控件。
 */
@Composable
internal fun AgentComposer(
    /** 端上资源：附件缩略图要读本地文件（见 [AgentHost.readImageBytes]）。 */
    host: AgentHost,
    input: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    isLoading: Boolean,
    contextExhausted: Boolean,
    bottomReserve: Dp,
    /** 输入框空着时的占位文字。 */
    placeholder: String = "问一句…",
    /** 占位文字本身就是一句推荐的问法：空着直接发也行（发的就是它）。 */
    placeholderSends: Boolean = false,
    /** 待发送的图片路径。空列表表示这个模型不支持图片，连按钮都不显示。 */
    attachments: List<String> = emptyList(),
    /** 改上一句时跟着重发的原图张数：不在 [attachments] 里，但算数。 */
    keptImages: Int = 0,
    /** 给不给图片入口：模型认图片**且这一端有相册**（调用点把两件合成这一个布尔）。 */
    visionEnabled: Boolean = false,
    onPickImage: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    /** 玻璃模式下的采样源：聊天内容那层 COUI 采样；null（经典风格 / 非 Android）时纯白/黑实底。 */
    pageBackdrop: io.github.dzhz.ui.glass.GlassPageBackdrop? = null,
    onOpenShared: (() -> Unit)? = null,
    /** 语音输入所处阶段；null = 这一端或这份配置没有语音输入，不画麦克风。 */
    voicePhase: VoicePhase? = null,
    /** 松手识别完成后是否自动发送；false 时填入草稿，占位提示改为「松手填入」。 */
    voiceAutoSend: Boolean = true,
    /** 按住麦克风：开始录。 */
    onVoiceStart: () -> Unit = {},
    /** 松手：结束并识别；[cancel] 为真（上滑取消）丢掉这段。 */
    onVoiceEnd: (cancel: Boolean) -> Unit = {},
) {
    // 按住说话时手指滑进了取消区；点一下（没按住）时提示一下要按住
    var voiceArmed by remember { mutableStateOf(false) }
    var voiceReleased by remember { mutableStateOf(false) }
    var holdHint by remember { mutableStateOf(false) }
    LaunchedEffect(holdHint) {
        if (holdHint) {
            kotlinx.coroutines.delay(1600)
            holdHint = false
        }
    }
    // 只发图不打字是合理的（「这是什么」「帮我看看这张课表」）。
    val canSend = (input.isNotBlank() || attachments.isNotEmpty() || keptImages > 0 || placeholderSends) && !contextExhausted
    val actionEnabled = isLoading || canSend
    val panel = LocalAgentPanel.current
    // 卡片里只剩输入栏：卡片自己就是胶囊，这里不再套一层边框和底色
    val bare = panel?.collapsed == true
    val focusRequester = remember { FocusRequester() }
    if (panel != null) {
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(panel.focusRequested) {
            if (!panel.focusRequested) return@LaunchedEffect
            focusRequester.requestFocus()
            keyboard?.show()
            panel.focusRequested = false
        }
    }

    // ── 底部让位 ──
    //
    // 走 windowInsetsPadding 而不是手取 `WindowInsets.ime.getBottom()`：后者是相对整块屏幕的原始值，
    // 不知道祖先（经典底栏、宿主 Scaffold）已经让过多少；前者会扣掉祖先声明消费过的部分。
    //
    // 悬浮底栏的 bottomBarReserve 已经把系统导航条算进去了，不能再叠 navigationBars，
    // 否则输入框会多让一条导航条（实测多出 24dp）。只有 reserve = 0 的经典 / 侧栏形态
    // 才由这里自己让导航条。
    //
    // union 取各边最大值：键盘弹起时 ime 远大于 reserve，取 ime；键盘收起时取 reserve，
    // 全程同一个表达式，没有收键盘时"先掉到底再跳回来"的跳变。
    val restingInsets = if (bottomReserve > 0.dp) {
        WindowInsets(bottom = bottomReserve)
    } else {
        WindowInsets.navigationBars
    }
    val bottomInsets = WindowInsets.ime.union(restingInsets)
    val bareness by animateFloatAsState(if (bare) 1f else 0f, tween(180), label = "composerBare")

    Column(
        Modifier
            .fillMaxWidth()
            // 输入栏的顶边报给 BottomDock：剪贴板消息条按它往上抬，不压住输入框与发送键（审核 #1131）
            .reportBottomDock()
            .windowInsetsPadding(bottomInsets)
            // 悬浮底栏的 reserve 本来就按上限留了空隙，下边再加 8dp 输入框就悬得偏高
            .padding(
                start = if (panel != null) 8.dp * (1f - bareness) + 4.dp else 12.dp,
                end = if (panel != null) 8.dp * (1f - bareness) + 4.dp else 12.dp,
                top = if (panel != null) 4.dp else 8.dp,
                bottom = if (panel != null) 8.dp * (1f - bareness) + 4.dp * bareness else if (bottomReserve > 0.dp) 0.dp else 8.dp,
            ),
    ) {
        val panelled = panel != null
        val field: @Composable () -> Unit = {
            MessageField(
                input, onInputChange,
                when {
                    contextExhausted -> "这轮对话满了，新建一个吧"
                    voicePhase == VoicePhase.TRANSCRIBING -> "正在识别…"
                    voicePhase == VoicePhase.RECORDING && voiceArmed -> "松手取消"
                    voicePhase == VoicePhase.RECORDING -> if (voiceAutoSend) "正在听，松手发送，上滑取消" else "正在听，松手填入，上滑取消"
                    holdHint -> "按住麦克风说话"
                    else -> placeholder
                },
                maxLines = 5, enabled = !contextExhausted, focusRequester = focusRequester,
                // 页面上垫的是玻璃，收成一条时卡片自己就是底
                fill = if (!panelled || bare) Color.Transparent else Color.Unspecified,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { onSend() }),
                above = if (attachments.isEmpty()) null else {
                    {
                        // 待发送的图片，每张右上角一个叉
                        Row(
                            Modifier.fillMaxWidth().ownsHorizontalDrag().horizontalScroll(rememberScrollState()).padding(start = 6.dp, end = 14.dp, top = 12.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            attachments.forEach { path -> Box { AttachmentThumb(path, host); CornerClose({ onRemoveAttachment(path) }, "移除") } }
                        }
                    }
                },
                leading = {
                    val quiet = DzhzTheme.colors.muted
                    onOpenShared?.takeIf { !bare }?.let { open -> AppIconButton(open) { Icon(Icons.Default.Inbox, "分享材料", Modifier.size(20.dp), tint = quiet) } }
                    if (visionEnabled) AppIconButton(onPickImage, enabled = !contextExhausted && attachments.size + keptImages < AgentVision.MAX_IMAGES_PER_MESSAGE) {
                        Icon(Icons.Default.Image, "添加图片", Modifier.size(20.dp), tint = quiet)
                    } else Spacer(Modifier.width(10.dp))
                },
                trailing = {
                    if (isLoading && canSend) AppIconButton(onStop) { Icon(Icons.Default.Stop, "停止生成", Modifier.size(20.dp), tint = DzhzTheme.colors.muted) }
                    // 没打字时发送键就是麦克风，一打字变回发送：不多占一个按钮，也不会误触
                    if (voicePhase != null && (voicePhase != VoicePhase.IDLE || input.isBlank() && attachments.isEmpty() && !isLoading && !contextExhausted)) HoldKey(
                        when (voicePhase) {
                            VoicePhase.IDLE -> HoldPhase.Idle
                            VoicePhase.RECORDING -> HoldPhase.Listening
                            VoicePhase.TRANSCRIBING -> HoldPhase.Working
                        },
                        // HoldKey 被中断时也会回调 onEnd。只旁听，不抢手势，确认原手指在取消区外正常抬起才提交。
                        modifier = Modifier.pointerInput(Unit) {
                            val cancelPx = 60.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                                while (true) {
                                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed) break
                                    if (!change.pressed) {
                                        voiceReleased = down.position.y - change.position.y <= cancelPx
                                        break
                                    }
                                }
                            }
                        },
                        onStart = { voiceReleased = false; voiceArmed = false; onVoiceStart() },
                        onEnd = { onVoiceEnd(!voiceReleased); voiceArmed = false },
                        enabled = voicePhase != VoicePhase.TRANSCRIBING, onArm = { voiceArmed = it },
                        // 有推荐问法时点一下就发它，按住才是说话
                        onTap = { if (placeholderSends) onSend() else holdHint = true },
                        icon = if (placeholderSends) Icons.AutoMirrored.Filled.Send else SoftIcons.Mic.outline,
                        label = if (placeholderSends) "发送，按住说话" else "按住说话",
                    ) else SendKey(
                        { if (canSend) onSend() else if (isLoading) onStop() }, enabled = actionEnabled, busy = isLoading && !canSend,
                        label = if (isLoading) "插话并发送" else "发送", stopLabel = "停止",
                    )
                },
            )
        }
        if (panelled) field() else GlassPanel(
            pageBackdrop = pageBackdrop, modifier = Modifier.fillMaxWidth(), cornerRadius = 27.dp,
            tint = DzhzTheme.colors.card.copy(alpha = 0.55f),
            // 默认 10 太浅，压在聊天气泡上字都透出来；输入框要能看清自己的字
            blurRadius = 32f,
        ) { field() }
    }
}

/**
 * 本地图片缩略图。
 *
 * 自己 decode 而不是引第三方图片库：这些文件是 [AgentVision] 压过的，最长边 1300、
 * 一二百 KB，数量上限 4 张，为它们拖进一整个加载框架不划算。
 * `remember(path)` 保证同一张只解一次，重组不会反复读盘。
 */
@Composable
internal fun AttachmentThumb(path: String, host: AgentHost, size: Dp = 62.dp) {
    val bitmap = remember(path) {
        runCatching {
            // 读盘与解码都是平台的事（`:app` = `BitmapFactory.decodeFile`，全尺寸 ARGB_8888）；
            // 读不到（文件被清掉、或这一端根本没有挑图那一档）就画下面那个占位。
            host.readImageBytes(path)?.let { decodeImageFull(it) }
        }.getOrNull()
    }
    PictureBox(if (bitmap != null) PictureState.Ready else PictureState.Failed, Modifier.size(size), corner = Corners.Block) {
        // 文件被清掉了（清缓存 / 换账号）就是占位图标
        if (bitmap != null) androidx.compose.foundation.Image(
            bitmap = bitmap, contentDescription = "图片", contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        )
    }
}

/** 推送记录的底栏：只读说明 + 开新对话，底部让位与 [AgentComposer] 一致。 */
@Composable
internal fun PushLogFooter(bottomReserve: Dp, onNewChat: () -> Unit) {
    val resting = if (bottomReserve > 0.dp) WindowInsets(bottom = bottomReserve) else WindowInsets.navigationBars
    // 和输入框同款的胶囊实底（#379）：聊天记录滚到底栏后面时，提示文字不再和内容叠在一起
    NoticeBar(
        "这里只收小岱的推送，不能回复",
        Modifier.fillMaxWidth().reportBottomDock().windowInsetsPadding(resting)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (bottomReserve > 0.dp) 0.dp else 8.dp),
        trailing = { PillButton("开新对话", onNewChat, small = true) },
    )
}
