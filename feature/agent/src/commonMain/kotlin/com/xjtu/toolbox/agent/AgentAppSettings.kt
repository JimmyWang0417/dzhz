package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.serialization.json.JsonObject

/** Mobile settings supported independently of the platform's package updater. */
class AgentAppSettings(
    private val cs: SettingsStore,
    private val accountType: AccountType,
    private val appearanceChanged: () -> Unit = {},
    private val networkChanged: () -> Unit = {},
) {
    companion object {
        val keys = listOf("dark_mode", "dynamic_color", "nav_bar_style", "show_quick_actions", "default_tab", "network_mode")

        fun dispatch(args: JsonObject, read: () -> String, write: (String, String) -> String): String {
            val key = args.argStr("key").orEmpty()
            val value = args.argStr("value").orEmpty()
            return if (key.isBlank() || value.isBlank()) read() else write(key, value)
        }

        fun approval(args: JsonObject): ToolApproval? {
            val key = args.argStr("key").orEmpty().trim()
            val value = args.argStr("value").orEmpty().trim()
            if (key.isEmpty() || value.isEmpty()) return null
            return ToolApproval("允许小岱修改设置？", "$key 改为 $value", ToolApproval.Kind.PERSISTENT)
        }
    }

    private val tabs get() = BottomBarTabs.barIds(cs.bottomBar, accountType)

    fun read(): String = buildString {
        append("当前应用设置：\n")
        append("• dark_mode（深色模式）：${cs.darkMode}　可选 system/light/dark\n")
        append("• dynamic_color（跟随系统取色）：${cs.dynamicColor}　可选 true/false\n")
        append("• nav_bar_style（界面风格）：${cs.navBarStyle}　可选 floating（玻璃，默认）/classic（经典，不透明、更省电）\n")
        append("• show_quick_actions（首页常用功能）：${cs.showQuickActions}　可选 true/false\n")
        append("• default_tab（启动页）：${BottomBarTabs.defaultTab(cs.defaultTab, tabs)}　可选当前底栏上的格子 ${tabs.joinToString("/")}（底栏组成在 设置 → 外观 → 底栏 里改）\n")
        append("• network_mode（网络模式）：${cs.networkMode}　可选 auto/direct/vpn\n")
        // 账号类型按学校登记的身份自动识别（AccountTypeDetection），不是能改的设置
        append("• 账号类型（只读，按学校登记的身份自动识别）：${accountType.displayName}\n")
    }

    fun query(args: JsonObject): String = dispatch(args, ::read, ::write)

    fun write(key: String, value: String): String {
        return when (key.trim()) {
            "dark_mode" -> {
                val v = value.trim().lowercase()
                if (v !in listOf("system", "light", "dark")) ToolReply.badValue("dark_mode", "system/light/dark")
                else {
                    cs.darkMode = v
                    appearanceChanged()
                    "已将深色模式设为 $v（已即时生效）。"
                }
            }
            "dynamic_color" -> {
                val b = agentParseBoolSetting(value) ?: return ToolReply.badValue("dynamic_color", "true/false")
                cs.dynamicColor = b
                appearanceChanged()
                "已${if (b) "开启" else "关闭"}跟随系统取色（已即时生效）。"
            }
            "nav_bar_style" -> {
                val v = when (value.trim().lowercase()) {
                    "floating", "悬浮", "悬浮胶囊", "玻璃", "液态玻璃" -> SettingsStore.NAV_STYLE_FLOATING
                    "classic", "经典", "经典底栏", "不透明" -> SettingsStore.NAV_STYLE_CLASSIC
                    else -> return ToolReply.badValue("nav_bar_style", "floating/classic")
                }
                cs.navBarStyle = v
                appearanceChanged()
                "已将界面风格设为 $v（已即时生效）。"
            }
            "show_quick_actions" -> {
                val b = agentParseBoolSetting(value) ?: return ToolReply.badValue("show_quick_actions", "true/false")
                cs.showQuickActions = b
                appearanceChanged()
                "已${if (b) "显示" else "隐藏"}首页常用功能（已即时生效）。"
            }
            "default_tab" -> {
                val v = value.trim().uppercase()
                if (v !in tabs) ToolReply.badValue("default_tab", tabs.joinToString("/"))
                else {
                    cs.defaultTab = v
                    "已将启动页设为 $v（下次冷启动生效）。"
                }
            }
            "network_mode" -> {
                val v = when (value.trim().lowercase()) {
                    "auto", "自动", "自动检测" -> SettingsStore.NETWORK_AUTO
                    "direct", "直连", "强制直连" -> SettingsStore.NETWORK_DIRECT
                    "vpn", "webvpn", "强制 webvpn" -> SettingsStore.NETWORK_VPN
                    else -> return ToolReply.badValue("network_mode", "auto/direct/vpn")
                }
                cs.networkMode = v
                networkChanged()
                "已将网络模式设为 $v。"
            }
            else -> ToolReply.badValue("key", keys.joinToString("/"))
        }
    }
}
