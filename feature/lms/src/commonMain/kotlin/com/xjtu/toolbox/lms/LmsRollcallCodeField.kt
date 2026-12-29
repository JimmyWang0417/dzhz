package com.xjtu.toolbox.lms

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme

internal const val ROLLCALL_CODE_LENGTH = 4

/** 四格共用一个编辑器，保留系统粘贴、退格和读屏操作。键盘「完成」只收起键盘。 */
@Composable
internal fun LmsRollcallCodeField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean,
    errorMessage: String?,
) {
    val label = "4 位签到码"
    val colors = DzhzTheme.colors
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(errorMessage) {
        if (errorMessage != null) focus.requestFocus()
    }
    Text(
        label, Modifier.padding(bottom = 8.dp).clearAndSetSemantics {},
        style = DzhzTheme.type.small, color = colors.muted,
    )
    BasicTextField(
        value = value,
        onValueChange = { input ->
            val digits = input.text.filterNot { it.isWhitespace() }
            if (digits.length <= ROLLCALL_CODE_LENGTH && digits.all { it in '0'..'9' }) {
                onValueChange(if (digits == input.text) input else input.copy(text = digits))
            }
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }
            .semantics {
                contentDescription = label
                if (errorMessage != null) error(errorMessage)
            },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        decorationBox = { editor ->
            Box {
                Box(Modifier.matchParentSize().alpha(0f)) { editor() }
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val shape = ContinuousRoundedShape(Corners.Block)
                    val selection = value.selection
                    repeat(ROLLCALL_CODE_LENGTH) { index ->
                        val active = enabled && focused && if (selection.collapsed) {
                            index == selection.end.coerceAtMost(ROLLCALL_CODE_LENGTH - 1)
                        } else index in selection.min until selection.max
                        val outline = when {
                            errorMessage != null -> colors.danger
                            active -> colors.accent
                            else -> colors.outline
                        }
                        Box(
                            Modifier.weight(1f).heightIn(min = 56.dp)
                                .background(if (active) colors.card else colors.fill, shape)
                                .border(if (active) 2.dp else 1.dp, outline, shape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (index < value.text.length) {
                                Text(
                                    value.text[index].toString(), style = DzhzTheme.type.large,
                                    fontWeight = FontWeight.SemiBold, color = if (enabled) colors.ink else colors.faint,
                                )
                            } else if (active) {
                                Box(Modifier.width(2.dp).height(24.dp).background(outline))
                            }
                        }
                    }
                }
            }
        },
    )
}
