package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.theme.AppFontFamily
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 标题行只有一行、字号 18sp，再长就只剩省略号了。 */
internal const val GROUP_TITLE_MAX = 12

private val FieldShape = RoundedCornerShape(12.dp)

/**
 * 编辑态的组名：原地打字，改一个字存一个字，不弹窗。
 * 平时是一条半透的沉底，点进去打字时才亮起描边。[fill] 是沉底的颜色；[trailing] 放在框内右端（「+」）。
 *
 * 框上始终盖一层只认点按的透明层：点一下聚焦，长按一律留给手势层拖这一组。
 * 所以这里没有长按选字、复制、粘贴，光标固定在末尾（组名最多 [GROUP_TITLE_MAX] 个字）。
 */
@Composable
internal fun GroupTitleField(
    title: String,
    ink: Color,
    muted: Color,
    fill: Color,
    onRename: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    var value by remember { mutableStateOf(TextFieldValue(title, TextRange(title.length))) }
    // 外面改了组名（撤销、取消编辑）才跟过去；自己打出来的首尾空格不被存回来的值冲掉
    LaunchedEffect(title) { if (title != value.text.trim()) value = TextFieldValue(title, TextRange(title.length)) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val latestFocusChange by rememberUpdatedState(onFocusChange)
    DisposableEffect(Unit) { onDispose { latestFocusChange(false) } }
    val accent = MiuixTheme.colorScheme.primary
    val stroke by animateColorAsState(if (focused) accent.copy(alpha = 0.72f) else Color.Transparent, tween(180), label = "groupTitleStroke")
    Row(
        modifier.fillMaxHeight().background(fill, FieldShape).border(1.2.dp, stroke, FieldShape).padding(start = 12.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
            if (value.text.isEmpty()) Text("添加组名", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = muted)
            BasicTextField(
                value = value,
                onValueChange = { next ->
                    val clean = next.text.filter { it != '\n' && it != '\r' }
                    if (clean.length <= GROUP_TITLE_MAX) {
                        val changed = clean != value.text
                        // 不留选区：只认光标
                        value = next.copy(text = clean, selection = TextRange(next.selection.end.coerceAtMost(clean.length)))
                        if (changed) onRename(clean.trim())
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(requester)
                    .onFocusChanged {
                        if (it.isFocused && !focused) value = value.copy(selection = TextRange(value.text.length))
                        focused = it.isFocused
                        latestFocusChange(it.isFocused)
                    },
                singleLine = true,
                textStyle = TextStyle(fontFamily = AppFontFamily, color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            )
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures(onTap = { requester.requestFocus() }) })
        }
        trailing()
    }
}
