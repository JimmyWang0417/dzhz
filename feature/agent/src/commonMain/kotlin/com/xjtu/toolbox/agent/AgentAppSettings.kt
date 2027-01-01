package com.xjtu.toolbox.agent

import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.profile.CallNameMode
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.l10n.AppLanguage
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.settings.SettingsDestination
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.skin.AppSkins
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** 本机暴露给小岱的设置。名称、可选值、读写与确认策略从同一个声明生成。 */
sealed interface AgentSetting {
    val key: String
    val label: String
    val searchTerms: String get() = label

    class Edit(
        override val key: String,
        override val label: String,
        val values: () -> List<String>,
        val read: () -> String,
        val restorePath: String? = null,
        val normalize: (String) -> String = { it.trim().lowercase() },
        val consequence: (String) -> String? = { null },
        val confirmationTitle: (String) -> String? = { null },
        override val searchTerms: String = label,
        /** 除了 [values] 里的档位，还能填什么；null 是只认档位。 */
        val freeText: ((String) -> String?)? = null,
        val write: suspend (String) -> Unit,
    ) : AgentSetting {
        fun accepted(raw: String): String? {
            val value = normalize(raw)
            return values().firstOrNull { it.equals(value, ignoreCase = true) } ?: freeText?.invoke(raw)
        }

        /** 给模型看的可选值。 */
        val options: String get() = values().joinToString("/") + if (freeText == null) "" else "，或直接写内容"
    }

    class Page(
        override val key: String,
        override val label: String,
        override val searchTerms: String = label,
        val open: () -> Boolean,
    ) : AgentSetting
}

fun agentBooleanSetting(
    key: String,
    label: String,
    read: () -> Boolean,
    restorePath: String? = null,
    consequence: (Boolean) -> String? = { null },
    confirmationTitle: (Boolean) -> String? = { null },
    searchTerms: String = label,
    write: suspend (Boolean) -> Unit,
): AgentSetting.Edit = AgentSetting.Edit(
    key, label, { listOf("true", "false") }, { read().toString() }, restorePath,
    normalize = { agentParseBoolSetting(it)?.toString().orEmpty() },
    consequence = { consequence(it.toBoolean()) },
    confirmationTitle = { confirmationTitle(it.toBoolean()) },
    searchTerms = searchTerms,
    write = { write(it.toBoolean()) },
)

class AgentAppSettings(
    private val store: SettingsStore,
    accountType: AccountType,
    private val appearanceChanged: () -> Unit = {},
    networkChanged: (suspend () -> Unit)? = null,
    private val tabIds: () -> List<String> = { BottomBarTabs.barIds(store.bottomBar, accountType) },
    extras: List<AgentSetting> = emptyList(),
    darkModeChanged: (String) -> Unit = { store.darkMode = it },
    proactiveChanged: () -> Unit = {},
    showQuickActions: Boolean = true,
    hideAmounts: Boolean = true,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    /** 称呼和常用校区记在哪个账号下。 */
    account: () -> String? = { AccountContext.activeAccountId },
) {
    private fun tabs() = tabIds().filter { store.agentEnabled || it != SettingsStore.TAB_PIDAI }

    private val entries = buildList {
        add(AgentSetting.Edit("dark_mode", "深色模式", { listOf("system", "light", "dark") }, { store.darkMode }) {
            darkModeChanged(it)
            appearanceChanged()
        })
        add(agentBooleanSetting("dynamic_color", "跟随系统取色", { store.dynamicColor }) {
            store.dynamicColor = it
            appearanceChanged()
        })
        if (showQuickActions) add(agentBooleanSetting("show_quick_actions", "首页常用功能", { store.showQuickActions }) {
            store.showQuickActions = it
            appearanceChanged()
        })
        add(AgentSetting.Edit("default_tab", "启动页（下次冷启动生效）", ::tabs, {
            BottomBarTabs.defaultTab(store.defaultTab, tabs())
        }) { store.defaultTab = it })
        add(AgentSetting.Edit("theme", "主题", { listOf("default") + AppSkins.all.map { it.id } }, {
            AppSkins.current?.id ?: "default"
        }, normalize = { raw ->
            val value = raw.trim()
            AppSkins.all.firstOrNull { it.name == value }?.id ?: if (value == "默认") "default" else value
        }) {
            AppSkins.applyPreference(AppSkins.find(it), store)
            appearanceChanged()
        })
        add(AgentSetting.Edit("language", "界面语言", { AppLanguage.entries.map { it.storageKey } }, {
            AppLocale.preference.storageKey
        }, normalize = { raw ->
            when (val value = raw.trim().lowercase()) {
                "中文", "zh", "zh_cn" -> AppLanguage.ZH_CN.storageKey
                "英语", "英文", "english" -> AppLanguage.EN.storageKey
                "跟随系统" -> AppLanguage.SYSTEM.storageKey
                else -> value
            }
        }) { check(AppLocale.setPreference(AppLanguage.fromStorageKey(it))) })
        if (hideAmounts) add(agentBooleanSetting("hide_amounts", "隐藏余额和成绩", { PrivateThings.hidesAmounts }) {
            PrivateThings.hidesAmounts = it
        })
        add(AgentSetting.Edit("call_name", "怎么称呼用户", { listOf("given", "full", "hidden") }, {
            when (val mode = CallNames.mode(account())) {
                CallNameMode.CUSTOM -> CallNames.custom(account()).ifEmpty { CallNameMode.GIVEN.key }
                else -> mode.key
            }
        }, normalize = { raw ->
            when (val value = raw.trim()) {
                "名字", "只叫名字" -> "given"
                "全名" -> "full"
                "不显示", "不称呼" -> "hidden"
                else -> value
            }
        }, freeText = { raw -> CallNames.clean(raw).takeIf { it.isNotEmpty() && it.length == raw.trim().length } },
            searchTerms = "怎么称呼我、叫我什么",
        ) { value ->
            val mode = CallNameMode.entries.firstOrNull { it.key == value && it != CallNameMode.CUSTOM }
            if (mode != null) CallNames.set(account(), mode) else CallNames.setCustom(account(), value)
        })
        add(AgentSetting.Edit("usual_campus", "常用校区", { listOf("auto") + UsualCampus.all }, {
            UsualCampus.chosen(account()) ?: "auto"
        }, normalize = { raw -> if (raw.trim() in setOf("auto", "自动")) "auto" else UsualCampus.named(raw) ?: raw.trim() },
            searchTerms = "常用校区、搬到哪个校区",
        ) { UsualCampus.choose(account(), it.takeIf { campus -> campus != "auto" }) })
        add(agentBooleanSetting("agent_enabled", "启用小岱", { store.agentEnabled }, AgentStrings.current.settingPidaiPath,
            consequence = { enabled -> if (enabled) null else AgentStrings.current.settingDisablePidaiEffect },
            confirmationTitle = { enabled -> if (enabled) null else AgentStrings.current.settingDisablePidaiTitle },
            searchTerms = "关闭小岱、停用小岱、关掉自己",
        ) { enabled ->
            store.agentEnabled = enabled
            if (!enabled) currentCoroutineContext()[AgentCallSink]?.finishTurn = AgentStrings.current.settingPidaiDisabled
        })
        add(AgentSetting.Edit("pidai_reminders", "小岱主动提醒", { listOf("off", "low", "standard") }, {
            ProactiveRules.loadProactiveLevel()
            ProactiveRules.proactiveLevel.name.lowercase()
        }, restorePath = AgentStrings.current.settingPidaiRemindersPath, normalize = { raw ->
            when (val value = raw.trim().lowercase()) {
                "关", "关闭", "false" -> "off"
                "少" -> "low"
                "标准", "开启", "true" -> "standard"
                else -> value
            }
        }) {
            ProactiveRules.setProactiveLevel(ProactiveLevel.valueOf(it.uppercase()))
            proactiveChanged()
        })
        if (networkChanged != null) add(AgentSetting.Edit("network_mode", "网络模式", {
            listOf(SettingsStore.NETWORK_AUTO, SettingsStore.NETWORK_DIRECT, SettingsStore.NETWORK_VPN)
        }, { store.networkMode }, restorePath = AgentStrings.current.settingNetworkPath, normalize = { raw ->
            when (val value = raw.trim().lowercase()) {
                "自动", "自动检测" -> SettingsStore.NETWORK_AUTO
                "直连", "强制直连" -> SettingsStore.NETWORK_DIRECT
                "webvpn", "强制 webvpn" -> SettingsStore.NETWORK_VPN
                else -> value
            }
        }) {
            store.networkMode = it
            networkChanged()
        })
        addAll(extras)
    }.associateBy { it.key }

    val keys: List<String> get() = entries.keys.toList()

    val definition: JsonObject get() = agentTool(
        "app_setting",
        "本机设置。不给 key 列出设置和档位；给 key 可查看该项。给普通设置的 key 和 value 直接修改并返回结果；" +
            "影响后续使用的设置会先让用户确认；仅打开页面的设置不读写值，只跳转。" +
            entries.values.joinToString("、", prefix = "包含：") { it.searchTerms },
        agentParams(
            "key" to agentEnumProp(entries.values.joinToString("；") { entry ->
                when (entry) {
                    is AgentSetting.Edit -> "${entry.key}（${entry.label}，${if (entry.restorePath == null) "直接修改" else "需确认"}）"
                    is AgentSetting.Page -> "${entry.key}（${entry.label}，仅打开）"
                }
            }, *keys.toTypedArray()),
            "value" to agentStrProp("目标值。只打开页面的设置不需要 value。"),
        ),
    )

    fun approval(args: JsonObject, context: ToolCallContext): ToolApproval? {
        val entry = entries[args.argStr("key")?.trim()] as? AgentSetting.Edit ?: return null
        val value = args.argStr("value")?.let(entry::accepted) ?: return null
        if (entry.restorePath == null && !context.tainted) return null
        val strings = AgentStrings.current
        return ToolApproval(
            entry.confirmationTitle(value) ?: strings.approveSettingTitle,
            listOfNotNull(
                entry.consequence(value) ?: strings.approveSettingDetail(entry.label, valueLabel(value)),
                entry.restorePath?.let(strings::settingRestorePath),
            ).joinToString("\n"),
            ToolApproval.Kind.SETTING,
        )
    }

    suspend fun query(args: JsonObject): String = withContext(dispatcher) {
        val key = args.argStr("key")?.trim().orEmpty()
        if (key.isEmpty()) return@withContext read()
        val entry = entries[key] ?: return@withContext ToolReply.badValue("key", keys.joinToString("/"))
        when (entry) {
            is AgentSetting.Page -> if (entry.open()) {
                "已打开${entry.label}。"
            } else {
                ToolReply.failed("open_page", "page_not_opened")
            }
            is AgentSetting.Edit -> {
                val raw = args.argStr("value") ?: return@withContext describe(entry)
                val value = entry.accepted(raw) ?: return@withContext ToolReply.badValue(key, entry.options)
                val sink = currentCoroutineContext()[AgentCallSink]
                if (entry.restorePath != null && sink?.userApproved != true) {
                    return@withContext ToolReply.failed("app_setting", "needs_user_approval")
                }
                com.xjtu.toolbox.auth.checkSessionGuard()
                try {
                    entry.write(value)
                } catch (error: IllegalArgumentException) {
                    return@withContext ToolReply.failed(key, error.message)
                }
                sink?.finishTurn ?: AgentStrings.current.settingChanged(entry.label, valueLabel(value))
            }
        }
    }

    private fun valueLabel(value: String): String = when (value) {
        "true" -> AgentStrings.current.settingOn
        "false" -> AgentStrings.current.settingOff
        else -> value
    }

    fun read(): String = entries.values.joinToString("\n", prefix = "当前应用设置：\n") { describe(it) }

    private fun describe(entry: AgentSetting): String = when (entry) {
        is AgentSetting.Edit -> "• ${entry.key}（${entry.label}）：${entry.read()}　可选 ${entry.options}" +
            if (entry.restorePath == null) "（直接修改）" else "（需确认）"
        is AgentSetting.Page -> "• ${entry.key}（${entry.label}）：仅打开页面"
    }
}

fun agentLocalSettingsPages(): List<AgentSetting.Page> = listOf(
    AgentSetting.Page("account", "账号管理", "退出登录、账号管理") { AgentNavigator.open(AppRoute.Accounts) },
    AgentSetting.Page("model_key", "模型与工具", "模型 Key、API Key、模型与工具") { AgentNavigator.openSettings(SettingsDestination.AGENT_MODEL) },
    AgentSetting.Page("archive", "数据与隐私", "导入存档、导出存档、数据与隐私") { AgentNavigator.openSettings(SettingsDestination.DATA_PRIVACY) },
)

fun agentReminderSettings(
    kinds: List<ReminderKind>,
    read: (ReminderKind) -> Boolean,
    write: suspend (ReminderKind, Boolean) -> Unit,
): List<AgentSetting.Edit> = kinds.map { kind ->
    agentBooleanSetting("reminder_${kind.key}", kind.title, { read(kind) }, AgentStrings.current.settingRemindersPath) {
        write(kind, it)
    }
}
