package com.xjtu.toolbox.inbox

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import io.github.dzhz.ui.lists.SwipeSpec

/** 动作对应的字面、图标和底色；[InboxSwipeAction.NONE] 没有，这一边就滑不动。 */
@Composable
internal fun swipeSpecOf(action: InboxSwipeAction, run: () -> Unit): SwipeSpec? = when (action) {
    InboxSwipeAction.NONE -> null
    InboxSwipeAction.COMPLETE -> SwipeSpec("完成", Icons.Default.Check, Color(0xFF22C55E), run = run)
    InboxSwipeAction.DELETE -> SwipeSpec("删除", Icons.Outlined.Delete, DzhzTheme.colors.danger, run = run)
    InboxSwipeAction.IGNORE -> SwipeSpec("忽略", Icons.Default.VisibilityOff, Color(0xFF8E8E93), run = run)
    InboxSwipeAction.CLEAR -> SwipeSpec("清除", Icons.Default.ClearAll, Color(0xFF3B82F6), run = run)
    InboxSwipeAction.READ -> SwipeSpec("标为已读", Icons.Default.DoneAll, DzhzTheme.colors.accent, removesRow = false, run = run)
}
