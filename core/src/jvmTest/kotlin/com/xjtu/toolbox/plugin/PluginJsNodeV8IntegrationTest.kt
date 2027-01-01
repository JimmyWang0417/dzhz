package com.xjtu.toolbox.plugin

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

class PluginJsNodeV8IntegrationTest {
    private val workerScript = """
        const vm = require("node:vm");
        const readline = require("node:readline");

        let initMeta = null;
        let initCaps = {};
        let initTimeoutMs = 200;
        let context = null;
        let modExports = null;
        let nextReqId = 1;
        const pendingInvokes = new Map();

        function writeMsg(obj) {
          process.stdout.write(JSON.stringify(obj) + "\n");
        }

        // The Kotlin transpiler under test supplies a strict script. vm.Script enforces the actual timeout.

        function createSandbox() {
          const exportsObj = Object.create(null);
          const sandbox = {
            __dzhzExports: exportsObj,
            __dzhz_tick: () => {},
            __dzhz_is_fatal: () => false,
            __host_meta: Object.freeze(initMeta),
            __host_has_capability: (cap) => Boolean(initCaps[cap]),
            __host_invoke: (cap, method, argsJson) => new Promise((resolve, reject) => {
              const reqId = nextReqId++;
              pendingInvokes.set(reqId, { resolve, reject });
              writeMsg({ event: "invoke", reqId, cap: String(cap), method: String(method), argsJson: String(argsJson ?? "{}") });
            }),
            __host_invalidate: (sessionId, appliedSeq) => {
              writeMsg({ event: "invalidate", sessionId: String(sessionId), appliedSeq: Number(appliedSeq ?? 0) });
            },
          };
          context = vm.createContext(sandbox, {
            codeGeneration: { strings: false, wasm: false },
          });
          modExports = exportsObj;
        }

        function runSyncWithTimeout(code, filename) {
          const script = new vm.Script(code, { filename });
          return script.runInContext(context, { timeout: initTimeoutMs });
        }

        function invokeExport(name, args) {
          const fn = modExports && modExports[name];
          if (typeof fn !== "function") return undefined;
          context.__dzhzCallArgs = args;
          context.__dzhzCallFn = fn;
          try {
            return runSyncWithTimeout("__dzhzCallFn.apply(undefined, __dzhzCallArgs)", "host-call.js");
          } finally {
            delete context.__dzhzCallArgs;
            delete context.__dzhzCallFn;
          }
        }

        async function handleCommand(msg) {
          const mem = () => process.memoryUsage().heapUsed;
          try {
            if (msg.cmd === "init") {
              initMeta = msg.meta;
              initCaps = msg.caps || {};
              initTimeoutMs = Number(msg.uiTimeoutMs || 200);
              createSandbox();
              writeMsg({ id: msg.id, ok: true, result: null, memoryBytes: mem() });
            } else if (msg.cmd === "eval") {
              await Promise.resolve(runSyncWithTimeout(String(msg.source), String(msg.entryName || "plugin.mjs")));
              writeMsg({ id: msg.id, ok: true, result: null, memoryBytes: mem() });
            } else if (msg.cmd === "openPage") {
              await Promise.resolve(invokeExport("openPage", [msg.pageId, msg.sessionId]));
              writeMsg({ id: msg.id, ok: true, result: null, memoryBytes: mem() });
            } else if (msg.cmd === "render") {
              const res = await Promise.resolve(invokeExport("render", [msg.sessionId]));
              writeMsg({ id: msg.id, ok: true, result: String(res), memoryBytes: mem() });
            } else if (msg.cmd === "onAction") {
              const res = await Promise.resolve(invokeExport("onAction", [msg.sessionId, msg.seq, msg.actionId, msg.value ?? null]));
              writeMsg({ id: msg.id, ok: true, result: res == null ? null : String(res), memoryBytes: mem() });
            } else if (msg.cmd === "onBack") {
              const res = await Promise.resolve(invokeExport("onBack", [msg.sessionId]));
              writeMsg({ id: msg.id, ok: true, result: Boolean(res), memoryBytes: mem() });
            } else if (msg.cmd === "onLifecycle") {
              await Promise.resolve(invokeExport("onLifecycle", [msg.sessionId, msg.event]));
              writeMsg({ id: msg.id, ok: true, result: null, memoryBytes: mem() });
            } else if (msg.cmd === "executeTool") {
              const res = await Promise.resolve(invokeExport("executeTool", [msg.name, msg.argsJson]));
              writeMsg({ id: msg.id, ok: true, result: String(res ?? ""), memoryBytes: mem() });
            } else if (msg.cmd === "onReminderElapsed") {
              await Promise.resolve(invokeExport("onReminderElapsed", [msg.endsAtMs]));
              writeMsg({ id: msg.id, ok: true, result: null, memoryBytes: mem() });
            } else if (msg.cmd === "memory") {
              writeMsg({ id: msg.id, ok: true, result: mem(), memoryBytes: mem() });
            } else if (msg.cmd === "close") {
              writeMsg({ id: msg.id, ok: true, result: null, memoryBytes: mem() });
              process.exit(0);
            }
          } catch (err) {
            const code = err && err.code ? String(err.code) : "";
            const message = err && err.message ? String(err.message) : String(err);
            writeMsg({ id: msg.id, ok: false, error: message, code, memoryBytes: mem() });
          }
        }

        const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
        rl.on("line", (line) => {
          if (!line.trim()) return;
          const msg = JSON.parse(line);
          if (msg.cmd === "invokeResult") {
            const pending = pendingInvokes.get(msg.reqId);
            if (pending) {
              pendingInvokes.delete(msg.reqId);
              if (msg.ok) pending.resolve(String(msg.result ?? ""));
              else pending.reject(new Error(String(msg.error ?? "invoke_failed")));
            }
            return;
          }
          handleCommand(msg);
        });
    """.trimIndent()

    private val knownCapabilities = listOf("cap.storage", "cap.reminder", "cap.focus_quiet", "cap.feedback")

    private fun isNodeAvailable(): Boolean = try {
        val process = ProcessBuilder("node", "--version").start()
        process.waitFor() == 0
    } catch (_: IOException) {
        false
    }

    @Test
    fun guardedBundleMatchesNativeModuleResultsAndChecksEachCallable() {
        if (!isNodeAvailable()) {
            println("Skipping bundle comparison: node binary not found")
            return
        }
        val source = """
            let value = 0;
            export default function () {}
            (() => { value = 42; })();
            const of = 12;
            export const half = of / 2, initial = value;
            export const choose = flag => flag ? n => n + 1 : n => n - 1;
            export const store = {
              update(x) { value = x; },
              get value() { return value; },
              set value(x) { value = x; }
            };
            export class Counter {
              constructor(n) { this.n = n; }
              add(n) { return this.n += n; }
            }
            export const series = async values => values.map(x => ({ n: x + 1 }));
            export class Fields {
              static first = 3;
              #left = Fields.first;
              total = this.#left > 0 ? this.#left + 2 : 0;
            }
            export const defaults = (n = 4) => n + 1;
            export const nested = ([x = 2, { pair: [[y = 4]] }]) => x + y;
            export const computed = ([{ ["pair"]: [[z = 5]] }]) => z;
            export class Registry {
              static tag = class extends Object { static value = 1; };
              callback = () => 3;
              hook = function () { return 4; };
            }
            export function names(ctor = class {}, cb = () => 1) {
              const entry = new Registry();
              return [ctor.name, cb.name, Registry.tag.name, entry.callback.name, entry.hook.name];
            }
            const hooks = { eval() { return 7; } };
            export { hooks as "h\u006foks" };
            export function count(items) {
              let total = 0;
              for (const item of items) if (item < 0) return
              total += 1;
              return total;
            }
        """.trimIndent()
        val script = """
            const vm = require('node:vm');
            const assert = require('node:assert/strict');
            const source = ${JsonPrimitive(source)};
            const guarded = ${JsonPrimitive(PluginJsTranspiler.moduleScript(source))};
            let ticks = 0;
            const context = vm.createContext({
              __dzhzExports: Object.create(null),
              __dzhz_tick: () => ++ticks,
              __dzhz_is_fatal: () => false
            });
            async function exercise(mod, check) {
              const start = ticks;
              const result = mod.choose(false)(4);
              mod.store.update(12);
              mod.store.value = 13;
              const value = mod.store.value;
              const counter = new mod.Counter(4);
              const sum = counter.add(5);
              const items = await mod.series([1, 2]);
              if (check) assert.equal(ticks - start, 10);
              const total = new mod.Fields().total;
              if (check) assert.equal(ticks - start, 12);
              const fallback = mod.defaults();
              if (check) assert.equal(ticks - start, 14);
              const hook = mod.hooks.eval();
              if (check) assert.equal(ticks - start, 15);
              const nested = mod.nested([undefined, { pair: [[]] }]);
              if (check) assert.equal(ticks - start, 18);
              const computed = mod.computed([{ pair: [[]] }]);
              if (check) assert.equal(ticks - start, 21);
              return JSON.stringify([
                result, mod.initial, mod.half, value, sum, items, mod.count([1, 2]), total, fallback, hook, nested, computed, mod.names()
              ]);
            }
            (async () => {
              const original = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'));
              new vm.Script(guarded).runInContext(context, { timeout: 1000 });
              const expected = await exercise(original, false);
              assert.equal(await exercise(context.__dzhzExports, true), expected);
              console.log('ok');
            })().catch(err => { console.error(err); process.exitCode = 1; });
        """.trimIndent()
        val process = ProcessBuilder("node", "-").redirectErrorStream(true).start()
        try {
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(script) }
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "Node bundle comparison timed out")
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertEquals(0, process.exitValue(), output)
            assertEquals("ok", output.lineSequence().last { it.isNotBlank() })
        } finally {
            process.destroyForcibly()
        }
    }

    private inner class NodeV8SandboxInstance(
        meta: PluginJsMeta,
        limits: PluginJsLimits,
        private val bridge: PluginJsHostBridge,
    ) : PluginJsSandboxInstance {
        // Passing JS via node -e loses embedded quotes on Windows. Keep stdin for the RPC channel.
        private val workerFile = File.createTempFile("dzhz-plugin-worker-", ".cjs").apply {
            deleteOnExit()
            writeText(workerScript)
        }
        private val process = ProcessBuilder("node", "--max-old-space-size=16", workerFile.absolutePath)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        private val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
        private val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
        private var nextCmdId = 1L
        private var lastMemoryBytes = 0L

        init {
            val initPayload = buildJsonObject {
                put("id", nextCmdId++)
                put("cmd", "init")
                put("uiTimeoutMs", limits.uiTimeoutMs)
                put("meta", buildJsonObject {
                    put("pluginId", meta.pluginId)
                    put("versionCode", meta.versionCode)
                    put("hostVersionCode", meta.hostVersionCode)
                    put("platform", meta.platform)
                    put("isDarkTheme", meta.isDarkTheme)
                    put("primaryColor", meta.primaryColor)
                })
                put("caps", buildJsonObject {
                    for (cap in knownCapabilities) {
                        put(cap, bridge.hasCapability(cap))
                    }
                })
            }
            sendSync(initPayload)
        }

        private suspend fun send(payload: JsonObject): JsonObject {
            val expectedId = payload["id"]!!.jsonPrimitive.long
            synchronized(writer) {
                writer.write(payload.toString())
                writer.newLine()
                writer.flush()
            }
            while (true) {
                val line = reader.readLine()
                    ?: throw IllegalStateException("node_worker_eof")
                val msg = Json.parseToJsonElement(line).jsonObject
                when (msg["event"]?.jsonPrimitive?.contentOrNull) {
                    "invoke" -> {
                        val reqId = msg["reqId"]!!.jsonPrimitive.long
                        val cap = msg["cap"]!!.jsonPrimitive.content
                        val method = msg["method"]!!.jsonPrimitive.content
                        val argsJson = msg["argsJson"]!!.jsonPrimitive.content
                        val reply = try {
                            val result = bridge.invoke(cap, method, argsJson, inUserGesture = false)
                            buildJsonObject {
                                put("cmd", "invokeResult")
                                put("reqId", reqId)
                                put("ok", true)
                                put("result", result)
                            }
                        } catch (e: Throwable) {
                            buildJsonObject {
                                put("cmd", "invokeResult")
                                put("reqId", reqId)
                                put("ok", false)
                                put("error", e.message ?: "invoke_failed")
                            }
                        }
                        synchronized(writer) {
                            writer.write(reply.toString())
                            writer.newLine()
                            writer.flush()
                        }
                    }
                    "invalidate" -> {
                        bridge.onInvalidate(
                            msg["sessionId"]!!.jsonPrimitive.content,
                            msg["appliedSeq"]!!.jsonPrimitive.long,
                        )
                    }
                    else -> {
                        if (msg["id"]?.jsonPrimitive?.long == expectedId) {
                            msg["memoryBytes"]?.jsonPrimitive?.long?.let { lastMemoryBytes = it }
                            if (!msg["ok"]!!.jsonPrimitive.boolean) {
                                val code = msg["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val error = msg["error"]?.jsonPrimitive?.contentOrNull ?: "js_error"
                                if (code == "ERR_SCRIPT_EXECUTION_TIMEOUT") {
                                    throw PluginJsTimeoutException(error)
                                }
                                throw IllegalStateException(error)
                            }
                            return msg
                        }
                    }
                }
            }
        }

        private fun sendSync(payload: JsonObject): JsonObject = runBlocking { send(payload) }

        override suspend fun evaluateModule(
            source: String,
            entryName: String,
            cachedBytecode: ByteArray?,
        ): ByteArray? {
            send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "eval")
                    put("source", PluginJsTranspiler.moduleScript(source))
                    put("entryName", entryName)
                },
            )
            return null
        }

        override suspend fun openPage(pageId: String, sessionId: String) {
            send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "openPage")
                    put("pageId", pageId)
                    put("sessionId", sessionId)
                },
            )
        }

        override suspend fun render(sessionId: String): String {
            val res = send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "render")
                    put("sessionId", sessionId)
                },
            )
            return res["result"]!!.jsonPrimitive.content
        }

        override suspend fun onAction(
            sessionId: String,
            seq: Long,
            actionId: String,
            value: String?,
            userGesture: Boolean,
        ): String? {
            val res = send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "onAction")
                    put("sessionId", sessionId)
                    put("seq", seq)
                    put("actionId", actionId)
                    if (value == null) put("value", JsonNull) else put("value", JsonPrimitive(value))
                },
            )
            val resultElem = res["result"]
            return if (resultElem == null || resultElem is JsonNull) null else resultElem.jsonPrimitive.content
        }

        override suspend fun onBack(sessionId: String): Boolean {
            val res = send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "onBack")
                    put("sessionId", sessionId)
                },
            )
            return res["result"]!!.jsonPrimitive.boolean
        }

        override suspend fun onLifecycle(sessionId: String, event: String) {
            send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "onLifecycle")
                    put("sessionId", sessionId)
                    put("event", event)
                },
            )
        }

        override suspend fun executeTool(name: String, argsJson: String): String {
            val res = send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "executeTool")
                    put("name", name)
                    put("argsJson", argsJson)
                },
            )
            return res["result"]!!.jsonPrimitive.content
        }

        override suspend fun onReminderElapsed(endsAtMs: Long) {
            send(
                buildJsonObject {
                    put("id", nextCmdId++)
                    put("cmd", "onReminderElapsed")
                    put("endsAtMs", endsAtMs)
                },
            )
        }

        override fun memoryUsageBytes(): Long = lastMemoryBytes

        override fun close() {
            runCatching {
                writer.write("""{"id":999999,"cmd":"close"}""")
                writer.newLine()
                writer.flush()
            }
            process.destroyForcibly()
        }
    }

    private fun nodeEngine(): PluginJsEngine = object : PluginJsEngine {
        override val name = "node-v8-sandbox"
        override val version = "22"
        override fun createInstance(
            meta: PluginJsMeta,
            limits: PluginJsLimits,
            bridge: PluginJsHostBridge,
        ): PluginJsSandboxInstance = NodeV8SandboxInstance(meta, limits, bridge)
    }

    private fun jsRecord(id: String): PluginRecord = PluginRecord(
        id = id,
        versionCode = 1,
        versionName = "1.0.0",
        enabled = true,
        manifest = PluginManifest(
            id = id,
            name = "V8 Demo",
            type = "js",
            version = "1.0.0",
            versionCode = 1,
            pages = listOf(PluginPageManifest("search", "Search"), PluginPageManifest("pomodoro", "Pomodoro")),
            jsEntry = "plugin.mjs",
            jsRuntime = "js-v1",
        ),
    )

    @Test
    fun realNodeV8SandboxRunsTemplateSearchAndPomodoroAndIsolatesGlobals() = runBlocking {
        if (!isNodeAvailable()) {
            println("Skipping PluginJsNodeV8IntegrationTest: node binary not found")
            return@runBlocking
        }
        val storage = mutableMapOf<String, String>()
        val syncedReminders = mutableListOf<String>()
        val pluginSource = """
            let query = "";
            let timerState = "idle";
            let lastSeq = 0;

            const initial = initialState();
            export default function initialState() { return {openPage: () => {}}; }

            export const { openPage } = initial, render = (sessionId) => {
              const hasProcess = typeof process !== "undefined";
              const hasFetch = typeof fetch !== "undefined";
              const hasRequire = typeof require !== "undefined";
              const hasWindow = typeof window !== "undefined";
              return JSON.stringify({
                type: "column",
                query,
                timerState,
                lastSeq,
                isolated: !hasProcess && !hasFetch && !hasRequire && !hasWindow,
                pluginId: __host_meta.pluginId
              });
            };

            export async function onAction(sessionId, seq, actionId, value) {
              lastSeq = seq;
              if (actionId === "search") {
                query = value || "";
              } else if (actionId === "start_pomodoro") {
                timerState = "番茄钟:25:00";
                await __host_invoke("cap.storage", "write", JSON.stringify({ key: "pomo", value: timerState }));
                if (__host_has_capability("cap.reminder")) {
                  await __host_invoke("cap.reminder", "sync", JSON.stringify({ endsAtMs: 1500000 }));
                }
              } else if (actionId === "load_pomodoro") {
                const raw = await __host_invoke("cap.storage", "read", JSON.stringify({ key: "pomo" }));
                timerState = raw || "empty";
              }
              return render(sessionId);
            }

            export function executeTool(name, argsJson) {
              return JSON.stringify({ tool: name, echo: JSON.parse(argsJson).q });
            }
        """.trimIndent()

        val runtime = PluginJsRuntime(
            engine = nodeEngine(),
            limits = PluginJsLimits(uiTimeoutMs = 200L, asyncTimeoutMs = 5_000L),
            dispatcher = Dispatchers.Default,
        )
        val rec = jsRecord("top.dzhz.v8demo")
        val rendered = mutableListOf<String>()
        try {
            runtime.loadPlugin(rec, pluginSource, "sha-v8") {
                object : PluginJsHostBridge {
                    override fun hasCapability(capId: String) = capId == "cap.storage" || capId == "cap.reminder"
                    override suspend fun invoke(
                        capId: String,
                        method: String,
                        argsJson: String,
                        inUserGesture: Boolean,
                    ): String {
                        val obj = Json.parseToJsonElement(argsJson).jsonObject
                        return when (capId) {
                            "cap.storage" -> {
                                val key = obj["key"]!!.jsonPrimitive.content
                                if (method == "write") {
                                    storage[key] = obj["value"]!!.jsonPrimitive.content
                                    "ok"
                                } else {
                                    storage[key].orEmpty()
                                }
                            }
                            "cap.reminder" -> {
                                syncedReminders += argsJson
                                "ok"
                            }
                            else -> """{"ok":false,"error":"denied"}"""
                        }
                    }

                    override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                }
            }
            val session = runtime.openPageSession(rec.id, "search", onTreeJson = { rendered += it })
            session.start()
            val initial = Json.parseToJsonElement(rendered.last()).jsonObject
            assertTrue(initial["isolated"]!!.jsonPrimitive.boolean)
            assertEquals("top.dzhz.v8demo", initial["pluginId"]!!.jsonPrimitive.content)

            session.dispatchAction("search", "高等数学")
            assertEquals("高等数学", Json.parseToJsonElement(rendered.last()).jsonObject["query"]!!.jsonPrimitive.content)

            session.dispatchAction("search", "线性代数")
            val searchJson = Json.parseToJsonElement(rendered.last()).jsonObject
            assertEquals("线性代数", searchJson["query"]!!.jsonPrimitive.content)
            assertEquals(2L, searchJson["lastSeq"]!!.jsonPrimitive.long)

            session.dispatchAction("start_pomodoro", null)
            assertEquals("番茄钟:25:00", storage["pomo"])
            assertEquals(1, syncedReminders.size)

            session.dispatchAction("load_pomodoro", null)
            assertEquals("番茄钟:25:00", Json.parseToJsonElement(rendered.last()).jsonObject["timerState"]!!.jsonPrimitive.content)

            val toolOut = runtime.executeTool(rec.id, "search", """{"q":"物理"}""")
            assertEquals("物理", Json.parseToJsonElement(toolOut).jsonObject["echo"]!!.jsonPrimitive.content)
        } finally {
            runtime.retirePlugin(rec.id, uninstall = true)
        }
    }

    @Test
    fun realNodeV8InfiniteLoopTimesOutWithin200MsAndTripsCircuitBreaker() = runBlocking {
        if (!isNodeAvailable()) {
            println("Skipping PluginJsNodeV8IntegrationTest: node binary not found")
            return@runBlocking
        }
        val loopSource = """
            export function openPage() {}
            export function render() { return '{"type":"text","text":"ok"}'; }
            export function onAction(sessionId, seq, actionId) {
              if (actionId === "hang") {
                while (true) {}
              }
              return render();
            }
        """.trimIndent()
        val runtime = PluginJsRuntime(
            engine = nodeEngine(),
            limits = PluginJsLimits(uiTimeoutMs = 200L, asyncTimeoutMs = 5_000L, maxConsecutiveTimeouts = 3),
            dispatcher = Dispatchers.Default,
        )
        val rec = jsRecord("top.dzhz.hang")
        val faults = mutableListOf<String>()
        try {
            runtime.loadPlugin(rec, loopSource, "sha-hang") {
                object : PluginJsHostBridge {
                    override fun hasCapability(capId: String) = false
                    override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                    override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                }
            }
            val session = runtime.openPageSession(rec.id, "search", onTreeJson = {}, onFault = { faults += it })
            session.start()

            repeat(3) {
                assertFailsWith<PluginJsTimeoutException> {
                    session.dispatchAction("hang", null)
                }
            }
            assertEquals(1, faults.size)
            assertTrue(faults.single().startsWith("consecutive_timeouts"))
            assertNull(runtime.activeGeneration(rec.id))
        } finally {
            runtime.retirePlugin(rec.id, uninstall = true)
        }
    }
}
