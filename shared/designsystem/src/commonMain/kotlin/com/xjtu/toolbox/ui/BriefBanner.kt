package com.xjtu.toolbox.ui

import com.xjtu.toolbox.platform.Brief
import io.github.dzhz.ui.overlay.BannerState

/** 把一条短提示交给消息条画。 */
fun BannerState.show(brief: Brief) = when (brief) {
    is Brief.Notice -> if (brief.failed) fail(brief.text) else show(brief.text)
    is Brief.Undo -> undoable(brief.text, brief.action, brief.onUndo)
    is Brief.Countdown -> countdown(brief.text, brief.millis)
}
