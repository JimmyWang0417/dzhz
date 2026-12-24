import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `toolbox.kmp.mobile-jvm` —— android + jvm + iOS 目标（不含 wasmJs），
 * 供 `:shared:data` 等需要兼容移动端原生网络栈、且无需浏览器变体的模块使用。
 */
class KmpMobileJvmConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = target.configureKmpLibrary(wasm = false, ios = true)
}
