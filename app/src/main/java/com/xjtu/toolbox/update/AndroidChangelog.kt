package com.xjtu.toolbox.update

import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.bulletin.BulletinRules

/** 当前应用版本与启动提示沿用 Android BuildConfig。 */
object AppChangelog {
    val ENTRIES: List<Pair<String, VersionChangelog>> = ReleaseHistory.ENTRIES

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
            "⚠️ 版本 ${BuildConfig.VERSION_NAME} 没有对应的更新日志！请在 ReleaseHistory.ENTRIES 顶部追加条目。"
        }
    }
}
