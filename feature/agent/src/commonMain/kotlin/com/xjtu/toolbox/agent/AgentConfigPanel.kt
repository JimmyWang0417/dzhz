@file:OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package com.xjtu.toolbox.agent

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.xjtu.toolbox.ui.sensitive
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ui.components.Switch
import top.yukonga.miuix.kmp.basic.*
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

@Composable
internal fun ConfigPanel(
    config: AgentConfig,
    /** 端装配（拉模型列表是 `:data` 的一次真取数，见 [AgentHost.fetchModels]）。 */
    host: AgentHost,
    /** 「形象选择」那一块（形状 + 颜色）：[PidaiAppearancePanel]。 */
    appearanceSection: (@Composable () -> Unit)? = null,
    /** API Key 那一行。 */
    apiKeySection: (@Composable () -> Unit)? = null,
    /** 「记住的偏好」那一块。 */
    memorySection: (@Composable () -> Unit)? = null,
    onSave: (AgentConfig) -> Unit,
    modifier: Modifier = Modifier,
    /** 玻璃顶栏的高度，放进列表的顶部留白。 */
    listTopPadding: Dp = 0.dp,
    /** 悬浮底栏的高度，放进列表的底部留白。 */
    listBottomPadding: Dp = 0.dp,
) {
    var provider by remember { mutableStateOf(config.provider) }
    var apiKey by remember { mutableStateOf(config.apiKey) }
    var model by remember { mutableStateOf(config.model) }
    var baseUrl by remember { mutableStateOf(config.baseUrl) }
    var persona by remember { mutableStateOf(config.persona) }
    var assistantName by remember { mutableStateOf(config.assistantName) }
    var searchEngine by remember { mutableStateOf(config.searchEngine) }
    var searchApiKey by remember { mutableStateOf(config.searchApiKey) }
    var thinkingEnabled by remember { mutableStateOf(config.thinkingEnabled) }
    var reasoningEffort by remember { mutableStateOf(config.reasoningEffort) }
    var showReasoning by remember { mutableStateOf(config.showReasoning) }
    var mcpEnabled by remember { mutableStateOf(config.mcpEnabled) }
    var mcpEndpoint by remember { mutableStateOf(config.mcpEndpoint) }
    var mcpToken by remember { mutableStateOf(config.mcpToken) }
    var apiFormat by remember { mutableStateOf(config.apiFormat) }
    var offlineVoice by remember { mutableStateOf(config.offlineVoice) }
    var offlineOcr by remember { mutableStateOf(config.offlineOcr) }
    var voiceInputEnabled by remember { mutableStateOf(config.voiceInputEnabled) }
    var mcpTesting by remember { mutableStateOf(false) }
    var mcpStatus by remember { mutableStateOf<String?>(null) }
    val uiPrefs = remember { keyValueStore("agent_config_ui") }
    var relayWarningDismissed by remember { mutableStateOf(uiPrefs.getBoolean("relay_warning_dismissed", false)) }

    // 把面板上的当前值拼成一份配置交出去（写盘由宿主做）
    // Disposal may flush a pending edit after the active account has changed.
    val currentOwner = remember { host.captureConfigOwner() }
    fun writeConfig() {
        val edit = AgentConfig(
            provider = provider,
            apiKey = apiKey.trim(),
            model = model.trim(),
            baseUrl = baseUrl.trim(),
            assistantName = sanitizeAgentTitle(assistantName),
            searchEngine = searchEngine,
            searchApiKey = searchApiKey.trim(),
            thinkingEnabled = thinkingEnabled,
            reasoningEffort = reasoningEffort,
            showReasoning = showReasoning,
            mcpEnabled = mcpEnabled,
            mcpEndpoint = mcpEndpoint.trim(),
            mcpToken = mcpToken.trim(),
            apiFormat = apiFormat,
            persona = persona.trim(),
            voiceInputEnabled = voiceInputEnabled,
            offlineVoice = offlineVoice,
            offlineOcr = offlineOcr,
        )
        host.savePanelConfig(edit, currentOwner)?.let(onSave)
    }

    // 防抖保存 + 离开时补存：刚改完名字 / 粘完 API Key 就按返回，没写的那次在离开组合时补上。
    // 补存不能靠「挂着的 job 还 isActive 吗」判断（作用域先于 onDispose 被取消），见 [rememberDebouncedSave]。
    val saver = com.xjtu.toolbox.ui.components.rememberDebouncedSave(500L) { writeConfig() }

    /** 立即保存（下拉、开关、键盘「完成」）。 */
    fun saveNow() = saver.now()

    // 模型一键拉取
    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var modelRequest by remember { mutableStateOf(0L) }
    fun invalidateModels() {
        modelRequest++
        availableModels = emptyList()
        fetchingModels = false
        fetchError = null
    }
    fun changeEndpoint() {
        invalidateModels()
        // The built-in key field belongs to the previous destination. A custom key
        // section manages its own credentials and is not modified here.
        if (apiKeySection == null && apiKey.isNotEmpty()) {
            apiKey = ""
            fetchError = "服务地址已更改，请重新填写对应的 API Key"
        }
    }
    val scope = rememberCoroutineScope()
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current

    /** 文本框按键连续触发时只写最后一次（500ms 防抖），避免每键一次 SharedPreferences 写。 */
    fun scheduleSave() = saver.schedule()

    val providerItems = AgentConfig.PROVIDERS.map { AgentConfig.providerLabel(it) }
    val providerIndex = AgentConfig.PROVIDERS.indexOf(provider).coerceAtLeast(0)
    val searchEngineItems = AgentConfig.SEARCH_ENGINES.map { AgentConfig.searchEngineLabel(it) }
    val searchEngineIndex = AgentConfig.SEARCH_ENGINES.indexOf(searchEngine).coerceAtLeast(0)

    LazyColumn(
        modifier = modifier.overScrollVertical(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + listTopPadding, bottom = 12.dp + listBottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 服务商 + 助手名字/API Key/模型 + 思考参数：都是"怎么接到哪个模型、这个模型
        // 怎么想问题"这一件事，原来拆成三张卡片，合并成一张放最前面，改起来不用来回滚动。
        item {
            Card(colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.xjtu.toolbox.ui.components.AppDropdownPreference(
                        title = "服务商",
                        summary = AgentConfig.providerLabel(provider),
                        items = providerItems,
                        selectedIndex = providerIndex,
                        onSelectedIndexChange = {
                            val next = AgentConfig.PROVIDERS[it]
                            if (next != provider) {
                                provider = next
                                // 接口格式回到新服务商的默认：DeepSeek 选过的 Chat 带到 OpenAI，就不是它的默认 Responses 了
                                apiFormat = ""
                                changeEndpoint()
                            }
                            saveNow()
                        }
                    )
                    TextField(
                        value = assistantName,
                        onValueChange = {
                            assistantName = sanitizeAgentTitle(it, "")
                            scheduleSave()
                        },
                        label = "助手名字（默认 小岱，新对话生效）",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveNow() })
                    )
                    if (host.accountId == com.xjtu.toolbox.account.DEMO_ACCOUNT_ID) {
                        TextField(
                            value = persona,
                            onValueChange = { persona = it.take(4000); scheduleSave() },
                            label = "角色提示词（新对话生效）",
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 6,
                        )
                    }
                    // API Key 那一行：默认 = 下面这个可输入的框（Android / 桌面逐字不变）。
                    // 浏览器那一端拿不到 key（它存在运行 serve 的那台机器上）⇒ 宿主交一格
                    // 「只读徽标 + 一句指路」把整行换掉。
                    if (apiKeySection != null) apiKeySection() else TextField(
                        value = apiKey,
                        onValueChange = {
                            if (apiKey != it) invalidateModels()
                            apiKey = it
                            scheduleSave()
                        },
                        label = "API Key *",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().sensitive(),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { saveNow() })
                    )
                    // 贴在 Key 框下面的一行小字，填了 Key 就收起：整宽按钮夹在两个输入框中间像第三个表单项
                    if (provider == AgentConfig.PROVIDER_DEEPSEEK && apiKey.isBlank() && apiKeySection == null) {
                        Row(
                            Modifier.padding(start = 12.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "还没有 Key？",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            Text(
                                "去 DeepSeek 开放平台创建",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.clickable { uriHandler.openUri(AgentConfig.DEEPSEEK_KEYS_URL) },
                            )
                        }
                    }
                    TextField(
                        value = model,
                        onValueChange = {
                            model = it
                            scheduleSave()
                        },
                        label = "模型（留空使用默认）",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveNow() }),
                        // 输入框右端的「拉取模型列表」：拉到以后下面出现选择器
                        trailingIcon = {
                            if (fetchingModels) {
                                top.yukonga.miuix.kmp.basic.CircularProgressIndicator(
                                    size = 20.dp,
                                    modifier = Modifier.padding(end = 12.dp),
                                )
                            } else {
                                // 看框里此刻的 Key：刚粘进来还没存盘也能拉
                                val canFetch = apiKey.isNotBlank() || config.keyConfigured
                                IconButton(
                                    enabled = canFetch,
                                    onClick = {
                                        fetchError = null
                                        fetchingModels = true
                                        val request = ++modelRequest
                                        val probe = AgentConfig(provider = provider, apiKey = apiKey.trim(),
                                            model = model.trim(), baseUrl = baseUrl.trim())
                                        scope.launch {
                                            try {
                                                if (!currentOwner() || request != modelRequest) return@launch
                                                val models = host.fetchModels(probe)
                                                if (request == modelRequest && currentOwner()) availableModels = models
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                if (request == modelRequest && currentOwner()) {
                                                    fetchError = e.message ?: "拉取失败"
                                                    availableModels = emptyList()
                                                }
                                            } finally {
                                                if (request == modelRequest) fetchingModels = false
                                            }
                                        }
                                    },
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "拉取模型列表",
                                        tint = if (canFetch) MiuixTheme.colorScheme.primary
                                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        },
                    )
                    fetchError?.let {
                        Text(it, style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                    if (availableModels.isNotEmpty()) {
                        // 选中项必须和输入框一致：以前框里空着（用默认）或填了列表外的模型时，
                        // 选中项被硬定成第 0 个——看着选中了第一个、框里却是空的，点它还没反应。
                        // 现在第一项是「默认」对应空框；手填的列表外模型单独列一项。
                        val trimmed = model.trim()
                        val defaultModel = AgentConfig(provider = provider).effectiveModel
                        val extra = trimmed.takeIf { it.isNotEmpty() && it !in availableModels }
                        val options: List<String> = listOf("") + listOfNotNull(extra) + availableModels
                        val selIdx = options.indexOf(trimmed).coerceAtLeast(0)
                        com.xjtu.toolbox.ui.components.AppDropdownPreference(
                            title = "选择模型",
                            summary = trimmed.ifBlank { "默认（$defaultModel）" },
                            items = options.map { it.ifBlank { "默认（$defaultModel）" } },
                            selectedIndex = selIdx,
                            onSelectedIndexChange = {
                                model = options[it]
                                saveNow()
                            }
                        )
                    }
                    run {
                        // 接口格式：OpenAI 默认 Responses，中转大多只有 Chat Completions（#427）；
                        // DeepSeek 默认 Anthropic 兼容线（#790），可切回 Chat Completions
                        val formats = AgentConfig.apiFormatsFor(provider)
                        val effectiveFormat = AgentConfig(provider = provider, apiFormat = apiFormat).effectiveApiFormat
                        val defaultFormat = AgentConfig(provider = provider).effectiveApiFormat
                        fun formatLabel(f: String) = AgentConfig.apiFormatLabel(f)
                        val formatIdx = formats.indexOf(effectiveFormat).coerceAtLeast(0)
                        com.xjtu.toolbox.ui.components.AppDropdownPreference(
                            title = "接口格式",
                            summary = formatLabel(effectiveFormat),
                            items = formats.map { formatLabel(it) },
                            selectedIndex = formatIdx,
                            onSelectedIndexChange = {
                                // 选回默认就存空串：以后默认再变，跟着走
                                apiFormat = formats[it].takeIf { f -> f != defaultFormat }.orEmpty()
                                saveNow()
                            }
                        )
                    }
                    if (provider == AgentConfig.PROVIDER_CUSTOM) {
                        TextField(
                            value = baseUrl,
                            onValueChange = {
                                if (baseUrl.trim().trimEnd('/') != it.trim().trimEnd('/')) changeEndpoint()
                                baseUrl = it
                                scheduleSave()
                            },
                            label = "Base URL（含 /v1）",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { saveNow() })
                        )

                        Text(
                            "填写 OpenAI 兼容中转地址；Claude 可通过 OpenRouter 等兼容服务接入。",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                        if (!relayWarningDismissed) {
                            Text(
                                "建议使用官方 API；第三方中转能看到你的对话，风险自负。",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.error
                            )
                            Text(
                                "不再提示",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    relayWarningDismissed = true
                                    uiPrefs.putBoolean("relay_warning_dismissed", true)
                                }
                            )
                        }
                    }
                    if (provider == AgentConfig.PROVIDER_DEEPSEEK) {
                        Text("思考", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("思考模式", style = MiuixTheme.textStyles.body1)
                                Text(
                                    "提升复杂查询和多步工具调用的准确性",
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }
                            Switch(
                                checked = thinkingEnabled,
                                onCheckedChange = {
                                    thinkingEnabled = it
                                    saveNow()
                                }
                            )
                        }
                        if (thinkingEnabled) {
                            val efforts = AgentConfig.REASONING_EFFORTS
                            com.xjtu.toolbox.ui.components.AppDropdownPreference(
                                title = "思考强度",
                                summary = when (reasoningEffort) {
                                    AgentConfig.REASONING_AUTO -> "自动（由服务端按模型默认档）"
                                    else -> AgentConfig.reasoningEffortLabel(reasoningEffort)
                                },
                                // 选项文案从 efforts 现推，别再手写一份平行列表——
                                // 两边靠下标对齐，档位一多就会错位成"选高得到最大"。
                                items = efforts.map { AgentConfig.reasoningEffortLabel(it) },
                                selectedIndex = efforts.indexOf(reasoningEffort).coerceAtLeast(0),
                                onSelectedIndexChange = {
                                    reasoningEffort = efforts[it]
                                    saveNow()
                                }
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("显示思考过程", style = MiuixTheme.textStyles.body1)
                                    Text(
                                        "在回答上方以折叠栏展示",
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    )
                                }
                                Switch(
                                    checked = showReasoning,
                                    onCheckedChange = {
                                        showReasoning = it
                                        saveNow()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        // 聊天之外用 DeepSeek 的几件事（联网搜索、扫描件识别、语音识别）放在一张卡上，共用下面那一把 Key。
        // 各自有开关、互不牵连：关掉搜索不会顺带关掉语音，反过来也一样
        item {
            val supportsVoice = AgentCapability.VOICE_INPUT in host.honored
            val searchOn = searchEngine != AgentConfig.SEARCH_OFF
            val localOcr = host.supportsOfflineOcr && offlineOcr
            val cloudOcrOn = if (host.supportsOfflineOcr) !offlineOcr else searchOn
            val localVoice = host.supportsOfflineSpeech && offlineVoice
            val voiceOn = supportsVoice && voiceInputEnabled && !localVoice
            // 聊天不走 DeepSeek 时要单独一把 Key。框一直在：哪怕两样都关了，也得让人能把填过的 Key 清掉
            val ownKey = provider != AgentConfig.PROVIDER_DEEPSEEK
            Card(colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)) {
                Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.xjtu.toolbox.ui.components.AppDropdownPreference(
                        title = "联网搜索",
                        summary = AgentConfig.searchEngineLabel(searchEngine),
                        items = searchEngineItems,
                        selectedIndex = searchEngineIndex,
                        onSelectedIndexChange = {
                            searchEngine = AgentConfig.SEARCH_ENGINES[it]
                            saveNow()
                        }
                    )
                    if (host.supportsOfflineOcr) {
                        com.xjtu.toolbox.ui.components.AppDropdownPreference(
                            title = "扫描件识别方式",
                            summary = if (localOcr) "本机离线识别，无需密钥" else "将扫描页或老式 doc/ppt 发送给 DeepSeek，需要 API Key",
                            items = listOf("本机离线识别", "DeepSeek 云端识别"),
                            selectedIndex = if (localOcr) 0 else 1,
                            onSelectedIndexChange = { offlineOcr = it == 0; saveNow() },
                        )
                    }
                    if (supportsVoice) {
                        com.xjtu.toolbox.ui.components.SwitchPreference(
                            title = "语音输入",
                            summary = if (localVoice) "录音只在本机识别，结果先填入草稿" else "按住小岱或点麦克风说话，由 DeepSeek 识别成文字",
                            checked = voiceInputEnabled,
                            onCheckedChange = { voiceInputEnabled = it; saveNow() },
                        )
                        if (host.supportsOfflineSpeech && voiceInputEnabled) {
                            com.xjtu.toolbox.ui.components.AppDropdownPreference(
                                title = "语音识别方式",
                                summary = if (localVoice) "本机离线识别，无需密钥" else "将录音发送给 DeepSeek，需要 API Key",
                                items = listOf("本机离线识别", "DeepSeek 云端识别"),
                                selectedIndex = if (localVoice) 0 else 1,
                                onSelectedIndexChange = { offlineVoice = it == 0; saveNow() },
                            )
                        }
                    }
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Key 不在这一端（浏览器）时只报状态，跟 API Key 那一行同理
                        if (ownKey && apiKeySection == null) {
                            TextField(
                                value = searchApiKey,
                                onValueChange = {
                                    searchApiKey = it
                                    scheduleSave()
                                },
                                label = "DeepSeek API Key（搜索、识别、语音用）",
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().sensitive(),
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { saveNow() })
                            )
                        }
                        val uses = if (host.supportsOfflineOcr) {
                            listOfNotNull(
                                "联网搜索（每千次 5 元）".takeIf { searchOn },
                                "扫描件识别（每千页 1.5 元）".takeIf { cloudOcrOn },
                                "语音识别".takeIf { voiceOn },
                            ).joinToString("、")
                        } else {
                            listOfNotNull(
                                "联网搜索（每千次 5 元）与扫描件识别（每千页 1.5 元）".takeIf { searchOn },
                                "语音识别".takeIf { voiceOn },
                            ).joinToString("、")
                        }
                        Text(
                            buildString {
                                if (!host.supportsOfflineOcr) {
                                    if (!searchOn) append("不联网搜索、不读网页，也不识别扫描件。")
                                } else {
                                    if (!searchOn) {
                                        append("不联网搜索、不读网页；")
                                        if (localOcr) append("扫描件在本机离线识别。")
                                    } else if (localOcr) {
                                        append("扫描件在本机离线识别。")
                                    }
                                }
                                when {
                                    uses.isEmpty() -> append(
                                        if (ownKey && searchApiKey.isNotBlank()) "现在用不到 DeepSeek Key，填着的可以清空。"
                                        else "现在用不到 DeepSeek Key。"
                                    )
                                    ownKey && apiKeySection != null -> append(
                                        "${uses}用的 DeepSeek Key${if (config.searchKeyConfigured) "已配置" else "未配置"}，在运行 serve 的机器上设置。"
                                    )
                                    ownKey -> append("聊天没走 DeepSeek，${uses}用上面这把单独的 DeepSeek Key；留空则都不用。")
                                    else -> append("${uses}和聊天共用 DeepSeek Key。")
                                }
                            },
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }
            }
        }
        if (host.supportsMcp) {
            item {
                Card(colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("MCP 远程工具", style = MiuixTheme.textStyles.title3)
                        Text("支持 Streamable HTTP（可带 Bearer 令牌），每次调用前需你确认。",style = MiuixTheme.textStyles.footnote1)
                        com.xjtu.toolbox.ui.components.SwitchPreference(
                            title = "启用 MCP", checked = mcpEnabled,
                            onCheckedChange = { mcpEnabled = it; saveNow() },
                        )
                        TextField(value = mcpEndpoint, onValueChange = { mcpEndpoint = it; mcpStatus = null; scheduleSave() },
                            label = "服务地址（https://…/mcp）", singleLine = true, modifier = Modifier.fillMaxWidth())
                        TextField(value = mcpToken, onValueChange = { mcpToken = it; mcpStatus = null; scheduleSave() },
                            label = "Bearer 令牌（可选）", visualTransformation = PasswordVisualTransformation(),
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        TextButton(
                            text = if (mcpTesting) "连接中…" else "测试连接",
                            enabled = !mcpTesting && mcpEndpoint.isNotBlank(),
                            colors = com.xjtu.toolbox.ui.components.appTonalTextButtonColors(),
                            onClick = {
                            val snapshot = config.copy(mcpEnabled = true, mcpEndpoint = mcpEndpoint.trim(), mcpToken = mcpToken.trim())
                            mcpTesting = true
                            scope.launch {
                                try {
                                    mcpStatus = host.testMcp(snapshot)
                                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (error: Exception) { mcpStatus = error.message ?: "连接失败" }
                                finally { mcpTesting = false }
                            }
                        })
                        mcpStatus?.let { Text(it, style = MiuixTheme.textStyles.footnote1) }
                    }
                }
            }
        }
        // 形象选择：形状 + 颜色。即时生效、设备级持久化，不参与 AgentConfig 的存取
        //（见 `PidaiAppearanceHost`）。**只有有形象的端才画**：[PidaiAppearancePanel]，
        // 桌面没有形象设置那一档 ⇒ 这里什么都不出（见 [AgentScreen] 的 `appearanceSection`）。
        appearanceSection?.let { section -> item { section() } }
        // 记住的偏好必须**可见可删**：模型往本机写了东西，用户有权知道写了什么。
        // 内置那一份读的是**本端**的 [AgentMemory]；浏览器上模型用的记忆在 serve ⇒ 那一块由宿主整块交进来
        //（见 [memorySection]）。
        item {
            if (memorySection != null) memorySection() else AgentMemorySection(host)
        }
        // 所有配置已改为即时保存，无需底部按钮
    }
}

/** 「记住的偏好」那一块的内置实现：读本端的 [AgentMemory]（落盘在本端数据根目录里）。 */
@Composable
private fun AgentMemorySection(host: AgentHost) {
    val memory = remember(host) { host.memory() }
    var memories by remember { mutableStateOf(memory.all()) }
    if (memories.isNotEmpty()) {
        Card(colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("记住的偏好", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)
                Text(
                    "仅存本机，最多 ${AgentMemory.MAX_ITEMS} 条，新对话起生效。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                memories.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(k, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                            Text(
                                v,
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                        IconButton(
                            modifier = Modifier.size(32.dp), onClick = {
                                memory.forget(k)
                                memories = memory.all()
                            },
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, "删除偏好：$k", modifier = Modifier.size(18.dp),
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                    }
                }
                var confirmingClear by remember { mutableStateOf(false) }
                if (confirmingClear) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "清空全部记忆？",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        com.xjtu.toolbox.ui.components.TextLink(
                            text = "取消",
                            onClick = { confirmingClear = false },
                        )
                        com.xjtu.toolbox.ui.components.TextLink(
                            text = "确认清空",
                            onClick = {
                                memory.clear()
                                memories = memory.all()
                                confirmingClear = false
                            },
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                } else {
                    com.xjtu.toolbox.ui.components.TextLink(
                        text = "全部清空",
                        onClick = { confirmingClear = true },
                        color = MiuixTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

internal fun AgentHost.captureConfigOwner(): () -> Boolean {
    val owner = accountId
    val current = captureSession()
    return { owner == accountId && current() }
}
