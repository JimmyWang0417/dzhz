package com.xjtu.toolbox.web

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.AgentSessionPersistence
import com.xjtu.toolbox.agent.LocalAgentPanel
import com.xjtu.toolbox.agent.PidaiHero
import com.xjtu.toolbox.agent.PokeWhisper
import com.xjtu.toolbox.agent.agentToolLabel
import com.xjtu.toolbox.agent.agentWelcomePlainHero
import com.xjtu.toolbox.shell.ShellPidaiSettings
import com.xjtu.toolbox.web.l10n.WebStrings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.LocalContainerTopInset
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 对话的会话和宿主：整页和小岱踩出来的卡片用同一份，卡片收起时正在生成的回答不断。 */
internal class WebAgent(val session: WebAgentSession, val host: WebAgentHost)

@Composable
internal fun rememberWebAgent(client: HttpClient, demo: Boolean, identity: Int): WebAgent {
    val scope = rememberCoroutineScope()
    val agent = remember(client, demo, identity) {
        val session = WebAgentSession(client, scope, demo)
        WebAgent(session, WebAgentHost(session, scope, demo))
    }
    DisposableEffect(agent) { onDispose { agent.session.dispose() } }
    return agent
}

/** 小岱（`AppRoute.Agent`）在浏览器上的那一屏；也画在小岱踩出来的卡片里（[LocalAgentPanel]）。 */
@Composable
internal fun WebAgentScreen(
    agent: WebAgent,
    onNavigate: (WebTarget) -> Unit,
    bottomPadding: Dp = 0.dp,
    demo: Boolean = false,
) {
    val session = agent.session
    val host = agent.host
    val panel = LocalAgentPanel.current
    val strings = WebStrings.current
    var reloadNonce by remember { mutableStateOf(0) }
    LaunchedEffect(session, reloadNonce) { host.reload() }

    // 读到 serve 上的配置（GET /api/agent/config）之前不画屏：否则默认值会被写回 serve 覆盖掉真实配置。
    if (host.config == null) {
        // 卡片只剩一条输入栏那么高，放不下出错的说明
        if (panel != null && host.configError != null) LaunchedEffect(panel) { panel.expand(false) }
        WebUnavailableScreen(title = strings.agentScreenTitle, why = host.configError ?: strings.agentScreenLoading) {
            if (host.configError != null) {
                PillButton(
                    text = strings.agentScreenRetry,
                    onClick = { reloadNonce++ },
                    primary = true,
                )
            }
        }
        return
    }

    // 顶栏那三样由屏反向送上来（见文件头第 3 条）；标题 / 按钮的本体都是屏给的 composable。
    var title by remember { mutableStateOf(strings.agentScreenTitle) }
    var navIcon by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    var actions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }

    Column(Modifier.fillMaxSize()) {
        // 卡片只剩输入栏时不要标题行
        if (panel?.collapsed != true) Row(
            modifier = Modifier.fillMaxWidth().padding(top = LocalContainerTopInset.current).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            navIcon?.invoke()
            Text(
                title,
                color = DzhzTheme.colors.ink,
                fontSize = TextSizes.Title,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            actions?.invoke(this)
        }
        // 「这一份部署能做什么」——**按 toolAllowlist 现生成**（白名单与页面说明同源，见 agentToolNote）
        if (panel == null) WebGapNote(agentToolNote(host.toolAllowlist))
        Box(Modifier.weight(1f)) {
            AgentScreen(
                host = host,
                session = session,
                extraBottomPadding = bottomPadding,
                // 跳转建议给的是 `AppRoute.id`（`:core` 的同一份表算出来的）；本端按路由转回 shell。
                onNavigate = { route -> onNavigate(WebTarget.App(route)) },
                onTitleChange = { title = it },
                onActionsChange = { actions = it },
                onNavIconChange = { navIcon = it },
                // 卡片上已经站着一只，首屏不再画
                hero = { t, facts, now -> if (panel != null) agentWelcomePlainHero(t, facts, now) else PidaiHero(t, facts, now) },
                pokeWhisper = { if (panel == null) PokeWhisper(it) },
                // 系统提示由 serve 拼，这一端改角色口吻不会生效
                appearanceSection = if (demo) null else ({ ShellPidaiSettings(persona = false) }),
                apiKeySection = if (demo && host.canEditKey) null else ({ WebAgentKeySection(host) }),
                memorySection = { WebAgentMemorySection(session) },
            )
        }
    }
}

internal const val SAVED_KEY_MASK = "********"

/** 浏览器这一端的宿主面（与 `DesktopAgentHost` 同形）。 */
internal class WebAgentHost(
    private val session: WebAgentSession,
    private val scope: CoroutineScope,
    private val demo: Boolean = false,
) : AgentHost {

    /** `GET /api/agent/config` 读到的那一份（`null` = 还没读到 ⇒ 屏还不画，见 [WebAgentScreen]）。 */
    var config by mutableStateOf<AgentConfig?>(null)
        private set

    /** 这一份部署**真给模型**的工具名（页面说明那一段的真源，与 serve 的工具表同一份定义）。 */
    var toolAllowlist by mutableStateOf<List<String>>(emptyList())
        private set

    /** 本端收不收 `apiKey`：serve 报 `canEditKey`；这一端不画输入框、也不发那一格。 */
    var canEditKey by mutableStateOf(true)
        private set

    /** 读 / 写配置失败时那句中文短句。 */
    var configError by mutableStateOf<String?>(null)
        private set

    /** 读（或重读）serve 上的配置：屏进来时一次、写完配置再一次（保存后不丢 `keyConfigured`）。 */
    suspend fun reload() {
        session.configView()
            .onSuccess { view ->
                config = view.config
                toolAllowlist = view.toolAllowlist
                canEditKey = view.canEditKey
                configError = null
            }
            .onFailure { configError = it.message }
    }

    override val accountId: String get() = if (demo) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else ""

    /** 演示可在面板里改两把 Key：已存过就填占位（serve 不回 Key），清空即删除。 */
    override fun loadConfig(): AgentConfig =
        (config ?: AgentConfig()).let {
            if (!demo) it
            else it.copy(
                apiKey = if (it.keyConfigured) SAVED_KEY_MASK else it.apiKey,
                searchApiKey = if (it.searchKeyConfigured) SAVED_KEY_MASK else it.searchApiKey,
            )
        }

    /** 存配置（面板的「即改即存」）。 */
    override fun saveConfig(config: AgentConfig) {
        scope.launch {
            session.saveConfig(config)
                .onSuccess { reload() }
                .onFailure { configError = it.message }
        }
    }

    /** 拉模型列表（`POST /api/agent/models`）：失败抛，面板那一格显示 `e.message`（与 Android 同一条路）。 */
    override suspend fun fetchModels(config: AgentConfig): List<String> = session.models(config)

    /** 会话落在 serve：本端不落盘。 */
    override fun sessions(): AgentSessionPersistence = AgentSessionPersistence.None

    /**
     * 「先填一下模型」那张卡的副标题：**Key 不在这一端**——它存在运行 serve 的那台机器上。
     * 「配好就能聊」在浏览器里会把话说到一半（这一边没有输入框，用户也无从判断该去哪填）⇒ 说全。
     */
    override val configHint: String
        get() = WebStrings.current.agentScreenConfigHint

    /**
     * 「改上一条」：这一端改得动**页面上**那一轮（输入框回填 + 重发是一个真的动作），但 serve 那一侧
     * 没有「替换上一轮」的入口（会话在服务端、契约里只有追加）⇒ 下一轮请求里上一轮仍然在，别让那三个字
     * 暗示它被换掉了。
     */
    override val editLastLabel: String
        get() = WebStrings.current.agentScreenEditLastLabel
}

/** API Key 那一行（`ConfigPanel` 的 `apiKeySection`）：只读徽标 + 一句指路。 */
@Composable
private fun WebAgentKeySection(host: WebAgentHost) {
    val cs = DzhzTheme.colors
    val strings = WebStrings.current
    val configured = host.config?.keyConfigured == true
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(strings.agentScreenApiKeyLabel, style = DzhzTheme.type.body)
        Text(
            if (configured) strings.agentScreenApiKeyConfigured else strings.agentScreenApiKeyUnconfigured,
            style = DzhzTheme.type.note,
            color = if (configured) cs.accent else cs.danger,
        )
        Text(
            strings.agentScreenApiKeyNote,
            style = DzhzTheme.type.note,
            color = cs.muted,
        )
        host.configError?.let {
            Text(
                strings.agentScreenConfigSaveFailed(it),
                style = DzhzTheme.type.note,
                color = cs.danger,
            )
        }
    }
}

/** 「记住的偏好」那一块（`ConfigPanel` 的 `memorySection`） */
@Composable
private fun WebAgentMemorySection(session: WebAgentSession) {
    val cs = DzhzTheme.colors
    val strings = WebStrings.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(session) {
        session.memory()
            .onSuccess { items = it }
            .onFailure { note = it.message }
    }
    val memories = items ?: return
    if (memories.isEmpty()) return

    SolidCard(Modifier.fillMaxWidth().padding(16.dp), padding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.agentScreenMemoryTitle, style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
            Text(
                strings.agentScreenMemoryNote(AgentMemory.MAX_ITEMS),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            memories.forEach { (key, value) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(key, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                        Text(value, style = DzhzTheme.type.note, color = cs.muted)
                    }
                    io.github.dzhz.ui.controls.TextLink(
                        text = strings.agentScreenMemoryDelete,
                        color = cs.danger,
                        onClick = {
                            scope.launch {
                                session.forgetMemory(key)
                                    .onSuccess { items = memories.filterNot { it.first == key } }
                                    .onFailure { note = it.message }
                            }
                        },
                    )
                }
            }
            io.github.dzhz.ui.controls.TextLink(
                text = strings.agentScreenMemoryClearAll,
                color = cs.danger,
                onClick = {
                    scope.launch {
                        session.clearMemory()
                            .onSuccess { items = emptyList() }
                            .onFailure { note = it.message }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            note?.let {
                Text(it, style = DzhzTheme.type.note, color = cs.danger)
            }
        }
    }
}

// 记忆条数上限用 `:feature:agent` 的 `AgentMemory.MAX_ITEMS`（serve 侧落盘的那一份说了算）—— 本文件不另写一个数

/** 「这一份部署的小岱能做什么」——页面说明与白名单同源。 */
internal fun agentToolNote(allowlist: List<String>): String = buildString {
    val strings = WebStrings.current
    val sep = strings.agentScreenListSeparator
    append(strings.agentScreenToolNoteBase)
    if (allowlist.isEmpty()) append(strings.agentScreenToolNoteChatOnly)
    else append(strings.agentScreenToolNoteAvailable(allowlist.joinToString(sep) { agentToolLine(it) }))
    append(strings.agentScreenToolNoteUnavailable(AGENT_CLOSED_TOOL_GROUPS.joinToString(sep) { it.title }))
    append(strings.agentScreenToolNoteFooter)
}

/** 一行工具：名字 + `:core` 那份文案表里的话（`agentToolLabel`）。 */
internal fun agentToolLine(name: String): String {
    val label = agentToolLabel(name)
    return if (label == "调用工具 $name…") WebStrings.current.agentScreenUnknownTool(name) else label.trimEnd('…') // l10n-ignore
}

/** 「为什么不开」的一组工具（每条一句话理由）。 */
internal class AgentClosedToolGroup(val title: String, val why: String, val names: List<String>)

/** 白名单之外的那几档，按「为什么不开」分组。 */
internal val AGENT_CLOSED_TOOL_GROUPS: List<AgentClosedToolGroup>
    get() {
        val strings = WebStrings.current
        return listOf(
            AgentClosedToolGroup(
                title = strings.agentToolGroupAlarmTitle,
                why = strings.agentToolGroupAlarmWhy,
                names = listOf("set_alarm", "app_setting", "add_schedule_event"),
            ),
            AgentClosedToolGroup(
                title = strings.agentToolGroupCardTitle,
                why = strings.agentToolGroupCardWhy,
                names = listOf("get_card_info", "get_coupons"),
            ),
            AgentClosedToolGroup(
                title = strings.agentToolGroupAcademicTitle,
                why = strings.agentToolGroupAcademicWhy,
                names = listOf("get_grades", "get_fitness_score", "get_attendance"),
            ),
            AgentClosedToolGroup(
                title = strings.agentToolGroupLibraryTitle,
                why = strings.agentToolGroupLibraryWhy,
                names = listOf("get_library", "list_zyxf", "read_zyxf_file", "get_textbooks", "get_lms", "get_lms_activity"),
            ),
            AgentClosedToolGroup(
                title = strings.agentToolGroupSearchTitle,
                why = strings.agentToolGroupSearchWhy,
                names = listOf("web_search", "web_fetch"),
            ),
            AgentClosedToolGroup(
                title = strings.agentToolGroupCourseNoticeTitle,
                why = strings.agentToolGroupCourseNoticeWhy,
                names = listOf("search_school_courses", "get_notifications"),
            ),
        )
    }
