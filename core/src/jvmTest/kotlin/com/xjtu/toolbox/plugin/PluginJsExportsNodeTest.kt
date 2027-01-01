package com.xjtu.toolbox.plugin

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

class PluginJsExportsNodeTest {
    @Test
    fun preservesNativeDefaultNamesSnapshotsAndLiveBindings() {
        val modules = listOf(
            "export default class { static seen = this.name; }",
            "export default (class { static seen = this.name; });",
            "export default function () {}",
            "export default async function* () {}",
            "export default () => 42;",
            "export default (function () { return () => 42; })();",
            "export default function main() {} export function openPage() { main = () => 1; }",
            "let n = 1; export { n as default }; export function openPage() { n++; }",
            """
                const Object = null;
                export let render;
                export { render as draw };
                export let count = 1;
                export default count;
                export function openPage() { render = () => 'ready'; count++; }
            """.trimIndent(),
        ).joinToString(",\n") { source ->
            "[${JsonPrimitive(source)}, ${JsonPrimitive(PluginJsTranspiler.moduleScript(source))}]"
        }
        val script = """
            const vm = require('node:vm');
            const assert = require('node:assert/strict');
            function inspect(mod) {
              const initialDefault = mod.default;
              const read = () => [
                typeof mod.default === 'function' ? mod.default.name : mod.default,
                mod.default === initialDefault, mod.default.seen, mod.count,
                mod.render?.(), mod.draw?.(), Object.keys(mod).sort()
              ];
              const before = read();
              mod.openPage?.();
              return JSON.stringify([before, read()]);
            }
            (async () => {
              for (const [source, guarded] of [$modules]) {
                const original = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'));
                const context = { __dzhzExports: Object.create(null), __dzhz_tick() {} };
                vm.runInNewContext(guarded, context, { timeout: 1000 });
                assert.equal(inspect(context.__dzhzExports), inspect(original), source);
              }
            })().catch(error => { console.error(error); process.exitCode = 1; });
        """.trimIndent()
        val node = try {
            ProcessBuilder("node", "-").redirectErrorStream(true).start()
        } catch (_: IOException) {
            println("Skipping module export comparison: node binary not found")
            return
        }
        try {
            node.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(script) }
            assertTrue(node.waitFor(15, TimeUnit.SECONDS), "Node module comparison timed out")
            assertEquals(0, node.exitValue(), node.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } finally {
            node.destroyForcibly()
        }
    }
}
