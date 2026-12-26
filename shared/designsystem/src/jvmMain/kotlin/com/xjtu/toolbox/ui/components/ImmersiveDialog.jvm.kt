package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.ui.theme.LightStatusBarIcons

@Composable
actual fun ImmersiveDialog(onDismissRequest: () -> Unit, lightSystemBars: Boolean, content: @Composable () -> Unit) =
    Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false)) {
        // Android lightSystemBars=true means light background / dark icons, whereas LightStatusBarIcons(light=true) means light icons.
        LightStatusBarIcons(light = !lightSystemBars)
        content()
    }
