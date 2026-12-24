package com.xjtu.toolbox.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextFieldColors
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 项目统一输入框，签名对齐 `top.yukonga.miuix.kmp.basic.TextField`（#1237）。
 * miuix 0.9.5-rc03 将浮动 label 按 17sp 排版后再 graphicsLayer 缩小，且与正文叠在同一个 Box 里，
 * 长标签或放大字号会折行压住正文；这里在浮动状态下改为 Column 上下排布，按真实 11sp 排版。
 */
@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    insideMargin: DpSize = TextFieldDefaults.InsideMargin,
    colors: TextFieldColors = TextFieldDefaults.textFieldColors(),
    cornerRadius: Dp = TextFieldDefaults.CornerRadius,
    label: String = "",
    useLabelAsPlaceholder: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MiuixTheme.textStyles.main,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    interactionSource: MutableInteractionSource? = null,
    cursorBrush: Brush = SolidColor(colors.borderColor),
) {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val max = if (singleLine) 1 else maxLines.coerceAtLeast(1)
    val min = if (singleLine) 1 else minLines.coerceIn(1, max)
    BasicTextField(
        value = value, onValueChange = onValueChange, modifier = modifier,
        enabled = enabled, readOnly = readOnly, textStyle = resolveFieldTextStyle(textStyle, enabled),
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        singleLine = singleLine, maxLines = max, minLines = min,
        visualTransformation = visualTransformation, onTextLayout = onTextLayout,
        interactionSource = src, cursorBrush = cursorBrush,
        decorationBox = { inner ->
            AppTextFieldChrome(
                label, useLabelAsPlaceholder, value.isNotEmpty(), focused, colors, cornerRadius,
                insideMargin, leadingIcon, trailingIcon, singleLine, min, inner,
            )
        },
    )
}

/** [TextFieldValue] 重载，签名与默认参数对齐 `top.yukonga.miuix.kmp.basic.TextField`。 */
@Composable
fun TextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    insideMargin: DpSize = TextFieldDefaults.InsideMargin,
    colors: TextFieldColors = TextFieldDefaults.textFieldColors(),
    cornerRadius: Dp = TextFieldDefaults.CornerRadius,
    label: String = "",
    useLabelAsPlaceholder: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MiuixTheme.textStyles.main,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    interactionSource: MutableInteractionSource? = null,
    cursorBrush: Brush = SolidColor(colors.borderColor),
) {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val max = if (singleLine) 1 else maxLines.coerceAtLeast(1)
    val min = if (singleLine) 1 else minLines.coerceIn(1, max)
    BasicTextField(
        value = value, onValueChange = onValueChange, modifier = modifier,
        enabled = enabled, readOnly = readOnly, textStyle = resolveFieldTextStyle(textStyle, enabled),
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        singleLine = singleLine, maxLines = max, minLines = min,
        visualTransformation = visualTransformation, onTextLayout = onTextLayout,
        interactionSource = src, cursorBrush = cursorBrush,
        decorationBox = { inner ->
            AppTextFieldChrome(
                label, useLabelAsPlaceholder, value.text.isNotEmpty(), focused, colors, cornerRadius,
                insideMargin, leadingIcon, trailingIcon, singleLine, min, inner,
            )
        },
    )
}

@Composable
private fun resolveFieldTextStyle(textStyle: TextStyle, enabled: Boolean): TextStyle {
    val color = when {
        !enabled -> MiuixTheme.colorScheme.disabledOnSurface
        textStyle.color != Color.Unspecified -> textStyle.color
        else -> MiuixTheme.colorScheme.onSurface
    }
    return textStyle.copy(color = color)
}

@Composable
private fun AppTextFieldChrome(
    label: String,
    useLabelAsPlaceholder: Boolean,
    hasText: Boolean,
    focused: Boolean,
    colors: TextFieldColors,
    cornerRadius: Dp,
    insideMargin: DpSize,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    singleLine: Boolean,
    minLines: Int,
    innerTextField: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val borderWidth by animateDpAsState(if (focused) 2.dp else 0.dp)
    val borderColor by animateColorAsState(if (focused) colors.borderColor else Color.Transparent)
    val startPad = if (leadingIcon != null) 0.dp else insideMargin.width
    val endPad = if (trailingIcon != null) 0.dp else insideMargin.width
    val floating = label.isNotEmpty() && !useLabelAsPlaceholder && hasText
    val center = singleLine || minLines <= 1

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.backgroundColor, shape)
            .then(if (borderWidth > 0.dp) Modifier.border(borderWidth, borderColor, shape) else Modifier),
        verticalAlignment = if (center) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (leadingIcon != null) leadingIcon()
        if (floating) {
            val vPad = (insideMargin.height - 6.dp).coerceAtLeast(8.dp)
            Column(
                modifier = Modifier.weight(1f).padding(start = startPad, end = endPad, top = vPad, bottom = vPad),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    modifier = Modifier.fillMaxWidth().testTag("app_textfield_label"),
                    color = colors.labelColor,
                    fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, softWrap = true,
                )
                Box(Modifier.fillMaxWidth().testTag("app_textfield_input")) { innerTextField() }
            }
        } else {
            Box(
                modifier = Modifier.weight(1f).padding(start = startPad, end = endPad, top = insideMargin.height, bottom = insideMargin.height),
                contentAlignment = if (center) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (label.isNotEmpty() && !hasText) {
                    Text(
                        text = label,
                        modifier = Modifier.fillMaxWidth().testTag("app_textfield_label"),
                        color = colors.labelColor,
                        fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, softWrap = true,
                    )
                }
                Box(Modifier.fillMaxWidth().testTag("app_textfield_input")) { innerTextField() }
            }
        }
        if (trailingIcon != null) trailingIcon()
    }
}
