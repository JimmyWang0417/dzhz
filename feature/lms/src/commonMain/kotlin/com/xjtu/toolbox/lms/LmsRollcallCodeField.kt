package com.xjtu.toolbox.lms

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.xjtu.toolbox.lms.l10n.LmsStrings
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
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
private val cellGap = 10.dp

internal fun normalizeRollcallCode(input: TextFieldValue): TextFieldValue? {
    val digits = input.text.filterNot { it.isWhitespace() }
    if (digits.length > ROLLCALL_CODE_LENGTH || digits.any { it !in '0'..'9' }) return null
    if (digits == input.text) return input
    fun offset(end: Int) = input.text.take(end).count { !it.isWhitespace() }
    fun remap(range: TextRange) = TextRange(offset(range.start), offset(range.end))
    return input.copy(
        text = digits,
        selection = remap(input.selection),
        composition = input.composition?.let(::remap)?.takeUnless { it.collapsed },
    )
}

/** 四格共用一个编辑器，保留系统粘贴、退格和读屏操作。键盘「完成」只收起键盘。 */
@Composable
internal fun LmsRollcallCodeField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean,
    errorMessage: String?,
) {
    val label = LmsStrings.current.rollcallCodeLabel
    val colors = DzhzTheme.colors
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val currentValue by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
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
        onValueChange = { input -> normalizeRollcallCode(input)?.let(onValueChange) },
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
            // 只在系统编辑器处理完短按后校准光标，不消费长按粘贴或拖选手势。
            Box(Modifier.pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val pointer = event.changes.singleOrNull { it.id == down.id } ?: break
                        if (event.changes.size > 1 || (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                            pointer.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                        if (pointer.pressed) continue
                        val gap = cellGap.toPx()
                        val cell = ((pointer.position.x + gap / 2) * ROLLCALL_CODE_LENGTH / (size.width + gap)).toInt()
                        val input = currentValue
                        change(input.copy(selection = TextRange(cell.coerceIn(0, input.text.length))))
                        break
                    }
                }
            }) {
                Box(Modifier.matchParentSize().alpha(0f)) { editor() }
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(cellGap)) {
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
