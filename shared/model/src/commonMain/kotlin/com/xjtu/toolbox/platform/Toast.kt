package com.xjtu.toolbox.platform

/** 平台能力：一句短提示。先交给外壳根部挂的 [BriefMessages.sink]，没挂时各端自己兜底。 */
expect fun showBriefMessage(message: String)

/**
 * 三端共用的短提示出口：外壳在根部放一个 `AppToastHost`，挂到 [sink] 上（安卓只在窗口前台时挂）。
 * 由外壳统一画，位置跟着底栏 dock 走，页面不必各自挂宿主。
 */
object BriefMessages {
    @kotlin.concurrent.Volatile
    var sink: ((String) -> Unit)? = null
}
