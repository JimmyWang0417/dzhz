package com.xjtu.toolbox.game

import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.platform.showBriefMessage

fun onMergeRendererLost(back: () -> Unit) {
    showBriefMessage(CoreStrings.current.gameMergeCrashed)
    back()
}

data class MergeDisplay(val dark: Boolean, val paused: Boolean, val restart: Int, val background: Color)
