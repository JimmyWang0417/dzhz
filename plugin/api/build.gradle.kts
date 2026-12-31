import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

// :plugin:api —— 插件作者编译时依赖的唯一宿主 API。刻意保持"Java ABI 干净"：
// 只有 Android 框架类型，没有 suspend / 默认参数 / Kotlin 集合以外的类型，
// 这样 R8 改名宿主时插件仍能按原类名找到这些接口（见 app/proguard-rules.pro 与 docs/plugins.md）。
// PluginUi.kt 原文件留在本模块供外部插件模板直链抓取，但由 :shared:model 统一编译并经 api() 暴露，
// 避免 :app / :core 出现重复的 UiNode 类定义。
plugins {
    alias(libs.plugins.android.library)
}

@CacheableTask
abstract class CopyPluginApiSourcesTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val src = sourceDir.get().asFile
        src.walkTopDown()
            .filter { it.isFile }
            .forEach { file ->
                val rel = file.relativeTo(src).invariantSeparatorsPath
                if (rel == "com/xjtu/toolbox/plugin/api/PluginUi.kt") return@forEach
                val dest = out.resolve(rel)
                dest.parentFile.mkdirs()
                file.copyTo(dest, overwrite = true)
            }
    }
}

val syncPluginApiSources = tasks.register<CopyPluginApiSourcesTask>("syncPluginApiSources") {
    sourceDir.set(layout.projectDirectory.dir("src/main/java"))
    outputDir.set(layout.buildDirectory.dir("generated/pluginApi/kotlin"))
}

android {
    namespace = "com.xjtu.toolbox.plugin.api"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 31
        consumerProguardFiles("consumer-rules.pro")
    }
    sourceSets {
        named("main") {
            java.setSrcDirs(emptyList<String>())
            kotlin.setSrcDirs(emptyList<String>())
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

extensions.configure<LibraryAndroidComponentsExtension> {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(
            syncPluginApiSources,
            CopyPluginApiSourcesTask::outputDir,
        )
    }
}

dependencies {
    api(project(":shared:model"))
}
