package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.nav.AppRoute

/** 小岱归位到哪里。 */
enum class PidaiHome {
    /** 站在底栏（侧栏）上。 */
    Bar,

    /** 扒在屏幕边上。 */
    Edge,

    /** 这一页不放小岱。 */
    None,
}

/** 停在 [route] 这一页时小岱归位到哪里。[onBar]：这一页就是栏上的一格；手机的主界面没有路由，传 null。 */
fun pidaiHome(route: AppRoute?, onBar: Boolean = route == null, hidden: Boolean = pidaiHiddenByPage): PidaiHome = when {
    hidden || route != null && route in NO_ORB_ROUTES -> PidaiHome.None
    onBar -> PidaiHome.Bar
    else -> PidaiHome.Edge
}

/**
 * 小岱归位的去处，悬浮球和半屏窗口都从这里读。每次组合时 [follow] 一次，只在组合里读写，不是状态。
 */
internal class PidaiHoming(home: PidaiHome) {
    /** 当前这一页的。 */
    var page = home
        private set

    /** 换到这一页之前的；没换过为 null。 */
    var from: PidaiHome? = null
        private set

    /** 半屏窗口里那只的：开着时跟着页面走，收起的那一刻定住，路上换页不改道。 */
    var panel = home
        private set
    private var open = false

    fun follow(home: PidaiHome, open: Boolean) {
        if (home != page) {
            from = page
            page = home
        }
        // 页面自己声明不要小岱的，比收起晚一帧才知道；那时边上那只已经撤走，没有地方可回
        if (open || this.open || panel == PidaiHome.Edge && home == PidaiHome.None) panel = home
        this.open = open
    }

    /** 悬浮球在不在。[away]：还没走回底栏；[panelShown]：半屏窗口还没收完。 */
    fun floats(away: Boolean, panelShown: Boolean): Boolean = when (page) {
        PidaiHome.Edge -> true
        // 回主界面的路上留着；窗口里那只正往它身上落时，也等落完
        PidaiHome.Bar -> from == PidaiHome.Edge && away || panel == PidaiHome.Edge && panelShown
        PidaiHome.None -> false
    }
}

/** 正声明着「这页不要小岱」的页有几个，见 [PidaiHideOrb]。 */
private var orbHiders by mutableIntStateOf(0)

/** 此刻显示着的页不要小岱。 */
val pidaiHiddenByPage: Boolean get() = orbHiders > 0

/**
 * 页面自己声明「这页不要小岱」：全屏视频、实时乐跑这类，它在就挡手。组合着的这段时间它不出来、不冒话、不接手势，
 * 开着的输入框先收起（没发出去的话留着，下次打开还在），也不在这页上弹窗口；离开这页，它回到原来的位置。
 */
@Composable
fun PidaiHideOrb() {
    DisposableEffect(Unit) { orbHiders++; onDispose { orbHiders-- } }
}

/** 不放悬浮球的页：小岱页自己、整屏扫码、设置、小游戏（全屏玩，球会挡手）、学期总结（全屏翻看，球坏沉浸感）。 */
private val NO_ORB_ROUTES: Set<AppRoute> = setOf(
    AppRoute.Agent, AppRoute.QrScan, AppRoute.Settings, AppRoute.TermReport,
    AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks,
    AppRoute.GameHop, AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi,
)
