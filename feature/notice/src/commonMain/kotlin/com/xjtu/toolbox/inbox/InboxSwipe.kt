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
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.SwipeSpec

/** 动作对应的字面、图标和底色；[InboxSwipeAction.NONE] 没有，这一边就滑不动。 */
@Composable
internal fun swipeSpecOf(action: InboxSwipeAction, run: () -> Unit): SwipeSpec? {
    val strings = NoticeStrings.current
    val common = CommonStrings.current
    return when (action) {
        InboxSwipeAction.NONE -> null
        InboxSwipeAction.COMPLETE -> SwipeSpec(strings.swipeActionComplete, Icons.Default.Check, Color(0xFF22C55E), run = run)
        InboxSwipeAction.DELETE -> SwipeSpec(common.delete, Icons.Outlined.Delete, DzhzTheme.colors.danger, run = run)
        InboxSwipeAction.IGNORE -> SwipeSpec(strings.swipeActionIgnore, Icons.Default.VisibilityOff, Color(0xFF8E8E93), run = run)
        InboxSwipeAction.CLEAR -> SwipeSpec(strings.swipeActionClear, Icons.Default.ClearAll, Color(0xFF3B82F6), run = run)
        InboxSwipeAction.READ -> SwipeSpec(strings.swipeActionRead, Icons.Default.DoneAll, DzhzTheme.colors.accent, removesRow = false, run = run)
    }
}
