import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension
import java.io.File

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

@CacheableTask
abstract class GenerateL10nTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val l10nDir: DirectoryProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val objectName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = l10nDir.get().asFile
        val zhFile = File(dir, "zh-CN.json")
        if (!zhFile.isFile) {
            throw GradleException("Missing base l10n file: ${zhFile.absolutePath}")
        }
        val enFile = File(dir, "en.json")

        val zhMap = L10nJsonParser.parseFlatObject(zhFile.readText(Charsets.UTF_8), zhFile.name)
        val enMap = if (enFile.isFile) {
            L10nJsonParser.parseFlatObject(enFile.readText(Charsets.UTF_8), enFile.name)
        } else {
            emptyMap()
        }

        val pkg = packageName.get()
        val objName = objectName.get()
        val tableName = "${objName}Table"

        val entries = zhMap.entries.map { (key, zhTemplate) ->
            val identifier = L10nCodegen.toKotlinIdentifier(key)
            val compiledZh = L10nTbd.compile(zhTemplate)
            val parsedZh = L10nTemplateParser.parse(compiledZh, "zh-CN.json:$key")
            val enTemplate = enMap[key]
            val parsedEn = enTemplate?.let { L10nTemplateParser.parse(L10nTbd.compile(it), "en.json:$key") }
            if (parsedEn != null) {
                val zhParams = parsedZh.params.associate { it.name to it.isInt }
                val enParams = parsedEn.params.associate { it.name to it.isInt }
                if (zhParams != enParams) {
                    throw GradleException(
                        "Placeholder mismatch for key '$key' in ${dir.path}: " +
                            "zh-CN has $zhParams, en has $enParams",
                    )
                }
            }
            val zhTbd = L10nTbd.isTbd(zhTemplate)
            L10nEntry(
                key = key,
                identifier = identifier,
                zh = parsedZh,
                en = parsedEn,
                zhTbd = zhTbd,
                enTbd = enTemplate?.let(L10nTbd::isTbd) ?: zhTbd,
            )
        }

        // 检查转换后的标识符是否冲突
        val seenIds = mutableMapOf<String, String>()
        for (e in entries) {
            val prev = seenIds.put(e.identifier, e.key)
            if (prev != null) {
                throw GradleException("Duplicate Kotlin identifier '${e.identifier}' from keys '$prev' and '${e.key}'")
            }
        }

        val outRoot = outputDir.get().asFile
        outRoot.deleteRecursively()
        val pkgDir = File(outRoot, pkg.replace('.', '/'))
        pkgDir.mkdirs()

        val code = L10nCodegen.renderFile(pkg, objName, tableName, entries)
        File(pkgDir, "$objName.kt").writeText(code, Charsets.UTF_8)
    }
}

abstract class CheckL10nCompletenessTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val l10nDir: DirectoryProperty

    @get:Input
    @get:Optional
    abstract val modulePath: Property<String>

    @TaskAction
    fun check() {
        val dir = l10nDir.get().asFile
        val zhFile = File(dir, "zh-CN.json")
        if (!zhFile.isFile) {
            logger.warn("[l10n] ${modulePath.orNull}: missing zh-CN.json")
            return
        }
        val enFile = File(dir, "en.json")
        val zhMap = L10nJsonParser.parseFlatObject(zhFile.readText(Charsets.UTF_8), zhFile.name)
        val enMap = if (enFile.isFile) {
            L10nJsonParser.parseFlatObject(enFile.readText(Charsets.UTF_8), enFile.name)
        } else {
            emptyMap()
        }

        val missing = zhMap.keys - enMap.keys
        val extra = enMap.keys - zhMap.keys
        val mismatches = mutableListOf<String>()
        for ((key, zhRaw) in zhMap) {
            val enRaw = enMap[key] ?: continue
            val zhParams = L10nTemplateParser.parse(L10nTbd.compile(zhRaw), "zh-CN.json:$key").params.associate { it.name to it.isInt }
            val enParams = L10nTemplateParser.parse(L10nTbd.compile(enRaw), "en.json:$key").params.associate { it.name to it.isInt }
            if (zhParams != enParams) {
                mismatches += "$key (zh=$zhParams, en=$enParams)"
            }
        }

        val zhTbd = zhMap.values.count(L10nTbd::isTbd)
        val enTbd = zhMap.count { (key, zhRaw) -> enMap[key]?.let(L10nTbd::isTbd) ?: L10nTbd.isTbd(zhRaw) }

        val total = zhMap.size
        val translated = total - missing.size
        val pct = if (total == 0) 100 else translated * 100 / total

        logger.lifecycle("[l10n] ${modulePath.orNull}: en coverage $translated/$total ($pct%)")
        if (missing.isNotEmpty()) {
            logger.lifecycle("  missing in en.json (${missing.size}): ${missing.joinToString(", ")}")
        }
        // TBD 只是提示，不拦构建
        logger.lifecycle("[l10n] ${modulePath.orNull}: TBD entries zh-CN=$zhTbd, en=$enTbd")
        if (extra.isNotEmpty()) {
            logger.warn("  stale keys in en.json (${extra.size}): ${extra.joinToString(", ")}")
        }
        if (mismatches.isNotEmpty()) {
            throw GradleException(
                "Placeholder mismatch in ${modulePath.orNull}: ${mismatches.joinToString("; ")}",
            )
        }
    }
}

internal data class L10nParam(val name: String, val isInt: Boolean)

internal sealed interface TemplatePart {
    data class Literal(val text: String) : TemplatePart
    data class Var(val name: String) : TemplatePart
    data class Plural(
        val varName: String,
        val exactZero: List<TemplatePart>?,
        val exactOne: List<TemplatePart>?,
        val one: List<TemplatePart>?,
        val other: List<TemplatePart>,
    ) : TemplatePart
}

internal data class ParsedTemplate(
    val parts: List<TemplatePart>,
    val params: List<L10nParam>,
)

internal data class L10nEntry(
    val key: String,
    val identifier: String,
    val zh: ParsedTemplate,
    val en: ParsedTemplate?,
    /** zh-CN 译文是否含待定译文标记（尾标 `(?)` 或行内 `[?term?]`）。 */
    val zhTbd: Boolean = false,
    /** 英文生效文案（缺失时回退 zh-CN）是否含待定译文标记（尾标 `(?)` 或行内 `[?term?]`）。 */
    val enTbd: Boolean = false,
)

/**
 * 待定译文（TBD）标记，支持两种写法：
 * - 整句尾标：以 `(?)` 结尾（前导空格可有可无），表示整条译文待确认；
 * - 行内片段：`[?term?]`（兼容 Markdown、跨语言与众包平台），仅标记句中局部待定术语。
 *
 * 编译期将每个非空 `[?term?]` 以及整句尾标 `(?)` 编译为不可见起止区间
 * `RANGE_START + term + RANGE_END`（Unicode Cf / Default_Ignorable_Code_Point），
 * 由运行期 `TbdTextDecorator`（`LocalTextDecorator`）渲染为点状基线下划线 + 上标 `?` 徽标；
 * 句中单纯提及 `"(?)"` 的说明文字不会被误计或改写。
 */
internal object L10nTbd {
    const val MARKER = "(?)"
    /** 与 `:shared:model` 中的 `L10nTbdMarkers.START` / `END` 保持一致。 */
    const val RANGE_START = '\u2063'
    const val RANGE_END = '\u2064'
    private val INLINE_REGEX = Regex("\\[\\?(.*?)\\?\\]")

    fun hasInlineTbd(raw: String): Boolean =
        INLINE_REGEX.findAll(raw).any { it.groupValues[1].isNotBlank() }

    fun isTbd(raw: String): Boolean = raw.trimEnd().endsWith(MARKER) || hasInlineTbd(raw)

    fun compile(raw: String): String {
        val hasInline = hasInlineTbd(raw)
        val trimmedEnd = raw.trimEnd()
        val hasTrailing = trimmedEnd.endsWith(MARKER)
        if (hasInline) {
            val base = if (hasTrailing) {
                trimmedEnd.removeSuffix(MARKER).trimEnd()
            } else {
                raw
            }
            return INLINE_REGEX.replace(base) { match ->
                val term = match.groupValues[1]
                if (term.isBlank()) match.value else "$RANGE_START$term$RANGE_END"
            }
        }
        if (hasTrailing) {
            val body = trimmedEnd.removeSuffix(MARKER).trimEnd()
            if (body.isNotEmpty()) {
                return "$RANGE_START$body$RANGE_END"
            }
        }
        return raw
    }
}

/** 轻量零依赖扁平 JSON 对象解析器，忽略 `@` 开头的元数据键。 */
internal object L10nJsonParser {
    fun parseFlatObject(raw: String, sourceName: String): LinkedHashMap<String, String> =
        FlatJsonScanner(raw, sourceName).parseObject()
}

private class FlatJsonScanner(
    private val raw: String,
    private val sourceName: String,
) {
    private var i = 0
    private val n = raw.length

    fun parseObject(): LinkedHashMap<String, String> {
        val result = LinkedHashMap<String, String>()
        skipWs()
        expectChar('{')
        skipWs()
        if (peek() == '}') {
            i++
            skipWs()
            if (i != n) fail("unexpected trailing content")
            return result
        }
        while (true) {
            readEntry(result)
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    skipWs()
                    if (i != n) fail("unexpected trailing content")
                    return result
                }
                else -> fail("expected ',' or '}'")
            }
        }
    }

    private fun readEntry(out: LinkedHashMap<String, String>) {
        skipWs()
        val key = readString()
        skipWs()
        expectChar(':')
        skipWs()
        if (key.startsWith("@") || key == "_meta") {
            skipValue()
        } else {
            val value = readString()
            if (out.containsKey(key)) fail("duplicate key '$key'")
            out[key] = value
        }
    }

    private fun readString(): String {
        expectChar('"')
        val sb = StringBuilder()
        while (i < n) {
            val c = raw[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> sb.append(readEscape())
                else -> sb.append(c)
            }
        }
        fail("unterminated string")
    }

    private fun readEscape(): Char {
        if (i >= n) fail("unterminated escape")
        return when (val esc = raw[i++]) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> readUnicodeEscape()
            else -> fail("unknown escape \\$esc")
        }
    }

    private fun readUnicodeEscape(): Char {
        if (i + 4 > n) fail("short unicode escape")
        val hex = raw.substring(i, i + 4)
        i += 4
        return hex.toInt(16).toChar()
    }

    private fun skipValue() {
        skipWs()
        when (peek()) {
            null -> fail("unexpected EOF")
            '"' -> readString()
            '{' -> skipObject()
            '[' -> skipArray()
            else -> while (i < n && raw[i] !in ",}]\r\n\t ") i++
        }
    }

    private fun skipObject() {
        i++
        skipWs()
        if (peek() == '}') {
            i++
            return
        }
        while (true) {
            skipWs()
            readString()
            skipWs()
            expectChar(':')
            skipValue()
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    return
                }
                else -> fail("expected ',' or '}'")
            }
        }
    }

    private fun skipArray() {
        i++
        skipWs()
        if (peek() == ']') {
            i++
            return
        }
        while (true) {
            skipValue()
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    return
                }
                else -> fail("expected ',' or ']'")
            }
        }
    }

    private fun skipWs() {
        while (i < n && raw[i].isWhitespace()) i++
    }

    private fun peek(): Char? = if (i < n) raw[i] else null

    private fun expectChar(expected: Char) {
        if (peek() != expected) fail("expected '$expected'")
        i++
    }

    private fun fail(msg: String): Nothing =
        throw GradleException("Invalid JSON in $sourceName at offset $i: $msg")
}

/**
 * 解析 `{param}` 与轻量 ICU 复数 `{count, plural, =0 {...} one {# item} other {# items}}`。
 * 转义大括号用 `{{` / `}}`。
 */
internal object L10nTemplateParser {
    private val identRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

    fun parse(template: String, context: String): ParsedTemplate {
        val params = LinkedHashMap<String, Boolean>() // name -> isInt
        val parts = parseSegment(template, 0, template.length, params, pluralVar = null, context = context)
        return ParsedTemplate(parts, params.entries.map { L10nParam(it.key, it.value) })
    }

    private fun parseSegment(
        s: String,
        start: Int,
        end: Int,
        params: LinkedHashMap<String, Boolean>,
        pluralVar: String?,
        context: String,
    ): List<TemplatePart> {
        val out = mutableListOf<TemplatePart>()
        val lit = StringBuilder()

        fun flushLit() {
            if (lit.isNotEmpty()) {
                out.add(TemplatePart.Literal(lit.toString()))
                lit.setLength(0)
            }
        }

        var i = start
        while (i < end) {
            val c = s[i]
            if (c == '#' && pluralVar != null) {
                flushLit()
                out.add(TemplatePart.Var(pluralVar))
                i++
                continue
            }
            if (c == '{') {
                if (i + 1 < end && s[i + 1] == '{') {
                    lit.append('{')
                    i += 2
                    continue
                }
                val close = findMatchingBrace(s, i, end)
                    ?: throw GradleException("Unclosed '{' in $context: $s")
                val inner = s.substring(i + 1, close).trim()
                flushLit()
                if (',' in inner) {
                    out.add(parsePlural(inner, params, context))
                } else {
                    if (!identRegex.matches(inner)) {
                        throw GradleException("Invalid placeholder '{$inner}' in $context")
                    }
                    params.putIfAbsent(inner, false)
                    out.add(TemplatePart.Var(inner))
                }
                i = close + 1
                continue
            }
            if (c == '}' && i + 1 < end && s[i + 1] == '}') {
                lit.append('}')
                i += 2
                continue
            }
            lit.append(c)
            i++
        }
        flushLit()
        return out
    }

    private fun parsePlural(
        inner: String,
        params: LinkedHashMap<String, Boolean>,
        context: String,
    ): TemplatePart.Plural {
        val firstComma = inner.indexOf(',')
        val secondComma = inner.indexOf(',', firstComma + 1)
        if (firstComma < 0 || secondComma < 0) {
            throw GradleException("Invalid ICU plural syntax '{$inner}' in $context")
        }
        val varName = inner.substring(0, firstComma).trim()
        val kind = inner.substring(firstComma + 1, secondComma).trim()
        if (!identRegex.matches(varName) || kind != "plural") {
            throw GradleException("Only 'plural' ICU format is supported, got '{$inner}' in $context")
        }
        params[varName] = true

        val body = inner.substring(secondComma + 1)
        val forms = LinkedHashMap<String, List<TemplatePart>>()
        var i = 0
        val n = body.length
        while (i < n) {
            while (i < n && body[i].isWhitespace()) i++
            if (i >= n) break
            val keyStart = i
            while (i < n && !body[i].isWhitespace() && body[i] != '{') i++
            val formKey = body.substring(keyStart, i).trim()
            while (i < n && body[i].isWhitespace()) i++
            if (i >= n || body[i] != '{') {
                throw GradleException("Expected '{' after plural form '$formKey' in $context")
            }
            val close = findMatchingBrace(body, i, n)
                ?: throw GradleException("Unclosed plural branch '$formKey' in $context")
            forms[formKey] = parseSegment(body, i + 1, close, params, pluralVar = varName, context = context)
            i = close + 1
        }
        val other = forms["other"]
            ?: throw GradleException("ICU plural missing required 'other' branch in $context")
        return TemplatePart.Plural(
            varName = varName,
            exactZero = forms["=0"],
            exactOne = forms["=1"],
            one = forms["one"],
            other = other,
        )
    }

    private fun findMatchingBrace(s: String, openIndex: Int, end: Int): Int? {
        var depth = 0
        var i = openIndex
        while (i < end) {
            when (s[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return null
    }
}

internal object L10nCodegen {
    private val kotlinKeywords = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun",
        "if", "in", "interface", "is", "null", "object", "package", "return",
        "super", "this", "throw", "true", "try", "typealias", "typeof", "val",
        "var", "when", "while",
    )

    fun toKotlinIdentifier(key: String): String {
        val parts = key.split('.', '_', '-', '/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) throw GradleException("Empty l10n key")
        val raw = buildString {
            parts.forEachIndexed { idx, part ->
                append(if (idx == 0) part.replaceFirstChar(Char::lowercaseChar) else part.replaceFirstChar(Char::uppercaseChar))
            }
        }
        val safe = if (raw[0].isDigit()) "_$raw" else raw
        return if (safe in kotlinKeywords) "`$safe`" else safe
    }

    fun renderFile(pkg: String, objName: String, tableName: String, entries: List<L10nEntry>): String = buildString {
        appendLine("// AUTO-GENERATED by toolbox.kmp.l10n. Do not edit manually.")
        appendLine("@file:Suppress(\"Unused\", \"RedundantVisibilityModifier\", \"MaxLineLength\")")
        appendLine()
        appendLine("package $pkg")
        appendLine()
        appendLine("import com.xjtu.toolbox.l10n.AppLocale")
        appendLine("import com.xjtu.toolbox.l10n.L10nTbdSource")
        appendLine("import com.xjtu.toolbox.l10n.ResolvedLanguage")
        appendLine()
        appendLine("interface $tableName {")
        for (e in entries) {
            if (e.zh.params.isEmpty()) {
                appendLine("    val ${e.identifier}: String")
            } else {
                val sig = e.zh.params.joinToString(", ") { "${it.name}: ${if (it.isInt) "Int" else "Any"}" }
                appendLine("    fun ${e.identifier}($sig): String")
            }
        }
        appendLine("}")
        appendLine()
        appendLine("internal object ${objName}Zh : $tableName {")
        for (e in entries) {
            renderMember(this, e.identifier, e.zh)
        }
        appendLine("}")
        appendLine()
        appendLine("internal object ${objName}En : $tableName {")
        for (e in entries) {
            val en = e.en
            if (en != null) {
                renderMember(this, e.identifier, en, e.zh.params)
            } else if (e.zh.params.isEmpty()) {
                appendLine("    override val ${e.identifier}: String get() = ${objName}Zh.${e.identifier}")
            } else {
                val sig = e.zh.params.joinToString(", ") { "${it.name}: ${if (it.isInt) "Int" else "Any"}" }
                val args = e.zh.params.joinToString(", ") { it.name }
                appendLine("    override fun ${e.identifier}($sig): String = ${objName}Zh.${e.identifier}($args)")
            }
        }
        appendLine("}")
        appendLine()
        val zhTbdCount = entries.count { it.zhTbd }
        val enTbdCount = entries.count { it.enTbd }
        appendLine("object $objName : L10nTbdSource {")
        appendLine("    fun of(language: ResolvedLanguage): $tableName = when (language) {")
        appendLine("        ResolvedLanguage.ZH_CN -> ${objName}Zh")
        appendLine("        ResolvedLanguage.EN -> ${objName}En")
        appendLine("    }")
        appendLine()
        appendLine("    val current: $tableName")
        appendLine("        get() = of(AppLocale.current)")
        appendLine()
        appendLine("    override fun tbdCount(language: ResolvedLanguage): Int = when (language) {")
        appendLine("        ResolvedLanguage.ZH_CN -> $zhTbdCount")
        appendLine("        ResolvedLanguage.EN -> $enTbdCount")
        appendLine("    }")
        appendLine("}")
    }

    private fun renderMember(
        sb: StringBuilder,
        id: String,
        tpl: ParsedTemplate,
        sigParams: List<L10nParam> = tpl.params,
    ) {
        val expr = renderParts(tpl.parts)
        if (sigParams.isEmpty()) {
            sb.appendLine("    override val $id: String = $expr")
        } else {
            val sig = sigParams.joinToString(", ") { "${it.name}: ${if (it.isInt) "Int" else "Any"}" }
            sb.appendLine("    override fun $id($sig): String = $expr")
        }
    }

    private fun renderParts(parts: List<TemplatePart>): String {
        if (parts.isEmpty()) return "\"\""
        val hasPlural = parts.any { it is TemplatePart.Plural }
        if (!hasPlural) {
            return buildString {
                append('"')
                for (p in parts) {
                    when (p) {
                        is TemplatePart.Literal -> append(escapeKotlinString(p.text))
                        is TemplatePart.Var -> append("\${${p.name}}")
                        is TemplatePart.Plural -> error("unreachable")
                    }
                }
                append('"')
            }
        }
        return parts.joinToString(" + ") { p ->
            when (p) {
                is TemplatePart.Literal -> "\"${escapeKotlinString(p.text)}\""
                is TemplatePart.Var -> "${p.name}.toString()"
                is TemplatePart.Plural -> buildString {
                    append("(when (${p.varName}) { ")
                    if (p.exactZero != null) append("0 -> ${renderParts(p.exactZero)}; ")
                    if (p.exactOne != null) {
                        append("1 -> ${renderParts(p.exactOne)}; ")
                    } else if (p.one != null) {
                        append("1 -> ${renderParts(p.one)}; ")
                    }
                    append("else -> ${renderParts(p.other)} })")
                }
            }
        }
    }

    private fun escapeKotlinString(text: String): String = buildString(text.length + 8) {
        for (c in text) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append("\\$")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                L10nTbd.RANGE_START -> append("\\u2063")
                L10nTbd.RANGE_END -> append("\\u2064")
                else -> append(c)
            }
        }
    }
}
