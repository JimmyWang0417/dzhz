package com.xjtu.toolbox.shortcuts

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.demo.isAvailableInDemo
import com.xjtu.toolbox.settings.SettingsStore

internal object LauncherShortcuts {
    private const val PREFS = "launcher_shortcuts"
    private const val SELECTED = "selected_routes"
    private const val ICON_STYLE = "icon_style"

    /** 图标或入口 Intent 变了就加一：已有的动态/固定快捷方式下次同步时跟着换。 */
    private const val ICON_STYLE_VERSION = 2
    private const val MIUI_OP_INSTALL_SHORTCUT = 10017
    private val defaults = listOf("payment_code", "agent", "schedule", "campus_card")

    /** 演示只列演示可用的入口，已选另存一份，不动真实账号的选择。 */
    private val demo get() = com.xjtu.toolbox.dev.DemoOptions.isActive()
    private val selectedKey get() = if (demo) "${SELECTED}_demo" else SELECTED

    fun candidates(): List<AppService> {
        val agentEnabled = SettingsStore().agentEnabled
        return AppServices.homeFor(AccountContext.activeAccountType)
            .filter { !demo || it.route.isAvailableInDemo() }
            .filter { agentEnabled || it.route != AppRoute.Agent }
    }

    fun limit(context: Context): Int = minOf(4, context.getSystemService(ShortcutManager::class.java).maxShortcutCountPerActivity)

    private fun savedSelection(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(selectedKey, null)?.split(',') ?: defaults

    fun selected(context: Context): List<String> {
        val allowed = candidates().mapTo(mutableSetOf()) { it.route.id }
        return savedSelection(context).filter { it in allowed }.distinct().take(limit(context))
    }

    fun save(context: Context, ids: List<String>) {
        val selection = ids.toMutableList()
        val agentId = AppRoute.Agent.id
        if (!SettingsStore().agentEnabled && agentId !in selection) {
            val savedIndex = savedSelection(context).indexOf(agentId)
            if (savedIndex >= 0) selection.add(savedIndex.coerceAtMost(selection.size), agentId)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(selectedKey, selection.joinToString(",")).apply()
    }

    fun sync(context: Context): Boolean {
        AccountContext.restoreIfNeeded()
        val manager = context.getSystemService(ShortcutManager::class.java)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val iconsCurrent = prefs.getInt(ICON_STYLE, 0) == ICON_STYLE_VERSION
        val wanted = selected(context).mapNotNull { id -> candidates().firstOrNull { it.route.id == id } }
        val wantedPairs = wanted.map { shortcutId(it.route) to it.title }
        val dynamicCurrent = manager.dynamicShortcuts.sortedBy { it.rank }.map { it.id to it.shortLabel?.toString() } == wantedPairs
        val pinnedToUpdate = manager.pinnedShortcuts.mapNotNull { shortcut ->
            val service = candidates().firstOrNull { shortcutId(it.route) == shortcut.id } ?: return@mapNotNull null
            if (!iconsCurrent || shortcut.shortLabel?.toString() != service.title) info(context, service).build() else null
        }
        if (iconsCurrent && dynamicCurrent && pinnedToUpdate.isEmpty()) return true
        val updated = if (!iconsCurrent || !dynamicCurrent) {
            manager.setDynamicShortcuts(wanted.mapIndexed { rank, service -> info(context, service).setRank(rank).build() })
        } else true
        if (pinnedToUpdate.isNotEmpty()) manager.updateShortcuts(pinnedToUpdate)
        if (!iconsCurrent && updated) prefs.edit().putInt(ICON_STYLE, ICON_STYLE_VERSION).apply()
        return updated
    }

    enum class PinResult { Requested, NeedPermission, Unsupported }

    fun pin(context: Context, service: AppService): PinResult {
        if (pinPermissionDenied(context)) return PinResult.NeedPermission
        val manager = context.getSystemService(ShortcutManager::class.java)
        val requested = manager.isRequestPinShortcutSupported && manager.requestPinShortcut(info(context, service).build(), null)
        return if (requested) PinResult.Requested else PinResult.Unsupported
    }

    /**
     * MIUI / HyperOS 的「桌面快捷方式」权限（私有 op 10017）被拒时，`requestPinShortcut` 照样返回 true
     * 但桌面上什么都不会出现，只能主动查。其他系统或查询失败都按未拒绝处理。
     */
    fun pinPermissionDenied(context: Context): Boolean {
        if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) return false
        return runCatching {
            val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
            val mode = check.invoke(context.getSystemService(AppOpsManager::class.java), MIUI_OP_INSTALL_SHORTCUT, Process.myUid(), context.packageName)
            mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED
        }.getOrDefault(false)
    }

    /** 打开这个 App 的权限页：MIUI 直达权限编辑页，打不开就退回系统的应用详情。 */
    fun openPermissionSettings(context: Context) {
        val miui = Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", context.packageName)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        runCatching { context.startActivity(miui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .recoverCatching { context.startActivity(details.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun shortcutId(route: AppRoute) = "route-${route.id}"

    private fun info(context: Context, service: AppService): ShortcutInfo.Builder =
        ShortcutInfo.Builder(context, shortcutId(service.route))
            .setShortLabel(service.title).setLongLabel(service.title)
            .setIcon(shortcutIcon(context, HomeIcons.of(service.route)))
            .setIntent(
                Intent(Intent.ACTION_VIEW)
                    .setClassName(context, MainActivity.INTERNAL_LAUNCH_ALIAS)
                    .putExtra(MainActivity.EXTRA_LAUNCH_ROUTE, service.route.id),
            )
}
