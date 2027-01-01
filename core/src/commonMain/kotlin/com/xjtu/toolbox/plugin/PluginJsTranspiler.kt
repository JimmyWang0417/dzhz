package com.xjtu.toolbox.plugin

import kotlinx.serialization.json.JsonPrimitive

/**
 * Lexer/tokenizer-based ES module transpiler and cooperative guard instrumentor for `js-v1` plugins.
 *
 * Responsibilities:
 * - Properly tokenizes single/double quoted strings, template literals with nested `${...}`,
 *   line and block comments, and regex literals (distinguished from division `/`).
 * - Rewrites top-level ESM `export` declarations (including multiline `export { ... }`) into
 *   live binding getters or default values on `globalThis.__dzhzExports`.
 * - Rejects top-level `import` statements (single-file bundled `js-v1` modules must not import dynamically).
 * - Instruments loop bodies, function and method entries, and both forms of arrow body
 *   with `__dzhz_tick()` for cooperative fuel/deadline checks.
 * - Guards `catch` clauses so fatal timeout/closed sentinel exceptions cannot be swallowed by plugin code.
 */
object PluginJsTranspiler {
    const val TICK_FN = "__dzhz_tick"
    const val IS_FATAL_FN = "__dzhz_is_fatal"
    const val EXPORTS_OBJ = "globalThis.__dzhzExports"
    private val RESERVED_RUNTIME_IDENTIFIERS = setOf(TICK_FN, IS_FATAL_FN, "__dzhz_err")

    data class TranspileResult(
        val code: String,
        val exports: List<Pair<String, String>>,
    )

    private enum class TokenKind {
        WHITESPACE,
        COMMENT,
        STRING,
        TEMPLATE_PART,
        REGEX,
        IDENT,
        NUMBER,
        PUNCT,
    }

    private data class Token(
        val kind: TokenKind,
        val text: String,
        val start: Int,
        val end: Int,
        val openingBrace: BraceKind? = null,
        val memberName: Boolean = false,
        val guardedInitializer: Boolean = false,
        val parameterList: Boolean = false,
        val closingParenIndex: Int = -1,
    )

    private val REGEX_PRECEDING_KEYWORDS = setOf(
        "return", "throw", "case", "in", "typeof", "void", "delete",
        "new", "instanceof", "else", "do", "yield", "await", "export", "default",
    )

    private val CONTROL_HEAD_KEYWORDS = setOf("if", "while", "for", "switch", "catch", "with")
    private val DECLARATION_KEYWORDS = setOf("var", "let", "const")
    private val LINE_RESTRICTED_KEYWORDS = setOf("return", "break", "continue", "yield")
    private val BLOCK_PREFIXES = setOf("else", "do", "try", "finally", "catch", "export", "default")
    private val INITIALIZER_END = setOf(",", ";", ")", "]", "}")
    private val EXPRESSION_END = setOf(")", "]", "}", "++", "--")
    private val LINE_START_PUNCT = setOf("#", "++", "--", "!", "~")

    private val REGEX_PRECEDING_PUNCT = setOf(
        "(", "[", "{", ",", ";", ":", "?", "=", "==", "===", "!=", "!==",
        "+=", "-=", "*=", "/=", "%=", "**=", "&=", "|=", "^=", "<<=", ">>=", ">>>=",
        "&&=", "||=", "??=", "=>", "!", "~", "+", "-", "*", "/", "%", "**",
        "&", "|", "&&", "||", "??", "^", "<", "<=", ">", ">=", "<<", ">>", ">>>",
        "...",
    )

    private val THREE_CHAR_OPS = setOf("===", "!==", ">>>", "<<=", ">>=", "&&=", "||=", "??=", "**=", "...")
    private val FOUR_CHAR_OPS = setOf(">>>=")
    private val TWO_CHAR_OPS = setOf(
        "==", "!=", "<=", ">=", "&&", "||", "??", "=>", "++", "--", "**",
        "<<", ">>", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "?.",
    )

    private val BLOCKED_DYNAMIC_CODE_IDENTS = setOf(
        "eval", "Function", "AsyncFunction", "GeneratorFunction", "AsyncGeneratorFunction",
    )

    private class TranspileState(
        val tokens: List<Token>,
        val sigIndices: List<Int>,
    ) {
        val exports = mutableListOf<Pair<String, String>>()
        val replacements = mutableMapOf<Int, String>()
        val skipIndices = mutableSetOf<Int>()
        val insertionsAfter = mutableMapOf<Int, MutableList<String>>()
        val insertionsBefore = mutableMapOf<Int, MutableList<String>>()
        val doWhileTerminators = mutableSetOf<Int>()
        val defaultEnds = mutableMapOf<Int, Int>()
        val parameterKeys = mutableSetOf<Int>()
        var braceDepth = 0
        var pos = 0

        fun sigAt(p: Int): Int? = sigIndices.getOrNull(p)
        fun tokAt(p: Int): Token? = sigAt(p)?.let { tokens[it] }
        fun isPunct(p: Int, text: String): Boolean = tokAt(p)?.let { it.kind == TokenKind.PUNCT && it.text == text } == true
        fun isIdent(p: Int, text: String): Boolean = tokAt(p)?.let { it.kind == TokenKind.IDENT && it.text == text } == true
        fun isPropertyAccess(p: Int): Boolean = isPunct(p - 1, ".") || isPunct(p - 1, "?.")

        fun addAfter(sigPos: Int, snippet: String) {
            insertionsAfter.getOrPut(sigIndices[sigPos]) { mutableListOf() }.add(snippet)
        }

        fun addBefore(sigPos: Int, snippet: String) {
            insertionsBefore.getOrPut(sigIndices[sigPos]) { mutableListOf() }.add(snippet)
        }
    }

    // Shared by the lexical slash decision, declaration boundaries, and execution-guard insertion.
    private enum class BraceKind(
        val closesStatement: Boolean = false,
        val callable: Boolean = false,
        val members: Boolean = false,
    ) {
        STATEMENT(closesStatement = true),
        SWITCH(closesStatement = true),
        OBJECT(members = true),
        CLASS_DECLARATION(closesStatement = true, members = true),
        CLASS_EXPRESSION(members = true),
        FUNCTION_DECLARATION(closesStatement = true, callable = true),
        FUNCTION_EXPRESSION(callable = true),
        METHOD(callable = true),
        ;

        val classBody get() = this == CLASS_DECLARATION || this == CLASS_EXPRESSION
    }

    private class ParenContext(
        val depth: Int,
        val head: String?,
        val functionBody: BraceKind?,
        val precedingIndex: Int,
        val openIndex: Int,
    ) {
        val control get() = head != null
        var inForBinding = head == "for"
    }

    private class Lexer(val source: String) {
        val n = source.length
        val tokens = mutableListOf<Token>()
        val templateBraceStack = mutableListOf<Int>()
        private var lastSignificant: Token? = null
        private val parens = ArrayDeque<ParenContext>()
        private val braces = ArrayDeque<BraceKind>()
        private val classDepths = ArrayDeque<Int>()
        private val pendingClasses = mutableMapOf<Int, BraceKind>()
        private val caseLabels = mutableMapOf<Int, Int>()
        private var brackets = 0
        private val depth get() = parens.size + braces.size + brackets
        private var pendingControlHead: String? = null
        private var keywordAllowsRegex = false
        private var lastKeyword: String? = null
        private var previousIndex = -1
        private var pendingFunction: BraceKind? = null
        private var closedParen: ParenContext? = null
        private var closedBlock = false
        private var statementStart = true
        private var previousStatementStart = false
        private var lineBreak = false
        var i = 0

        fun emit(kind: TokenKind, start: Int, end: Int, value: String = source.substring(start, end)) {
            if (kind == TokenKind.WHITESPACE || kind == TokenKind.COMMENT) {
                tokens += Token(kind, value, start, end)
                if (value.any(::isLineTerminator)) lineBreak = true
                return
            }
            if (lineBreak && canEndStatement()) statementStart = true
            lineBreak = false
            val opening = if (kind == TokenKind.PUNCT && value == "{") classifyBrace() else null
            // At class-body depth a control keyword can name a field or method. Real statements
            // inside methods and static blocks have an additional brace level.
            val controlMember = kind == TokenKind.IDENT && classDepths.lastOrNull() == depth &&
                (value == "do" || value in CONTROL_HEAD_KEYWORDS)
            val tok = Token(kind, value, start, end, opening, memberName = controlMember)
            tokens += tok
            val beginsStatement = statementStart
            updateDelimiters(tok)
            updateKeywords(tok, beginsStatement)
            previousStatementStart = beginsStatement
            previousIndex = tokens.lastIndex
            lastSignificant = tok
        }

        private fun canEndStatement(): Boolean {
            val prev = lastSignificant ?: return true
            return when (prev.kind) {
                TokenKind.PUNCT -> prev.text in EXPRESSION_END
                TokenKind.IDENT -> lastKeyword in LINE_RESTRICTED_KEYWORDS ||
                    (!keywordAllowsRegex && lastKeyword != "extends")
                TokenKind.TEMPLATE_PART -> prev.text.endsWith("\u0060")
                else -> true
            }
        }

        private fun updateDelimiters(tok: Token) {
            val punct = tok.text.takeIf { tok.kind == TokenKind.PUNCT }
            val opening = tok.openingBrace
            updateInitializers(punct, opening)
            closedParen = if (punct == ")") parens.removeLastOrNull() else null
            // Keep the lexer's match so unwrapping nested initializers visits each pair once.
            closedParen?.let { pair ->
                tokens[pair.openIndex] = tokens[pair.openIndex].copy(closingParenIndex = tokens.lastIndex)
            }
            val closing = if (punct == "}") braces.removeLastOrNull() else null
            if (closing?.classBody == true) classDepths.removeLast()
            closedBlock = closing?.closesStatement == true
            when (punct) {
                "(" -> {
                    if (lastKeyword == "class") pendingClasses.remove(depth)
                    parens.addLast(ParenContext(depth + 1, pendingControlHead, pendingFunction, previousIndex, tokens.lastIndex))
                }
                "[" -> brackets++
                "]" -> if (brackets > 0) brackets--
                ";", ":", "," -> pendingClasses.remove(depth)
            }
            if (opening != null) braces.addLast(opening)
            if (opening?.classBody == true) classDepths.addLast(depth)
            statementStart = startsLabelledStatement(punct) || closedBlock || closedParen?.control == true ||
                punct == ";" || opening?.members == false
        }

        // The closing delimiter tells us which groups are formal parameter lists. Their patterns
        // are parsed in the second pass, when calls and function bodies can be skipped as a unit.
        private fun updateInitializers(punct: String?, opening: BraceKind?) {
            if (punct == "=" && classDepths.lastOrNull() == depth) {
                tokens[tokens.lastIndex] = tokens.last().copy(guardedInitializer = true)
            } else if (punct == "=>" || opening?.callable == true) {
                val open = closedParen?.openIndex ?: return
                tokens[open] = tokens[open].copy(parameterList = true)
            }
        }

        private fun startsLabelledStatement(punct: String?): Boolean {
            val ternaries = caseLabels[depth]
            if (ternaries != null) {
                if (punct == "?") caseLabels[depth] = ternaries + 1
                if (punct != ":") return false
                if (ternaries > 0) {
                    caseLabels[depth] = ternaries - 1
                    return false
                }
                caseLabels.remove(depth)
                return true
            }
            return punct == ":" && previousStatementStart && lastSignificant?.kind == TokenKind.IDENT
        }

        private fun updateKeywords(tok: Token, beginsStatement: Boolean) {
            val prev = lastSignificant?.text
            val keyword = tok.text.takeIf {
                tok.kind == TokenKind.IDENT && !tok.memberName && prev != "." && prev != "?."
            }
            keywordAllowsRegex = consumeForSeparator(tok, keyword) || keyword in REGEX_PRECEDING_KEYWORDS
            pendingControlHead = when {
                keyword == "await" && pendingControlHead == "for" -> "for"
                keyword in CONTROL_HEAD_KEYWORDS -> keyword
                else -> null
            }
            if (braces.lastOrNull() == BraceKind.SWITCH && (keyword == "case" || keyword == "default")) {
                caseLabels[depth] = 0
            }
            updateDeclaration(tok, keyword, beginsStatement || (previousStatementStart && prev == "async"))
            if (keyword in BLOCK_PREFIXES) statementStart = true
            lastKeyword = keyword
        }

        private fun updateDeclaration(tok: Token, keyword: String?, declaration: Boolean) {
            when (keyword) {
                "function" -> pendingFunction = if (declaration) BraceKind.FUNCTION_DECLARATION else BraceKind.FUNCTION_EXPRESSION
                "class" -> pendingClasses[depth] = if (declaration) BraceKind.CLASS_DECLARATION else BraceKind.CLASS_EXPRESSION
                else -> if (tok.kind != TokenKind.IDENT && tok.text != "*") pendingFunction = null
            }
        }

        private fun consumeForSeparator(tok: Token, keyword: String?): Boolean {
            val header = parens.lastOrNull() ?: return false
            if (!header.inForBinding || header.depth != depth) return false
            if (keyword == "in" || tok.text == ";" || tok.text == "=") header.inForBinding = false
            if (keyword != "of") return false
            val prev = lastSignificant ?: return false
            val bindingEnd = when (prev.kind) {
                TokenKind.IDENT -> lastKeyword !in DECLARATION_KEYWORDS
                TokenKind.PUNCT -> prev.text == "]" || prev.text == "}" || prev.text == ")"
                else -> false
            }
            if (bindingEnd) header.inForBinding = false
            return bindingEnd
        }

        private fun classifyBrace(): BraceKind {
            pendingClasses.remove(depth)?.let { return it }
            closedParen?.functionBody?.let { return it }
            if (lastSignificant?.text == "=>") return BraceKind.FUNCTION_EXPRESSION
            if (lastKeyword == "default") return BraceKind.OBJECT
            if (lastKeyword == "static" && braces.lastOrNull()?.members == true) return BraceKind.STATEMENT
            val params = closedParen
            if (params != null && braces.lastOrNull()?.members == true) {
                val name = tokens.getOrNull(params.precedingIndex)
                if (name?.kind == TokenKind.IDENT) tokens[params.precedingIndex] = name.copy(memberName = true)
                return BraceKind.METHOD
            }
            if (params?.head == "switch") return BraceKind.SWITCH
            return if (statementStart || closedParen != null) BraceKind.STATEMENT else BraceKind.OBJECT
        }

        fun canStartRegex(): Boolean {
            val prev = lastSignificant ?: return true
            return when (prev.kind) {
                TokenKind.IDENT -> keywordAllowsRegex || (lineBreak && lastKeyword in LINE_RESTRICTED_KEYWORDS)
                TokenKind.PUNCT -> closedBlock || closedParen?.control == true || prev.text in REGEX_PRECEDING_PUNCT
                TokenKind.TEMPLATE_PART -> prev.text.endsWith("\${")
                else -> false
            }
        }
    }

    private fun hasLineBreakBetween(tokens: List<Token>, prevIdx: Int, curIdx: Int): Boolean {
        for (k in prevIdx + 1 until curIdx) {
            val t = tokens[k]
            if (t.kind != TokenKind.WHITESPACE && t.kind != TokenKind.COMMENT) continue
            if (t.text.any(::isLineTerminator)) return true
        }
        return false
    }

    private fun isLineTerminator(ch: Char): Boolean =
        ch == '\n' || ch == '\r' || ch == '\u2028' || ch == '\u2029'

    private fun isBlockedDynamicCode(
        tok: Token,
        propAccess: Boolean,
        prevPrev: Token?,
        next: Token?,
    ): Boolean {
        if (tok.text !in BLOCKED_DYNAMIC_CODE_IDENTS) return false
        if (next != null && next.kind == TokenKind.PUNCT && next.text == ":") return false
        if (!propAccess) return true
        return prevPrev?.kind == TokenKind.IDENT && prevPrev.text == "globalThis"
    }

    fun transpile(source: String): String = transpileDetailed(source).code

    // Script-based engines must restore module strict mode, which also forbids dynamic with scopes.
    internal fun moduleScript(source: String): String = "\"use strict\";\n" + transpile(source)

    fun transpileDetailed(source: String): TranspileResult {
        val tokens = tokenize(source)
        val sigIndices = tokens.indices.filter {
            tokens[it].kind != TokenKind.WHITESPACE && tokens[it].kind != TokenKind.COMMENT
        }
        val state = TranspileState(tokens, sigIndices)
        while (state.pos < state.sigIndices.size) {
            processToken(state)
        }
        return renderTranspiled(source, state)
    }

    private fun processToken(state: TranspileState) {
        val tok = state.tokens[state.sigIndices[state.pos]]
        if (tok.kind == TokenKind.PUNCT && handlePunct(state, tok)) return
        if (tok.kind == TokenKind.IDENT) {
            handleIdent(state, tok)
            return
        }
        state.pos++
    }

    private fun handlePunct(state: TranspileState, tok: Token): Boolean {
        when (tok.text) {
            "{" -> {
                state.braceDepth++
                if (tok.openingBrace?.callable == true) state.addAfter(state.pos, " $TICK_FN();")
            }
            "}" -> state.braceDepth = (state.braceDepth - 1).coerceAtLeast(0)
            "=>" -> if (!state.isPunct(state.pos + 1, "{")) guardExpression(state)
            "(" -> if (tok.parameterList) collectBindings(state, state.pos + 1, parameters = true)
            "[" -> if (state.pos in state.parameterKeys) guardExpression(state)
            "=" -> if (tok.guardedInitializer || state.pos in state.defaultEnds) guardInitializer(state)
            else -> return false
        }
        state.pos++
        return true
    }

    private fun guardExpression(state: TranspileState) {
        // Initializers, concise arrow bodies and the final arm of ?: share the AssignmentExpression
        // grammar. Let the JS parser determine their end. The host's return value cannot affect the result.
        state.addAfter(state.pos, " void $TICK_FN() ? void 0 :")
    }

    private fun guardInitializer(state: TranspileState) {
        val start = state.pos + 1
        val end = state.defaultEnds[state.pos] ?: findInitializerEnd(state, start)
        var first = start
        var last = end - 1
        while (state.isPunct(first, "(") && state.tokAt(first)?.closingParenIndex == state.sigAt(last)) {
            first++
            last--
        }
        // Creating a function does not run its body. Preserve JS name inference only when the
        // entire initializer is a definition, never for calls on the resulting function.
        if (isFunctionDefinition(state, first, last)) return
        guardExpression(state)
        if (!state.isIdent(first, "class") || state.isPropertyAccess(state.pos - 1)) return
        if (!state.isPunct(first + 1, "{") && !state.isIdent(first + 1, "extends")) return
        if (state.pos in state.defaultEnds && state.tokAt(state.pos - 1)?.text in setOf("]", "}")) return
        // An anonymous class can run extends, computed keys and static code. The guard must run
        // first, and a computed object property restores NamedEvaluation without a new lexical scope.
        val key = initializerNameKey(state) ?: throw PluginJsFaultException("unsupported_computed_class_initializer")
        state.addAfter(state.pos, " ({[$key]:")
        state.addAfter(end - 1, "})[$key]")
    }

    private fun isFunctionDefinition(state: TranspileState, first: Int, last: Int): Boolean {
        var cur = first
        if (state.isIdent(cur, "async") && !state.isPunct(cur + 1, "=>")) cur++
        if (state.tokAt(cur)?.kind == TokenKind.IDENT && state.isPunct(cur + 1, "=>")) return true
        if (state.tokAt(cur)?.parameterList == true) return true
        if (!state.isIdent(cur, "function")) return false
        cur++
        if (state.isPunct(cur, "*")) cur++
        if (state.tokAt(cur)?.kind == TokenKind.IDENT) cur++
        if (!state.isPunct(cur, "(")) return false
        val body = (findMatchingDelimiter(state, cur, "(", ")") ?: return false) + 1
        return state.isPunct(body, "{") && findMatchingDelimiter(state, body, "{", "}") == last
    }

    private fun initializerNameKey(state: TranspileState): String? {
        var pos = state.pos - 1
        if (state.isPunct(pos, "]")) {
            if (!state.isPunct(pos - 2, "[")) return null
            pos--
            if (state.tokAt(pos)?.kind == TokenKind.IDENT) return null
        }
        val name = state.tokAt(pos) ?: return null
        return when (name.kind) {
            TokenKind.IDENT -> JsonPrimitive(if (state.isPunct(pos - 1, "#")) "#${name.text}" else name.text).toString()
            TokenKind.STRING, TokenKind.NUMBER -> name.text
            else -> null
        }
    }

    private fun handleIdent(state: TranspileState, tok: Token) {
        if (tok.memberName) {
            state.pos++
            return
        }
        val propAccess = state.isPropertyAccess(state.pos)
        val prevPrev = if (state.pos > 1) state.tokens[state.sigIndices[state.pos - 2]] else null
        if (isBlockedDynamicCode(tok, propAccess, prevPrev, state.tokAt(state.pos + 1))) {
            throw PluginJsFaultException("dynamic_code_disabled")
        }
        if (propAccess) {
            state.pos++
            return
        }
        if (state.braceDepth == 0 && isAtStatementStart(state) && handleTopLevelKeyword(state, tok)) {
            return
        }
        if (!state.isPunct(state.pos + 1, ":")) handleControlKeyword(state, tok)
        state.pos++
    }

    private fun isAtStatementStart(state: TranspileState): Boolean {
        if (state.pos == 0) return true
        val prevIdx = state.sigIndices[state.pos - 1]
        val prev = state.tokens[prevIdx]
        if (prev.kind == TokenKind.PUNCT && (prev.text == ";" || prev.text == "}")) return true
        return hasLineBreakBetween(state.tokens, prevIdx, state.sigIndices[state.pos])
    }

    private fun handleTopLevelKeyword(state: TranspileState, tok: Token): Boolean = when (tok.text) {
        "import" -> {
            validateTopLevelImport(state)
            false
        }
        "export" -> handleExport(state)
        else -> false
    }

    private fun validateTopLevelImport(state: TranspileState) {
        // Allow dynamic import(...) and import.meta expressions to pass transpilation.
        if (state.isPunct(state.pos + 1, "(") || state.isPunct(state.pos + 1, ".")) return
        throw PluginJsFaultException("esm_import_unsupported")
    }

    private fun handleExport(state: TranspileState): Boolean {
        val next = state.tokAt(state.pos + 1) ?: return false
        return when (next.kind) {
            TokenKind.IDENT -> handleIdentExport(state, next.text)
            TokenKind.PUNCT -> if (next.text == "{") rewriteExportList(state) else false
            else -> false
        }
    }

    private fun handleIdentExport(state: TranspileState, keyword: String): Boolean {
        when (keyword) {
            "default" -> rewriteDefaultExport(state)
            "async", "function", "class" -> {
                val name = declarationName(state, state.pos + 1) ?: return false
                state.exports += name to name
            }
            "const", "let", "var" -> collectBindings(state, state.pos + 2, parameters = false)
            else -> return false
        }
        if (keyword != "default") state.skipIndices += state.sigIndices[state.pos]
        state.pos += if (keyword == "default") 2 else 1
        return true
    }

    private fun declarationName(state: TranspileState, start: Int): String? {
        var cur = start
        if (isAsyncFunction(state, start)) cur++
        when {
            state.isIdent(cur, "function") -> if (state.isPunct(cur + 1, "*")) cur++
            !state.isIdent(cur, "class") || state.isIdent(cur + 1, "extends") -> return null
        }
        return state.tokAt(cur + 1)?.takeIf { it.kind == TokenKind.IDENT }?.text
    }

    private fun isAsyncFunction(state: TranspileState, start: Int): Boolean =
        state.isIdent(start, "async") && state.isIdent(start + 1, "function") &&
            !hasLineBreakBetween(state.tokens, state.sigIndices[start], state.sigIndices[start + 1])

    private fun rewriteDefaultExport(state: TranspileState) {
        val tokIdx = state.sigIndices[state.pos]
        val defaultTokIdx = state.sigIndices[state.pos + 1]
        val start = state.pos + 2
        val name = declarationName(state, start)
        if (name == null) {
            // Property definition gives anonymous functions and classes the name "default" before
            // static initialization. Evaluate the expression once here, never in a binding getter.
            val declarationEnd = anonymousDeclarationEnd(state, start)
            val end = declarationEnd ?: (findInitializerEnd(state, start) - 1)
            state.replacements[tokIdx] = "$EXPORTS_OBJ.default = ({default:"
            state.addAfter(end, "}).default")
            if (declarationEnd != null && !state.isPunct(end + 1, ";")) state.addAfter(end, ";")
        } else {
            // A named declaration must retain its module binding (and hoisting for functions).
            state.skipIndices += tokIdx
            state.exports += "default" to name
        }
        for (ws in tokIdx + 1 until defaultTokIdx) {
            if (state.tokens[ws].kind == TokenKind.WHITESPACE) state.skipIndices += ws
        }
        state.skipIndices += defaultTokIdx
    }

    private fun anonymousDeclarationEnd(state: TranspileState, start: Int): Int? {
        val asyncFunction = isAsyncFunction(state, start)
        if (!asyncFunction && !state.isIdent(start, "function") && !state.isIdent(start, "class")) return null
        val depth = StatementDepth()
        for (cur in start until state.sigIndices.size) {
            val token = state.tokens[state.sigIndices[cur]]
            if (depth.isAtRoot()) {
                if (state.isPunct(cur, ";")) break
                val kind = token.openingBrace
                if (kind == BraceKind.FUNCTION_DECLARATION || kind == BraceKind.CLASS_DECLARATION) {
                    return findMatchingDelimiter(state, cur, "{", "}") ?: break
                }
            }
            depth.advance(token)
        }
        throw PluginJsFaultException("unsupported_default_declaration")
    }

    // Walk binding patterns with an explicit stack. The normal pass still visits all initializer expressions.
    private fun collectBindings(state: TranspileState, start: Int, parameters: Boolean) {
        val closing = ArrayDeque<String>()
        var cur = start
        while (cur < state.sigIndices.size) {
            cur = skipCommas(state, cur, state.sigIndices.size)
            val close = closing.lastOrNull()
            if (close != null && state.isPunct(cur, close)) {
                closing.removeLast()
                cur++
            } else {
                cur = readBinding(state, cur, closing, parameters) ?: break
            }
            if (state.isPunct(cur, "=")) {
                val end = findInitializerEnd(state, cur + 1)
                if (parameters) state.defaultEnds[cur] = end
                cur = end
            }
            if (closing.isEmpty() && !state.isPunct(cur, ",")) break
        }
        if (parameters && (closing.isNotEmpty() || !state.isPunct(cur, ")"))) {
            throw PluginJsFaultException("unsupported_parameter_pattern")
        }
    }

    private fun readBinding(state: TranspileState, start: Int, closing: ArrayDeque<String>, parameters: Boolean): Int? {
        var cur = if (closing.lastOrNull() == "}") skipBindingKey(state, start, parameters) else start
        if (state.isPunct(cur, "...")) cur++
        val token = state.tokAt(cur) ?: return null
        when {
            token.kind == TokenKind.IDENT -> if (!parameters) state.exports += token.text to token.text
            state.isPunct(cur, "{") -> closing.addLast("}")
            state.isPunct(cur, "[") -> closing.addLast("]")
            else -> return null
        }
        return cur + 1
    }

    private fun skipBindingKey(state: TranspileState, start: Int, parameters: Boolean): Int {
        val computed = state.isPunct(start, "[")
        if (computed && parameters) state.parameterKeys += start
        val keyEnd = if (computed) findBalancedGroupEnd(state, start, "[", "]") else start
        return if (state.isPunct(keyEnd + 1, ":")) keyEnd + 2 else start
    }

    private fun findInitializerEnd(state: TranspileState, start: Int): Int {
        val depth = StatementDepth()
        var cur = start
        while (cur < state.sigIndices.size) {
            val token = state.tokens[state.sigIndices[cur]]
            if (depth.isAtRoot()) {
                if (token.kind == TokenKind.PUNCT && token.text in INITIALIZER_END) break
                if (cur > start && startsStatementAfterLineBreak(state, cur)) break
            }
            depth.advance(token)
            cur++
        }
        return cur
    }

    private fun startsStatementAfterLineBreak(state: TranspileState, cur: Int): Boolean {
        val current = state.tokAt(cur) ?: return false
        if (!hasLineBreakBetween(state.tokens, state.sigIndices[cur - 1], state.sigIndices[cur])) return false
        val previous = state.tokAt(cur - 1) ?: return false
        if (previous.kind == TokenKind.IDENT && previous.text in LINE_RESTRICTED_KEYWORDS &&
            !state.isPropertyAccess(cur - 1)
        ) return true
        if (current.kind == TokenKind.PUNCT && current.text !in LINE_START_PUNCT &&
            current.openingBrace != BraceKind.STATEMENT
        ) return false
        if (current.kind == TokenKind.TEMPLATE_PART || current.kind == TokenKind.REGEX) return false
        if (current.text == "in" || current.text == "instanceof" || current.text == "extends") return false
        return when (previous.kind) {
            TokenKind.PUNCT -> previous.text in EXPRESSION_END
            TokenKind.IDENT -> state.isPropertyAccess(cur - 1) ||
                (previous.text !in REGEX_PRECEDING_KEYWORDS && previous.text != "function" &&
                    previous.text != "class" && previous.text != "extends")
            else -> true
        }
    }

    private fun rewriteExportList(state: TranspileState): Boolean {
        val closeBracePos = parseExportList(state, state.pos + 1) ?: return false
        // Reject `export { ... } from "..."` re-exports in single-file bundles.
        if (state.isIdent(closeBracePos + 1, "from")) {
            throw PluginJsFaultException("esm_reexport_unsupported")
        }
        val endPos = if (state.isPunct(closeBracePos + 1, ";")) closeBracePos + 1 else closeBracePos
        for (k in state.pos..endPos) {
            state.skipIndices += state.sigIndices[k]
        }
        state.pos = endPos + 1
        return true
    }

    private fun parseExportList(state: TranspileState, openBracePos: Int): Int? {
        val closePos = findMatchingDelimiter(state, openBracePos, "{", "}") ?: return null
        var cur = openBracePos + 1
        while (cur < closePos) {
            cur = skipCommas(state, cur, closePos)
            if (cur >= closePos) break
            cur = parseExportEntry(state, cur, closePos)
            if (cur < closePos && state.isPunct(cur, ",")) cur++
        }
        return closePos
    }

    private fun skipCommas(state: TranspileState, start: Int, limit: Int): Int {
        var cur = start
        while (cur < limit && state.isPunct(cur, ",")) cur++
        return cur
    }

    private fun parseExportEntry(state: TranspileState, start: Int, closePos: Int): Int {
        val localTok = state.tokAt(start) ?: return closePos
        if (localTok.kind != TokenKind.IDENT) return start + 1
        var cur = start + 1
        var exportedName = localTok.text
        if (state.isIdent(cur, "as")) {
            cur++
            val aliasTok = state.tokAt(cur)
            if (aliasTok != null) {
                exportedName = resolveExportAlias(aliasTok, exportedName)
                cur++
            }
        }
        state.exports += exportedName to localTok.text
        return cur
    }

    private fun resolveExportAlias(aliasTok: Token, fallback: String): String = when (aliasTok.kind) {
        TokenKind.IDENT -> aliasTok.text
        TokenKind.STRING -> unquoteString(aliasTok.text)
        else -> fallback
    }

    private fun handleControlKeyword(state: TranspileState, tok: Token) {
        when (tok.text) {
            "do" -> handleDoKeyword(state)
            "for" -> handleForKeyword(state)
            "while" -> handleWhileKeyword(state)
            "catch" -> handleCatchKeyword(state)
        }
    }

    private fun handleDoKeyword(state: TranspileState) {
        val body = state.pos + 1
        val end = findSingleStatementEnd(state, body)
        instrumentLoopBodyAt(state, body, end)
        // Suppress only the terminating keyword. Its condition is executable and must be visited normally.
        if (state.isIdent(end + 1, "while")) state.doWhileTerminators += end + 1
    }

    private fun handleForKeyword(state: TranspileState) {
        var headerStart = state.pos + 1
        if (state.isIdent(headerStart, "await")) headerStart++
        if (!state.isPunct(headerStart, "(")) return
        findMatchingDelimiter(state, headerStart, "(", ")")?.let { closeP ->
            instrumentLoopBodyAt(state, closeP + 1)
        }
    }

    private fun handleWhileKeyword(state: TranspileState) {
        if (state.doWhileTerminators.remove(state.pos)) return
        val headerStart = state.pos + 1
        if (!state.isPunct(headerStart, "(")) return
        findMatchingDelimiter(state, headerStart, "(", ")")?.let { closeP ->
            instrumentLoopBodyAt(state, closeP + 1)
        }
    }

    private fun handleCatchKeyword(state: TranspileState) {
        if (state.isPunct(state.pos + 1, "(")) {
            guardNamedCatch(state)
        } else if (state.isPunct(state.pos + 1, "{")) {
            // ES2019 optional catch binding `catch { ... }`.
            state.addAfter(state.pos, " (__dzhz_err)")
            state.addAfter(
                state.pos + 1,
                " if ($IS_FATAL_FN(__dzhz_err)) throw __dzhz_err;",
            )
        }
    }

    private fun guardNamedCatch(state: TranspileState) {
        val closeP = findMatchingDelimiter(state, state.pos + 1, "(", ")") ?: return
        val paramTok = state.tokAt(state.pos + 2) ?: return
        if (!state.isPunct(closeP + 1, "{")) return
        if (closeP != state.pos + 3 || paramTok.kind != TokenKind.IDENT) {
            // Check the original exception before destructuring and preserve the source binding semantics.
            val end = findMatchingDelimiter(state, closeP + 1, "{", "}") ?: return
            state.addAfter(
                state.pos,
                " (__dzhz_err) { if ($IS_FATAL_FN(__dzhz_err)) throw __dzhz_err; try { throw __dzhz_err; } catch",
            )
            state.addAfter(end, " }")
            return
        }
        val errVar = paramTok.text
        state.addAfter(
            closeP + 1,
            " if ($IS_FATAL_FN($errVar)) throw $errVar;",
        )
    }

    private fun findMatchingDelimiter(
        state: TranspileState,
        openPos: Int,
        openText: String,
        closeText: String,
    ): Int? {
        var depth = 0
        var cur = openPos
        while (cur < state.sigIndices.size) {
            val t = state.tokens[state.sigIndices[cur]]
            if (t.kind == TokenKind.PUNCT) {
                if (t.text == openText) depth++
                else if (t.text == closeText && --depth == 0) return cur
            }
            cur++
        }
        return null
    }

    private class StatementDepth {
        var paren = 0
        var brace = 0
        var bracket = 0
        var template = 0

        fun isAtRoot(): Boolean = paren == 0 && brace == 0 && bracket == 0 && template == 0

        fun advance(token: Token) {
            if (token.kind == TokenKind.TEMPLATE_PART) {
                if (token.text.startsWith("}")) template--
                if (token.text.endsWith("\${")) template++
            }
            if (token.kind != TokenKind.PUNCT) return
            when (token.text) {
                "(" -> paren++
                ")" -> if (paren > 0) paren--
                "[" -> bracket++
                "]" -> if (bracket > 0) bracket--
                "{" -> brace++
                "}" -> if (brace > 0) brace--
            }
        }
    }

    private fun findBalancedGroupEnd(state: TranspileState, openPos: Int, open: String, close: String): Int {
        if (!state.isPunct(openPos, open)) return openPos.coerceAtMost(state.sigIndices.lastIndex.coerceAtLeast(0))
        var depth = 0
        var cur = openPos
        while (cur < state.sigIndices.size) {
            when {
                state.isPunct(cur, open) -> depth++
                state.isPunct(cur, close) -> {
                    depth--
                    if (depth == 0) return cur
                }
            }
            cur++
        }
        return state.sigIndices.lastIndex.coerceAtLeast(openPos)
    }

    private fun findSingleStatementEnd(state: TranspileState, start: Int): Int {
        val last = state.sigIndices.lastIndex
        var startPos = start
        while (state.tokAt(startPos)?.kind == TokenKind.IDENT && state.isPunct(startPos + 1, ":")) {
            startPos += 2
        }
        if (last < 0 || startPos > last) return last.coerceAtLeast(0)
        if (state.isPunct(startPos, "{")) return findBalancedGroupEnd(state, startPos, "{", "}")
        if (state.isIdent(startPos, "switch") && state.isPunct(startPos + 1, "(")) {
            val headerEnd = findBalancedGroupEnd(state, startPos + 1, "(", ")")
            return findBalancedGroupEnd(state, headerEnd + 1, "{", "}")
        }
        return findIfStatementEnd(state, startPos)
            ?: findLoopStatementEnd(state, startPos)
            ?: findDoWhileStatementEnd(state, startPos)
            ?: findTryStatementEnd(state, startPos)
            ?: findSimpleStatementEnd(state, startPos, last)
    }

    private fun findIfStatementEnd(state: TranspileState, startPos: Int): Int? {
        if (!state.isIdent(startPos, "if") || !state.isPunct(startPos + 1, "(")) return null
        val condEnd = findBalancedGroupEnd(state, startPos + 1, "(", ")")
        val thenEnd = findSingleStatementEnd(state, condEnd + 1)
        return if (state.isIdent(thenEnd + 1, "else")) {
            findSingleStatementEnd(state, thenEnd + 2)
        } else {
            thenEnd
        }
    }

    private fun findLoopStatementEnd(state: TranspileState, startPos: Int): Int? {
        val isSimpleLoop = (state.isIdent(startPos, "while") || state.isIdent(startPos, "for") || state.isIdent(startPos, "with")) &&
            state.isPunct(startPos + 1, "(")
        if (isSimpleLoop) {
            val headerEnd = findBalancedGroupEnd(state, startPos + 1, "(", ")")
            return findSingleStatementEnd(state, headerEnd + 1)
        }
        val isForAwait = state.isIdent(startPos, "for") && state.isIdent(startPos + 1, "await") && state.isPunct(startPos + 2, "(")
        if (isForAwait) {
            val headerEnd = findBalancedGroupEnd(state, startPos + 2, "(", ")")
            return findSingleStatementEnd(state, headerEnd + 1)
        }
        return null
    }

    private fun findDoWhileStatementEnd(state: TranspileState, startPos: Int): Int? {
        if (!state.isIdent(startPos, "do")) return null
        val bodyEnd = findSingleStatementEnd(state, startPos + 1)
        if (!state.isIdent(bodyEnd + 1, "while") || !state.isPunct(bodyEnd + 2, "(")) return bodyEnd
        val condEnd = findBalancedGroupEnd(state, bodyEnd + 2, "(", ")")
        return if (state.isPunct(condEnd + 1, ";")) condEnd + 1 else condEnd
    }

    private fun findTryStatementEnd(state: TranspileState, startPos: Int): Int? {
        if (!state.isIdent(startPos, "try") || !state.isPunct(startPos + 1, "{")) return null
        var end = findBalancedGroupEnd(state, startPos + 1, "{", "}")
        end = advanceCatchBlockEnd(state, end)
        if (state.isIdent(end + 1, "finally") && state.isPunct(end + 2, "{")) {
            end = findBalancedGroupEnd(state, end + 2, "{", "}")
        }
        return end
    }

    private fun advanceCatchBlockEnd(state: TranspileState, tryEnd: Int): Int {
        if (!state.isIdent(tryEnd + 1, "catch")) return tryEnd
        var catchPos = tryEnd + 2
        if (state.isPunct(catchPos, "(")) {
            catchPos = findBalancedGroupEnd(state, catchPos, "(", ")") + 1
        }
        return if (state.isPunct(catchPos, "{")) findBalancedGroupEnd(state, catchPos, "{", "}") else tryEnd
    }

    private fun findSimpleStatementEnd(state: TranspileState, startPos: Int, last: Int): Int {
        val depth = StatementDepth()
        var cur = startPos
        while (cur < state.sigIndices.size) {
            val t = state.tokens[state.sigIndices[cur]]
            if (t.kind == TokenKind.PUNCT) {
                if (depth.isAtRoot() && t.text == ";") return cur
                if (depth.isAtRoot() && t.text == "}") return (cur - 1).coerceAtLeast(startPos)
            }
            if (cur > startPos && depth.isAtRoot() && startsStatementAfterLineBreak(state, cur)) return cur - 1
            depth.advance(t)
            cur++
        }
        return last.coerceAtLeast(startPos)
    }

    private fun instrumentLoopBodyAt(state: TranspileState, bodyPos: Int, bodyEnd: Int? = null) {
        if (state.tokAt(bodyPos) == null) return
        if (state.isPunct(bodyPos, "{")) {
            state.addAfter(bodyPos, " $TICK_FN();")
            return
        }
        state.addBefore(bodyPos, "{ $TICK_FN(); ")
        state.addAfter(bodyEnd ?: findSingleStatementEnd(state, bodyPos), " }")
    }

    private fun renderTranspiled(source: String, state: TranspileState): TranspileResult {
        val out = StringBuilder(source.length + 128)
        for (i in state.tokens.indices) {
            state.insertionsBefore[i]?.forEach { out.append(it) }
            if (i !in state.skipIndices) {
                val token = state.tokens[i]
                val replacement = state.replacements[i]
                if (replacement != null) out.append(replacement) else out.appendRange(source, token.start, token.end)
            }
            state.insertionsAfter[i]?.forEach { out.append(it) }
        }
        if (state.exports.isNotEmpty()) {
            out.append('\n')
            for ((exported, local) in state.exports) {
                out.append("globalThis.Object.defineProperty(").append(EXPORTS_OBJ).append(", ")
                    .append(JsonPrimitive(exported)).append(", { enumerable: true, get: () => $local });\n")
            }
        }
        return TranspileResult(code = out.toString(), exports = state.exports)
    }

    private fun unquoteString(raw: String): String {
        val end = raw.lastIndex
        return buildString(end - 1) {
            var i = 1
            while (i < end) {
                val ch = raw[i++]
                if (ch != '\\') {
                    append(ch)
                    continue
                }
                when (val escape = raw[i++]) {
                    'u', 'x' -> {
                        val (code, next) = readHexEscape(raw, i - 1, "invalid_export_escape")
                        appendCodePointValue(code)
                        i = next
                    }
                    '\n', '\u2028', '\u2029' -> Unit
                    '\r' -> if (raw.getOrNull(i) == '\n') i++
                    '0' -> {
                        if (raw.getOrNull(i)?.isDigit() == true) throw PluginJsFaultException("invalid_export_escape")
                        append('\u0000')
                    }
                    in '1'..'9' -> throw PluginJsFaultException("invalid_export_escape")
                    else -> append(STRING_ESCAPES[escape] ?: escape)
                }
            }
        }
    }

    private val STRING_ESCAPES = mapOf(
        'b' to '\b', 'f' to '\u000c', 'n' to '\n', 'r' to '\r', 't' to '\t', 'v' to '\u000b',
    )

    private fun tokenize(source: String): List<Token> {
        val lexer = Lexer(source)
        while (lexer.i < lexer.n) {
            scanNextToken(lexer)
        }
        return lexer.tokens
    }

    private fun scanNextToken(lexer: Lexer) {
        val ch = lexer.source[lexer.i]
        if (scanTriviaOrString(lexer, ch)) return
        when {
            ch == '/' && lexer.canStartRegex() -> scanRegex(lexer)
            isIdentStart(ch) || ch == '\\' -> scanIdent(lexer)
            ch.isDigit() -> scanNumber(lexer)
            else -> scanPunct(lexer)
        }
    }

    private fun scanTriviaOrString(lexer: Lexer, ch: Char): Boolean = when {
        ch.isWhitespace() -> {
            scanWhitespace(lexer)
            true
        }
        scanComment(lexer) -> true
        ch == '\'' || ch == '"' -> {
            scanString(lexer, ch)
            true
        }
        ch == '`' -> {
            scanTemplatePart(lexer, lexer.i + 1)
            true
        }
        isClosingTemplateBrace(lexer, ch) -> {
            lexer.templateBraceStack.removeAt(lexer.templateBraceStack.lastIndex)
            scanTemplatePart(lexer, lexer.i + 1)
            true
        }
        else -> false
    }

    private fun isClosingTemplateBrace(lexer: Lexer, ch: Char): Boolean =
        ch == '}' && lexer.templateBraceStack.isNotEmpty() && lexer.templateBraceStack.last() == 0

    private fun isIdentStart(ch: Char): Boolean = ch.isLetter() || ch == '_' || ch == '$'

    private fun scanWhitespace(lexer: Lexer) {
        val start = lexer.i
        while (lexer.i < lexer.n && lexer.source[lexer.i].isWhitespace()) lexer.i++
        lexer.emit(TokenKind.WHITESPACE, start, lexer.i)
    }

    private fun scanComment(lexer: Lexer): Boolean {
        if (lexer.source[lexer.i] != '/' || lexer.i + 1 >= lexer.n) return false
        return when (lexer.source[lexer.i + 1]) {
            '/' -> {
                scanLineComment(lexer)
                true
            }
            '*' -> {
                scanBlockComment(lexer)
                true
            }
            else -> false
        }
    }

    private fun scanLineComment(lexer: Lexer) {
        val start = lexer.i
        lexer.i += 2
        while (lexer.i < lexer.n && !isLineTerminator(lexer.source[lexer.i])) lexer.i++
        lexer.emit(TokenKind.COMMENT, start, lexer.i)
    }

    private fun scanBlockComment(lexer: Lexer) {
        val start = lexer.i
        lexer.i += 2
        while (lexer.i + 1 < lexer.n && !(lexer.source[lexer.i] == '*' && lexer.source[lexer.i + 1] == '/')) lexer.i++
        if (lexer.i + 1 >= lexer.n) throw PluginJsFaultException("unterminated_block_comment")
        lexer.i += 2
        lexer.emit(TokenKind.COMMENT, start, lexer.i)
    }

    private fun scanString(lexer: Lexer, quote: Char) {
        val start = lexer.i
        lexer.i++
        while (lexer.i < lexer.n) {
            when (lexer.source[lexer.i++]) {
                quote -> {
                    lexer.emit(TokenKind.STRING, start, lexer.i)
                    return
                }
                '\\' -> if (lexer.i < lexer.n) {
                    if (lexer.source[lexer.i++] == '\r' && lexer.source.getOrNull(lexer.i) == '\n') lexer.i++
                }
                '\n', '\r' -> break
            }
        }
        throw PluginJsFaultException("unterminated_string_literal")
    }

    private fun scanTemplatePart(lexer: Lexer, startIdx: Int) {
        var cur = startIdx
        while (cur < lexer.n) {
            val ch = lexer.source[cur]
            if (ch == '\\' && cur + 1 < lexer.n) {
                cur += 2
                continue
            }
            if (ch == '`') {
                lexer.emit(TokenKind.TEMPLATE_PART, startIdx - 1, cur + 1)
                lexer.i = cur + 1
                return
            }
            if (ch == '$' && cur + 1 < lexer.n && lexer.source[cur + 1] == '{') {
                lexer.emit(TokenKind.TEMPLATE_PART, startIdx - 1, cur + 2)
                lexer.templateBraceStack.add(0)
                lexer.i = cur + 2
                return
            }
            cur++
        }
        throw PluginJsFaultException("unterminated_template_literal")
    }

    private fun scanRegex(lexer: Lexer) {
        val start = lexer.i
        lexer.i++
        var inCharClass = false
        while (lexer.i < lexer.n) {
            val ch = lexer.source[lexer.i++]
            if (isLineTerminator(ch)) break
            when (ch) {
                '\\' -> if (lexer.i >= lexer.n || isLineTerminator(lexer.source[lexer.i++])) break
                '[' -> inCharClass = true
                ']' -> inCharClass = false
                '/' -> if (!inCharClass) {
                    while (lexer.i < lexer.n && lexer.source[lexer.i].isLetter()) lexer.i++
                    lexer.emit(TokenKind.REGEX, start, lexer.i)
                    return
                }
            }
        }
        // An ambiguous slash must never consume the remainder of a module as unchecked source.
        throw PluginJsFaultException("unterminated_regex_literal")
    }

    private fun scanIdent(lexer: Lexer) {
        val start = lexer.i
        var decoded: StringBuilder? = null
        while (lexer.i < lexer.n) {
            val ch = lexer.source[lexer.i]
            when {
                isIdentPart(ch) -> {
                    decoded?.append(ch)
                    lexer.i++
                }
                ch == '\\' -> {
                    if (decoded == null) decoded = StringBuilder(lexer.source.substring(start, lexer.i))
                    appendIdentifierEscape(lexer, decoded)
                }
                else -> break
            }
        }
        val name = decoded?.toString() ?: lexer.source.substring(start, lexer.i)
        // Reserve host names before rewriting anything, including names in nested scopes and export lists.
        if (name in RESERVED_RUNTIME_IDENTIFIERS) throw PluginJsFaultException("reserved_runtime_identifier")
        lexer.emit(TokenKind.IDENT, start, lexer.i, name)
    }

    private fun appendIdentifierEscape(lexer: Lexer, decoded: StringBuilder) {
        if (lexer.source.getOrNull(lexer.i + 1) != 'u') throw PluginJsFaultException("invalid_identifier_escape")
        val (code, next) = readHexEscape(lexer.source, lexer.i + 1, "invalid_identifier_escape")
        if (code < 128 && !isIdentPart(code.toChar())) throw PluginJsFaultException("invalid_identifier_escape")
        lexer.i = next
        decoded.appendCodePointValue(code)
    }

    private fun readHexEscape(source: String, escape: Int, reason: String): Pair<Int, Int> {
        val unicode = source[escape] == 'u'
        val braced = unicode && source.getOrNull(escape + 1) == '{'
        val start = escape + if (braced) 2 else 1
        val end = when {
            braced -> source.indexOf('}', start)
            unicode -> start + 4
            else -> start + 2
        }
        if (end <= start || end > source.length) throw PluginJsFaultException(reason)
        var code = 0
        for (index in start until end) {
            code = code * 16 + (source[index].digitToIntOrNull(16) ?: throw PluginJsFaultException(reason))
            if (code > 0x10FFFF) throw PluginJsFaultException(reason)
        }
        return code to if (braced) end + 1 else end
    }

    private fun StringBuilder.appendCodePointValue(code: Int) {
        if (code <= 0xFFFF) {
            append(code.toChar())
        } else {
            val offset = code - 0x10000
            append((0xD800 + (offset shr 10)).toChar())
            append((0xDC00 + (offset and 0x3FF)).toChar())
        }
    }

    private fun isIdentPart(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_' || ch == '$'

    private fun scanNumber(lexer: Lexer) {
        val start = lexer.i
        lexer.i++
        while (lexer.i < lexer.n && isNumberPart(lexer.source[lexer.i])) {
            lexer.i += if (isExponentSign(lexer.source, lexer.i)) 2 else 1
        }
        lexer.emit(TokenKind.NUMBER, start, lexer.i)
    }

    private fun isNumberPart(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_' || ch == '.'

    private fun isExponentSign(source: String, idx: Int): Boolean {
        if (idx + 1 >= source.length) return false
        val ch = source[idx]
        val next = source[idx + 1]
        return (ch == 'e' || ch == 'E') && (next == '+' || next == '-')
    }

    private fun scanPunct(lexer: Lexer) {
        val ch = lexer.source[lexer.i]
        if (lexer.templateBraceStack.isNotEmpty()) {
            val top = lexer.templateBraceStack.lastIndex
            if (ch == '{') lexer.templateBraceStack[top]++
            else if (ch == '}') lexer.templateBraceStack[top]--
        }
        val start = lexer.i
        val width = matchOperatorWidth(lexer.source, start)
        lexer.i += width
        lexer.emit(TokenKind.PUNCT, start, lexer.i)
    }

    private fun matchOperatorWidth(source: String, start: Int): Int {
        val n = source.length
        return when {
            start + 4 <= n && source.substring(start, start + 4) in FOUR_CHAR_OPS -> 4
            start + 3 <= n && source.substring(start, start + 3) in THREE_CHAR_OPS -> 3
            start + 2 <= n && source.substring(start, start + 2) in TWO_CHAR_OPS -> 2
            else -> 1
        }
    }
}
