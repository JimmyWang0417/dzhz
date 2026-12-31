package com.xjtu.toolbox.guard

import java.io.File
import kotlin.test.assertTrue

/** 仓库里的一个 Kotlin 文件。[path] 从仓库根算起，用 `/` 分隔。 */
internal class RepoFile(val path: String, file: File) {
    /** 所在模块的目录，如 `feature/schedule`。 */
    val module = path.substringBefore("/src/")

    /** 源集名，如 `commonMain`、`jvmTest`；安卓和纯 JVM 模块是 `main`、`test`。 */
    private val sourceSet = path.substringAfter("/src/", "").substringBefore('/')

    /** 会进安装包或部署产物的源码。 */
    val isProduction = sourceSet == "main" || sourceSet.endsWith("Main")

    val source by lazy { KotlinText(file.readText()) }
}

/** 整个仓库的源码。`thirdparty`、构建产物和隐藏目录（含其中的 worktree）不算。 */
internal object Repo {
    private val root = File("..").canonicalFile
    private val skipped = setOf("build", "node_modules", "thirdparty")

    val kotlinFiles: List<RepoFile> by lazy {
        root.walkTopDown()
            .onEnter { it == root || !(it.name.startsWith(".") || it.name in skipped) }
            .filter { it.isFile && it.extension == "kt" }
            .map { RepoFile(it.relativeTo(root).invariantSeparatorsPath, it) }
            .toList()
            // 仓库根认错时一条违规也查不出，不能算通过
            .also { check(it.size > 500) { "只扫到 ${it.size} 个 Kotlin 文件，仓库根认错了：$root" } }
    }

    val production: List<RepoFile> by lazy { kotlinFiles.filter { it.isProduction } }

    fun read(path: String): String = File(root, path).readText()
}

/** 每条 [violations] 写成「路径:行号  说明」，[hint] 讲清该怎么改。 */
internal fun assertNoViolations(hint: String, violations: List<String>) =
    assertTrue(violations.isEmpty(), "$hint\n" + violations.joinToString("\n"))

/** 例外名单里用不上的条目要删掉，免得以后借着它混进来。 */
internal fun assertNoStaleExceptions(stale: Collection<Any>) =
    assertTrue(stale.isEmpty(), "这几条例外已经用不上了，从名单里删掉：$stale")
