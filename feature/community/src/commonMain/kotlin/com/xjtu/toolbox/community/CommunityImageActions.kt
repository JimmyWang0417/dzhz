package com.xjtu.toolbox.community

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.fields.TextField

/** 编辑器工具栏里的「图片」：贴一个图片链接，插成 Markdown 图片。 */
@Composable
internal fun CommunityImageActions(enabled: Boolean, onInsert: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    AppIconButton({ show = true }, enabled = enabled) {
        Icon(Icons.Outlined.Image, contentDescription = "插入图片", modifier = Modifier.size(22.dp))
    }
    if (!show) return
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    RoundDialog(show = true, title = "插入图片", onDismissRequest = { show = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(value = url, onValueChange = { url = it; error = null }, label = "https:// 图片地址", singleLine = true, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = DzhzTheme.colors.danger, style = DzhzTheme.type.small) }
            DialogButtons(
                "插入",
                {
                    try { onInsert(communityImageMarkdown(url)); show = false }
                    catch (e: IllegalArgumentException) { error = e.message }
                },
                cancel = "取消",
                onCancel = { show = false },
                enabled = url.isNotBlank(),
            )
        }
    }
}
