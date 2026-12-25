package com.xjtu.toolbox.notification

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.components.TextField
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun NoticeBlockWordSheet(
    show: Boolean,
    notice: Notification,
    suggestions: suspend (String) -> List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    var choices by remember(notice, show) { mutableStateOf(emptyList<String>()) }
    var selected by remember(notice, show) { mutableStateOf(emptySet<String>()) }
    var custom by remember(notice, show) { mutableStateOf("") }
    LaunchedEffect(notice, show) {
        if (show) choices = suggestions(notice.title)
    }
    val words = selected.toList() + noticeRuleWords(custom)
    val colors = MiuixTheme.colorScheme
    OverlayBottomSheet(
        show = show,
        title = "屏蔽词",
        backgroundColor = colors.surface,
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("仅屏蔽${notice.source.displayName}中标题含这些词的通知。", color = colors.onSurfaceVariantSummary)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(notice.title, style = MiuixTheme.textStyles.body2)
                if (choices.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        choices.forEach { word ->
                            val picked = word in selected
                            Surface(
                                color = if (picked) colors.primaryContainer else colors.surfaceVariant,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.toggleable(picked, role = Role.Checkbox) { checked ->
                                    selected = if (checked) selected + word else selected - word
                                },
                            ) {
                                Text(
                                    word,
                                    color = if (picked) colors.onPrimaryContainer else colors.onSurfaceVariantSummary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }
                TextField(
                    value = custom,
                    onValueChange = { custom = it },
                    label = "手动输入，多个词用空格或逗号分隔",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Button(
                onClick = { onConfirm(words) },
                enabled = words.isNotEmpty(),
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) { Text("添加屏蔽词") }
        }
    }
}
