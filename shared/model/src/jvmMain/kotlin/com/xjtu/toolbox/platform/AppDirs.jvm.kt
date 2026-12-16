package com.xjtu.toolbox.platform

import java.io.File

/**
 * 桌面端与 `:server` 的数据根、缓存根的**默认**位置（测试与多实例的改指不在这里，见 [keyValueStoreRoot] / `dataRoot()`）。
 *
 * - macOS 按系统规范放进 `~/Library`：数据在 `Application Support/<bundle id>`，缓存在 `Caches/<bundle id>`
 *   （Time Machine 不备份 Caches，系统空间紧张时可以清它）。目录名用 bundle id，与 `.app` 的 `CFBundleIdentifier` 一致。
 * - 其余平台（Linux、Windows）沿用 XDG 风格：`~/.local/share/xjtu-dzhz`、`$XDG_CACHE_HOME/xjtu-dzhz` 或 `~/.cache/xjtu-dzhz`。
 *   Windows 已有用户的数据就在这里，不能挪。
 *
 * ⚠️ 两种位置一经发版都不能改：改了已装用户的凭据、设置、会话全部「消失」。
 */
object JvmAppDirs {

    /** Linux / Windows 上的目录名。 */
    const val NAME = "xjtu-dzhz"

    /** macOS 上的目录名：与 `desktop/build.gradle.kts` 里的 `bundleID` 相同。 */
    const val MAC_BUNDLE_ID = "com.xjtu.toolbox"

    fun dataRoot(
        osName: String = System.getProperty("os.name").orEmpty(),
        home: String = System.getProperty("user.home") ?: "/tmp",
    ): File = if (isMac(osName)) {
        File(home, "Library/Application Support/$MAC_BUNDLE_ID")
    } else {
        File(home, ".local/share/$NAME")
    }

    fun cacheRoot(
        osName: String = System.getProperty("os.name").orEmpty(),
        home: String = System.getProperty("user.home") ?: "/tmp",
        xdgCacheHome: String? = System.getenv("XDG_CACHE_HOME"),
    ): File = when {
        isMac(osName) -> File(home, "Library/Caches/$MAC_BUNDLE_ID")
        !xdgCacheHome.isNullOrBlank() -> File(xdgCacheHome, NAME)
        else -> File(home, ".cache/$NAME")
    }

    private fun isMac(osName: String) = osName.startsWith("Mac", ignoreCase = true)
}
