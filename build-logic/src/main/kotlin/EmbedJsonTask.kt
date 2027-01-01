import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * 把几份 UTF-8 JSON 按文件名合成一个对象，写成 Kotlin 常量：各端直接能用，不读文件，也不等 Web 资源下载。
 * 文件名去掉扩展名就是字段名。
 */
@CacheableTask
abstract class EmbedJsonTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val constantName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun embed() {
        val data = sources.files.sortedBy { it.name }.joinToString(",\n", prefix = "{", postfix = "}") { file ->
            require(file.nameWithoutExtension.matches(Regex("[a-zA-Z]+"))) { file.name }
            "\"${file.nameWithoutExtension}\":${file.readText()}"
        }
        val text = data.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("$", "\\$").replace("\r", "\\r").replace("\n", "\\n")
        // 改过常量名时旧文件还在，两份会重名
        val dir = outputDir.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        dir.resolve("${constantName.get()}.kt")
            .writeText("package ${packageName.get()}\n\ninternal const val ${constantName.get()} = \"$text\"\n")
    }
}
