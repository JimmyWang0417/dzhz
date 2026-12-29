package com.xjtu.toolbox.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.core.l10n.CoreStrings
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.toPaddingValues

/** 加载中 / 出错的占位页，带顶栏方便返回。 */
@Composable
fun PluginWebStatusPage(title: String, error: String?, onBack: () -> Unit) {
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) {
            val strings = CoreStrings.current
            if (error != null) {
                ErrorState(title = strings.pluginWebErrorTitle, message = error)
            } else {
                LoadingState(message = strings.pluginWebLoading)
            }
        }
    }
}
