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
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.fields.TextField

/** 编辑器工具栏里的「图片」：贴一个图片链接，插成 Markdown 图片。 */
@Composable
internal fun CommunityImageActions(enabled: Boolean, onInsert: (String) -> Unit) {
    val strings = CommunityStrings.current
    val common = CommonStrings.current
    var show by remember { mutableStateOf(false) }
    var opening by remember { mutableIntStateOf(0) }
    AppIconButton({ opening++; show = true }, enabled = enabled) {
        Icon(Icons.Outlined.Image, contentDescription = strings.insertImage, modifier = Modifier.size(22.dp))
    }
    RoundDialog(show = show, title = strings.insertImage, onDismissRequest = { show = false }) {
        // 收起时保留内容和命中区域。动画结束前重新打开也要从空白表单开始。
        var url by remember(opening) { mutableStateOf("") }
        var error by remember(opening) { mutableStateOf<String?>(null) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(value = url, onValueChange = { url = it; error = null }, label = strings.imageUrlLabel, singleLine = true, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = DzhzTheme.colors.danger, style = DzhzTheme.type.small) }
            DialogButtons(
                strings.insertAction,
                {
                    try { onInsert(communityImageMarkdown(url)); show = false }
                    catch (e: IllegalArgumentException) { error = e.message }
                },
                cancel = common.cancel,
                onCancel = { show = false },
                enabled = url.isNotBlank(),
            )
        }
    }
}
