package com.xjtu.toolbox.shell

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.floatingSurface
import io.github.dzhz.ui.surface.ContinuousCapsule
import io.github.dzhz.ui.feedback.LoadingArc
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings

/** 「正在恢复登录…」那颗胶囊：由壳画，因为它压在底栏上方（`bottomBarReserve` 那一格）。 */
@Composable
fun ShellRestoreBanner(visible: Boolean, step: String, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier,
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Alignment.Center) {
            Row(
                Modifier.floatingSurface(ContinuousCapsule).padding(horizontal = 18.dp, vertical = 12.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                LoadingArc(size = 16.dp, color = DzhzTheme.colors.accent)
                Text(step.ifEmpty { CoreStrings.current.shellRestoringLogin }, style = DzhzTheme.type.small)
            }
        }
    }
}
