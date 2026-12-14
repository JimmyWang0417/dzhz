package com.xjtu.toolbox.platform

/** 桌面窗口外壳挂上 [BriefMessages.sink]；没挂（serve、单测）时打到标准输出。 */
actual fun showBriefMessage(message: String) {
    BriefMessages.sink?.invoke(message) ?: println("(提示) $message")
}
