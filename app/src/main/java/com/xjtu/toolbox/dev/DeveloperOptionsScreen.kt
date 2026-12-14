package com.xjtu.toolbox.dev

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.demo.DeveloperOptions

@Composable
internal fun DeveloperOptionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    DeveloperOptions(remember(context) { DemoOptions.settings(context) }, forced = false, onBack = onBack) {
        DemoNotificationScriptCard()
    }
}
