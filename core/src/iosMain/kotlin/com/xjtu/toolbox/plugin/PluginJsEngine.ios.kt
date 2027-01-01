@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalAtomicApi::class)

package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.posix.size_t
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.JavaScriptCore.JSClassCreate
import platform.JavaScriptCore.JSClassDefinition
import platform.JavaScriptCore.JSClassRef
import platform.JavaScriptCore.JSClassRelease
import platform.JavaScriptCore.JSContextGetGlobalObject
import platform.JavaScriptCore.JSContextRef
import platform.JavaScriptCore.JSEvaluateScript
import platform.JavaScriptCore.JSGlobalContextCreate
import platform.JavaScriptCore.JSGlobalContextRef
import platform.JavaScriptCore.JSGlobalContextRelease
import platform.JavaScriptCore.JSObjectCallAsFunction
import platform.JavaScriptCore.JSObjectGetPrivate
import platform.JavaScriptCore.JSObjectGetProperty
import platform.JavaScriptCore.JSObjectMake
import platform.JavaScriptCore.JSObjectMakeError
import platform.JavaScriptCore.JSObjectRef
import platform.JavaScriptCore.JSObjectSetProperty
import platform.JavaScriptCore.JSPropertyAttributes
import platform.JavaScriptCore.JSStringCreateWithUTF8CString
import platform.JavaScriptCore.JSStringGetMaximumUTF8CStringSize
import platform.JavaScriptCore.JSStringGetUTF8CString
import platform.JavaScriptCore.JSStringRef
import platform.JavaScriptCore.JSStringRelease
import platform.JavaScriptCore.JSValueIsNull
import platform.JavaScriptCore.JSValueIsUndefined
import platform.JavaScriptCore.JSValueMakeBoolean
import platform.JavaScriptCore.JSValueMakeFromJSONString
import platform.JavaScriptCore.JSValueMakeNumber
import platform.JavaScriptCore.JSValueMakeString
import platform.JavaScriptCore.JSValueMakeUndefined
import platform.JavaScriptCore.JSValueProtect
import platform.JavaScriptCore.JSValueRef
import platform.JavaScriptCore.JSValueRefVar
import platform.JavaScriptCore.JSValueToBoolean
import platform.JavaScriptCore.JSValueToNumber
import platform.JavaScriptCore.JSValueToObject
import platform.JavaScriptCore.JSValueToStringCopy
import platform.JavaScriptCore.JSValueUnprotect
import platform.JavaScriptCore.kJSClassAttributeNoAutomaticPrototype
import platform.JavaScriptCore.kJSPropertyAttributeDontDelete
import platform.JavaScriptCore.kJSPropertyAttributeReadOnly
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_sync

/**
 * iOS `JavaScriptCore` implementation of [PluginJsEngine].
 *
 * Each plugin instance gets an isolated `JSGlobalContextRef` (unique context group) using the pure C
 * JavaScriptCore API, driven on a dedicated serial GCD queue with non-blocking Promise callbacks so
 * `suspend` host bridge calls never deadlock the JS queue. Synchronous exceptions are captured via
 * `exc.ptr` and Promise rejections via the bootstrap wrapper. No DOM, `fetch`, `require`, `process`,
 * or `window` globals are injected.
 *
 * Loop and function checkpoints injected by [PluginJsTranspiler] enforce a cooperative budget.
 * Cancellation also reaches queued work and Promise continuations. It cannot preempt a native JSC
 * operation that does not reach a checkpoint.
 */
class IosJscPluginJsEngine : PluginJsEngine {
    override val name: String = "ios-jsc"
    override val version: String = "jsc-1"

    override fun createInstance(
        meta: PluginJsMeta,
        limits: PluginJsLimits,
        bridge: PluginJsHostBridge,
    ): PluginJsSandboxInstance = IosJscSandboxInstance(meta, limits, bridge)
}

private class HostFnBox(
    val invoke: (
        ctx: JSContextRef,
        argc: Int,
        argv: CPointer<JSValueRefVar>?,
        exc: CPointer<JSValueRefVar>?,
    ) -> JSValueRef?,
)

private val hostFnCallCallback = staticCFunction {
    ctx: JSContextRef?,
    function: JSObjectRef?,
    _: JSObjectRef?,
    argumentCount: size_t,
    arguments: CPointer<JSValueRefVar>?,
    exception: CPointer<JSValueRefVar>?,
    ->
    if (ctx == null || function == null) return@staticCFunction null
    val raw = JSObjectGetPrivate(function) ?: return@staticCFunction JSValueMakeUndefined(ctx)
    raw.asStableRef<HostFnBox>().get().invoke(ctx, argumentCount.toInt(), arguments, exception)
}

private val hostFnFinalizeCallback = staticCFunction { obj: JSObjectRef? ->
    if (obj == null) return@staticCFunction
    val raw = JSObjectGetPrivate(obj) ?: return@staticCFunction
    raw.asStableRef<HostFnBox>().dispose()
}

private data class JsCallOutcome(
    val ok: Boolean,
    val payload: String,
    val kind: String,
)

// Kotlin heap references and native argument arrays are not JavaScriptCore GC roots.
private class TemporaryJsValues(private val ctx: JSContextRef) {
    private val values = mutableListOf<JSValueRef>()

    fun keep(value: JSValueRef?): JSValueRef {
        if (value == null) throw PluginJsFaultException("jsc_value_allocation_failed")
        JSValueProtect(ctx, value)
        values.add(value)
        return value
    }

    fun release() {
        for (value in values) JSValueUnprotect(ctx, value)
    }
}

private inline fun withTemporaryJsValues(ctx: JSContextRef, block: TemporaryJsValues.() -> Unit) {
    val roots = TemporaryJsValues(ctx)
    try {
        roots.block()
    } finally {
        roots.release()
    }
}

private class IosJscSandboxInstance(
    meta: PluginJsMeta,
    private val limits: PluginJsLimits,
    private val bridge: PluginJsHostBridge,
) : PluginJsSandboxInstance {
    private val queueId = NEXT_QUEUE_ID.addAndFetch(1L)
    private val jsQueue = dispatch_queue_create("com.xjtu.toolbox.plugin.js.${meta.pluginId}.$queueId", null)
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Any()
    private val pendingCalls = mutableMapOf<Long, PendingCall>()
    private var nextCallId = 1L
    private val trackedMemoryBytes = AtomicLong(0L)

    // Keep the budget alive for the work on jsQueue, even after its Kotlin waiter is gone.
    private class ActiveCallState(
        val callId: Long?,
        val deadlineMs: Long,
        @Volatile var userGesture: Boolean,
    ) {
        @Volatile var cancelled = false
        @Volatile private var succeeded = false
        var ticks = 0L // Only accessed on jsQueue, including when resolving a Promise.

        fun expired(): Boolean = cancelled || nowMs() >= deadlineMs

        fun finish(ok: Boolean) {
            userGesture = false
            if (ok && !expired()) succeeded = true else cancelled = true
        }

        fun canDeliver(): Boolean = !cancelled && (succeeded || !expired())

        // A returned action may still have outstanding host requests. A detached continuation
        // gets one bounded, non-privileged turn. Its own nested requests share that budget.
        fun continuation(timeoutMs: Long): ActiveCallState? = when {
            !canDeliver() -> null
            succeeded -> ActiveCallState(null, nowMs() + timeoutMs, userGesture = false)
            else -> this
        }
    }

    private class PendingCall(
        val state: ActiveCallState,
        val result: CompletableDeferred<JsCallOutcome>,
    )

    private var currentCall: ActiveCallState? = null

    @Volatile private var closed = false
    @Volatile private var released = false

    private var globalCtx: JSGlobalContextRef? = null
    private var awaitCallFn: JSObjectRef? = null
    private var resolveInvokeFn: JSObjectRef? = null

    init {
        var initError: Throwable? = null
        val metaJson = buildJsonObject {
            put("pluginId", meta.pluginId)
            put("versionCode", meta.versionCode)
            put("hostVersionCode", meta.hostVersionCode)
            put("platform", meta.platform)
            put("isDarkTheme", meta.isDarkTheme)
            put("primaryColor", meta.primaryColor)
        }.toString()

        dispatch_sync(jsQueue) {
            autoreleasepool {
                try {
                    trackAllocatedBytes(metaJson.encodeToByteArray().size.toLong() + BOOTSTRAP_FACTORY_JS.encodeToByteArray().size.toLong())
                    initializeOnQueue(metaJson)
                } catch (e: Throwable) {
                    cleanupOnQueue()
                    initError = e
                }
            }
        }
        initError?.let {
            bridgeScope.cancel()
            throw it
        }
    }

    private fun initializeOnQueue(metaJson: String) {
        val ctx = JSGlobalContextCreate(null)
            ?: throw PluginJsFaultException("jsc_context_create_failed")
        globalCtx = ctx

        val globalObj = JSContextGetGlobalObject(ctx)
            ?: throw PluginJsFaultException("jsc_global_object_unavailable")

        val fnClass = createHostFnClass()
        try {
            val propAttrs: JSPropertyAttributes =
                kJSPropertyAttributeReadOnly.toUInt() or kJSPropertyAttributeDontDelete.toUInt()
            registerGlobalHostFunctions(ctx, globalObj, fnClass, propAttrs)

            installBootstrapHandles(ctx, fnClass, metaJson)
        } finally {
            JSClassRelease(fnClass)
        }
    }

    private fun registerGlobalHostFunctions(
        ctx: JSContextRef,
        globalObj: JSObjectRef,
        fnClass: JSClassRef,
        propAttrs: JSPropertyAttributes,
    ) {
        registerHasCapabilityHostFunction(ctx, globalObj, fnClass, propAttrs)
        registerInvalidateHostFunction(ctx, globalObj, fnClass, propAttrs)
        registerTickHostFunction(ctx, globalObj, fnClass, propAttrs)
        registerIsFatalHostFunction(ctx, globalObj, fnClass, propAttrs)
    }

    private fun registerHasCapabilityHostFunction(
        ctx: JSContextRef,
        globalObj: JSObjectRef,
        fnClass: JSClassRef,
        propAttrs: JSPropertyAttributes,
    ) {
        val hasCapObj = makeHostFn(ctx, fnClass) { c, argc, argv, exc ->
            if (!checkAliveAndDeadline(c, exc)) return@makeHostFn JSValueMakeUndefined(c)
            JSValueMakeBoolean(c, bridge.hasCapability(readStringArg(c, argc, argv, 0)))
        }
        setProperty(ctx, globalObj, "__host_has_capability", hasCapObj, propAttrs)
    }

    private fun registerInvalidateHostFunction(
        ctx: JSContextRef,
        globalObj: JSObjectRef,
        fnClass: JSClassRef,
        propAttrs: JSPropertyAttributes,
    ) {
        val invalidateObj = makeHostFn(ctx, fnClass) { c, argc, argv, exc ->
            if (!checkAliveAndDeadline(c, exc)) return@makeHostFn JSValueMakeUndefined(c)
            bridge.onInvalidate(readStringArg(c, argc, argv, 0), readLongArg(c, argc, argv, 1))
            JSValueMakeUndefined(c)
        }
        setProperty(ctx, globalObj, "__host_invalidate", invalidateObj, propAttrs)
    }

    private fun registerTickHostFunction(
        ctx: JSContextRef,
        globalObj: JSObjectRef,
        fnClass: JSClassRef,
        propAttrs: JSPropertyAttributes,
    ) {
        val tickObj = makeHostFn(ctx, fnClass) { c, _, _, exc ->
            val call = currentCall
            if (call == null || ++call.ticks > MAX_TICKS_PER_CALL) {
                throwFatalJsError(c, exc, "timeout")
                return@makeHostFn JSValueMakeUndefined(c)
            }
            val maskedTicks = call.ticks and TICK_DEADLINE_MASK
            if (maskedTicks == 0L || closed || call.cancelled) {
                checkAliveAndDeadline(c, exc)
            }
            JSValueMakeUndefined(c)
        }
        setProperty(ctx, globalObj, PluginJsTranspiler.TICK_FN, tickObj, propAttrs)
    }

    private fun registerIsFatalHostFunction(
        ctx: JSContextRef,
        globalObj: JSObjectRef,
        fnClass: JSClassRef,
        propAttrs: JSPropertyAttributes,
    ) {
        val isFatalObj = makeHostFn(ctx, fnClass) { c, argc, argv, _ ->
            JSValueMakeBoolean(c, isFatalJsError(c, argc, argv))
        }
        setProperty(ctx, globalObj, PluginJsTranspiler.IS_FATAL_FN, isFatalObj, propAttrs)
    }

    private fun extractFirstJsObject(
        ctx: JSContextRef,
        argc: Int,
        argv: CPointer<JSValueRefVar>?,
    ): JSObjectRef? {
        if (argc < 1 || argv == null) return null
        val arg = argv[0] ?: return null
        if (JSValueIsUndefined(ctx, arg) || JSValueIsNull(ctx, arg)) return null
        return JSValueToObject(ctx, arg, null)
    }

    private fun isFatalJsError(
        ctx: JSContextRef,
        argc: Int,
        argv: CPointer<JSValueRefVar>?,
    ): Boolean {
        val obj = extractFirstJsObject(ctx, argc, argv) ?: return false
        val flag = withJsString(FATAL_FLAG_PROP) { prop ->
            JSObjectGetProperty(ctx, obj, prop, null)
        }
        return flag != null && JSValueToBoolean(ctx, flag)
    }

    private fun makeInvokeAsyncFn(ctx: JSContextRef, fnClass: JSClassRef): JSObjectRef =
        makeHostFn(ctx, fnClass) { c, argc, argv, exc ->
            if (!checkAliveAndDeadline(c, exc)) return@makeHostFn JSValueMakeUndefined(c)
            val reqId = readLongArg(c, argc, argv, 0)
            val owner = currentCall ?: return@makeHostFn JSValueMakeUndefined(c)
            launchHostInvoke(
                owner = owner,
                inUserGesture = owner.userGesture,
                reqId = reqId,
                capId = readStringArg(c, argc, argv, 1),
                method = readStringArg(c, argc, argv, 2),
                argsJson = readStringArg(c, argc, argv, 3, defaultValue = "{}"),
            )
            JSValueMakeUndefined(c)
        }

    private fun makeCallDoneFn(ctx: JSContextRef, fnClass: JSClassRef): JSObjectRef =
        makeHostFn(ctx, fnClass) { c, argc, argv, _ ->
            val outcome = JsCallOutcome(
                ok = argc > 1 && JSValueToBoolean(c, argv?.get(1)),
                payload = readStringArg(c, argc, argv, 2),
                kind = readStringArg(c, argc, argv, 3, defaultValue = "value"),
            )
            val callId = readLongArg(c, argc, argv, 0)
            completeCall(callId, outcome)
            JSValueMakeUndefined(c)
        }

    private fun installBootstrapHandles(
        ctx: JSContextRef,
        fnClass: JSClassRef,
        metaJson: String,
    ) = withTemporaryJsValues(ctx) {
        val invokeAsyncObj = keep(makeInvokeAsyncFn(ctx, fnClass))
        val callDoneObj = keep(makeCallDoneFn(ctx, fnClass))
        val metaValue = keep(
            withJsString(metaJson) { JSValueMakeFromJSONString(ctx, it) }
                ?: throw PluginJsFaultException("jsc_meta_parse_failed"),
        )
        val factoryVal = keep(evaluateRaw(ctx, BOOTSTRAP_FACTORY_JS, "bootstrap.js"))
        val factoryObj = toObjectOrThrow(ctx, factoryVal, "jsc_bootstrap_not_object")
        val handlesVal = callObject(
            ctx = ctx,
            fnObj = factoryObj,
            args = arrayOf(invokeAsyncObj, callDoneObj, metaValue),
            label = "jsc_bootstrap_failed",
        )
        val handlesObj = toObjectOrThrow(ctx, keep(handlesVal), "jsc_bootstrap_handles_invalid")
        val awaitFn = toObjectOrThrow(ctx, getProperty(ctx, handlesObj, "awaitCall"), "jsc_missing_await_call")
        val resolveFn = toObjectOrThrow(ctx, getProperty(ctx, handlesObj, "resolveInvoke"), "jsc_missing_resolve_invoke")
        JSValueProtect(ctx, awaitFn)
        JSValueProtect(ctx, resolveFn)
        awaitCallFn = awaitFn
        resolveInvokeFn = resolveFn
    }

    private fun launchHostInvoke(
        owner: ActiveCallState,
        inUserGesture: Boolean,
        reqId: Long,
        capId: String,
        method: String,
        argsJson: String,
    ) {
        if (closed) return
        bridgeScope.launch {
            val (ok, payload) = try {
                if (!owner.canDeliver()) false to "timeout"
                else true to bridge.invoke(capId, method, argsJson, inUserGesture)
            } catch (e: CancellationException) {
                if (closed) throw e
                false to "invoke_cancelled"
            } catch (e: Throwable) {
                false to (e.message ?: "invoke_failed")
            }
            if (closed) return@launch
            dispatch_async(jsQueue) {
                autoreleasepool {
                    if (closed || released) return@autoreleasepool
                    val ctx = globalCtx ?: return@autoreleasepool
                    val resolveFn = resolveInvokeFn ?: return@autoreleasepool
                    val continuation = owner.continuation(limits.asyncTimeoutMs)
                    val expired = continuation == null
                    if (expired) owner.callId?.let {
                        completeCall(it, JsCallOutcome(ok = false, payload = "timeout", kind = "error"))
                    }
                    val previous = currentCall
                    currentCall = continuation
                    try {
                        runCatching {
                            withTemporaryJsValues(ctx) {
                                callObject(
                                    ctx = ctx,
                                    fnObj = resolveFn,
                                    args = arrayOf(
                                        keep(JSValueMakeNumber(ctx, reqId.toDouble())),
                                        keep(if (expired) JSValueMakeUndefined(ctx) else JSValueMakeBoolean(ctx, ok)),
                                        keep(kotlinStringToJsValue(ctx, if (expired) "" else payload)),
                                    ),
                                    label = "jsc_resolve_invoke",
                                )
                            }
                        }
                    } finally {
                        currentCall = previous
                    }
                }
            }
        }
    }

    private fun checkAliveAndDeadline(ctx: JSContextRef, exc: CPointer<JSValueRefVar>?): Boolean {
        val reason = when {
            closed -> "plugin_closed"
            currentCall?.expired() != false -> "timeout"
            else -> return true
        }
        if (exc != null) {
            throwFatalJsError(ctx, exc, reason)
        }
        return false
    }

    private fun throwFatalJsError(ctx: JSContextRef, exc: CPointer<JSValueRefVar>?, reason: String) {
        if (exc == null) return
        withTemporaryJsValues(ctx) {
            val errMsg = keep(kotlinStringToJsValue(ctx, reason))
            val errObj = memScoped {
                val errArgs = allocArray<JSValueRefVar>(1).also { it[0] = errMsg }
                JSObjectMakeError(ctx, 1uL, errArgs, null)
            }
            if (errObj != null) {
                keep(errObj)
                withJsString(FATAL_FLAG_PROP) { prop ->
                    val flagAttrs = kJSPropertyAttributeReadOnly.toUInt() or kJSPropertyAttributeDontDelete.toUInt()
                    JSObjectSetProperty(
                        ctx,
                        errObj,
                        prop,
                        JSValueMakeBoolean(ctx, true),
                        flagAttrs,
                        null,
                    )
                }
            }
            exc[0] = errObj
        }
    }

    private fun trackAllocatedBytes(delta: Long) {
        if (delta == 0L) return
        while (true) {
            val current = trackedMemoryBytes.load()
            val next = (current + delta).coerceAtLeast(0L)
            if (trackedMemoryBytes.compareAndSet(current, next)) return
        }
    }

    private fun createHostFnClass(): JSClassRef = memScoped {
        val def = alloc<JSClassDefinition>()
        def.version = 0
        def.attributes = kJSClassAttributeNoAutomaticPrototype.toUInt()
        def.className = "DzhzHostFn".cstr.ptr
        def.callAsFunction = hostFnCallCallback
        def.finalize = hostFnFinalizeCallback
        JSClassCreate(def.ptr) ?: throw PluginJsFaultException("jsc_class_create_failed")
    }

    private fun makeHostFn(
        ctx: JSContextRef,
        jsClass: JSClassRef,
        invoke: (
            ctx: JSContextRef,
            argc: Int,
            argv: CPointer<JSValueRefVar>?,
            exc: CPointer<JSValueRefVar>?,
        ) -> JSValueRef?,
    ): JSObjectRef {
        val ref = StableRef.create(HostFnBox(invoke))
        val obj = JSObjectMake(ctx, jsClass, ref.asCPointer())
        if (obj == null) {
            ref.dispose()
            throw PluginJsFaultException("jsc_function_create_failed")
        }
        return obj
    }

    private fun completeCall(callId: Long, outcome: JsCallOutcome) {
        // A saved Promise can complete a different export from the one currently on jsQueue.
        val pending = synchronizedBlock(stateLock) { pendingCalls.remove(callId) } ?: return
        pending.state.finish(outcome.ok)
        pending.result.complete(outcome)
    }

    private fun failAllPending(reason: String) {
        val snapshot = synchronizedBlock(stateLock) {
            pendingCalls.values.toList().also { pendingCalls.clear() }
        }
        val err = PluginJsFaultException(reason)
        for (pending in snapshot) {
            pending.state.finish(false)
            pending.result.completeExceptionally(err)
        }
    }

    private suspend fun invokeExport(
        fnName: String,
        argsJson: String,
        timeoutMs: Long,
        userGesture: Boolean = false,
    ): JsCallOutcome {
        if (closed) throw PluginJsFaultException("plugin_closed")
        val deferred = CompletableDeferred<JsCallOutcome>()
        val (callId, call) = synchronizedBlock(stateLock) {
            val id = nextCallId++
            val state = ActiveCallState(id, nowMs() + timeoutMs, userGesture)
            pendingCalls[id] = PendingCall(state, deferred)
            id to state
        }

        val callArgBytes = argsJson.encodeToByteArray().size.toLong()
        trackAllocatedBytes(callArgBytes)

        dispatch_async(jsQueue) {
            autoreleasepool {
                if (closed || released) {
                    completeCall(callId, JsCallOutcome(ok = false, payload = "plugin_closed", kind = "error"))
                    return@autoreleasepool
                }
                val ctx = globalCtx
                val awaitFn = awaitCallFn
                if (ctx == null || awaitFn == null) {
                    completeCall(callId, JsCallOutcome(ok = false, payload = "jsc_closed", kind = "error"))
                    return@autoreleasepool
                }
                if (call.expired()) {
                    completeCall(callId, JsCallOutcome(ok = false, payload = "timeout", kind = "error"))
                    return@autoreleasepool
                }
                val previous = currentCall
                currentCall = call
                try {
                    withTemporaryJsValues(ctx) {
                        callObject(
                            ctx = ctx,
                            fnObj = awaitFn,
                            args = arrayOf(
                                keep(JSValueMakeNumber(ctx, callId.toDouble())),
                                keep(kotlinStringToJsValue(ctx, fnName)),
                                keep(kotlinStringToJsValue(ctx, argsJson)),
                            ),
                            label = fnName,
                        )
                    }
                } catch (e: Throwable) {
                    completeCall(callId, JsCallOutcome(ok = false, payload = e.message ?: "js_error", kind = "error"))
                } finally {
                    currentCall = previous
                }
            }
        }

        val outcome = try {
            deferred.await()
        } catch (e: CancellationException) {
            call.cancelled = true
            throw e
        } finally {
            call.userGesture = false
            trackAllocatedBytes(-callArgBytes)
            synchronizedBlock(stateLock) { pendingCalls.remove(callId) }
        }
        if (!outcome.ok) {
            if (outcome.payload == "timeout") {
                throw PluginJsTimeoutException("js_timeout:$fnName")
            }
            throw PluginJsFaultException(outcome.payload)
        }
        return outcome
    }

    override suspend fun evaluateModule(
        source: String,
        entryName: String,
        cachedBytecode: ByteArray?,
    ): ByteArray? {
        if (closed) throw PluginJsFaultException("plugin_closed")
        val transpiled = PluginJsTranspiler.moduleScript(source)
        val sourceBytes = source.encodeToByteArray().size.toLong() + transpiled.encodeToByteArray().size.toLong()
        trackAllocatedBytes(sourceBytes)
        val deferred = CompletableDeferred<Unit>()
        val call = ActiveCallState(null, nowMs() + limits.asyncTimeoutMs, userGesture = false)

        dispatch_async(jsQueue) {
            autoreleasepool {
                if (closed || released) {
                    deferred.completeExceptionally(PluginJsFaultException("plugin_closed"))
                    return@autoreleasepool
                }
                val ctx = globalCtx
                if (ctx == null) {
                    deferred.completeExceptionally(PluginJsFaultException("jsc_closed"))
                    return@autoreleasepool
                }
                if (call.expired()) {
                    deferred.completeExceptionally(PluginJsTimeoutException("js_timeout:evaluateModule"))
                    return@autoreleasepool
                }
                val previous = currentCall
                currentCall = call
                try {
                    evaluateRaw(ctx, transpiled, entryName)
                    call.finish(true)
                    deferred.complete(Unit)
                } catch (e: Throwable) {
                    call.finish(false)
                    deferred.completeExceptionally(
                        e as? PluginJsFaultException ?: PluginJsFaultException(e.message ?: "js_eval_failed"),
                    )
                } finally {
                    currentCall = previous
                }
            }
        }

        try {
            deferred.await()
        } catch (e: CancellationException) {
            call.cancelled = true
            throw e
        }
        // Apple's public JavaScriptCore API does not expose serializable bytecode caches.
        return null
    }

    override suspend fun openPage(pageId: String, sessionId: String) {
        val argsJson = buildJsonArray {
            add(JsonPrimitive(pageId))
            add(JsonPrimitive(sessionId))
        }.toString()
        invokeExport("openPage", argsJson, limits.uiTimeoutMs)
    }

    override suspend fun render(sessionId: String): String {
        val argsJson = buildJsonArray {
            add(JsonPrimitive(sessionId))
        }.toString()
        return invokeExport("render", argsJson, limits.uiTimeoutMs).payload
    }

    override suspend fun onAction(
        sessionId: String,
        seq: Long,
        actionId: String,
        value: String?,
        userGesture: Boolean,
    ): String? {
        val argsJson = buildJsonArray {
            add(JsonPrimitive(sessionId))
            add(JsonPrimitive(seq))
            add(JsonPrimitive(actionId))
            if (value == null) add(JsonNull) else add(JsonPrimitive(value))
        }.toString()
        val outcome = invokeExport("onAction", argsJson, limits.uiTimeoutMs, userGesture = userGesture)
        return if (outcome.kind == "undefined" || outcome.kind == "null") null else outcome.payload
    }

    override suspend fun onBack(sessionId: String): Boolean {
        val argsJson = buildJsonArray {
            add(JsonPrimitive(sessionId))
        }.toString()
        return invokeExport("onBack", argsJson, limits.uiTimeoutMs).payload == "true"
    }

    override suspend fun onLifecycle(sessionId: String, event: String) {
        val argsJson = buildJsonArray {
            add(JsonPrimitive(sessionId))
            add(JsonPrimitive(event))
        }.toString()
        invokeExport("onLifecycle", argsJson, limits.uiTimeoutMs)
    }

    override suspend fun executeTool(name: String, argsJson: String): String {
        val packed = buildJsonArray {
            add(JsonPrimitive(name))
            add(JsonPrimitive(argsJson))
        }.toString()
        return invokeExport("executeTool", packed, limits.asyncTimeoutMs).payload
    }

    override suspend fun onReminderElapsed(endsAtMs: Long) {
        val argsJson = buildJsonArray {
            add(JsonPrimitive(endsAtMs))
        }.toString()
        invokeExport("onReminderElapsed", argsJson, limits.asyncTimeoutMs)
    }

    // Tracked script, bootstrap, metadata, and active payload memory (public JSC API lacks per-context heap stats).
    override fun memoryUsageBytes(): Long = trackedMemoryBytes.load()

    override fun close() {
        if (closed) return
        closed = true
        bridgeScope.cancel()
        failAllPending("plugin_closed")
        dispatch_async(jsQueue) {
            autoreleasepool {
                cleanupOnQueue()
            }
        }
    }

    private fun cleanupOnQueue() {
        if (released) return
        released = true
        val ctx = globalCtx
        if (ctx != null) {
            awaitCallFn?.let { JSValueUnprotect(ctx, it) }
            resolveInvokeFn?.let { JSValueUnprotect(ctx, it) }
        }
        awaitCallFn = null
        resolveInvokeFn = null
        globalCtx = null
        if (ctx != null) {
            JSGlobalContextRelease(ctx)
        }
        trackedMemoryBytes.store(0L)
    }

    private companion object {
        val NEXT_QUEUE_ID = AtomicLong(0L)
        const val FATAL_FLAG_PROP = "__dzhzFatal"
        const val MAX_TICKS_PER_CALL = 500_000L
        const val TICK_DEADLINE_MASK = 0x3FFL
        fun readStringArg(
            ctx: JSContextRef,
            argc: Int,
            argv: CPointer<JSValueRefVar>?,
            index: Int,
            defaultValue: String = "",
        ): String = if (argc > index) jsValueToKotlinString(ctx, argv?.get(index)) else defaultValue

        fun readLongArg(
            ctx: JSContextRef,
            argc: Int,
            argv: CPointer<JSValueRefVar>?,
            index: Int,
        ): Long = if (argc > index) JSValueToNumber(ctx, argv?.get(index), null).toLong() else 0L

        private val BOOTSTRAP_PART_1 = """
            (function(invokeAsync, callDone, rawMeta) {
              const pending = new Map();
              let nextId = 1;
              Object.defineProperty(globalThis, "__dzhzExports", {
                value: Object.create(null),
                writable: false,
                enumerable: false,
                configurable: false
              });
              Object.defineProperty(globalThis, "__host_meta", {
                value: Object.freeze(rawMeta),
                writable: false,
                enumerable: false,
                configurable: false
              });
              Object.defineProperty(globalThis, "__host_invoke", {
                value: function(cap, method, argsJson) {
                  return new Promise(function(resolve, reject) {
                    const reqId = nextId++;
                    pending.set(reqId, { resolve: resolve, reject: reject });
                    const payload = argsJson == null
                      ? "{}"
                      : (typeof argsJson === "string" ? argsJson : JSON.stringify(argsJson));
                    invokeAsync(reqId, String(cap), String(method), payload);
                  });
                },
                writable: false,
                enumerable: false,
                configurable: false
              });
        """.trimIndent()

        private val BOOTSTRAP_DYNAMIC_CODE_LOCK = """
              const origFnProto = Function.prototype;
              const origAsyncFnProto = Object.getPrototypeOf(async function() {});
              const origGenFnProto = Object.getPrototypeOf(function*() {});
              const origAsyncGenFnProto = Object.getPrototypeOf(async function*() {});
              function blockDynamicCode() {
                throw new Error("dynamic_code_disabled");
              }
              function lockCtor(proto) {
                if (!proto) return;
                Object.defineProperty(proto, "constructor", {
                  value: blockDynamicCode,
                  writable: false,
                  enumerable: false,
                  configurable: false
                });
              }
              Object.defineProperty(globalThis, "eval", {
                value: blockDynamicCode,
                writable: false,
                enumerable: false,
                configurable: false
              });
              Object.defineProperty(globalThis, "Function", {
                value: blockDynamicCode,
                writable: false,
                enumerable: false,
                configurable: false
              });
              lockCtor(origFnProto);
              lockCtor(origAsyncFnProto);
              lockCtor(origGenFnProto);
              lockCtor(origAsyncGenFnProto);
              function resolveInvoke(reqId, ok, payload) {
                const entry = pending.get(reqId);
                if (!entry) return;
                pending.delete(reqId);
                if (ok === undefined) return; // Drop expired work without running plugin callbacks.
                if (ok) entry.resolve(payload);
                else entry.reject(new Error(payload));
              }
        """.trimIndent()

        private val BOOTSTRAP_PART_2 = """
              function awaitCall(callId, fnName, argsJson) {
                const fn = globalThis.__dzhzExports[fnName];
                if (typeof fn !== "function") {
                  callDone(callId, true, fnName === "onBack" ? "false" : "", fnName === "onBack" ? "value" : "undefined");
                  return;
                }
                function finishOk(val) {
                  if (fnName === "onBack") {
                    callDone(callId, true, val ? "true" : "false", "value");
                  } else if (val === undefined) {
                    callDone(callId, true, "", "undefined");
                  } else if (val === null) {
                    callDone(callId, true, "", "null");
                  } else {
                    callDone(callId, true, String(val), "value");
                  }
                }
                function finishErr(err) {
                  const msg = err && err.message ? String(err.message) : String(err);
                  callDone(callId, false, msg, "error");
                }
                try {
                  const args = JSON.parse(argsJson);
                  const out = fn.apply(undefined, args);
                  if (out && typeof out.then === "function") {
                    out.then(finishOk, finishErr);
                  } else {
                    finishOk(out);
                  }
                } catch (err) {
                  finishErr(err);
                }
              }
              return { awaitCall: awaitCall, resolveInvoke: resolveInvoke };
            })
        """.trimIndent()

        val BOOTSTRAP_FACTORY_JS: String = BOOTSTRAP_PART_1 + "\n" + BOOTSTRAP_DYNAMIC_CODE_LOCK + "\n" + BOOTSTRAP_PART_2

        fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

        inline fun <R> withJsString(text: String, block: (JSStringRef) -> R): R {
            val jsStr = JSStringCreateWithUTF8CString(text)
                ?: throw PluginJsFaultException("jsc_string_alloc_failed")
            try {
                return block(jsStr)
            } finally {
                JSStringRelease(jsStr)
            }
        }

        fun kotlinStringToJsValue(ctx: JSContextRef, text: String): JSValueRef? =
            withJsString(text) { JSValueMakeString(ctx, it) }

        fun jsValueToKotlinString(ctx: JSContextRef?, value: JSValueRef?): String {
            if (ctx == null || value == null || JSValueIsUndefined(ctx, value) || JSValueIsNull(ctx, value)) {
                return ""
            }
            val jsStr = JSValueToStringCopy(ctx, value, null) ?: return ""
            try {
                val maxSize = JSStringGetMaximumUTF8CStringSize(jsStr)
                if (maxSize <= 1uL) return ""
                return memScoped {
                    val buf = allocArray<ByteVar>(maxSize.toInt())
                    val written = JSStringGetUTF8CString(jsStr, buf, maxSize)
                    if (written <= 1uL) "" else buf.readBytes((written - 1uL).toInt()).decodeToString()
                }
            } finally {
                JSStringRelease(jsStr)
            }
        }

        fun setProperty(
            ctx: JSContextRef,
            target: JSObjectRef,
            name: String,
            value: JSValueRef?,
            attributes: JSPropertyAttributes,
        ) = memScoped {
            val exc = alloc<JSValueRefVar>()
            exc.value = null
            withJsString(name) { prop ->
                JSObjectSetProperty(ctx, target, prop, value, attributes, exc.ptr)
            }
            exc.value?.takeUnless { JSValueIsUndefined(ctx, it) }?.let {
                throw PluginJsFaultException(jsValueToKotlinString(ctx, it))
            }
        }

        fun getProperty(ctx: JSContextRef, target: JSObjectRef, name: String): JSValueRef? = memScoped {
            val exc = alloc<JSValueRefVar>()
            exc.value = null
            val result = withJsString(name) { prop ->
                JSObjectGetProperty(ctx, target, prop, exc.ptr)
            }
            exc.value?.takeUnless { JSValueIsUndefined(ctx, it) }?.let {
                throw PluginJsFaultException(jsValueToKotlinString(ctx, it))
            }
            result
        }

        fun toObjectOrThrow(ctx: JSContextRef, value: JSValueRef?, error: String): JSObjectRef = memScoped {
            if (value == null || JSValueIsUndefined(ctx, value) || JSValueIsNull(ctx, value)) {
                throw PluginJsFaultException(error)
            }
            val exc = alloc<JSValueRefVar>()
            exc.value = null
            val obj = JSValueToObject(ctx, value, exc.ptr)
            exc.value?.takeUnless { JSValueIsUndefined(ctx, it) }?.let {
                throw PluginJsFaultException(jsValueToKotlinString(ctx, it))
            }
            obj ?: throw PluginJsFaultException(error)
        }

        fun evaluateRaw(ctx: JSContextRef, script: String, sourceUrl: String): JSValueRef? = memScoped {
            val exc = alloc<JSValueRefVar>()
            exc.value = null
            val result = withJsString(script) { scriptRef ->
                withJsString(sourceUrl) { urlRef ->
                    JSEvaluateScript(ctx, scriptRef, null, urlRef, 1, exc.ptr)
                }
            }
            exc.value?.takeUnless { JSValueIsUndefined(ctx, it) }?.let {
                throw PluginJsFaultException(jsValueToKotlinString(ctx, it))
            }
            result
        }

        fun callObject(
            ctx: JSContextRef,
            fnObj: JSObjectRef,
            args: Array<JSValueRef?>,
            label: String,
        ): JSValueRef? = memScoped {
            val exc = alloc<JSValueRefVar>()
            exc.value = null
            val argPtr = if (args.isEmpty()) null else {
                allocArray<JSValueRefVar>(args.size).also { arr ->
                    for (i in args.indices) arr[i] = args[i]
                }
            }
            val result = JSObjectCallAsFunction(
                ctx,
                fnObj,
                null,
                args.size.toULong(),
                argPtr,
                exc.ptr,
            )
            exc.value?.takeUnless { JSValueIsUndefined(ctx, it) }?.let {
                val msg = jsValueToKotlinString(ctx, it)
                if (msg == "timeout") throw PluginJsTimeoutException("js_timeout:$label")
                throw PluginJsFaultException(msg)
            }
            result
        }
    }
}
