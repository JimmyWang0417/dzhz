package com.xjtu.toolbox.archive

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.settings.SettingsStore.Companion.KEY_BOTTOM_BAR
import com.xjtu.toolbox.settings.SettingsStore.Companion.KEY_DEFAULT_TAB
import com.xjtu.toolbox.settings.SettingsStore.Companion.KEY_PINNED_QUICK_ROUTES
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Keep the bar and startup choice consistent, including edits made while the preview is open. */
internal class TabImport private constructor(
    private val bar: String?,
    private val start: String?,
    val changes: Map<String, String>,
    val labels: List<String>,
) {
    fun unchanged(store: ProcessSnapshotStore): Boolean =
        store.getString(KEY_BOTTOM_BAR) == bar && store.getString(KEY_DEFAULT_TAB) == start &&
            changes.keys.none(store::contains)

    companion object {
        fun preview(
            record: Map<String, StoreValue>,
            raw: JsonObject,
            store: ProcessSnapshotStore,
            account: AccountType,
            rules: BottomBarRules,
        ): TabImport? {
            fun missing(key: String): String? {
                if (store.contains(key)) return null
                val value = (record[key] as? StoreValue.S)?.v ?: return null
                return value.takeIf { it.isNotBlank() && it.length <= 256 &&
                    (raw[key] as? JsonObject)?.get("v") == JsonPrimitive(it) }
            }

            val bar = store.getString(KEY_BOTTOM_BAR)
            val start = store.getString(KEY_DEFAULT_TAB)
            val changes = linkedMapOf<String, String>()
            val labels = mutableListOf<String>()
            val allowed = BottomBarTabs.candidates(account, rules).map { it.route }
            missing(KEY_BOTTOM_BAR)?.let { candidate ->
                val middle = BottomBarTabs.middleOf(candidate, account, rules)
                // Do not silently replace a missing, repeated or unavailable route with a default.
                val valid = BottomBarTabs.encode(middle) == candidate && allowed.containsAll(middle)
                val ids = BottomBarTabs.barIds(candidate, account, rules)
                if (valid && (start == null || BottomBarTabs.resolveDefaultTab(start, ids) != null)) {
                    val strings = SettingsStrings.current
                    changes[KEY_BOTTOM_BAR] = candidate
                    labels += strings.tabImportBottomBar(ids.joinToString(strings.archiveListSeparator, transform = BottomBarTabs::labelOf))
                }
            }
            val effective = BottomBarTabs.barIds(changes[KEY_BOTTOM_BAR] ?: bar, account, rules)
                .filter { id ->
                    id == SettingsStore.TAB_HOME || id == SettingsStore.TAB_PROFILE ||
                        (rules.agentTab && id == SettingsStore.TAB_PIDAI) ||
                        allowed.any { BottomBarTabs.tabId(it) == id }
                }
            missing(KEY_DEFAULT_TAB)?.let { candidate ->
                val id = BottomBarTabs.resolveDefaultTab(candidate, effective) ?: return@let
                changes[KEY_DEFAULT_TAB] = id
                labels += SettingsStrings.current.tabImportDefaultTab(BottomBarTabs.labelOf(id))
            }
            // User-edited shortcuts use the full visible catalog, unlike frequency-based suggestions.
            missing(KEY_PINNED_QUICK_ROUTES)?.let { rawPins ->
                val keys = rawPins.split('\n')
                if (keys.size > SettingsStore.MAX_PINNED_QUICK_ROUTES || keys.distinct().size != keys.size) return@let
                val catalog = AppServices.homeFor(account).filter { rules.allows(it.route) }
                val labelsInOrder = keys.map { id ->
                    catalog.singleOrNull { it.route.id == id }?.title ?: return@let
                }
                val strings = SettingsStrings.current
                changes[KEY_PINNED_QUICK_ROUTES] = rawPins
                labels += strings.tabImportPinnedRoutes(labelsInOrder.joinToString(strings.archiveListSeparator))
            }
            return if (changes.isEmpty()) null else TabImport(bar, start, changes, labels)
        }
    }
}
