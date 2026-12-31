package com.xjtu.toolbox.ui.glass

import io.github.dzhz.ui.glass.GlassHostTransform
import io.github.dzhz.ui.glass.ProvideGlassHostTransform
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 守住 [GlassHostTransform] 那条规矩（#992）：玻璃件的祖先上不做透明度、缩放动画、模糊、裁切。
 *
 * 玻璃件的投影画在自身边界外，外层一做整体透明度就整层离屏、投影被裁成矩形；改用 ModulateAlpha 又会让
 * 内部几层分别变淡、露出矩形断层。要整体淡入淡出、缩放，就用 [ProvideGlassHostTransform] 交给玻璃件。
 *
 * 扫全仓生产源码：找到每个玻璃件的调用处，往外逐层看包住它的语句（到所在函数为止），
 * 出现下面这些就报：`fadeIn` / `fadeOut` / `scaleIn` / `scaleOut` / `Crossfade`、没显式给转场的
 * `AnimatedContent`（缺 `transitionSpec`）/ `AnimatedVisibility`（缺 `enter` 或 `exit`，默认带淡入淡出）、
 * `Modifier.alpha` / `scale`、`graphicsLayer` 里设透明度、缩放、`renderEffect`、`clip`、合成策略、混合模式
 * （块写法和参数写法都看）、`blur`、`clip` / `clipToBounds`。
 * 玻璃件本体在组件库里，自己管合成，不扫；这里只看盒子怎么用。
 *
 * 只是源码级的近似检查：同一个函数里的嵌套能看到，跨函数传进来的内容（外层把玻璃件当参数塞进
 * 一个带淡入淡出的容器）、转场写成别处定义的具名值（`Glass…Swap` 之外）都看不到。
 */
class GlassHostGuardTest {

    /** 玻璃件：投影画在自身边界外的那些。 */
    private val glassCall = Regex(
        """\b(${GLASS_PARTS.joinToString("|")})\s*\(""",
    )

    private val forbidden = listOf(
        Regex("""\bfadeIn\s*\(""") to "fadeIn",
        Regex("""\bfadeOut\s*\(""") to "fadeOut",
        Regex("""\bscaleIn\s*\(""") to "scaleIn",
        Regex("""\bscaleOut\s*\(""") to "scaleOut",
        Regex("""\bCrossfade\s*\(""") to "Crossfade",
        Regex("""\.alpha\s*\(""") to "Modifier.alpha",
        Regex("""\.scale\s*\(""") to "Modifier.scale",
        Regex("""\.blur\s*\(""") to "blur",
        Regex("""\.clipToBounds\s*\(""") to "clipToBounds",
        Regex("""\.clip\s*\(""") to "clip",
    )

    /** 默认转场带淡入淡出（`AnimatedContent` 还带 scaleIn）的容器：没显式给转场就算违规。 */
    private val fadingContainer = Regex("""\b(AnimatedContent|AnimatedVisibility)\s*\(""")
    private val transitionSpecArg = Regex("""\btransitionSpec\s*=""")
    private val enterArg = Regex("""\benter\s*=""")
    private val exitArg = Regex("""\bexit\s*=""")

    /** `graphicsLayer` 里会让整层离屏、或让玻璃和投影对不上的属性（`clip = false` 不算）。 */
    private val graphicsLayerCall = Regex("""\bgraphicsLayer\s*([({])""")
    private val layerEffect = Regex("""\b(alpha|scaleX|scaleY|renderEffect|compositingStrategy|blendMode)\s*=|\b(clip)\s*=(?!\s*false\b)""")

    private val functionBoundary = Regex("""\bfun\b|\bclass\b|\bobject\b""")

    /**
     * 查过、确认不用改或还没改的几处：（文件, 报的外层效果）→ 为什么。条目对不上实际报出来的就算过时，测试照样失败。
     */
    private val reviewed = emptyMap<Pair<String, String>, String>()

    /** 控件改名、不再使用以后，名单上的旧名字什么都拦不住，要跟着换。 */
    @Test
    fun `名单上的玻璃件都还在用`() {
        val code = productionSources(File("../..").canonicalFile).joinToString("\n") { it.readText() }
        val gone = GLASS_PARTS.filterNot { Regex("""\b$it\s*\(""").containsMatchIn(code) }
        assertTrue(gone.isEmpty(), "这几个已经没有地方用了，换成现在的名字或删掉：$gone")
    }

    @Test
    fun `玻璃件的祖先上不做整体透明度、模糊、裁切`() {
        val repoRoot = File("../..").canonicalFile
        val sources = productionSources(repoRoot)
        assertTrue(sources.size > 500, "没扫到源码，仓库根认错了：$repoRoot")
        val found = sources.flatMap { f ->
            val path = f.relativeTo(repoRoot).invariantSeparatorsPath
            findOffenders(f.readText()).map { (line, what) -> Triple(path, line, what) }
        }
        val stale = reviewed.keys - found.map { (path, _, what) -> path to what }.toSet()
        assertTrue(stale.isEmpty(), "这几条已经不再报了，从 reviewed 里删掉：$stale")
        val offenders = found.filter { (path, _, what) -> !reviewed.containsKey(path to what) }
            .map { (path, line, what) -> "$path:$line  外层有 $what" }
        assertTrue(
            offenders.isEmpty(),
            "玻璃件外面套了整体效果，投影会被裁成矩形；改用 ProvideGlassHostTransform（见 GlassHostTransform）：\n" +
                offenders.joinToString("\n"),
        )
    }

    @Test
    fun `检查本身认得出违规写法`() {
        val bad = """
            @Composable fun A() {
                AnimatedVisibility(visible) {
                    GlassToolbarActionButton(onClick = {}) { }
                }
            }
            @Composable fun B() {
                Box(Modifier.graphicsLayer { alpha = f }) {
                    Row {
                        GlassIconMenu(onClick = {}) { }
                    }
                }
            }
        """.trimIndent()
        assertTrue(findOffenders(bad).size == 2, findOffenders(bad).toString())

        // 只把进场换成不淡（退场默认还淡）、块里有嵌套花括号、参数写法、缩放
        val subtle = """
            @Composable fun E() {
                AnimatedVisibility(v, enter = EnterTransition.None) { GlassToolbarActionButton(onClick = {}) { } }
            }
            @Composable fun F() {
                Box(Modifier.graphicsLayer { if (x) { y() }; alpha = k }) { GlassIconMenu(onClick = {}) { } }
            }
            @Composable fun G() {
                Box(Modifier.graphicsLayer(alpha = a)) { CountBadge(3) }
            }
            @Composable fun H() {
                Box(Modifier.scale(s)) { GlassPanel(Modifier) { } }
            }
        """.trimIndent()
        assertTrue(findOffenders(subtle).size == 4, findOffenders(subtle).toString())

        // 效果直接写进玻璃件自己的 modifier 实参
        val ownModifier = """
            @Composable fun J() {
                GlassToolbarActionButton(onClick = {}, modifier = Modifier.alpha(0.5f)) { }
                GlassIconMenu(Modifier.size(40.dp).graphicsLayer { alpha = a }, onClick = {}) { }
            }
        """.trimIndent()
        assertTrue(findOffenders(ownModifier).size == 2, findOffenders(ownModifier).toString())

        // 效果写在容器 modifier 的花括号里
        val braced = """
            @Composable fun M() {
                Box(Modifier.let { if (dim) it.alpha(0.5f) else it }) { GlassIconMenu(onClick = {}) { } }
            }
            @Composable fun N() {
                Box(modifier = if (dim) { Modifier.alpha(0.5f) } else { Modifier }) { GlassIconMenu(onClick = {}) { } }
            }
        """.trimIndent()
        assertTrue(findOffenders(braced).size == 2, findOffenders(braced).toString())

        // #992 之前的写法：名字叫 GlassBarSwap，里面却淡入淡出
        val oldSwap = """
            private val GlassBarSwap = ContentTransform(
                targetContentEnter = fadeIn(tween(200, delayMillis = 60)),
                initialContentExit = fadeOut(tween(120)),
                sizeTransform = SizeTransform(clip = false),
            )
        """.trimIndent()
        assertTrue(findOffenders(oldSwap).size == 1, findOffenders(oldSwap).toString())
        val typedSwap = oldSwap.replace("val GlassBarSwap =", "val GlassBarSwap: ContentTransform =")
        assertTrue(findOffenders(typedSwap) == findOffenders(oldSwap), findOffenders(typedSwap).toString())

        val good = """
            @Composable fun C() {
                AnimatedContent(editing, transitionSpec = { GlassBarSwap }) { edit ->
                    ProvideGlassHostTransform(scale = { s }, alpha = { a }) {
                        GlassToolbarActionButton(onClick = {}) { }
                    }
                }
            }
            @Composable fun D() {
                Box(Modifier.graphicsLayer { alpha = f }) { Text("x") }
                GlassToolbarActionButton(onClick = {}) { }
            }
            private val GlassBarSwap = ContentTransform(
                targetContentEnter = EnterTransition.None,
                initialContentExit = ExitTransition.None,
                sizeTransform = SizeTransform(clip = false),
            )
            @Composable fun K() {
                GlassToolbarActionButton(onClick = {}, modifier = Modifier.size(40.dp), content = { Box(Modifier.alpha(a)) { } })
            }
            @Composable fun L() {
                PageScaffold(actions = { Crossfade(on) { Icon(it) } }, bottomContent = {
                    DockedPageTabs(tabs, 0, {})
                })
            }
            @Composable fun O() {
                if (searching) {
                    Crossfade(on) { Icon(it) }
                } else {
                    GlassIconMenu(onClick = {}) { }
                }
            }
            @Composable fun I() {
                AnimatedVisibility(v, enter = slideInVertically(), exit = slideOutVertically()) {
                    Box(Modifier.graphicsLayer { clip = false; translationY = t }) { GlassToolbarActionButton(onClick = {}) { } }
                }
            }
        """.trimIndent()
        assertTrue(findOffenders(good).isEmpty(), findOffenders(good).toString())
    }

    /** 各模块 `src/<xxx>Main/` 与 `src/main/` 下的 .kt，跳过构建产物、隐藏目录（含 worktree）和渲染器本体。 */
    private fun productionSources(root: File): List<File> =
        root.walkTopDown()
            .onEnter { dir -> dir == root || !(dir.name == "build" || dir.name == "thirdparty" || dir.name.startsWith(".") || dir.name == "node_modules") }
            .filter { f ->
                f.isFile && f.extension == "kt" &&
                    f.relativeTo(root).invariantSeparatorsPath.let { path ->
                            path.split('/').let { parts ->
                                // KMP 模块是 commonMain / androidMain…，:app 这类安卓模块是 src/main
                                val i = parts.indexOf("src")
                                i >= 0 && i + 1 < parts.size && (parts[i + 1] == "main" || parts[i + 1].endsWith("Main"))
                            }
                    }
            }
            .toList()

    /** `Glass…Swap` 这类给玻璃件用的具名转场的定义。 */
    private val glassSwapDefinition = Regex("""\bval\s+(Glass\w*Swap)\s*(?::[^=\n]+)?=""")
    private val swapEffect = Regex("""\b(fadeIn|fadeOut|scaleIn|scaleOut)\s*\(""")

    /** 违规的（行号, 外层做了什么）。 */
    private fun findOffenders(src: String): List<Pair<Int, String>> {
        val code = stripStringsAndComments(src)
        val result = mutableListOf<Pair<Int, String>>()
        // 名字叫 Glass…Swap 才被当成安全转场：定义本身不许带淡入淡出、缩放（以前的 GlassBarSwap 就带着 fadeIn）
        for (def in glassSwapDefinition.findAll(code)) {
            val body = code.substring(def.range.last + 1).let { rest ->
                val end = Regex("""\n\s*\n|\n(private |internal )?(val|fun|class|object) """).find(rest)?.range?.first ?: rest.length
                rest.substring(0, end)
            }
            swapEffect.find(body)?.let {
                result += lineOf(code, def.range.first) to "${def.groupValues[1]} 里的 ${it.groupValues[1]}"
            }
        }
        for (call in glassCall.findAll(code)) {
            ownModifierViolation(code, call)?.let {
                result += lineOf(code, call.range.first) to "自身 modifier 里的 $it"
                continue
            }
            var pos = call.range.first
            while (true) {
                val open = enclosingBrace(code, pos) ?: break
                val statement = code.substring(statementStart(code, open), open)
                val hit = violation(withoutSiblingLambdas(statement))
                if (hit != null) {
                    result += lineOf(code, call.range.first) to hit
                    break
                }
                if (functionBoundary.containsMatchIn(statement)) break
                pos = open
            }
        }
        return result
    }

    private val modifierArg = Regex("""^(modifier\s*=|Modifier\b)""")
    private val definitionBefore = Regex("""\bfun\s+(?:\w+\.)?$""")

    /**
     * 玻璃件调用自己的 modifier 实参（`modifier = …`，或以 `Modifier` 开头的位置实参）里有没有外层效果：
     * 它们排在玻璃件自己的修饰之前，等于又套了一层。`content` 之类的 lambda 实参不看，那是玻璃件里面的东西。
     */
    private fun ownModifierViolation(code: String, call: MatchResult): String? {
        if (definitionBefore.containsMatchIn(code.substring(maxOf(0, call.range.first - 40), call.range.first))) return null
        val args = balancedBlock(code, call.range.last).removeSurrounding("(", ")")
        return topLevelArgs(args).map { it.trim() }.filter { modifierArg.containsMatchIn(it) }.firstNotNullOfOrNull { arg ->
            forbidden.firstOrNull { (re, _) -> re.containsMatchIn(arg) }?.second ?: graphicsLayerEffect(arg)
        }
    }

    /** 按最外层的逗号切实参。 */
    private fun topLevelArgs(args: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var start = 0
        args.forEachIndexed { i, c ->
            when (c) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) {
                    parts += args.substring(start, i)
                    start = i + 1
                }
            }
        }
        parts += args.substring(start)
        return parts
    }

    /** [index] 所在的行号（从 1 起）。 */
    private fun lineOf(code: String, index: Int): Int = 1 + code.substring(0, index).count { it == '\n' }

    /** 写着外层效果本身的块，要留着看。 */
    private val effectBlock = Regex("""(\bgraphicsLayer|\b(transitionSpec|enter|exit)\s*=)\s*$""")

    /** 直接当实参写的 lambda：跟在 `(`、`,` 或 `名字 =` 后面。 */
    private val lambdaArgument = Regex("""(?:[(,]|\b\w+\s*=)\s*$""")

    /**
     * 挖掉和玻璃件并排的块：同一个调用里前面别的 lambda 参数（顶栏的 `actions = { … }`），以及 `if … else` 的另一支。
     * 实参里其余的花括号（`Modifier.let { … }`、`modifier = if (…) { … }`）是容器自己的修饰，照样要看。
     */
    private fun withoutSiblingLambdas(statement: String): String = buildString {
        var depth = 0
        var i = 0
        while (i < statement.length) {
            val c = statement[i]
            if (c == '{') {
                val block = balancedBlock(statement, i)
                val sibling = !effectBlock.containsMatchIn(this) && (depth == 0 || lambdaArgument.containsMatchIn(this))
                append(if (sibling) "{}" else block)
                i += block.length
            } else {
                if (c == '(' || c == '[') depth++ else if (c == ')' || c == ']') depth--
                append(c)
                i++
            }
        }
    }

    private fun violation(statement: String): String? {
        forbidden.firstOrNull { (re, _) -> re.containsMatchIn(statement) }?.let { return it.second }
        graphicsLayerEffect(statement)?.let { return it }
        val container = fadingContainer.find(statement) ?: return null
        val name = container.groupValues[1]
        // 显式给了的转场里若有淡入淡出、缩放，上面已经报了；具名转场只认得出 Glass…Swap（定义另查）
        val explicit = if (name == "AnimatedContent") transitionSpecArg.containsMatchIn(statement)
        else enterArg.containsMatchIn(statement) && exitArg.containsMatchIn(statement)
        return if (explicit) null else "$name（默认淡入淡出）"
    }

    /** 语句里每个 `graphicsLayer { … }` / `graphicsLayer(…)` 整块（嵌套括号也算进来）设了什么。 */
    private fun graphicsLayerEffect(statement: String): String? {
        for (call in graphicsLayerCall.findAll(statement)) {
            val body = balancedBlock(statement, call.groups[1]!!.range.first)
            layerEffect.find(body)?.let { m -> return "graphicsLayer 的 ${m.groupValues[1].ifEmpty { m.groupValues[2] }}" }
        }
        return null
    }

    /** 从 [open] 处的左括号到与它配对的右括号（含）。 */
    private fun balancedBlock(code: String, open: Int): String {
        var depth = 0
        for (i in open until code.length) {
            when (code[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (--depth == 0) return code.substring(open, i + 1)
            }
        }
        return code.substring(open)
    }

    /** [pos] 往前第一个没配对的 `{`：包住它的那一块。 */
    private fun enclosingBrace(code: String, pos: Int): Int? {
        var depth = 0
        var i = pos - 1
        while (i >= 0) {
            when (code[i]) {
                '}' -> depth++
                '{' -> if (depth == 0) return i else depth--
            }
            i--
        }
        return null
    }

    /**
     * 以 [open] 处的 `{` 开头的那一块，前面那条语句从哪开始。往回走、跳过配对的括号，
     * 遇到没配对的左括号、分号或不续行的换行就停；停在 `(` 上说明这块是括号里的 lambda 参数，
     * 语句接着从那个调用往前找。
     */
    private fun statementStart(code: String, open: Int): Int {
        var depth = 0
        var i = open - 1
        while (i >= 0) {
            when (val c = code[i]) {
                ')', ']', '}' -> depth++
                '(', '[', '{' -> {
                    if (depth == 0) return if (c == '(') statementStart(code, i) else i + 1
                    depth--
                }
                ';' -> if (depth == 0) return i + 1
                '\n' -> if (depth == 0 && !continues(code, i)) return i + 1
            }
            i--
        }
        return 0
    }

    /** 换行 [nl] 前后是不是同一条语句（下一行以 `.` / `?.` / `)` 等开头，或上一行以 `(` / `,` / `=` 等结尾）。 */
    private fun continues(code: String, nl: Int): Boolean {
        val next = code.substring(nl + 1).trimStart().firstOrNull()
        val prev = code.substring(0, nl).trimEnd().lastOrNull()
        return next in setOf('.', '?', ')', ',', ':', '|', '&', '+', '-', '*', '/') ||
            prev in setOf('(', ',', '=', '.', ':', '|', '&', '+', '-', '*', '/', '>')
    }

    /** 把字符串和注释换成空格（保留换行），免得里面的括号、关键字干扰。 */
    private fun stripStringsAndComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        while (i < src.length) {
            val end = literalEnd(src, i)
            if (end == null) {
                out.append(src[i])
                i++
            } else {
                while (i < end) {
                    out.append(if (src[i] == '\n') '\n' else ' ')
                    i++
                }
            }
        }
        return out.toString()
    }

    /** 从 [i] 起是注释、字符串或字符字面量的话，返回它的结束位置（不含）；否则 null。 */
    private fun literalEnd(src: String, i: Int): Int? {
        fun upTo(found: Int, extra: Int) = if (found < 0) src.length else found + extra
        return when {
            src.startsWith("//", i) -> upTo(src.indexOf('\n', i), 0)
            src.startsWith("/*", i) -> upTo(src.indexOf("*/", i + 2), 2)
            src.startsWith("\"\"\"", i) -> upTo(src.indexOf("\"\"\"", i + 3), 3)
            src[i] == '"' -> stringEnd(src, i)
            src[i] == '\'' -> upTo(src.indexOf('\'', if (src.getOrNull(i + 1) == '\\') i + 3 else i + 2), 1)
            else -> null
        }.let { it?.coerceAtMost(src.length) }
    }

    /** 普通字符串的结束位置（含结尾引号），跳过转义和 `${…}` 模板。 */
    private fun stringEnd(src: String, start: Int): Int {
        var i = start + 1
        while (i < src.length) {
            when {
                src[i] == '\\' -> i += 2
                src.startsWith("\${", i) -> {
                    var depth = 1
                    i += 2
                    while (i < src.length && depth > 0) {
                        when (src[i]) {
                            '{' -> depth++
                            '}' -> depth--
                            '"' -> { i = stringEnd(src, i) - 1 }
                        }
                        i++
                    }
                }
                src[i] == '"' -> return i + 1
                else -> i++
            }
        }
        return src.length
    }

    private companion object {
        val GLASS_PARTS = listOf(
            "GlassToolbarActionButton", "GlassToolbarTextButton", "TopAppBarSearchButton", "TopAppBarSearch", "SearchBar",
            "GlassIconMenu", "GlassPanel", "CountBadge", "GlassBottomTabs", "GlassSideBar", "DockedPageTabs",
        )
    }
}
