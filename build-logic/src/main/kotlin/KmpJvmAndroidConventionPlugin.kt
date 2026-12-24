import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `toolbox.kmp.jvm-android` —— 只有 android + jvm 两个目标（okhttp / jsoup 只发 JVM 变体）。
 * 不加 iOS：`:shared:data` 的 commonMain 还直接用 OkHttp、jsoup 与 java.*。
 */
class KmpJvmAndroidConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = target.configureKmpLibrary(wasm = false, ios = false)
}
