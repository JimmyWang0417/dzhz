package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.platform.Brief
import com.xjtu.toolbox.ui.show
import io.github.dzhz.ui.overlay.BannerHost
import io.github.dzhz.ui.overlay.BannerState
import kotlinx.coroutines.launch

/** 主界面底栏离屏幕底边的高度：[MobileMainScreen] 每次排版写入，[BriefMessageHost] 读。底栏藏起来时是 0。 */
object MobileBriefMessageDock {
    var clearance by mutableStateOf(0.dp)
}

/**
 * [com.xjtu.toolbox.platform.showBrief] 在手机上的落点：顶上的消息条和底下的撤销条（[BannerHost]）。
 * 主界面和一镜到底的独立页各挂一个，哪个窗口在前台且有焦点就由哪个接；失焦、App 在后台时 sink 撤掉，
 * 这期间新发的提示走系统 Toast。已经在显示的这条不改交系统 Toast：回桌面的手势一开始就失焦、过一会儿才暂停，
 * 分不清是被盖住还是离开了，交过去就会在桌面上再弹一遍；App 里的对话框、底部弹窗都画在同一个窗口里，也盖不住它。
 * [dockVisible]：主界面露着底栏时，底下那条贴在底栏上方。
 */
@Composable
fun BriefMessageHost(dockVisible: Boolean) {
    val state = remember { BannerState() }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val started by lifecycle.currentStateFlow.collectAsState()
    val focused = LocalWindowInfo.current.isWindowFocused
    val live = focused && started.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(live, state) {
        val sink: (Brief) -> Unit = { brief -> scope.launch { state.show(brief) } }
        if (live) BriefMessages.sink = sink
        onDispose { if (BriefMessages.sink === sink) BriefMessages.sink = null }
    }
    val dock = MobileBriefMessageDock.clearance.takeIf { dockVisible && it > 0.dp }
    BannerHost(state, Modifier.imePadding(), bottomPadding = dock)
}
