package com.xjtu.toolbox.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.toPaddingValues

/** 加载中 / 出错的占位页，带顶栏方便返回。 */
@Composable
fun PluginWebStatusPage(title: String, error: String?, onBack: () -> Unit) {
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(
        title = title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) {
            if (error != null) {
                EmptyState(title = "打不开这个网页", subtitle = error)
            } else {
                LoadingState(message = "正在打开网页…")
            }
        }
    }
}
