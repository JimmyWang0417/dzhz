package com.xjtu.toolbox.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.util.formatByteSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun MobileCachePreference(
    visit: suspend (clear: Boolean) -> Long,
    refresh: (() -> Unit)? = null,
) {
    var size by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val access by rememberUpdatedState(visit)
    val notify by rememberUpdatedState(refresh)
    suspend fun measure() {
        size = try {
            formatByteSize(access(false))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            "无法获取"
        }
    }
    LaunchedEffect(Unit) { measure() }
    ArrowPreference(
        title = "清除缓存",
        summary = if (clearing) "清除中…" else size ?: "计算中…",
        startAction = { SettingsIcon(Icons.Default.Refresh, SettingsColors.BlueGray) },
        onClick = { if (!clearing && size != null) confirming = true },
    )
    if (confirming) {
        val amount = size?.takeUnless { it == "无法获取" }?.let { "约 $it 的" }.orEmpty()
        OverlayDialog(
            show = true,
            title = "清除缓存",
            summary = "将清除${amount}课表、成绩等缓存，打开时重新加载；登录和下载文件不受影响。",
            onDismissRequest = { confirming = false },
        ) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(text = "取消", onClick = { confirming = false }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "确认清除",
                    onClick = {
                        confirming = false
                        if (!clearing) {
                            clearing = true
                            scope.launch {
                                try {
                                    val cleared = try {
                                        access(true)
                                        true
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        false
                                    }
                                    notify?.invoke()
                                    measure()
                                    showBriefMessage(if (cleared) "缓存已清除" else "清除失败")
                                } finally {
                                    clearing = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
