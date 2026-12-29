package com.xjtu.toolbox.notification

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.AppFilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.localizedName
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet

@Composable
internal fun NoticeBlockWordSheet(
    show: Boolean,
    notice: Notification,
    suggestions: suspend (String) -> List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val strings = NoticeStrings.current
    var choices by remember(notice, show) { mutableStateOf(emptyList<String>()) }
    var selected by remember(notice, show) { mutableStateOf(emptySet<String>()) }
    var custom by remember(notice, show) { mutableStateOf("") }
    LaunchedEffect(notice, show) {
        if (show) choices = suggestions(notice.title)
    }
    val words = selected.toList() + noticeRuleWords(custom)
    val colors = DzhzTheme.colors
    RoundSheet(
        halfFirst = false,
        show = show,
        title = strings.blockWordTitle,
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.blockWordHint(notice.source.localizedName(strings)), color = colors.muted)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(notice.title, style = DzhzTheme.type.small)
                if (choices.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        choices.forEach { word ->
                            AppFilterChip(
                                selected = word in selected,
                                onClick = { selected = if (word in selected) selected - word else selected + word },
                                label = word,
                                multi = true,
                            )
                        }
                    }
                }
                TextField(
                    value = custom,
                    onValueChange = { custom = it },
                    label = strings.blockWordInputLabel,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            PillButton(
                text = strings.blockWordConfirm,
                onClick = { onConfirm(words) },
                enabled = words.isNotEmpty(),
                primary = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        }
    }
}
