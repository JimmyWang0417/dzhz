package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

class PluginJsTranspilerTest {
    private fun assertLiveBinding(code: String, exported: String, local: String = exported) {
        val getter = "globalThis.Object.defineProperty(globalThis.__dzhzExports, ${JsonPrimitive(exported)}, " +
            "{ enumerable: true, get: () => $local });"
        assertTrue(getter in code, code)
    }

    @Test
    fun ignoresExportKeywordsInsideStringsTemplatesCommentsAndRegexes() {
        val source = """
            const s1 = "export function fake1() {}";
            const s2 = 'export const fake2 = 1;';
            // export function fakeComment() {}
            /* export { fakeBlock } */
            const tpl = `before ${'$'}{(() => { const inner = "export let x = 1"; return inner; })()} export const fakeTpl = 2;`;
            const rx = /export\s+default\s+foo/gi;
            export async function render(sessionId) {
              return tpl + s1 + s2 + rx.source;
            }
        """.trimIndent()

        val result = PluginJsTranspiler.transpileDetailed(source)
        assertEquals(listOf("render" to "render"), result.exports)
        assertLiveBinding(result.code, "render")
        assertTrue(result.code.contains(""""export function fake1() {}""""))
        assertTrue(result.code.contains("""'export const fake2 = 1;'"""))
        assertTrue(result.code.contains("""// export function fakeComment() {}"""))
        assertTrue(result.code.contains("""/* export { fakeBlock } */"""))
        assertTrue(result.code.contains("""/export\s+default\s+foo/gi"""))
        for (fake in listOf("fake1", "fake2", "fakeBlock", "fakeTpl")) {
            assertFalse("""defineProperty(globalThis.__dzhzExports, "$fake",""" in result.code)
        }
    }

    @Test
    fun rewritesMultilineExportListAndDefaultAndConst() {
        val source = """
            function helper() { return 1; }
            const value = 42;
            export {
              helper,
              value as answer,
            };
            export const version = "1.0";
            export default function main() { return helper(); }
        """.trimIndent()

        val result = PluginJsTranspiler.transpileDetailed(source)
        assertTrue(Pair("helper", "helper") in result.exports)
        assertTrue(Pair("answer", "value") in result.exports)
        assertTrue(Pair("version", "version") in result.exports)
        assertLiveBinding(result.code, "helper")
        assertLiveBinding(result.code, "answer", "value")
        assertLiveBinding(result.code, "version")
        assertLiveBinding(result.code, "default", "main")
    }

    @Test
    fun preservesNamedDefaultBindingsAndInfersAnonymousDefaultNames() {
        for (decl in listOf("function main() {}", "async function* main() {}", "class main extends Base {}")) {
            val result = PluginJsTranspiler.transpileDetailed("export default $decl\nexport const alias = main;")
            assertEquals(listOf("default" to "main", "alias" to "alias"), result.exports)
            assertTrue(result.code.trimStart().startsWith(decl.substringBefore('{')))
            assertLiveBinding(result.code, "default", "main")
        }
        for (expr in listOf("function () {}", "class extends Base {}", "async () => 1", "{ value: 1 }")) {
            val result = PluginJsTranspiler.transpileDetailed("export default $expr;")
            assertTrue(result.exports.isEmpty())
            assertTrue(result.code.startsWith("globalThis.__dzhzExports.default = ({default:"))
        }
    }

    @Test
    fun exportsEveryBindingInListsAndDestructuringPatterns() {
        val source = """
            export const openPage = (a, b) => {}, render = () => "{}";
            export let {key: local, x = f(1, 2), [key()]: [head, , ...tail], ...rest} = source,
                [first, {name: nested = [1, 2]}] = other;
            export var a, b = choose(1, 2), c = {x: 1, y: 2}
            const ignored = 0, alsoIgnored = 1;
        """.trimIndent()
        val names = listOf("openPage", "render", "local", "x", "head", "tail", "rest", "first", "nested", "a", "b", "c")
        val result = PluginJsTranspiler.transpileDetailed(source)
        assertEquals(names.map { it to it }, result.exports)
        for (name in names) assertLiveBinding(result.code, name)
        assertTrue(result.code.contains("""(a, b) => { __dzhz_tick();"""))
    }

    @Test
    fun ignoresCommasInsideTemplateSubstitutionsAndStopsAtTheNextStatement() {
        val source = """
            export const text = `value ${'$'}{x, y}`, second = 2
            export let {a, b,} = pair, [head, ,] = list
            let local = 1, unused = 2;
        """.trimIndent()
        val names = listOf("text", "second", "a", "b", "head")
        assertEquals(names.map { it to it }, PluginJsTranspiler.transpileDetailed(source).exports)
    }

    @Test
    fun rejectsTopLevelImportAndReexport() {
        assertFailsWith<PluginJsFaultException> {
            PluginJsTranspiler.transpile("""
                import {
                  foo,
                  bar
                } from "./other.mjs";
                export function openPage() {}
            """.trimIndent())
        }
        assertFailsWith<PluginJsFaultException> {
            PluginJsTranspiler.transpile("""export { foo } from "./other.mjs";""")
        }
    }

    @Test
    fun instrumentsLoopsFunctionsArrowsAndGuardsCatchBlocks() {
        val source = """
            export function run() {
              for (let i = 0; i < 10; i++) {
                console.log(i);
              }
              while (cond()) singleStmt();
              do {
                step();
              } while (more());
              const fn = () => {
                try {
                  work();
                } catch (err) {
                  return null;
                }
                try {
                  work2();
                } catch {
                  return null;
                }
              };
              return fn();
            }
        """.trimIndent()

        val out = PluginJsTranspiler.transpile(source)
        // Instrumented function, for, braceless while, do, and arrow bodies.
        val tickCount = Regex("""__dzhz_tick\(\);""").findAll(out).count()
        assertEquals(5, tickCount, "Expected 5 __dzhz_tick() injections, got:\n$out")
        // Braceless while wrapped cleanly.
        assertTrue(out.contains("while (cond()) { __dzhz_tick(); singleStmt(); }"))
        // Both named and optional catch blocks guarded against swallowing fatal errors.
        assertTrue(out.contains("if (__dzhz_is_fatal(err)) throw err;"))
        assertTrue(out.contains("catch (__dzhz_err) { if (__dzhz_is_fatal(__dzhz_err)) throw __dzhz_err;"))
    }

    @Test
    fun visitsConditionsOfBothBracedAndSingleStatementDoLoops() {
        for (body in listOf("{ step(); }", "step();")) {
            val out = PluginJsTranspiler.transpile(
                "do $body while ((() => { while (ready()) step(); return more(); })()); done();",
            )
            assertTrue(out.contains("do { __dzhz_tick(); step(); } while ((() => { __dzhz_tick();"))
            assertTrue(out.contains("while (ready()) { __dzhz_tick(); step(); } return more(); })()); done();"))
            val err = assertFailsWith<PluginJsFaultException> {
                PluginJsTranspiler.transpile("do $body while (eval);")
            }
            assertEquals("dynamic_code_disabled", err.reason)
        }
    }

    @Test
    fun rejectsReservedHostGuardIdentifiersRegardlessOfSpelling() {
        val names = listOf("__dzhz_tick", "__dzhz_is_fatal", """\u005f_dzhz_tick""", """__dzhz_is_fat\u{61}l""")
        for (name in names) {
            for (source in listOf("let $name;", "function f($name) {}", "const {x: $name} = value;")) {
                val err = assertFailsWith<PluginJsFaultException> { PluginJsTranspiler.transpile(source) }
                assertEquals("reserved_runtime_identifier", err.reason)
            }
        }
        val safe = """/* __dzhz_tick */ const note = "__dzhz_is_fatal"; const rx = /__dzhz_tick/;"""
        assertEquals(safe, PluginJsTranspiler.transpile(safe))
        assertFailsWith<PluginJsFaultException> {
            PluginJsTranspiler.transpile("// note\u2028let __dzhz_tick;")
        }
    }

    @Test
    fun normalizesEscapedIdentifiersForValidationAndPreservesSourceSpelling() {
        val source = """export const r\u{65}nder = 1, open\u0050age = 2;"""
        val result = PluginJsTranspiler.transpileDetailed(source)
        assertEquals(listOf("render" to "render", "openPage" to "openPage"), result.exports)
        assertTrue(result.code.contains(source.removePrefix("export ")))
        assertFailsWith<PluginJsFaultException> { PluginJsTranspiler.transpile("""const \u{110000} = 1;""") }
    }

    @Test
    fun checksFatalErrorsBeforeDestructuringAndRestoresModuleStrictMode() {
        val code = PluginJsTranspiler.moduleScript("try { step(); } catch ({message}) { record(message); }")
        assertTrue(code.startsWith("\"use strict\";\n"))
        assertTrue(code.contains("if (__dzhz_is_fatal(__dzhz_err)) throw __dzhz_err;"))
        assertTrue(code.contains("try { throw __dzhz_err; } catch ({message}) { record(message); } }"))
    }

    @Test
    fun keepsSwitchAndLabelledStatementsSeparateFromFollowingStatements() {
        for (body in listOf("switch (get()) { case 1: break; }", "label: { step(); }", "a: b: if (ready()) { step(); }")) {
            val out = PluginJsTranspiler.transpile("while (more()) $body done();")
            assertEquals("while (more()) { __dzhz_tick(); $body } done();", out)
        }
    }

    @Test
    fun treatsOfAsAnOperandExceptAtTheSeparatorOfAForOfHeader() {
        val source = """
            const of = 8, half = of / 2;
            const next = obj.of / 2, end = obj.return / 2;
            for (let i = of / 2; i > 0; i--) step();
            for (const x of /\d/.exec(text)) step();
            for (const of of /"/.exec(text)) step();
            for (const x of of / 2) step();
            for (const [x] of /eval/.exec(text)) step();
            while (ready()) step();
        """.trimIndent()
        val code = PluginJsTranspiler.transpile(source)
        assertEquals(6, code.split("__dzhz_tick();").size - 1, code)
        assertTrue(code.contains("const of = 8, half = of / 2;"))
        assertTrue(code.contains("""for (const x of /\d/.exec(text)) { __dzhz_tick(); step(); }"""))
        assertTrue(code.contains("""for (const of of /"/.exec(text)) { __dzhz_tick(); step(); }"""))
        assertTrue(code.endsWith("while (ready()) { __dzhz_tick(); step(); }"))
    }

    @Test
    fun rejectsUnterminatedLiteralsAndKeepsSlashContextAcrossSwitchCases() {
        for (source in listOf("const x = /open", "const x = 'open", "/* open")) {
            assertFailsWith<PluginJsFaultException> { PluginJsTranspiler.transpile(source) }
        }
        val source = """switch (x) { case a ? 1 : 2: {} /eval/.test(s); break; default: {} /\d/.test(s); }"""
        assertEquals(source, PluginJsTranspiler.transpile(source))
    }

    @Test
    fun instrumentsConciseArrowsAndEveryMethodBodyIncludingAccessors() {
        val source = """
            const fn = n => x => n + x;
            const obj = { f() {}, get value() {}, set value(v) {}, ["name"]() {} };
            class Example {
              constructor() {}
              static async run() {}
              *iter() {}
              get state() {}
              set state(value) {}
              #hidden() {}
            }
        """.trimIndent()
        val code = PluginJsTranspiler.transpile(source)
        assertEquals(12, code.split("__dzhz_tick()").size - 1, code)
        assertEquals(10, code.split("{ __dzhz_tick();").size - 1, code)
    }

    @Test
    fun addsSeparatorsToAnonymousDefaultDeclarationsOnly() {
        for (decl in listOf("function () {}", "async function* () {}", "class extends base({}) {}")) {
            val code = PluginJsTranspiler.transpile("export default $decl\n(run)();")
            assertTrue(code.contains("}}).default;\n(run)();"), code)
        }
        val expression = PluginJsTranspiler.transpile("export default (function () { return 1; })();")
        assertTrue(expression.contains("return 1; })()}).default;"), expression)
    }

    @Test
    fun endsABareReturnBeforeTheNextLineInALoop() {
        val out = PluginJsTranspiler.transpile("while (ready()) if (bad) return\nfinish();")
        assertEquals("while (ready()) { __dzhz_tick(); if (bad) return }\nfinish();", out)
        val oneLine = PluginJsTranspiler.transpile("while (ready()) if (bad) return result;\nfinish();")
        assertTrue(oneLine.contains("if (bad) return result; }\nfinish();"))
        val split = PluginJsTranspiler.transpile("while (ready()) if (bad)\nreturn result;\nfinish();")
        assertTrue(split.contains("if (bad)\nreturn result; }\nfinish();"))
    }

    @Test
    fun checksClassFieldsAndDefaultParametersBeforeTheBody() {
        val source = """
            class Box {
              static initial = select(1, 2);
              #state = compute();
              [key()] = active ? this.#state : 0;
              constructor(x = initial()) { this.value = x; }
            }
            const Derived = class extends Box { label = getLabel(); };
            const fn = (value = fallback()) => value;
        """.trimIndent()
        val code = PluginJsTranspiler.transpile(source)
        val guard = "void __dzhz_tick() ? void 0 :"
        for (initializer in listOf("select(1, 2)", "compute()", "active ? this.#state : 0", "initial()", "getLabel()", "fallback()")) {
            assertTrue(code.contains("= $guard $initializer"), code)
        }
        assertTrue(code.contains("this.value = x;"), code)
        val fromFactory = PluginJsTranspiler.transpile("class Example extends factory.class() { run() {} }")
        assertTrue(fromFactory.contains("run() { __dzhz_tick();"), fromFactory)
    }

    @Test
    fun visitsEveryNestedArrayOrObjectParameterDefault() {
        val source = """
            const f = ([a = start(), [{deep: [b = middle()]}]]) => a + b;
            function run({pairs: [[c = next()]]}, [d = end()] = []) {}
            class C { call([e = load()]) {} }
        """.trimIndent()
        val code = PluginJsTranspiler.transpile(source)
        for (initializer in listOf("start()", "middle()", "next()", "end()", "[]", "load()")) {
            assertTrue(code.contains("= void __dzhz_tick() ? void 0 : $initializer"), code)
        }
        val nested = PluginJsTranspiler.transpile("const fn = ([x = call(y = 1)]) => { const z = 2; return x; };")
        assertTrue(nested.contains("call(y = 1)"), nested)
        assertTrue(nested.contains("const z = 2;"), nested)
        val keyed = PluginJsTranspiler.transpile("function f([{[key()]: [v = read()]}]) {}")
        assertTrue(keyed.contains("[ void __dzhz_tick() ? void 0 :key()]"), keyed)
        assertTrue(keyed.contains("v = void __dzhz_tick() ? void 0 : read()"), keyed)
    }

    @Test
    fun preservesAnonymousDefinitionsAndGuardsImmediateCalls() {
        val source = """
            class Registry {
              cb = () => 1;
              handler = function () {};
              result = function () {}.call(getContext());
              next = (n => n)(getValue());
            }
        """.trimIndent()
        val code = PluginJsTranspiler.transpile(source)
        assertTrue(code.contains("cb = () =>"), code)
        assertTrue(code.contains("handler = function () { __dzhz_tick();"), code)
        assertTrue(code.contains("result = void __dzhz_tick() ? void 0 : function ()"), code)
        assertTrue(code.contains("next = void __dzhz_tick() ? void 0 : (n =>"), code)
        val unknownName = assertFailsWith<PluginJsFaultException> {
            PluginJsTranspiler.transpile("class Example { [getName()] = class {}; }")
        }
        assertEquals("unsupported_computed_class_initializer", unknownName.reason)
    }

    @Test
    fun allowsMethodsNamedLikeDynamicCodeButRejectsTheGlobals() {
        val code = PluginJsTranspiler.transpile("const obj = { eval() { return 1; } }; class C { Function() {} }")
        assertTrue(code.contains("eval() { __dzhz_tick(); return 1; }"))
        assertTrue(code.contains("Function() { __dzhz_tick();"))
        for (name in listOf("eval", "Function", "globalThis.eval")) {
            assertFailsWith<PluginJsFaultException> { PluginJsTranspiler.transpile("const actual = $name;") }
        }
    }

    @Test
    fun decodesQuotedExportNamesAndQuotesTheGeneratedProperty() {
        val source = """
            const f = 1;
            export { f as "r\u0065nder", f as 'op\x65nPage', f as "a\nb", f as "c\u{1F4E6}", f as "plain" };
        """.trimIndent()
        val result = PluginJsTranspiler.transpileDetailed(source)
        assertEquals(listOf("render", "openPage", "a\nb", "c📦", "plain"), result.exports.map { it.first })
        assertLiveBinding(result.code, "a\nb", "f")
        assertFailsWith<PluginJsFaultException> { PluginJsTranspiler.transpile("""export { f as "\xQQ" };""") }
    }

    @Test
    fun treatsDivisionAfterIdentifiersAndNumbersAsDivisionNotRegex() {
        val source = """
            export function calc(a, b) {
              const x = a / b;
              const y = 100 / 5 / 2;
              return x + y;
            }
        """.trimIndent()

        val result = PluginJsTranspiler.transpileDetailed(source)
        assertEquals(listOf("calc" to "calc"), result.exports)
        assertTrue(result.code.contains("const x = a / b;"))
        assertTrue(result.code.contains("const y = 100 / 5 / 2;"))
    }

    @Test
    fun recognizesRegexBodiesAfterControlHeadsIncludingNestedCallsAndComments() {
        val source = """
            if (true) /eval/.test("eval");
            while /* comment */ (ready(next())) /* body */ /Function/.test(value);
            for (let n = 0; n < 2; n++) /AsyncFunction/.test(text);
        """.trimIndent()
        val out = PluginJsTranspiler.transpile(source)
        assertTrue(out.contains("""if (true) /eval/.test("eval");"""))
        assertTrue(out.contains("""{ __dzhz_tick(); /Function/.test(value); }"""))
        assertTrue(out.contains("""{ __dzhz_tick(); /AsyncFunction/.test(text); }"""))
    }

    @Test
    fun recognizesRegexAfterStatementBlocksAndKeepsFollowingGuards() {
        val prefixes = listOf(
            "{}", "if (ok) {}", "try {} catch (error) {}", "function f() {}", "class C {}", "label: {}",
            "switch (v) { default: break; }", "async function* values() {}", "if (ok) { const x = {}; }",
            "run()\nfunction next() {}", "const result = 1\nclass Next {}", "let n = 1\n{}",
        )
        for (prefix in prefixes) {
            val out = PluginJsTranspiler.transpile("""$prefix /* end */ /"/.test(s); while (ready()) step();""")
            assertTrue(out.contains("""/"/.test(s); while (ready()) { __dzhz_tick(); step(); }"""), out)
        }
        val escaped = """if (true) {} /\d/.test("1");"""
        assertEquals(escaped, PluginJsTranspiler.transpile(escaped))
    }

    @Test
    fun preservesDivisionAfterObjectsAndExpressionBodies() {
        for (value in listOf("{}", "{ nested: {} }", "class {}", "class C extends base(Foo) {}", "\n{}")) {
            val source = "const n = $value / 2; while (ready()) step();"
            assertEquals("const n = $value / 2; while (ready()) { __dzhz_tick(); step(); }", PluginJsTranspiler.transpile(source))
        }
        for (fn in listOf("function ()", "function named(x = {})", "async function* values()")) {
            val code = PluginJsTranspiler.transpile("const n = $fn {} / 2; while (ready()) step();")
            assertTrue(code.endsWith("} / 2; while (ready()) { __dzhz_tick(); step(); }"), code)
        }
    }

    @Test
    fun preservesDivisionAfterGroupsAndCallsIncludingMethodsNamedLikeControlKeywords() {
        val source = """
            const x = (8 + 4) / 3;
            const y = fn(a) / b / c;
            const z = obj.if(a) / b;
            const w = obj?.while(a) / b;
        """.trimIndent()
        assertEquals(source, PluginJsTranspiler.transpile(source).trim())
    }

    @Test
    fun rewritesExportAfterAsiNewline() {
        val source = "const x = 1\nexport function render() { return \"{}\"; }\nconst y = 2 /*\n*/ export const z = y\n"
        val result = PluginJsTranspiler.transpileDetailed(source)
        assertEquals(listOf("render" to "render", "z" to "z"), result.exports)
        assertLiveBinding(result.code, "render")
        assertLiveBinding(result.code, "z")
    }

    @Test
    fun rejectsEvalAndFunctionDynamicCodeExecution() {
        val cases = listOf(
            """export function run() { return eval("while (true) {}"); }""",
            """export function run() { return globalThis.eval("1+1"); }""",
            """export function run() { return new Function("while (true) {}")(); }""",
            """export function run() { return Function("return 1")(); }""",
            """export function run() { return globalThis.Function("return 1")(); }""",
        )
        for (src in cases) {
            val err = assertFailsWith<PluginJsFaultException> {
                PluginJsTranspiler.transpile(src)
            }
            assertEquals("dynamic_code_disabled", err.reason)
        }

        // Property access on regular objects, object keys, and strings remain allowed.
        val safe = """
            const meta = { eval: true, Function: "label" };
            const note = "eval('x') new Function('y')";
            export function run(obj) { return obj.eval + meta.eval + note.length; }
        """.trimIndent()
        val result = PluginJsTranspiler.transpileDetailed(safe)
        assertEquals(listOf("run" to "run"), result.exports)
    }

    @Test
    fun keepsIfElseCompoundBodyInsideBracelessLoopInstrumentation() {
        val source = """
            export function run(ready, ok, a) {
              while (ready) if (ok) work(); else stop();
              for (let i = 0; i < 3; i++) if (a) { b(); } else c();
            }
        """.trimIndent()
        val out = PluginJsTranspiler.transpile(source)
        assertTrue(
            out.contains("while (ready) { __dzhz_tick(); if (ok) work(); else stop(); }"),
            "Expected while+if/else kept intact, got:\n$out",
        )
        assertTrue(
            out.contains("for (let i = 0; i < 3; i++) { __dzhz_tick(); if (a) { b(); } else c(); }"),
            "Expected for+if/else kept intact, got:\n$out",
        )
    }
}
