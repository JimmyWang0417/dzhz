package com.xjtu.toolbox.platform

/** Web 端：交给 `ToolboxWebApp` 挂在 [BriefMessages.sink] 上的页面根部 `BannerHost`。 */
actual fun showBrief(brief: Brief) {
    BriefMessages.sink?.invoke(brief)
}
