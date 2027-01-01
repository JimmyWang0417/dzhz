import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension

/**
 * 模块级 L10n 配置扩展：
 * ```kotlin
 * toolboxL10n {
 *     packageName.set("com.xjtu.toolbox.attendance.l10n")
 *     objectName.set("AttendanceStrings")
 * }
 * ```
 */
abstract class ToolboxL10nExtension {
    abstract val packageName: Property<String>
    abstract val objectName: Property<String>
    abstract val l10nDir: DirectoryProperty
}

/**
 * `toolbox.kmp.l10n` —— 从分模块扁平 JSON（`l10n/zh-CN.json`、`en.json`）增量生成强类型 Kotlin 字符串表。
 *
 * - 零外部依赖，纯 Kotlin 实现，兼容 Crowdin / Weblate 标准扁平 JSON 与轻量 ICU 复数语法。
 * - `en.json` 缺失 key 自动回退到 `zh-CN.json`，不阻塞日常开发与众包滞后。
 * - 同时注册 `checkL10nCompleteness` 校验任务，检查缺词、多余 key 与占位符一致性。
 */
class L10nConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val ext = target.extensions.create("toolboxL10n", ToolboxL10nExtension::class.java)

        val defaultSegment = target.name.replace('-', '_').lowercase()
        val defaultPascal = target.name
            .split('-', '_')
            .filter { it.isNotEmpty() }
            .joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }

        ext.packageName.convention("com.xjtu.toolbox.$defaultSegment.l10n")
        ext.objectName.convention("${defaultPascal}Strings")

        val isKmp = target.extensions.findByType(KotlinMultiplatformExtension::class.java) != null
        val defaultSrcDir = when {
            isKmp -> target.layout.projectDirectory.dir("src/commonMain/l10n")
            target.layout.projectDirectory.dir("src/wasmJsMain/l10n").asFile.exists() ->
                target.layout.projectDirectory.dir("src/wasmJsMain/l10n")
            else -> target.layout.projectDirectory.dir("src/main/l10n")
        }
        ext.l10nDir.convention(defaultSrcDir)

        val outDir = target.layout.buildDirectory.dir("generated/l10n/kotlin")

        val generateTask = target.tasks.register("generateL10n", GenerateL10nTask::class.java) {
            group = "l10n"
            description = "Generate strongly-typed Kotlin string tables from l10n JSON files."
            l10nDir.set(ext.l10nDir)
            packageName.set(ext.packageName)
            objectName.set(ext.objectName)
            outputDir.set(outDir)
        }

        target.tasks.register("checkL10nCompleteness", CheckL10nCompletenessTask::class.java) {
            group = "verification"
            description = "Check en.json coverage and placeholder parity against zh-CN.json."
            l10nDir.set(ext.l10nDir)
            modulePath.set(target.path)
        }

        // 将生成目录挂进对应的 Kotlin sourceSet，Gradle 自动建立任务依赖
        val kmp = target.extensions.findByType(KotlinMultiplatformExtension::class.java)
        if (kmp != null) {
            val hasCommonKt = target.layout.projectDirectory.dir("src/commonMain/kotlin").asFile.exists()
            val targetSet = if (hasCommonKt || kmp.sourceSets.findByName("wasmJsMain") == null) {
                "commonMain"
            } else {
                "wasmJsMain"
            }
            kmp.sourceSets.getByName(targetSet).kotlin.srcDir(generateTask.flatMap { it.outputDir })
        } else {
            val kotlinExt = target.extensions.findByType(KotlinProjectExtension::class.java)
            kotlinExt?.sourceSets?.findByName("main")?.kotlin?.srcDir(generateTask.flatMap { it.outputDir })
            target.pluginManager.withPlugin("com.android.application") {
                val androidComponents = target.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
                androidComponents.onVariants { variant ->
                    variant.sources.kotlin?.addGeneratedSourceDirectory(generateTask, GenerateL10nTask::outputDir)
                }
            }
        }
    }
}
