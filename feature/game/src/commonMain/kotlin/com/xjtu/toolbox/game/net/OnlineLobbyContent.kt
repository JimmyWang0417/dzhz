package com.xjtu.toolbox.game.net

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.lists.EntryCard
import io.github.dzhz.ui.motion.AppSwitchContent
import io.github.dzhz.ui.theme.DzhzTheme

/**
 * 联机大厅界面文案：默认值与 Android `AppOnlineLobby.kt`（zh-CN）一致，
 * HarmonyOS / iOS 可传入各自现有的本地化文案，无需新增 l10n key。
 */
@Immutable
data class OnlineLobbyCopy(
    val title: String = "联机对战",
    val intro: String = "两台手机用蓝牙直连对弈，不需要联网。",
    val turnOrder: String = "先后手",
    val iGoFirst: String = "我先走",
    val opponentFirst: String = "对方先走",
    val createRoom: String = "创建房间",
    val createRoomDesc: String = "对方扫描这台手机上的二维码",
    val joinRoom: String = "加入房间",
    val joinRoomDesc: String = "扫描对方手机上的二维码",
    val ruleNote: String = "规则由开房的一方决定，加入方自动跟随。",
    val cancelWait: String = "取消等待",
    val scanHost: String = "扫房主的二维码",
    val cancel: String = "取消",
    val back: String = "返回",
    val connectFailed: String = "连接失败",
)

/**
 * 三端共用的联机大厅界面，1:1 对齐 Android `AppOnlineLobby.kt`。
 *
 * 只负责五个阶段（[LobbyStage]）的布局、切换动画与状态驱动；
 * 蓝牙/星闪权限申请、二维码生成与相机扫码由平台通过回调与插槽提供。
 */
@Composable
fun SharedOnlineLobbyContent(
    state: OnlineLobbyState,
    kind: GameKind,
    /** 房主开房时的规则参数（围棋的路数等），加入方从房主的 hello 里拿，不看这个。 */
    ruleParam: String?,
    onSessionReady: (session: OnlineGameSession, amHost: Boolean, hostFirst: Boolean, ruleParam: String?) -> Unit,
    onCancel: () -> Unit,
    /** 二维码卡片（各平台按需渲染 Bitmap 或 [com.xjtu.toolbox.platform.CodeMatrix]）。 */
    qrCodeContent: @Composable (qrText: String?) -> Unit,
    /** 扫码视图（各平台负责相机权限与预览，扫到码后回调 [onScanned]）。 */
    scannerContent: @Composable (onScanned: (String) -> Unit) -> Unit,
    /** 界面文案；默认为 Android zh-CN 文案，HarmonyOS/iOS 传各自本地化文案。 */
    copy: OnlineLobbyCopy = OnlineLobbyCopy(),
    /** 房主开房前可选的规则（比如围棋路数），画在「创建房间」上面。 */
    hostOptions: (@Composable () -> Unit)? = null,
    /** 点击「创建房间」前的权限前置钩子；拿完权限后调用传入的 `startHost()`。 */
    onRequestHost: (startHost: () -> Unit) -> Unit = { it() },
    /** 点击「加入房间」前的权限前置钩子；拿完权限后调用传入的 `beginScan()`。 */
    onRequestJoin: (beginScan: () -> Unit) -> Unit = { it() },
    /** 连接失败时的次要按钮；为 null 时默认显示「返回」（执行 reset + onCancel）。 */
    failedSecondaryAction: (@Composable (onCancel: () -> Unit) -> Unit)? = null,
    /** 状态切换动画标签。 */
    switchLabel: String = "lobbyStage",
) {
    val startHost = {
        state.startHost(kind, ruleParam) { session, hostFirst, rule ->
            onSessionReady(session, true, hostFirst, rule)
        }
    }
    val startJoinWith: (String) -> Unit = { scanned ->
        state.startJoinWith(scanned, kind) { session, hostFirst, rule ->
            onSessionReady(session, false, hostFirst, rule)
        }
    }
    val cancel = {
        state.reset()
        onCancel()
    }

    // 开房 → 等人 → 扫码 → 出错几个阶段之间淡入淡出，不硬切
    AppSwitchContent(state.stage, Modifier.fillMaxSize(), label = switchLabel) { stage ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (stage) {
                LobbyStage.CHOOSE -> {
                    Text(copy.title, style = DzhzTheme.type.title)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        copy.intro,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.muted,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    // 开房的人定规则：先后手、以及各棋自己的参数（围棋路数）
                    LobbyOptionRow(copy.turnOrder) {
                        AppSegmentedTabs(
                            tabs = listOf(copy.iGoFirst, copy.opponentFirst),
                            selectedTabIndex = if (state.hostFirst) 0 else 1,
                            onTabSelected = { state.hostFirst = it == 0 },
                            compact = true,
                        )
                    }
                    hostOptions?.let {
                        Spacer(Modifier.height(8.dp))
                        it()
                    }
                    Spacer(Modifier.height(12.dp))
                    EntryCard(
                        title = copy.createRoom,
                        summary = copy.createRoomDesc,
                        icon = Icons.Filled.QrCode2,
                        onClick = { onRequestHost(startHost) },
                    )
                    Spacer(Modifier.height(8.dp))
                    EntryCard(
                        title = copy.joinRoom,
                        summary = copy.joinRoomDesc,
                        icon = Icons.Filled.QrCodeScanner,
                        onClick = { onRequestJoin(state::beginScanning) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        copy.ruleNote,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        textAlign = TextAlign.Center,
                    )
                }

                LobbyStage.HOST_WAITING -> {
                    qrCodeContent(state.qrText)
                    Spacer(Modifier.height(12.dp))
                    LoadingState(state.statusText, compact = true)
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = copy.cancelWait, onClick = cancel, small = true)
                }

                LobbyStage.JOIN_SCANNING -> {
                    Text(copy.scanHost, style = DzhzTheme.type.title)
                    Spacer(Modifier.height(12.dp))
                    scannerContent(startJoinWith)
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = copy.cancel, onClick = cancel, small = true)
                }

                LobbyStage.JOIN_CONNECTING -> {
                    LoadingState(state.statusText, compact = true)
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = copy.cancel, onClick = cancel, small = true)
                }

                LobbyStage.FAILED -> {
                    ErrorState(
                        title = copy.connectFailed,
                        message = state.failReason,
                        onRetry = { state.reset() },
                        compact = true,
                        secondaryAction = {
                            if (failedSecondaryAction != null) {
                                failedSecondaryAction(cancel)
                            } else {
                                TextLink(text = copy.back, onClick = cancel)
                            }
                        },
                    )
                }
            }
        }
    }
}
