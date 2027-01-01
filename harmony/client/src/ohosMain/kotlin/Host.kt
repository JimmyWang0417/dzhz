@file:OptIn(
    kotlin.experimental.ExperimentalNativeApi::class,
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.coroutines.InternalCoroutinesApi::class,
)

package com.xjtu.toolbox.harmony

import androidx.compose.runtime.CompositionLocalProvider
import io.github.dzhz.ui.platform.LocalSkikoWindow
import io.github.dzhz.ui.platform.SkikoWindow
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
    val windowId = androidx.compose.runtime.mutableIntStateOf(-1)
    val windowCornerRadiusPx = androidx.compose.runtime.mutableFloatStateOf(0f)
    val ringerSilent = androidx.compose.runtime.mutableStateOf(false)
    val displayRefreshRate = androidx.compose.runtime.mutableFloatStateOf(0f)
    val displayShortSideDp = androidx.compose.runtime.mutableIntStateOf(0)
    var onNetworkChanged: (() -> Unit)? = null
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
    class Intent(
        val shared: Boolean,
        val text: String,
        val generation: Long,
        val images: List<ByteArray> = emptyList(),
    )
    internal val launches = LaunchSession { AccountContext.switchEpoch }
    private val intents = kotlinx.coroutines.channels.Channel<Intent>(
        capacity = com.xjtu.toolbox.agent.AgentShareStore.MAX_ITEMS,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    fun acceptLaunch(generation: Long, shared: Boolean, value: String) {
        if (shared) {
            val raw = launches.decode(generation) { value } ?: return
            val payload = decodeSharedPayload(raw) ?: return
            if (generation != launches.generation()) return
            intents.trySend(Intent(true, payload.text, generation, payload.images))
        } else {
            val text = launches.decode(generation) { value.takeIf { it.length <= 8192 } } ?: return
            intents.trySend(Intent(false, text, generation))
        }
    }

    suspend fun nextIntent() = intents.receive()

    // The old controller can still have requests in flight when an Ability is recreated.
    // Its responses cannot be delivered to a new owner. Never recycle request IDs.
    fun detach() {
        OhosBleGatt.detach()
        OhosNearLink.detach()
        onNetworkChanged = null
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
    fun webCanClose(id: Int): Boolean =
        waiting[id]?.takeIf { it.result.isActive }?.browser?.canCloseFromPage(id) == true

    fun download(id: Int, url: String, name: String, token: String, mime: String): String =
        waiting[id]?.takeIf { it.result.isActive }?.browser?.download(url, name, token, mime).orEmpty()

    fun observeLocation(id: Int, url: String, raw: String, foreground: Boolean): Boolean =
        waiting[id]?.takeIf { it.result.isActive }?.browser?.observeLocation(id, url, raw, foreground) == true

    fun takeSession(id: Int, url: String): String =
        waiting[id]?.takeIf { it.result.isActive }?.browser?.takeSession(url).orEmpty()

    fun receive(id: Int, success: Int, value: String) {
        if (id < 0) {
            when (success) {
                in 60..62 -> OhosBleGatt.receive(id, success, value)
                in 70..72 -> OhosNearLink.receive(id, success, value)
                in 30..39 -> HarmonyVideoLane.receive(id, success, value)
                40, 41 -> HarmonyReportViewer.receive(id, success, value)
                80, 81 -> ohosRiveHost?.receive(id, success, value)
                else -> GameSurface.receive(id, success, value)
            }
            return
        }
        if (id == 0) {
            when (success) {
                50 -> brandColor.value = value.toIntOrNull()?.takeIf { it in 0..0xFFFFFF }
                    ?.let { androidx.compose.ui.graphics.Color(0xFF000000.toInt() or it) }
                51 -> windowCornerRadiusPx.floatValue = value.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f } ?: 0f
                52 -> ringerSilent.value = value == "1"
                53 -> displayRefreshRate.floatValue = value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: 0f
                54 -> displayShortSideDp.intValue = value.toIntOrNull()?.takeIf { it > 0 } ?: 0
                55 -> onNetworkChanged?.invoke()
                57 -> windowId.intValue = value.toIntOrNull() ?: -1
                56 -> com.xjtu.toolbox.l10n.updateSystemLanguage(value)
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


/** Only for synchronous callbacks entered from C. Kotlin exceptions cannot cross this boundary. */
internal inline fun <T> atNativeBoundary(fallback: T, block: () -> T): T = try {
    block()
} catch (_: Throwable) {
    fallback
}

@CName("DzhzSetWakeup")
fun setHostWakeup(callback: CPointer<CFunction<() -> Unit>>?): Int =
    atNativeBoundary(0) { Host.setWakeup(callback) }

@CName("DzhzRead")
fun read(out: CPointer<ByteVar>?, capacity: Int): Int = atNativeBoundary(-1) { Host.read(out, capacity) }

@CName("DzhzWebCanClose")
fun webCanClose(id: Int): Int = atNativeBoundary(0) { if (Host.webCanClose(id)) 1 else 0 }

@CName("DzhzWebDownload")
fun webDownload(id: Int, url: CPointer<ByteVar>?, name: CPointer<ByteVar>?, token: CPointer<ByteVar>?,
                mime: CPointer<ByteVar>?, out: CPointer<ByteVar>?, capacity: Int): Int {
    if (url == null || name == null || token == null || mime == null || out == null) return 0
    return try {
        val bytes = Host.download(id, url.toKString(), name.toKString(), token.toKString(), mime.toKString()).encodeToByteArray()
        if (bytes.isEmpty() || bytes.size > capacity) return 0
        bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.toULong()) }
        bytes.size
    } catch (_: Throwable) { 0 }
}

@CName("DzhzReadSession")
fun readSession(id: Int, url: CPointer<ByteVar>?, out: CPointer<ByteVar>?, capacity: Int): Int {
    if (url == null || out == null || capacity <= 0) return 0
    return atNativeBoundary(0) {
        val bytes = Host.takeSession(id, url.toKString()).encodeToByteArray()
        try {
            if (bytes.isEmpty() || bytes.size > capacity) return@atNativeBoundary 0
            bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.toULong()) }
            bytes.size
        } finally {
            bytes.fill(0)
        }
    }
}

@CName("DzhzLaunch")
fun acceptLaunch(generation: Long, shared: Int, value: CPointer<ByteVar>?) = atNativeBoundary(Unit) {
    Host.acceptLaunch(generation, shared == 1, value?.toKString().orEmpty())
}

@CName("DzhzLaunchGeneration")
fun launchGeneration(): Long = atNativeBoundary(-1L) { Host.launches.generation() }

@CName("DzhzReceive")
fun receive(id: Int, success: Int, value: CPointer<ByteVar>?) = atNativeBoundary(Unit) {
    Host.receive(id, success, value?.toKString().orEmpty())
}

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
    detachOhosPidaiRive()
    com.xjtu.toolbox.game.OhosGameAudio.foreground(false)
    Host.detach()
}

@CName("DzhzWebLocation")
fun webLocation(id: Int, url: CPointer<ByteVar>?, raw: CPointer<ByteVar>?, visible: Int): Int = try {
    if (Host.observeLocation(id, url?.toKString().orEmpty(), raw?.toKString().orEmpty(), visible == 1)) 1 else 0
} catch (_: Throwable) { 0 }

@CName("DzhzBack")
fun dispatchPhoneBack(): Int = try {
    if (currentBack?.action?.invoke() == true) 1 else 0
} catch (_: Throwable) {
    // Never propagate a Kotlin exception through the C ABI.
    0
}

@CName("DzhzWebAllowsViewport")
fun webAllowsViewport(url: CPointer<ByteVar>?): Int = try {
    val destination = url?.toKString().orEmpty()
    if (destination.isNotBlank() && !com.xjtu.toolbox.browser.isBrowserAuthHop(destination)) 1 else 0
} catch (_: Throwable) {
    0
}

/** Inspect an in-memory batch preceding the current history entry. */
@CName("DzhzWebBackSteps")
fun webBackSteps(history: CPointer<ByteVar>?): Int = try {
    val input = Json.parseToJsonElement(history?.toKString().orEmpty())
    val request = input as? JsonObject
    val entries = request?.getValue("entries")?.jsonArray ?: input.jsonArray
    val steps = request?.getValue("steps")?.jsonPrimitive?.int?.coerceIn(1, 50) ?: 1
    browserBackSteps(entries.size, steps) { (entries[it] as? JsonPrimitive)?.contentOrNull } ?: 0
} catch (_: Throwable) {
    0
}

// CPF 1.12.0-0.1.0 updates containerSize on surface changes but leaves containerDpSize
// at zero. compose-dzhz-ui uses the latter to constrain sheets. Remove when CPF supplies live dp bounds.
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
    override val screenShortEdgeDp: Int?
        get() = Host.displayShortSideDp.intValue.takeIf { it > 0 }
    private var lightRequests = 0

    override fun haptic(feel: io.github.dzhz.ui.HapticFeel) {
        if (currentBack === owner) Host.post("deviceHaptic", feel.name)
    }

    override fun setSystemBars(darkTheme: Boolean) {
        if (currentBack === owner) Host.post("deviceBars", if (darkTheme) "dark" else "light")
    }

    override fun acquireLightStatusBarIcons(): () -> Unit {
        if (currentBack !== owner) return {}
        if (++lightRequests == 1) Host.post("deviceLightStatusBar", "light")
        return {
            if (currentBack === owner && --lightRequests == 0) Host.post("deviceLightStatusBar", "")
        }
    }

    override fun acquireScreenOn(): () -> Unit {
        if (currentBack !== owner) return {}
        val token = (++nextScreenOwner).toString()
        Host.post("deviceAwakeOn", token)
        return { if (currentBack === owner) Host.post("deviceAwakeOff", token) }
    }
}

@CName("MainArkUIViewController")
fun mainController(env: napi_env, directory: CPointer<ByteVar>?, database: CPointer<ByteVar>?): napi_value? =
    atNativeBoundary(null) { createController(env, directory, database) }

private fun createController(env: napi_env, directory: CPointer<ByteVar>?, database: CPointer<ByteVar>?): napi_value {
    com.xjtu.toolbox.platform.usesCollectionRows = true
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
    com.xjtu.toolbox.library.LibraryLog.markBackend = LibraryLogRowBackend
    com.xjtu.toolbox.feedback.FeedbackStore.prependTicket = ::prependFeedbackTicket
    installOhosPidaiRive()
    return ComposeArkUIViewController(env) {
        DisposableEffect(rootBack) {
            onDispose {
                if (currentBack === rootBack) detachController() else rootBack.action = null
            }
        }
        val window = LocalWindowInfo.current
        val density = LocalDensity.current
        val phoneWindow = remember(window, density) { PhoneWindowInfo(window, density) }
        io.github.dzhz.ui.platform.ProvideOhosWindow(
            windowId = Host.windowId.intValue,
            refreshRate = Host.displayRefreshRate.floatValue,
            displayShortSideDp = Host.displayShortSideDp.intValue.toFloat(),
            touchExploration = false,
            environment = io.github.dzhz.ui.platform.OhosWindowEnvironment(
                seed = Host.brandColor.value,
            ),
        ) {
            CompositionLocalProvider(
                com.xjtu.toolbox.ui.components.LocalBuildNotices provides remember {
                    com.xjtu.toolbox.settings.BuildNotices(isDevApp = com.xjtu.toolbox.home.homeChannel(PHONE_VERSION) == "Dev")
                },
                LocalWindowInfo provides phoneWindow,
                io.github.dzhz.ui.platform.LocalWindowCornerRadiusPx provides Host.windowCornerRadiusPx.floatValue,
                LocalSkikoWindow provides remember(rootBack) { PhoneWindow(rootBack) },
            ) {
                com.xjtu.toolbox.mobile.KtorMobileApp(
                    platform = HarmonyMobilePlatform,
                    systemPaletteSeed = { Host.brandColor.value },
                    bindBack = remember(rootBack) { { action -> rootBack.action = action } },
                )
            }
        }
    }
}

internal suspend fun verifyDevice(title: String, description: String): DeviceVerificationResult =
    when (Host.call("verifyDevice", "$title\n$description")) {
        "verified" -> DeviceVerificationResult.VERIFIED
        "missing" -> DeviceVerificationResult.MISSING
        else -> DeviceVerificationResult.DENIED
    }

private object LibraryLogRowBackend : com.xjtu.toolbox.library.LibraryLog.MarkBackend {
    override fun last(store: String): com.xjtu.toolbox.library.LibraryMark? {
        val rows = (com.xjtu.toolbox.platform.keyValueStore(store) as? com.xjtu.toolbox.platform.CollectionRows.Store)
            ?.takeIf { it.supportsRows("marks") }
            ?: return null
        return runCatching {
            rows.editRows("marks") {
                lastRow(emptyList())?.let {
                    com.xjtu.toolbox.util.AppJson.decodeFromJsonElement<com.xjtu.toolbox.library.LibraryMark>(it)
                }
            }
        }.getOrNull()
    }

    override fun append(
        store: String,
        mark: com.xjtu.toolbox.library.LibraryMark,
        oldestExclusive: Long,
        limit: Int,
    ): Boolean {
        if (limit <= 0) return false
        val rows = (com.xjtu.toolbox.platform.keyValueStore(store) as? com.xjtu.toolbox.platform.CollectionRows.Store)
            ?.takeIf { it.supportsRows("marks") }
            ?: return false
        val payload = com.xjtu.toolbox.util.AppJson.encodeToJsonElement(mark)
        if (payload.toString().length > 65536) return false
        return runCatching {
            rows.editRows("marks") {
                appendBounded(
                    path = emptyList(),
                    value = payload,
                    shouldExpire = { key, readValue ->
                        val keyAt = if (key.startsWith("at:")) {
                            key.removePrefix("at:").trim('"').toLongOrNull()
                        } else null
                        val at = keyAt ?: ((readValue() as? JsonObject)?.get("at") as? JsonPrimitive)?.longOrNull
                        at != null && at <= oldestExclusive
                    },
                    limit = limit,
                )
            }
        }.getOrDefault(false)
    }
}

private fun prependFeedbackTicket(store: String, id: String, payload: String): Boolean {
    if (id.isBlank() || id.length > 4096 || id.startsWith('#') || '\u0000' in id || payload.length > 65536) {
        return false
    }
    val rows = (com.xjtu.toolbox.platform.keyValueStore(store) as? com.xjtu.toolbox.platform.CollectionRows.Store)
        ?.takeIf { it.supportsRows("tickets") }
        ?: return false
    val element = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return false
    if ((element["id"] as? JsonPrimitive)?.contentOrNull != id) return false
    if ((element["category"] as? JsonPrimitive)?.contentOrNull?.trim()?.startsWith(com.xjtu.toolbox.feedback.FeedbackStore.VERSION_RATING) == true) {
        return false
    }
    return runCatching {
        rows.editRows("tickets") {
            val keys = rowKeys(emptyList()) ?: return@editRows false
            if (com.xjtu.toolbox.platform.CollectionRows.id(id) in keys) return@editRows false
            prepend(emptyList(), element)
        }
    }.getOrDefault(false)
}
