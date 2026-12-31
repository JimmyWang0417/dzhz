package com.xjtu.toolbox.agent

import io.github.dzhz.ui.controls.ButtonPhase
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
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
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.theme.DzhzTheme
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 设置里的「MCP 远程工具」：一张卡，上面是总开关，下面一个服务一行，点开才是地址、令牌和测试。 */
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
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<McpServer?>(null) }
    val current = servers.firstOrNull { it.id == editing }
    fun add() {
        val server = McpServer(id = Uuid.random().toString())
        onServers(servers + server, true)
        editing = server.id
    }
    fun remove(server: McpServer) {
        editing = null
        onServers(servers.filterNot { it.id == server.id }, true)
    }

    SmallTitle("MCP 远程工具")
    SettingsCard {
        SwitchPreference(
            title = "启用 MCP", checked = enabled, summary = "支持 Streamable HTTP，每次调用前需要确认",
            onCheckedChange = {
                onEnabled(it)
                if (it && servers.isEmpty()) add()
            },
        )
        if (enabled) {
            servers.forEach { server ->
                PreferenceItem(
                    title = server.label,
                    value = when {
                        server.endpoint.isBlank() -> "未填写地址"
                        server.enabled -> "已启用"
                        else -> "已停用"
                    },
                    showChevron = true, onClick = { editing = server.id },
                )
            }
            if (servers.size < McpServer.MAX) PreferenceItem(title = "添加服务", icon = { Icon(Icons.Default.Add, null) }, onClick = ::add)
        }
    }

    // 收起的动画里服务可能已经删了，照最后的样子画完
    val shown = remember { arrayOfNulls<McpServer>(1) }
    if (current != null) shown[0] = current
    RoundSheet(
        show = current != null, title = "MCP 服务", halfFirst = false,
        // 什么都没填的不留
        onDismissRequest = { if (current != null && current.isBlank) remove(current) else editing = null },
    ) {
        shown[0]?.let { server ->
            // 收起途中又点开另一个服务时，测试状态不能带过去
            key(server.id) {
                McpServerEditor(
                    server = server,
                    onChange = { next, now -> onServers(servers.map { if (it.id == next.id) next else it }, now) },
                    onDelete = { if (server.isBlank) remove(server) else deleting = server },
                    test = test,
                )
            }
        }
    }
    deleting?.let { server ->
        RoundDialog(show = true, title = "删除「${server.label}」？", summary = "地址和令牌会一并删除，删除后无法恢复。", onDismissRequest = { deleting = null }) {
            DialogButtons("删除", {
                deleting = null
                remove(server)
            }, cancel = "取消", onCancel = { deleting = null }, danger = true)
        }
    }
}

private val McpServer.isBlank: Boolean get() = name.isBlank() && endpoint.isBlank() && token.isBlank()

@Composable
private fun McpServerEditor(
    server: McpServer,
    onChange: (McpServer, now: Boolean) -> Unit,
    onDelete: () -> Unit,
    test: suspend (McpServer) -> String,
) {
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    fun edit(next: McpServer) { status = null; onChange(next, false) }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        val field = Modifier.fillMaxWidth()
        TextField(value = server.name, onValueChange = { edit(server.copy(name = it.take(20))) }, label = "名称（可选）", singleLine = true, modifier = field)
        TextField(value = server.endpoint, onValueChange = { edit(server.copy(endpoint = it)) }, label = "服务地址（https://…/mcp）", singleLine = true, modifier = field)
        TextField(value = server.token, onValueChange = { edit(server.copy(token = it)) }, label = "Bearer 令牌（可选）",
            visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = field)
        AppOptionGroup {
            SwitchPreference(title = "启用这个服务", checked = server.enabled, onCheckedChange = { onChange(server.copy(enabled = it), true) })
        }
        status?.let { Text(it, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("删除", onDelete, Modifier.weight(1f), danger = true, tonal = true)
            PillButton(
                "测试连接", {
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
                },
                Modifier.weight(1f), enabled = server.endpoint.isNotBlank(),
                phase = if (testing) ButtonPhase.Busy else ButtonPhase.Idle, busyText = "正在连接…",
            )
        }
    }
}
