package com.xjtu.toolbox.game.ui

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.focusable
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.glass.LocalTabRoot

/**
 * 分数类小游戏共用的零件：2048 的分数卡，以及三个游戏共用的暂停 / 结算面板。
 */

/**
 * 盖在游戏上的暂停 / 结算面板：配色跟着游戏走——[panel] 是面板底色，[ink] 是字色，
 * 第一个按钮用 [accent] 填充。从不可见开始挂上，淡入才会播。
 */
@Composable
fun GameMenu(
    title: String,
    subtitle: String,
    actions: List<Pair<String, () -> Unit>>,
    /** 菜单开着时按系统返回键。点外面不关：游戏里手容易碰到。 */
    onBack: () -> Unit,
    big: String? = null,
    /** 按钮下面的一行小控件（暂停菜单的音效 / 震动开关）。 */
    footer: (@Composable () -> Unit)? = null,
    /** 键盘上按 Esc 或 P：暂停菜单里是继续，和玩的时候按它暂停是一对。不给就按系统返回算。 */
    onPauseKey: (() -> Unit)? = null,
) = RoundDialog(
    show = true,
    onDismissRequest = {},
    title = title,
    summary = subtitle.takeIf { big == null },
    allowDismiss = false,
) {
    BackHandler { onBack() }
    val focus = remember { FocusRequester() }
    if (onPauseKey != null) LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.requestFocus()
    }
    val keys = if (onPauseKey == null) Modifier else Modifier
        .onPreviewKeyEvent { e ->
            val hit = e.key == Key.Escape || e.key == Key.P
            if (hit && e.type == KeyEventType.KeyDown) onPauseKey()
            hit
        }
        .focusRequester(focus)
        .focusable()
    Column(Modifier.fillMaxWidth().then(keys), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (big != null) {
            Text(big, fontSize = 48.sp, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        actions.forEachIndexed { i, (label, onClick) -> PillButton(label, onClick, Modifier.fillMaxWidth(), primary = i == 0) }
        if (footer != null) Box(Modifier.padding(top = 6.dp)) { footer() }
    }
}

/** 顶栏左上角的图标：对局进行中是「暂停」，否则是「返回」（没开局 / 已结束，点了直接退出）。 */
fun leaveIcon(inProgress: Boolean): ImageVector =
    if (inProgress) Icons.Filled.Pause else Icons.AutoMirrored.Filled.ArrowBack

/** 顶栏左上角的 COUI 圆钮；页面被放到底栏上时（[LocalTabRoot]）没有上一级，不画。 */
@Composable
fun LeaveButton(inProgress: Boolean, onClick: () -> Unit) {
    if (LocalTabRoot.current) return
    GlassToolbarActionButton(onClick = onClick) {
        Icon(leaveIcon(inProgress), contentDescription = if (inProgress) "暂停" else "返回")
    }
}

/** 暂停菜单：继续 / 重新开始 / 退出。配色默认跟应用主题，街机类游戏传自己的。 */
@Composable
fun PauseMenu(
    subtitle: String,
    onResume: () -> Unit,
    onRestart: (() -> Unit)?,
    onExit: () -> Unit,
    big: String? = null,
    onBack: () -> Unit = onResume,
) = GameMenu(
    title = "暂停",
    subtitle = subtitle,
    actions = listOfNotNull("继续" to onResume, onRestart?.let { "重新开始" to it }, "退出" to onExit),
    onBack = onBack,
    big = big,
    // 玩的时候就能开关音效和震动（#945、#946），不用退回大厅
    footer = { GameFeelToggles() },
    onPauseKey = onResume,
)

/** 暂停菜单底部的音效 / 震动开关：两颗小胶囊，开着是实心字、关着是淡的。 */
@Composable
private fun GameFeelToggles() {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val sound = com.xjtu.toolbox.game.GameSound.enabled
        FeelChip(
            icon = if (sound) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
            label = if (sound) "音效开" else "音效关",
            on = sound,
        ) { com.xjtu.toolbox.game.GameSound.enabled = !sound }
        val buzz = com.xjtu.toolbox.game.GameHaptics.enabled
        FeelChip(
            icon = Icons.Filled.Vibration,
            label = if (buzz) "震动开" else "震动关",
            on = buzz,
        ) { com.xjtu.toolbox.game.GameHaptics.enabled = !buzz }
    }
}

@Composable
private fun FeelChip(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) =
    AppFilterChip(on, onClick, label, leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) }, multi = true)

/** 重开前的二次确认：当前这一局不保留，最高分由调用方先交给 GameStore。 */
@Composable
fun RestartConfirmMenu(
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) = GameMenu(
    title = "重新开始这一局？",
    subtitle = "当前分数不会保留",
    actions = listOf("重新开始" to onConfirm, "取消" to onCancel),
    onBack = onCancel,
)

/**
 * 「顶栏左上角 + 系统返回键」的统一接线：对局进行中先弹暂停菜单，没开局 / 已结束直接退出。
 * 菜单开着时再按返回键等于「继续」。
 */
class LeaveGuard internal constructor() {
    var menuOpen by mutableStateOf(false)
    internal var inProgress = false
    internal var exit: () -> Unit = {}

    fun request() {
        if (inProgress) menuOpen = true else exit()
    }

    /** 盖在游戏上的暂停菜单；[onRestart] 为 null（联机）就没有「重新开始」。 */
    @Composable
    fun Menu(subtitle: String, onRestart: (() -> Unit)?) {
        if (!menuOpen) return
        PauseMenu(
            subtitle = subtitle,
            onResume = { menuOpen = false },
            onRestart = onRestart?.let { r -> { menuOpen = false; r() } },
            onExit = { menuOpen = false; exit() },
        )
    }
}

@Composable
fun rememberLeaveGuard(inProgress: Boolean, onExit: () -> Unit): LeaveGuard {
    val guard = remember { LeaveGuard() }
    guard.inProgress = inProgress
    guard.exit = onExit
    BackHandler { if (guard.menuOpen) guard.menuOpen = false else guard.request() }
    return guard
}
