package com.xjtu.toolbox.plugin

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

class PluginJsGuardBoundariesJvmTest {
    @Test
    fun nestedInitializersKeepFunctionNamesAndGuardEvaluatedExpressions() {
        val depth = 16_000
        val open = "(".repeat(depth)
        val close = ")".repeat(depth)
        val code = PluginJsTranspiler.transpile(
            "class Example { value = ${open}0${close}; callback = ${open}() => 1${close}; }",
        )
        assertTrue("value = void __dzhz_tick() ? void 0 : ${open}0${close}" in code)
        assertTrue("callback = ${open}() => void __dzhz_tick() ? void 0 : 1${close}" in code)
    }

    @Test
    fun keywordFieldsDoNotHideRealDoLoopsInMethodsOrStaticBlocks() {
        val code = PluginJsTranspiler.transpile(
            "class C { do = () => 1; static { do n++; while (n < 3); } run() { do {} while (false); } }",
        )
        assertTrue("do = () =>" in code)
        assertTrue("do { __dzhz_tick(); n++;" in code)
        assertTrue("do { __dzhz_tick();} while" in code)
    }

    @Test
    fun guardedClassFieldsAndLoopBoundariesMatchNativeJavaScript() {
        val cases = buildList {
            add(
                """
                class State {
                  do = /* field */ ((() => 1));
                  static while = 2;
                  #for = 3;
                  catch;
                  read() { let n = 0; do n++; while (n < 2); return this.#for + n; }
                }
                const state = new State();
                globalThis.result = [state.do.name, state.do(), State.while, state.read(), 'catch' in state];
                """.trimIndent(),
            )
            for (next in listOf("++n", "--n", "!n++", "~n++", "{ n++ }")) {
                add("let i = 0, n = 0; while (i < 3) i = i + 1\n$next\nglobalThis.result = [i, n];")
                add("let i = 0, n = 0; function step() { i++; } while (i < 3) step()\n$next\nglobalThis.result = [i, n];")
                add("let i = 0, n = 0; const obj = {do: 1}; while (i++ < 3) n += obj.do\n$next\nglobalThis.result = n;")
            }
            for (expression in listOf("fn\n(4)", "values\n[0]", "8\n+ 2", "8\n- 2", "8\n/ 2", "8 +\n++n")) {
                add("let i = 0, n = 0, total = 0; const fn = x => x, values = [7]; " +
                    "while (i++ < 2) total += $expression\nglobalThis.result = [total, n];")
            }
            add("let i = 0, f; while (i++ < 1) f = function ()\n{ return 2; }\nglobalThis.result = f();")
            add("let i = 0, C; while (i++ < 1) C = class\n{ value = 3; }\nglobalThis.result = new C().value;")
        }
        val pairs = cases.joinToString(",\n") { source ->
            "[${JsonPrimitive(source)}, ${JsonPrimitive(PluginJsTranspiler.moduleScript(source))}]"
        }
        val script = """
            const vm = require('node:vm');
            const assert = require('node:assert/strict');
            function evaluate(source) {
              const context = { __dzhz_tick() {} };
              vm.runInNewContext(source, context, {timeout: 1000});
              return JSON.stringify(context.result);
            }
            for (const [original, guarded] of [$pairs]) {
              assert.equal(evaluate(guarded), evaluate('"use strict";\n' + original), original);
            }
            console.log('ok');
        """.trimIndent()
        val process = try {
            ProcessBuilder("node", "-").redirectErrorStream(true).start()
        } catch (_: IOException) {
            println("Skipping JavaScript comparison: node binary not found")
            return
        }
        try {
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(script) }
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "Node comparison timed out")
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertEquals(0, process.exitValue(), output)
            assertEquals("ok", output.trim())
        } finally {
            process.destroyForcibly()
        }
    }
}
