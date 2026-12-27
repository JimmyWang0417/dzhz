package com.xjtu.toolbox.platform

/** 一条短提示。顶上的说完就算，底下的还来得及做点什么。 */
sealed interface Brief {
    val text: String

    /** 顶上的一句话；[failed] 是没办成，带红色图标、多停一会儿。 */
    data class Notice(override val text: String, val failed: Boolean = false) : Brief

    /** 底下带按钮的：事情已经做完，几秒内还能反悔。[action] 不给就是「撤销」。 */
    class Undo(override val text: String, val action: String? = null, val onUndo: () -> Unit) : Brief

    /** 底下只有倒计时、没有按钮的：[millis] 毫秒内再做一次才算数。 */
    data class Countdown(override val text: String, val millis: Long) : Brief
}

/** 平台能力：先交给外壳根部挂的 [BriefMessages.sink]，没挂时各端自己兜底，只剩文字。哪个线程调都行。 */
expect fun showBrief(brief: Brief)

/** 说一声就行的。 */
fun showBriefMessage(message: String) = showBrief(Brief.Notice(message))

/** 没办成的。 */
fun showFailure(message: String) = showBrief(Brief.Notice(message, failed = true))

/** 先把事情做完再调，[onUndo] 里恢复。连着几次文字相同会并成一条，一起撤销。离开页面以后仍能撤销。 */
fun showUndo(done: String, action: String? = null, onUndo: () -> Unit) = showBrief(Brief.Undo(done, action, onUndo))

/**
 * 三端共用的短提示出口：外壳在根部放一个 `BannerHost`，挂到 [sink] 上（安卓只在窗口前台时挂）。
 * 由外壳统一画，页面不必各自挂宿主。
 */
object BriefMessages {
    @kotlin.concurrent.Volatile
    var sink: ((Brief) -> Unit)? = null
}
