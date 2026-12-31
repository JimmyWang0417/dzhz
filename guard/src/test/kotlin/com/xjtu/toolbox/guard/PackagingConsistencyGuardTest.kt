package com.xjtu.toolbox.guard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 分写在几个模块里、必须相同的打包参数。各模块的测试只在自己改动时跑，只改其中一处时谁都看不到，所以放在这里。
 */
class PackagingConsistencyGuardTest {
    private val appBuild = "app/build.gradle.kts"
    private val desktopBuild = "desktop/build.gradle.kts"

    private val desktopVersion by lazy { onlyValue(desktopBuild, """(?m)^\s*val\s+desktopPackageVersion\s*=\s*"([^"]*)""") }

    /** 只改一处的话，同一次发版里 App 是 5.2.0、Windows 安装包却叫 5.1.1（出过一次）。 */
    @Test
    fun `桌面包和 App 的版本号相同`() {
        // 锚在 `versionName =` 上，buildTypes 里的 versionNameSuffix 不会串进来
        val appVersion = onlyValue(appBuild, """(?m)^\s*versionName\s*=\s*"([^"]*)""")
        assertEquals(appVersion, desktopVersion, "$desktopBuild 的 desktopPackageVersion 要和 $appBuild 的 versionName 一起改")
    }

    @Test
    fun `桌面包的版本号是 jpackage 收的 x y z 形状`() {
        assertTrue(Regex("""\d+\.\d+\.\d+""").matches(desktopVersion), "desktopPackageVersion = \"$desktopVersion\"")
    }

    /** macOS 的数据目录以包标识命名，发版后不能变。 */
    @Test
    fun `macOS 数据目录名和安装包的 bundleID 相同`() {
        val dirs = "shared/model/src/jvmMain/kotlin/com/xjtu/toolbox/platform/AppDirs.jvm.kt"
        assertEquals(
            onlyValue(dirs, """MAC_BUNDLE_ID\s*=\s*"([^"]*)"""),
            onlyValue(desktopBuild, """(?m)^\s*bundleID\s*=\s*"([^"]*)"""),
            "$desktopBuild 的 bundleID 与 $dirs 的 MAC_BUNDLE_ID 不一致",
        )
    }

    /** [path] 里 [pattern] 唯一一处匹配到的值；一处没有或有多处都算失败，不猜是哪一处。 */
    private fun onlyValue(path: String, pattern: String): String {
        val values = Regex(pattern).findAll(Repo.read(path)).map { it.groupValues[1] }.toList()
        assertEquals(1, values.size, "$path 里应当只有一处 $pattern，实际：$values")
        return values.single()
    }
}
