package com.xjtu.toolbox.agent

import io.github.dzhz.ui.controls.ButtonPhase
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.DzhzTheme
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 设置里的「MCP 远程工具」：一个总开关，下面每个服务一张卡。 */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun AgentMcpSettings(
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    servers: List<McpServer>,
    /** [now] = 开关、增删这类立刻要存的；打字时为 false，由外面防抖。 */
    onServers: (List<McpServer>, now: Boolean) -> Unit,
    test: suspend (McpServer) -> String,
) {
    var deleting by remember { mutableStateOf<McpServer?>(null) }
    fun blank() = McpServer(id = Uuid.random().toString())

    SmallTitle("MCP 远程工具")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsCard {
            SwitchPreference(
                title = "启用 MCP", checked = enabled, summary = "支持 Streamable HTTP，每次调用前需要确认",
                onCheckedChange = {
                    if (it && servers.isEmpty()) onServers(listOf(blank()), true)
                    onEnabled(it)
                },
            )
        }
        if (enabled) {
            servers.forEach { server ->
                key(server.id) {
                    McpServerCard(
                        server = server,
                        onChange = { next, now -> onServers(servers.map { if (it.id == next.id) next else it }, now) },
                        // 什么都没填的直接去掉，不用问
                        onDelete = {
                            if (server.endpoint.isBlank() && server.token.isBlank()) onServers(servers - server, true) else deleting = server
                        },
                        test = test,
                    )
                }
            }
            if (servers.size < McpServer.MAX) {
                PillButton("添加服务", { onServers(servers + blank(), true) }, Modifier.padding(horizontal = 16.dp))
            }
        }
    }
    deleting?.let { server ->
        RoundDialog(show = true, title = "删除「${server.label}」？", summary = "地址和令牌会一并删除，删除后无法恢复。", onDismissRequest = { deleting = null }) {
            DialogButtons("删除", {
                deleting = null
                onServers(servers.filterNot { it.id == server.id }, true)
            }, cancel = "取消", onCancel = { deleting = null }, danger = true)
        }
    }
}

@Composable
private fun McpServerCard(
    server: McpServer,
    onChange: (McpServer, now: Boolean) -> Unit,
    onDelete: () -> Unit,
    test: suspend (McpServer) -> String,
) {
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    fun edit(next: McpServer) { status = null; onChange(next, false) }

    SettingsCard {
        Column(Modifier.padding(bottom = 12.dp)) {
            SwitchPreference(title = server.label, checked = server.enabled, onCheckedChange = { onChange(server.copy(enabled = it), true) })
            val field = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            TextField(value = server.name, onValueChange = { edit(server.copy(name = it.take(20))) }, label = "名称（可选）", singleLine = true, modifier = field)
            TextField(value = server.endpoint, onValueChange = { edit(server.copy(endpoint = it)) }, label = "服务地址（https://…/mcp）", singleLine = true, modifier = field)
            TextField(value = server.token, onValueChange = { edit(server.copy(token = it)) }, label = "Bearer 令牌（可选）",
                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = field)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(text = "测试连接", enabled = server.endpoint.isNotBlank(), phase = if (testing) ButtonPhase.Busy else ButtonPhase.Idle, busyText = "连接中…", onClick = {
                    testing = true
                    scope.launch {
                        try {
                            status = test(server)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            status = error.message ?: "连接失败"
                        } finally {
                            testing = false
                        }
                    }
                })
                PillButton(text = "删除", onClick = onDelete, danger = true, tonal = true)
            }
            status?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = DzhzTheme.type.note) }
        }
    }
}
