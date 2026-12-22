@file:OptIn(
    kotlin.experimental.ExperimentalNativeApi::class,
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.coroutines.InternalCoroutinesApi::class,
)

package com.xjtu.toolbox.harmony

import androidx.compose.runtime.CompositionLocalProvider
import com.xjtu.toolbox.platform.LocalSkikoWindow
import com.xjtu.toolbox.platform.SkikoWindow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.ComposeArkUIViewController
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.browser.browserBackSteps
import com.xjtu.toolbox.profile.DeviceVerificationResult
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import kotlinx.serialization.json.*
import platform.ArkTS.ArkTS_Napi_NativeModule.napi_env
import platform.ArkTS.ArkTS_Napi_NativeModule.napi_value
import platform.posix.memcpy

// ArkTS owns Web, the picker and all system prompts. Responses are delivered on the UI thread.
object Host {
    lateinit var directory: String
    lateinit var databaseDirectory: String
    val brandColor = androidx.compose.runtime.mutableStateOf<androidx.compose.ui.graphics.Color?>(null)
    private val outgoingLock = SynchronizedObject()
    private val outgoing = ArrayDeque<Pair<Int, ByteArray>>()
    private var wakeup: CPointer<CFunction<() -> Unit>>? = null
    private data class Pending(val result: CompletableDeferred<String>, val browser: PhoneBrowser?)
    private val waiting = mutableMapOf<Int, Pending>()
    private var nextId = 0
    private var nextSignal = 0
    fun newSignalId(): Int = --nextSignal

    private fun enqueue(id: Int, op: String, value: String, body: String? = null) {
        val bytes = buildJsonObject {
            put("id", id)
            put("op", op)
            put("value", value)
            body?.let { put("body", it) }
        }.toString().encodeToByteArray()
        val signal = synchronized(outgoingLock) {
            outgoing.addLast(id to bytes)
            wakeup
        }
        // The bridge may hold its own lock when installing the callback.
        signal?.invoke()
    }
    fun setWakeup(callback: CPointer<CFunction<() -> Unit>>?): Int = synchronized(outgoingLock) {
        wakeup = callback
        if (outgoing.isEmpty()) 0 else 1
    }

    // Before initial restoration the destination identity is unknown. Subsequent intents
    // belong only to the account generation at receipt, including while the vault is locked.
    class Intent(val shared: Boolean, val text: String, val epoch: Long?)
    var restored = false
    private val intents = kotlinx.coroutines.channels.Channel<Intent>(capacity = 8)
    suspend fun nextIntent() = intents.receive()

    // The old controller can still have requests in flight when an Ability is recreated.
    // Its responses cannot be delivered to a new owner. Never recycle request IDs.
    fun detach() {
        OhosBleGatt.detach()
        val pending = waiting.values.map { it.result }
        waiting.clear()
        synchronized(outgoingLock) { outgoing.clear() }
        while (intents.tryReceive().isSuccess) { /* discard unconsumed drafts */ }
        pending.forEach { it.cancel() }
    }
    fun post(op: String, value: String, body: String? = null) = enqueue(0, op, value, body)
    fun notify(message: String) = enqueue(0, "toast", message)

    // enqueueWith may synchronously omit the request under the session owner's lock.
    internal suspend fun call(
        op: String,
        value: String,
        body: String? = null,
        enqueueWith: ((() -> Unit) -> Unit)? = null,
        browser: PhoneBrowser? = null,
    ) = withContext(Dispatchers.Main) {
        val id = ++nextId
        val result = CompletableDeferred<String>()
        var queued = false
        val start = {
            queued = true
            waiting[id] = Pending(result, browser)
            browser?.registered(id)
            enqueue(id, op, value, body)
        }
        if (enqueueWith == null) start() else enqueueWith(start)
        if (!queued) return@withContext ""
        try {
            // The browser lives until its Compose page closes. A long visit is not a timed system action.
            if (browser != null) result.await() else withTimeout(600_000L) { result.await() }
        } finally {
            if (waiting.remove(id) != null) {
                synchronized(outgoingLock) { outgoing.removeAll { it.first == id } }
                enqueue(0, "cancel", id.toString())
            }
        }
    }

    fun observeLocation(id: Int, url: String, raw: String, foreground: Boolean): Boolean =
        waiting[id]?.takeIf { it.result.isActive }?.browser?.observeLocation(id, url, raw, foreground) == true

    fun read(out: CPointer<ByteVar>?, capacity: Int): Int = synchronized(outgoingLock) {
        val bytes = outgoing.firstOrNull()?.second
        if (bytes == null) 0 else {
            if (capacity >= bytes.size && out != null) {
                bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.toULong()) }
                outgoing.removeFirst()
            }
            bytes.size
        }
    }
    fun receive(id: Int, success: Int, value: String) {
        if (id < 0) {
            when (success) {
                in 60..62 -> OhosBleGatt.receive(id, success, value)
                in 30..39 -> HarmonyVideoLane.receive(id, success, value)
                40, 41 -> HarmonyReportViewer.receive(id, success, value)
                else -> GameSurface.receive(id, success, value)
            }
            return
        }
        if (id == 0 && success == 50) {
            brandColor.value = value.toIntOrNull()?.takeIf { it in 0..0xFFFFFF }
                ?.let { androidx.compose.ui.graphics.Color(0xFF000000.toInt() or it) }
            return
        }
        if (id == 0) {
            // A share is always a draft. Deep links still go through XjtuDeepLink's allowlist.
            if (value.length <= 8192) {
                val epoch = if (restored) AccountContext.switchEpoch else null
                intents.trySend(Intent(success == 2, value, epoch))
            }
            return
        }
        if (success >= 10) {
            waiting[id]?.browser?.event(id, success, value)
            return
        }
        val job = waiting.remove(id)?.result ?: return
        when (success) {
            1 -> job.complete(value)
            3 -> job.completeExceptionally(Expired())
            else -> job.completeExceptionally(HostError(value))
        }
    }
}


@CName("DzhzSetWakeup")
fun setHostWakeup(callback: CPointer<CFunction<() -> Unit>>?): Int = Host.setWakeup(callback)

@CName("DzhzRead")
fun read(out: CPointer<ByteVar>?, capacity: Int): Int = Host.read(out, capacity)

@CName("DzhzWebLocation")
fun webLocation(id: Int, url: CPointer<ByteVar>?, raw: CPointer<ByteVar>?, visible: Int): Int = try {
    if (Host.observeLocation(id, url?.toKString().orEmpty(), raw?.toKString().orEmpty(), visible == 1)) 1 else 0
} catch (_: Throwable) { 0 }

@CName("DzhzReceive")
fun receive(id: Int, success: Int, value: CPointer<ByteVar>?) = Host.receive(id, success, value?.toKString().orEmpty())

internal const val feedbackVersionLabel = "$PHONE_VERSION ($PHONE_CODE)"

/** One root fallback per controller. Page and overlay handlers belong to CPF. */
internal class RootBack {
    var action: (() -> Boolean)? = null
}

private var currentBack: RootBack? = null

private fun detachController() {
    currentBack?.action = null
    currentBack = null
    com.xjtu.toolbox.feedback.FeedbackApi.config = null
    com.xjtu.toolbox.community.communityClient?.close()
    com.xjtu.toolbox.community.communityClient = null
    com.xjtu.toolbox.feedback.publicFeedbackClient = null
    GameSurface.detach()
    HarmonyVideoLane.detach()
    com.xjtu.toolbox.game.OhosGameAudio.foreground(false)
    Host.detach()
}

@CName("DzhzBack")
fun dispatchPhoneBack(): Int = try {
    if (currentBack?.action?.invoke() == true) 1 else 0
} catch (_: Throwable) {
    // Never propagate a Kotlin exception through the C ABI.
    0
}

/** Inspect an in-memory batch preceding the current history entry. */
@CName("DzhzWebBackSteps")
fun webBackSteps(history: CPointer<ByteVar>?): Int = try {
    val entries = Json.parseToJsonElement(history?.toKString().orEmpty()).jsonArray
    browserBackSteps(entries.size, 1) { (entries[it] as? JsonPrimitive)?.contentOrNull } ?: 0
} catch (_: Throwable) {
    0
}

// CPF 1.12.0-0.1.0 updates containerSize on surface changes but leaves containerDpSize
// at zero. MIUIX uses the latter to constrain sheets. Remove when CPF supplies live dp bounds.
private class PhoneWindowInfo(
    private val source: WindowInfo,
    private val density: Density,
) : WindowInfo by source {
    override val containerDpSize: DpSize
        get() {
            val dp = source.containerDpSize
            if (dp.isSpecified && dp.width.value > 0f && dp.height.value > 0f) return dp
            val px = source.containerSize
            if (px.width <= 0 || px.height <= 0) return DpSize.Zero
            return with(density) { DpSize(px.width.toDp(), px.height.toDp()) }
        }
}

// Lease identifiers stay unique across controller replacement, including delayed disposal.
private var nextScreenOwner = 0L

private class PhoneWindow(private val owner: RootBack) : SkikoWindow {
    override val useShortEdge = true

    override fun haptic(feel: com.xjtu.toolbox.ui.HapticFeel) {
        if (currentBack === owner) Host.post("deviceHaptic", feel.name)
    }

    override fun setSystemBars(darkTheme: Boolean) {
        if (currentBack === owner) Host.post("deviceBars", if (darkTheme) "dark" else "light")
    }

    override fun acquireScreenOn(): () -> Unit {
        if (currentBack !== owner) return {}
        val token = (++nextScreenOwner).toString()
        Host.post("deviceAwakeOn", token)
        return { if (currentBack === owner) Host.post("deviceAwakeOff", token) }
    }
}

@CName("MainArkUIViewController")
fun mainController(env: napi_env, directory: CPointer<ByteVar>?, database: CPointer<ByteVar>?): napi_value {
    if (currentBack != null) detachController()
    Host.directory = requireNotNull(directory).toKString()
    Host.databaseDirectory = requireNotNull(database).toKString()
    com.xjtu.toolbox.platform.discardLegacyCampusCaches(Host.directory)
    initMainHandler(env)
    val rootBack = RootBack()
    currentBack = rootBack
    // Bind before the first composition. Constructing the public client does not fetch anything.
    com.xjtu.toolbox.community.communityClient = com.xjtu.toolbox.community.GithubAuthClient(campusPublicClient.engine)
    com.xjtu.toolbox.feedback.publicFeedbackClient = campusPublicClient
    com.xjtu.toolbox.feedback.FeedbackApi.config = com.xjtu.toolbox.feedback.FeedbackApi.Config(
        versionLabel = feedbackVersionLabel, deviceLabel = "", osLabel = "",
    )
    return ComposeArkUIViewController(env) {
        DisposableEffect(rootBack) {
            onDispose {
                if (currentBack === rootBack) detachController() else rootBack.action = null
            }
        }
        val window = LocalWindowInfo.current
        val density = LocalDensity.current
        val phoneWindow = remember(window, density) { PhoneWindowInfo(window, density) }
        CompositionLocalProvider(
            LocalWindowInfo provides phoneWindow,
            LocalSkikoWindow provides remember(rootBack) { PhoneWindow(rootBack) },
        ) {
            com.xjtu.toolbox.main.MobileApplication(
                systemPaletteSeed = { Host.brandColor.value },
                bindBack = remember(rootBack) { { action -> rootBack.action = action } },
                session = phoneSession,
            )
        }
    }
}

internal suspend fun verifyDevice(title: String, description: String): DeviceVerificationResult =
    when (Host.call("verifyDevice", "$title\n$description")) {
        "verified" -> DeviceVerificationResult.VERIFIED
        "missing" -> DeviceVerificationResult.MISSING
        else -> DeviceVerificationResult.DENIED
    }
