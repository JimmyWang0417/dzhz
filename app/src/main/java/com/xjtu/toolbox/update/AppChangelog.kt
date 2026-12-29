package com.xjtu.toolbox.update

import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.settings.ChangelogSource

/**
 * 全应用更新日志的读取入口。
 *
 * 唯一数据源为 `shared/model/src/commonMain/resources/content/changelog.json`，三处展示均派生自它：
 *   1) 启动时本地 What's New 弹窗（堆叠展示自上次已见之后的全部新版本）
 *   2) 设置页 → 关于 → 更新日志（倒序列出全部历史）
 *   3) CI 工作流（`.github/scripts/release_notes.py`）解析同一份 JSON，将当前版本条目渲染为 markdown 注入 GitHub Release 与更新清单的说明
 *
 * ⚠️ 发版前必须为新 versionName 在 `changelog.json` 最前面追加条目；启动期会校验。
 */
data class VersionChangelog(
    val items: List<Pair<String, String>>,
    /**
     * 发版时**仍然存在**的问题，每条写成一句用户看得懂的话
     * （「入馆后可能仍显示『取消预约』」）。
     *
     * 不是 issue 号：这个列表原样渲染在 What's New 弹窗的「已知问题」下面，
     * 填 `"39"` 用户看到的就是一个光秃秃的「39」。也不要把这个版本**修好**的
     * issue 写进来——那是 [items] 的事。
     */
    val issues: List<String> = emptyList()
)

object AppChangelog {

    private const val CHANGELOG_RESOURCE = "content/changelog.json"

    /**
     * 倒序排列：第一个元素是最新版本。
     * 数据来自 `shared/model/src/commonMain/resources/content/changelog.json`，新增版本只在最前面追加即可。
     */
    val ENTRIES: List<Pair<String, VersionChangelog>> = loadEntries()

    private fun loadEntries(): List<Pair<String, VersionChangelog>> {
        val stream = AppChangelog::class.java.classLoader?.getResourceAsStream(CHANGELOG_RESOURCE)
            ?: throw IllegalStateException("安装包里没有 $CHANGELOG_RESOURCE（期望来自 shared/model/src/commonMain/resources/$CHANGELOG_RESOURCE）") // l10n-ignore
        val raw = stream.use { it.readBytes().decodeToString() }
        return ChangelogSource.parseVersions(raw).map { entry ->
            entry.version to VersionChangelog(items = entry.items, issues = entry.issues)
        }
    }

    /** 当前版本对应的 changelog（找不到时返回 null）。 */
    val current: VersionChangelog?
        get() = ENTRIES.firstOrNull { it.first == core(BuildConfig.VERSION_NAME) }?.second

    /** 上次看过 [lastSeen] 之后、到当前版本为止的新条目（最新在前）。 */
    fun since(lastSeen: String?): List<Pair<String, VersionChangelog>> =
        since(lastSeen, BuildConfig.VERSION_NAME, ENTRIES)

    /**
     * `(lastSeen, current]` 区间内的条目，按完整版本号比较。开发版不单独写条目，它的那一条往往要到发正式版才写全，
     * 所以 `5.2.0-beta.N` 算在 `5.2.0` 之前：升到 beta 不弹，等升到正式版再弹完整的一条。
     * [lastSeen] 为 null（全新安装）只给当前那一条。
     */
    internal fun since(
        lastSeen: String?,
        current: String,
        entries: List<Pair<String, VersionChangelog>>,
    ): List<Pair<String, VersionChangelog>> {
        if (lastSeen == null) return entries.filter { it.first == core(current) }
        return entries.filter { (ver, _) ->
            BulletinRules.compareVersions(ver, current) <= 0 && BulletinRules.compareVersions(ver, lastSeen) > 0
        }
    }

    private fun core(version: String) = version.substringBefore('-')

    /** 启动校验：当前 versionName 必须有条目（预览版匹配核心版本号）。 */
    init {
        require(current != null) {
            "⚠️ 版本 ${BuildConfig.VERSION_NAME} 没有对应的更新日志！请在 shared/model/src/commonMain/resources/content/changelog.json 顶部追加条目。" // l10n-ignore
        }
    }
}
