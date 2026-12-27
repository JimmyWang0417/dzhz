package com.xjtu.toolbox.platform

import platform.Foundation.NSLog

/** iOS：交给外壳挂在 [BriefMessages.sink] 上的 `BannerHost`；没挂时只打日志。 */
actual fun showBrief(brief: Brief) {
    // TODO 骨架阶段：壳若没挂 sink，考虑用 UIAlertController 兜底
    BriefMessages.sink?.invoke(brief) ?: NSLog("(提示) " + brief.text.replace("%", "%%"))
}
