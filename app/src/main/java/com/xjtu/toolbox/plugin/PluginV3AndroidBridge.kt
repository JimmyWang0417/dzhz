package com.xjtu.toolbox.plugin

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.CalendarContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentToolRegistry
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.network.cancellingCalls
import com.xjtu.toolbox.platform.keyValueStore
import io.github.dzhz.ui.hapticsAllowed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/**
 * Android services for the subscription store and standalone shared-host integration.
 * DEX plugins receive PluginContext v2, so this bridge is not their production capability surface.
 */
internal object PluginV3AndroidBridge {
    private const val SUBSCRIPTION_STORE_NAME = "plugin_subscriptions"
    private const val MAX_MEDIA_BLOB_BYTES = 16 * 1024 * 1024
    private const val SHARE_FILE_TTL_MS = 24L * 60 * 60 * 1000
    private const val MAX_IMAGE_DIMENSION = 4_096
    private const val MAX_IMAGE_PIXELS = 4_096L * 4_096L
    private const val UNKNOWN_SSID = "<unknown ssid>"
    private val BODY_REQUIRED_METHODS = setOf("POST", "PUT", "PATCH")
    private val UNSAFE_FILENAME_REGEX = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedSubscriptionStore: PluginSubscriptionStore? = null

    private val pluginHttpClient by lazy {
        HttpClients.base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val publicOnlyDns = Dns { hostname ->
        validatePublicInetAddresses(hostname, Dns.SYSTEM.lookup(hostname))
    }

    private val subscriptionHttpClient by lazy {
        HttpClients.base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(publicOnlyDns)
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                if (!req.url.isHttps) {
                    throw IOException("https_required")
                }
                PluginRepoUrlParser.requireSafePublicHttpsUrl(req.url.toString())
                chain.proceed(req)
            }
            .build()
    }

    /** Lazily creates the persistent HTTPS-only [PluginSubscriptionStore] for Android. */
    fun subscriptionStore(context: Context): PluginSubscriptionStore {
        cachedSubscriptionStore?.let { return it }
        return synchronized(this) {
            cachedSubscriptionStore ?: PluginSubscriptionStore(
                store = keyValueStore(SUBSCRIPTION_STORE_NAME),
                fetchJson = { url, accept -> fetchHttpsJson(url, accept) },
            ).also { cachedSubscriptionStore = it }
        }
    }

    /** Creates a [PluginSharedCapabilityHost] backed by Android delegates. */
    fun createCapabilityHost(
        context: Context,
        isDarkTheme: () -> Boolean = { false },
        primaryColor: () -> Int = { 0 },
        readPackageFile: ((pluginId: String, path: String) -> ByteArray?)? = null,
        onOpenRoute: ((routeId: String) -> Boolean)? = null,
        onOpenPluginPage: ((pluginId: String, page: String) -> Boolean)? = null,
        onOpenCampusBrowser: ((url: String) -> Boolean)? = null,
        onReminderSync: ((pluginId: String, nextJson: String?, completedJson: String?, dismiss: Boolean) -> Boolean)? = null,
        onFocusQuietSet: ((pluginId: String, untilMs: Long?) -> Boolean)? = null,
        schoolToolBridge: (suspend (pluginId: String, toolName: String, argsJson: String) -> String)? = null,
        userProfileProvider: (() -> String)? = null,
        onScreenUxChanged: ((ScreenUxState) -> Unit)? = null,
    ): PluginSharedCapabilityHost {
        val appContext = context.applicationContext
        val leases = onScreenUxChanged?.let { PluginScreenUxLeases(it) }
        val blobCache = PluginBlobCache()
        val delegates = createDelegates(
            appContext = appContext,
            blobCache = blobCache,
            isDarkTheme = isDarkTheme,
            primaryColor = primaryColor,
            readPackageFile = readPackageFile,
            leases = leases,
            onOpenRoute = onOpenRoute,
            onOpenPluginPage = onOpenPluginPage,
            onOpenCampusBrowser = onOpenCampusBrowser,
            onReminderSync = onReminderSync,
            onFocusQuietSet = onFocusQuietSet,
            schoolToolBridge = schoolToolBridge,
            userProfileProvider = userProfileProvider,
        )
        return PluginSharedCapabilityHost(delegates = delegates, blobCache = blobCache)
    }

    /** Builds [PluginPlatformDelegates] for [PluginPlatform.ANDROID]. */
    fun createDelegates(
        appContext: Context,
        blobCache: PluginBlobCache = PluginBlobCache(),
        isDarkTheme: () -> Boolean = { false },
        primaryColor: () -> Int = { 0 },
        readPackageFile: ((pluginId: String, path: String) -> ByteArray?)? = null,
        leases: PluginScreenUxLeases? = null,
        onOpenRoute: ((routeId: String) -> Boolean)? = null,
        onOpenPluginPage: ((pluginId: String, page: String) -> Boolean)? = null,
        onOpenCampusBrowser: ((url: String) -> Boolean)? = null,
        onReminderSync: ((pluginId: String, nextJson: String?, completedJson: String?, dismiss: Boolean) -> Boolean)? = null,
        onFocusQuietSet: ((pluginId: String, untilMs: Long?) -> Boolean)? = null,
        schoolToolBridge: (suspend (pluginId: String, toolName: String, argsJson: String) -> String)? = null,
        userProfileProvider: (() -> String)? = null,
    ): PluginPlatformDelegates = PluginPlatformDelegates(
        platform = PluginPlatform.ANDROID,
        hostVersion = BuildConfig.VERSION_CODE,
        isDarkTheme = isDarkTheme,
        primaryColor = primaryColor,
        readPackageFile = readPackageFile ?: { _, _ -> null },
        httpTransport = { request -> executeOkHttp(request) },
        wifi = AndroidPluginWifiDelegate(appContext),
        screenUx = if (leases == null) null else object : PluginScreenUxDelegate {
            override fun update(
                pluginId: String,
                sessionId: String,
                keepScreenOn: Boolean?,
                brightness: Float?,
                sensitiveContent: Boolean?,
            ): String {
                val safeSession = sessionId.ifBlank { "default" }
                val next = leases.acquireOrUpdate(
                    pluginId = pluginId,
                    sessionId = safeSession,
                    keepScreenOn = keepScreenOn,
                    brightness = brightness,
                    sensitiveContent = sensitiveContent,
                )
                return buildJsonObject {
                    put("ok", true)
                    put("keepScreenOn", next.keepScreenOn)
                    val b = next.brightness
                    if (b == null) put("brightness", JsonNull) else put("brightness", b.toDouble())
                    put("sensitiveContent", next.sensitiveContent)
                }.toString()
            }

            override fun releaseSession(pluginId: String, sessionId: String) {
                leases.releaseSession(pluginId, sessionId.ifBlank { "default" })
            }

            override fun releasePlugin(pluginId: String) {
                leases.releasePlugin(pluginId)
            }
        },
        fileExport = { name, mime, data -> exportFile(appContext, name, mime, data) },
        pdfRead = { pluginId, blobId, pageIndex ->
            readPdf(appContext, blobCache, pluginId, blobId, pageIndex)
        },
        clipboardWrite = { text -> writeClipboard(appContext, text) },
        shareWithPlugin = { pluginId, title, text, blobId ->
            if (blobId == null) shareText(appContext, title, text)
            else shareBlob(appContext, blobCache, pluginId, blobId, title, text)
        },
        externalLink = { url -> openExternalHttps(appContext, url) },
        dialer = { phone -> openDialer(appContext, phone) },
        openRoute = { routeId -> onOpenRoute?.invoke(routeId) ?: defaultOpenRoute(appContext, routeId) },
        openPluginPage = { pluginId, page ->
            onOpenPluginPage?.invoke(pluginId, page) ?: defaultOpenPluginPage(pluginId, page)
        },
        openCampusBrowser = { url ->
            onOpenCampusBrowser?.invoke(url) ?: defaultOpenCampusBrowser(appContext, url)
        },
        haptic = { style -> triggerHaptic(appContext, style) },
        imageOps = { pluginId, method, argsJson ->
            handleImageOps(blobCache, pluginId, method, argsJson)
        },
        calendarDraft = { title, startMs, endMs, location, notes ->
            openCalendarDraft(appContext, title, startMs, endMs, location, notes)
        },
        reminderSync = onReminderSync,
        focusQuietSet = { pluginId, untilMs ->
            onFocusQuietSet?.invoke(pluginId, untilMs)
                ?: defaultFocusQuietSet(pluginId, untilMs)
        },
        schoolTool = { pluginId, toolName, argsJson ->
            when {
                schoolToolBridge != null -> schoolToolBridge(pluginId, toolName, argsJson)
                else -> defaultSchoolTool(appContext, toolName, argsJson)
            }
        },
        userProfile = {
            userProfileProvider?.invoke() ?: defaultUserProfile(appContext)
        },
        selfTodo = { pluginId, method, rawArgsJson ->
            handleSelfTodo(pluginId, method, rawArgsJson)
        },
        supportedCapabilitiesOverride = standaloneCapabilities(
            packageFiles = readPackageFile != null,
            screenUx = leases != null,
            reminders = onReminderSync != null,
            schoolTools = schoolToolBridge != null || DemoOptions.schedule != null,
        ),
        networkStatus = { readNetworkStatus(appContext) },
    )

    // Standalone callbacks are independent of the shipped DEX v2 API. Report only usable delegates.
    private fun standaloneCapabilities(
        packageFiles: Boolean,
        screenUx: Boolean,
        reminders: Boolean,
        schoolTools: Boolean,
    ): Set<String> {
        val ids = PluginCapabilityMatrix.supportedIdsFor(PluginPlatform.ANDROID, BuildConfig.VERSION_CODE).toMutableSet()
        ids.removeAll(
            setOf(
                "cap.cas_site", "cap.file_pick", "cap.dialog_sheet", "cap.home_shortcut",
                "cap.custom_schedule_draft", "cap.agent_handoff", "cap.agent_tool", "cap.qr_scan_pick",
                "cap.reader_extension", "cap.reader_page_grant", "cap.offline_ocr", "cap.offline_speech",
                "cap.judge_read", "cap.campus_activity", "cap.community_read", "cap.bulletin_read",
                "cap.dzpz_read", "cap.iclassface_read", "cap.ebook_shelf", "cap.inbox_read",
            ),
        )
        if (!packageFiles) ids.remove("core.pkg_file")
        if (!screenUx) ids.remove("cap.screen_ux")
        if (!reminders) ids.remove("cap.reminder")
        if (!schoolTools) {
            ids.remove("cap.school_tool")
            // Map routing and cached weather have dedicated shared implementations.
            val tools = PluginCapabilityMatrix.GRANULAR_SCHOOL_TOOL_CAPABILITIES.keys
            ids.removeAll(tools - setOf("cap.campus_map", "cap.campus_weather"))
        }
        return ids
    }

    internal fun validatePublicInetAddresses(
        hostname: String,
        addresses: List<InetAddress>,
    ): List<InetAddress> {
        if (addresses.isEmpty()) throw UnknownHostException(hostname)
        for (address in addresses) {
            if (!isPublicInetAddress(address)) {
                throw IOException("blocked_private_address")
            }
        }
        return addresses
    }

    internal fun isPublicInetAddress(address: InetAddress): Boolean {
        if (
            address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return false
        }
        val bytes = address.address
        return when (bytes.size) {
            4 -> !isBlockedIpv4Bytes(bytes, offset = 0)
            16 -> !isBlockedIpv6Bytes(bytes)
            else -> false
        }
    }

    private fun isBlockedIpv6Bytes(bytes: ByteArray): Boolean {
        // Unique local addresses (fc00::/7)
        val first = bytes[0].toInt() and 0xFE
        if (first == 0xFC) return true
        // IPv4-mapped IPv6 (::ffff:a.b.c.d)
        val isIpv4Mapped = (0 until 10).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        return isIpv4Mapped && isBlockedIpv4Bytes(bytes, offset = 12)
    }

    private fun isBlockedIpv4Bytes(bytes: ByteArray, offset: Int): Boolean {
        val a = bytes[offset].toInt() and 0xFF
        val b = bytes[offset + 1].toInt() and 0xFF
        return a == 0 ||
            a == 10 ||
            a == 127 ||
            a >= 224 ||
            (a == 100 && b in 64..127) ||
            (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168)
    }

    private suspend fun fetchHttpsJson(url: String, accept: String): String =
        fetchHttpsJsonWithClient(subscriptionHttpClient, url, accept)

    /** A deadline fails one source with an I/O error. Caller cancellation must abort the whole refresh. */
    internal suspend fun fetchHttpsJsonWithClient(
        client: OkHttpClient,
        initialUrl: String,
        accept: String,
        timeoutMs: Long = PluginSubscriptionStore.REQUEST_TIMEOUT_MS,
    ): String = withTimeoutOrNull(timeoutMs) {
        // HttpClients.base registers each blocking call, including all redirect hops.
        cancellingCalls {
            withContext(Dispatchers.IO) { fetchSubscriptionJsonBlocking(client, initialUrl, accept) }
        }
    } ?: throw SocketTimeoutException("subscription_timeout")

    private fun fetchSubscriptionJsonBlocking(client: OkHttpClient, initialUrl: String, accept: String): String {
        var currentUrl = PluginRepoUrlParser.requireSafePublicHttpsUrl(initialUrl)
        for (hop in 0..PluginSubscriptionStore.MAX_REDIRECTS) {
            val req = Request.Builder()
                .url(currentUrl)
                .header("Accept", accept)
                .build()
            val (nextUrl, body) = executeSubscriptionRequest(
                client = client,
                req = req,
                currentUrl = currentUrl,
                allowRedirect = hop < PluginSubscriptionStore.MAX_REDIRECTS,
            )
            if (body != null) return body
            currentUrl = nextUrl ?: throw IOException("redirect_missing_location")
        }
        throw IOException("too_many_redirects")
    }

    private fun executeSubscriptionRequest(
        client: OkHttpClient,
        req: Request,
        currentUrl: String,
        allowRedirect: Boolean,
    ): Pair<String?, String?> = client.newCall(req).execute().use { response ->
        if (response.code in 300..399) {
            if (!allowRedirect) throw IOException("HTTP ${response.code}")
            val location = response.header("Location") ?: throw IOException("HTTP ${response.code}")
            return@use PluginRepoUrlParser.resolveRedirectHttpsUrl(currentUrl, location) to null
        }
        if (!response.isSuccessful) {
            throw IOException("HTTP ${response.code}")
        }
        val source = response.body.source()
        source.request(PluginSubscriptionStore.MAX_RESPONSE_BYTES + 1L)
        val available = source.buffer.size
        if (available > PluginSubscriptionStore.MAX_RESPONSE_BYTES) {
            throw IOException("response_too_large")
        }
        null to source.readByteArray(available).decodeToString()
    }

    private const val PLUGIN_HTTP_TIMEOUT_MS = 30_000L

    private suspend fun withHttpDeadline(
        timeoutMs: Long,
        block: suspend CoroutineScope.() -> PluginHttpResponse,
    ): PluginHttpResponse = withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.IO, block)
    } ?: throw SocketTimeoutException("plugin_http_timeout")

    internal suspend fun executeOkHttp(
        request: PluginHttpRequest,
        client: OkHttpClient = pluginHttpClient,
        timeoutMs: Long = PLUGIN_HTTP_TIMEOUT_MS,
    ): PluginHttpResponse = withHttpDeadline(timeoutMs) {
        cancellingCalls { executeOkHttpBlocking(request, client) }
    }

    private fun executeOkHttpBlocking(request: PluginHttpRequest, client: OkHttpClient): PluginHttpResponse {
        val builder = Request.Builder().url(request.url)
        for ((name, value) in request.headers) {
            builder.header(name, value)
        }
        val bodyBytes = (request.body ?: "".takeIf { request.method in BODY_REQUIRED_METHODS })
            ?.toRequestBody(null)
        when (request.method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            "DELETE" -> if (bodyBytes != null) builder.delete(bodyBytes) else builder.delete()
            else -> builder.method(request.method, bodyBytes)
        }
        val maxBytes = request.maxResponseBytes.coerceAtLeast(0).toLong()
        return client.newCall(builder.build()).execute().use { response ->
            val headers = LinkedHashMap<String, String>(response.headers.size)
            for (i in 0 until response.headers.size) {
                headers[response.headers.name(i)] = response.headers.value(i)
            }
            val source = response.body.source()
            source.request(maxBytes + 1L)
            val readLen = minOf(source.buffer.size, maxBytes + 1L)
            val bytes = source.readByteArray(readLen)
            val mime = response.body.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty()
                .ifBlank { "application/octet-stream" }
            PluginHttpResponse(
                status = response.code,
                headers = headers,
                bodyBytes = bytes,
                mimeType = mime,
            )
        }
    }

    internal suspend fun executeWifiHttp(
        request: PluginHttpRequest,
        openConnection: () -> HttpsURLConnection,
        onStatus: (Int) -> Unit = {},
        timeoutMs: Long = PLUGIN_HTTP_TIMEOUT_MS,
    ): PluginHttpResponse = withHttpDeadline(timeoutMs) {
        val connection = openConnection()
        // Start before the first blocking operation. Cancellation must disconnect from another
        // thread even when this one is stuck in read(). Normal completion closes the same way.
        val closer = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                runCatching { connection.disconnect() }
            }
        }
        var status = 0
        try {
            ensureActive()
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.requestMethod = request.method
            for ((name, value) in request.headers) {
                connection.setRequestProperty(name, value)
            }
            val bodyText = request.body ?: "".takeIf { request.method in BODY_REQUIRED_METHODS }
            if (bodyText != null) {
                connection.doOutput = true
                connection.outputStream.use { out -> out.write(bodyText.encodeToByteArray()) }
            }
            status = connection.responseCode
            val headers = LinkedHashMap<String, String>()
            for ((key, values) in connection.headerFields) {
                if (key != null && values.isNotEmpty()) {
                    headers[key] = values.joinToString(", ")
                }
            }
            val maxBytes = request.maxResponseBytes.coerceAtLeast(0)
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val bodyBytes = stream?.use { readBounded(it, maxBytes + 1) } ?: ByteArray(0)
            val mime = connection.contentType?.substringBefore(';')?.trim().orEmpty()
                .ifBlank { "application/octet-stream" }
            PluginHttpResponse(
                status = status,
                headers = headers,
                bodyBytes = bodyBytes,
                mimeType = mime,
            )
        } catch (e: IOException) {
            ensureActive()
            throw e
        } finally {
            closer.cancel()
            if (isActive) runCatching { onStatus(status) }
        }
    }

    private fun CoroutineScope.readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (total < limit) {
            ensureActive()
            val toRead = minOf(buffer.size, limit - total)
            val count = input.read(buffer, 0, toRead)
            if (count < 0) break
            out.write(buffer, 0, count)
            total += count
        }
        return out.toByteArray()
    }

    private class AndroidPluginWifiDelegate(private val appContext: Context) : PluginWifiDelegate {
        override fun info(): String? {
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
                ?: return statusJson(connected = false, status = "capability_unsupported")
            val wifiNetwork = findWifiNetwork(cm)
            val caps = wifiNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
            val connected = wifiNetwork != null && caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            if (!hasWifiInfoPermission(appContext)) {
                return statusJson(connected = connected, status = "permission_denied")
            }
            val wifiManager = appContext.getSystemService(WifiManager::class.java)
            val transportInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                caps?.transportInfo as? WifiInfo
            } else {
                null
            }
            @Suppress("DEPRECATION")
            val rawInfo = transportInfo ?: runCatching { wifiManager?.connectionInfo }.getOrNull()
            if (rawInfo == null) {
                return statusJson(connected = connected, status = "capability_unsupported")
            }
            val ssid = sanitizeSsid(runCatching { rawInfo.ssid }.getOrNull())
            val rssi = runCatching { rawInfo.rssi }.getOrNull()
            return buildJsonObject {
                put("ok", true)
                put("connected", connected)
                put("status", if (ssid != null) "ok" else "permission_denied")
                if (ssid == null) put("ssid", JsonNull) else put("ssid", ssid)
                if (rssi != null) put("rssi", rssi)
            }.toString()
        }

        override suspend fun requestWifiBound(request: PluginHttpRequest): PluginHttpResponse =
            withContext(Dispatchers.IO) {
                if (!request.url.startsWith("https://", ignoreCase = true)) {
                    throw IllegalArgumentException("https_required")
                }
                val cm = appContext.getSystemService(ConnectivityManager::class.java)
                    ?: throw IOException("capability_unsupported")
                val network = findWifiNetwork(cm) ?: throw IOException("wifi_unavailable")
                executeWifiHttp(
                    request = request,
                    openConnection = {
                        network.openConnection(URL(request.url), Proxy.NO_PROXY) as? HttpsURLConnection
                            ?: throw IOException("https_required")
                    },
                    onStatus = { status -> cm.reportNetworkConnectivity(network, status in 100..599) },
                )
            }

        private fun findWifiNetwork(cm: ConnectivityManager): Network? = runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { network ->
                cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        }.getOrNull()

        private fun hasWifiInfoPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val nearby = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                false
            }
            return fine || coarse || nearby
        }

        private fun sanitizeSsid(raw: String?): String? {
            val trimmed = raw?.trim()?.removeSurrounding("\"")?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed.equals(UNKNOWN_SSID, ignoreCase = true)) return null
            return trimmed
        }

        private fun statusJson(connected: Boolean, status: String): String = buildJsonObject {
            put("ok", status == "ok")
            put("connected", connected)
            put("status", status)
            put("ssid", JsonNull)
        }.toString()
    }

    private fun writeClipboard(context: Context, text: String): Boolean = runCatching {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return false
        manager.setPrimaryClip(ClipData.newPlainText("plugin", text))
        true
    }.getOrDefault(false)

    private fun shareText(context: Context, title: String, text: String): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            if (title.isNotBlank()) putExtra(Intent.EXTRA_TITLE, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(send, title.ifBlank { null }).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)

    private suspend fun shareBlob(
        context: Context,
        cache: PluginBlobCache,
        pluginId: String,
        blobId: String,
        title: String,
        text: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val metadata = cache.stat(pluginId, blobId) ?: return@withContext false
        val bytes = readOwnedBlob(cache, pluginId, blobId) ?: return@withContext false
        val name = sanitizeFileName(metadata.name)
        // Each chooser gets an immutable snapshot. Never publish a private share in Downloads.
        val file = runCatching {
            val directory = File(context.cacheDir, "exports/plugin-shares").apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - SHARE_FILE_TTL_MS
            directory.listFiles()?.forEach { if (it.isFile && it.lastModified() < cutoff) it.delete() }
            File.createTempFile("share-", ".bin", directory)
        }.getOrNull() ?: return@withContext false
        val shared = runCatching {
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file, name)
            launchSendChooser(context, uri, title.ifBlank { name }, metadata.mimeType, text)
        }.getOrDefault(false)
        if (!shared) file.delete()
        shared
    }

    private fun openExternalHttps(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun openDialer(context: Context, phone: String): Boolean {
        val trimmed = phone.trim()
        if (trimmed.isEmpty()) return false
        val uri = if (trimmed.startsWith("tel:", ignoreCase = true)) trimmed else "tel:$trimmed"
        if (!uri.startsWith("tel:", ignoreCase = true)) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse(uri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun openCalendarDraft(
        context: Context,
        title: String,
        startMs: Long,
        endMs: Long,
        location: String,
        notes: String,
    ): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
            if (location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            if (notes.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, notes)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private fun defaultOpenRoute(context: Context, routeId: String): Boolean {
        val baseId = routeId.substringBefore('?').substringBefore('/')
        if (baseId !in PluginCapabilityMatrix.SAFE_OPENABLE_ROUTE_IDS) return false
        return runCatching {
            val deepLink = "xjtu://$routeId"
            val intent = if (XjtuDeepLink.parse(deepLink) != null) {
                Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)).apply {
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                MainActivity.internalLaunchIntent(context, routeId)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun defaultOpenPluginPage(pluginId: String, page: String): Boolean = runCatching {
        val launcher = PluginLauncher.openRoute
        if (launcher != null) {
            launcher(pluginId, page)
        } else {
            PluginOverlay.open(pluginId, page)
        }
        true
    }.getOrDefault(false)

    private fun defaultOpenCampusBrowser(context: Context, url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        return runCatching {
            context.startActivity(MainActivity.internalLaunchIntent(context, AppRoute.Browser(url).id))
            true
        }.getOrDefault(false)
    }

    private fun defaultFocusQuietSet(pluginId: String, untilMs: Long?): Boolean = runCatching {
        PluginQuietRequests.setFocusUntilMs(pluginId, untilMs)
        true
    }.getOrDefault(false)

    private suspend fun defaultSchoolTool(
        context: Context,
        toolName: String,
        argsJson: String,
    ): String {
        if (toolName !in PluginCapabilityMatrix.READ_ONLY_SCHOOL_TOOLS) {
            return errorJson("tool_not_allowed")
        }
        val demo = DemoOptions.schedule ?: return errorJson("capability_unsupported")
        return try {
            val registry = AgentToolRegistry(
                env = DemoPluginToolEnv(context, demo),
                host = AgentHost.None,
                allowInteractiveLogin = false,
                demo = demo,
            )
            val text = withContext(Dispatchers.IO) {
                registry.execute(toolName, argsJson.ifBlank { "{}" })
            }
            buildJsonObject {
                put("ok", true)
                put("tool", toolName)
                put("text", text)
            }.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            errorJson("tool_failed")
        }
    }

    private fun defaultUserProfile(context: Context): String = runCatching {
        val demo = DemoOptions.schedule
        if (demo != null) {
            val student = demo.student
            pluginUserProfileJson(
                HelloProfile(
                    name = student.name,
                    sno = student.studentId,
                    departmentName = student.department,
                    professionName = student.major,
                    className = student.className,
                    academyName = student.academy,
                    campusName = student.campus,
                    grade = student.grade,
                    schoolingLen = student.schoolingYears,
                    cardId = student.cardNumber,
                ),
                identityType = "undergraduate",
            )
        } else {
            val accountId = AccountContext.activeAccountId?.takeIf { it.isNotBlank() }
                ?: return@runCatching pluginUserProfileError("not_logged_in")
            pluginUserProfileJson(HelloProfileStore.cached(context, accountId))
        }
    }.getOrElse { pluginUserProfileError("profile_unavailable") }

    private fun handleSelfTodo(pluginId: String, method: String, rawArgsJson: String): String {
        val sourceTag = "plugin:$pluginId"
        val args = runCatching {
            json.parseToJsonElement(rawArgsJson.ifBlank { "{}" }) as? JsonObject
        }.getOrNull() ?: return errorJson("invalid_arguments")
        return when (method.trim().lowercase()) {
            "list", "open" -> {
                val items = SelfTodoStore.open().filter { it.source == sourceTag }
                buildJsonObject {
                    put("ok", true)
                    put("todos", buildJsonArray { items.forEach { add(it.toSummaryJson()) } })
                }.toString()
            }
            "all" -> {
                val items = SelfTodoStore.all().filter { it.source == sourceTag }
                buildJsonObject {
                    put("ok", true)
                    put("todos", buildJsonArray { items.forEach { add(it.toSummaryJson()) } })
                }.toString()
            }
            "create", "add" -> {
                val title = (args["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (title.isEmpty()) return errorJson("invalid_arguments")
                val content = (args["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val dueRaw = (args["due"] as? JsonPrimitive)?.contentOrNull
                    ?: (args["dueDate"] as? JsonPrimitive)?.contentOrNull
                val parsedDue = dueRaw?.takeIf { it.isNotBlank() }?.let { SelfTodoRules.parseDue(it) }
                val created = SelfTodoStore.create(
                    title = title,
                    content = content,
                    dueDate = parsedDue?.first,
                    source = sourceTag,
                    allDay = parsedDue?.second ?: false,
                ) ?: return errorJson("invalid_arguments")
                buildJsonObject {
                    put("ok", true)
                    put("todo", created.toSummaryJson())
                }.toString()
            }
            "complete", "done" -> {
                val id = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val target = SelfTodoStore.all().firstOrNull { it.id == id && it.source == sourceTag }
                    ?: return errorJson("not_found")
                SelfTodoStore.complete(target.id)
                buildJsonObject {
                    put("ok", true)
                    put("id", target.id)
                }.toString()
            }
            "delete", "remove" -> {
                val id = (args["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val target = SelfTodoStore.all().firstOrNull { it.id == id && it.source == sourceTag }
                    ?: return errorJson("not_found")
                SelfTodoStore.delete(target.id)
                buildJsonObject {
                    put("ok", true)
                    put("id", target.id)
                }.toString()
            }
            else -> errorJson("unsupported_method")
        }
    }

    private fun readNetworkStatus(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
            ?: return buildJsonObject {
                put("ok", true)
                put("online", false)
                put("transport", "unknown")
            }.toString()
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val transport = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        return buildJsonObject {
            put("ok", true)
            put("online", online)
            put("transport", transport)
            put("vpn", caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
        }.toString()
    }

    private fun SelfTodo.toSummaryJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("title", title)
        put("content", content)
        if (dueDate == null) put("dueDate", JsonNull) else put("dueDate", dueDate)
        put("done", done)
        put("source", source)
    }

    private fun triggerHaptic(context: Context, style: String): Boolean = try {
        if (!hapticsAllowed(context)) return false
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            ?: context.getSystemService(Vibrator::class.java)
            ?: return false
        if (!vibrator.hasVibrator()) return false
        @Suppress("DEPRECATION")
        vibrator.vibrate(hapticDurationMs(style))
        true
    } catch (_: SecurityException) {
        false
    } catch (_: Exception) {
        false
    }

    private fun hapticDurationMs(style: String): Long = when (style.trim().lowercase()) {
        "heavy", "strong" -> 35L
        "error" -> 40L
        "warning" -> 25L
        "medium" -> 20L
        "success" -> 18L
        else -> 12L
    }

    private suspend fun exportFile(
        context: Context,
        name: String,
        mime: String,
        data: ByteArray,
    ): Boolean = withContext(Dispatchers.IO) {
        if (data.size > MAX_MEDIA_BLOB_BYTES) return@withContext false
        val safeName = sanitizeFileName(name)
        val safeMime = mime.trim().ifBlank { "application/octet-stream" }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val target = File(dir, safeName)
        if (!isInsideDir(target, dir)) return@withContext false
        runCatching { target.writeBytes(data) }.getOrNull() ?: return@withContext false
        val uri = resolveExportUri(context, target, safeName, safeMime, data)
            ?: return@withContext false
        launchSendChooser(context, uri, safeName, safeMime)
    }

    // Matches <cache-path name="exports" path="exports/" /> in file_provider_paths.xml.
    private fun resolveExportUri(
        context: Context,
        file: File,
        fileName: String,
        mimeType: String,
        data: ByteArray,
    ): Uri? {
        val providerUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        return providerUri ?: saveToDownloads(context, fileName, mimeType, data)
    }

    private fun saveToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        data: ByteArray,
    ): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return null
        val written = runCatching {
            val stream = resolver.openOutputStream(uri) ?: return@runCatching false
            stream.use { it.write(data) }
            true
        }.getOrDefault(false)
        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        val finalized = runCatching { resolver.update(uri, ready, null, null) }.isSuccess
        if (!finalized) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        return uri
    }

    private fun launchSendChooser(
        context: Context,
        uri: Uri,
        title: String,
        mimeType: String,
        text: String? = null,
    ): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, title)
            if (text != null) putExtra(Intent.EXTRA_TEXT, text)
            clipData = ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.replace(UNSAFE_FILENAME_REGEX, "_").trim('.', ' ')
        return cleaned.take(96).ifEmpty { "export.bin" }
    }

    private fun isInsideDir(target: File, dir: File): Boolean = runCatching {
        target.canonicalPath.startsWith(dir.canonicalPath + File.separator)
    }.getOrDefault(false)

    private suspend fun readPdf(
        context: Context,
        blobCache: PluginBlobCache,
        pluginId: String,
        blobId: String?,
        pageIndex: Int?,
    ): String = withContext(Dispatchers.IO) {
        if (blobId.isNullOrBlank()) return@withContext errorJson("invalid_arguments")
        val bytes = readOwnedBlob(blobCache, pluginId, blobId)
            ?: return@withContext errorJson("blob_not_found")
        val temp = runCatching {
            File.createTempFile("plugin_pdf_", ".pdf", context.cacheDir)
        }.getOrNull() ?: return@withContext errorJson("pdf_read_failed")
        try {
            temp.writeBytes(bytes)
            inspectPdfFile(temp, pageIndex)
        } catch (_: Exception) {
            errorJson("pdf_read_failed")
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun inspectPdfFile(file: File, pageIndex: Int?): String =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) {
                    return@use buildJsonObject {
                        put("ok", true)
                        put("pageCount", 0)
                        put("width", 0)
                        put("height", 0)
                    }.toString()
                }
                val idx = pageIndex ?: 0
                if (idx !in 0 until count) return@use errorJson("invalid_page")
                renderer.openPage(idx).use { page ->
                    buildJsonObject {
                        put("ok", true)
                        put("pageCount", count)
                        put("pageIndex", idx)
                        put("width", page.width)
                        put("height", page.height)
                    }.toString()
                }
            }
        }

    private suspend fun handleImageOps(
        blobCache: PluginBlobCache,
        pluginId: String,
        method: String,
        rawArgsJson: String,
    ): String = withContext(Dispatchers.IO) {
        val args = parseJsonObject(rawArgsJson) ?: return@withContext errorJson("invalid_arguments")
        val blobId = args.stringArg("blobId") ?: return@withContext errorJson("invalid_arguments")
        val bytes = readOwnedBlob(blobCache, pluginId, blobId)
            ?: return@withContext errorJson("blob_not_found")
        when (method.trim().lowercase()) {
            "inspect", "info", "metadata" -> inspectImageBytes(bytes)
            "resize", "scale" -> resizeImageBlob(blobCache, pluginId, bytes, args)
            else -> errorJson("unsupported_method")
        }
    }

    private fun inspectImageBytes(bytes: ByteArray): String {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return errorJson("decode_failed")
        return buildJsonObject {
            put("ok", true)
            put("width", opts.outWidth)
            put("height", opts.outHeight)
            put("mimeType", opts.outMimeType ?: "application/octet-stream")
            put("size", bytes.size)
        }.toString()
    }

    private fun resizeImageBlob(
        blobCache: PluginBlobCache,
        pluginId: String,
        bytes: ByteArray,
        args: JsonObject,
    ): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val pixels = bounds.outWidth.toLong() * bounds.outHeight.toLong()
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || pixels > MAX_IMAGE_PIXELS) {
            return errorJson("decode_failed")
        }
        val reqW = args.intArg("width") ?: args.intArg("maxWidth")
        val reqH = args.intArg("height") ?: args.intArg("maxHeight")
        val target = resolveTargetSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
            ?: return errorJson("invalid_arguments")
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return errorJson("decode_failed")
        val formatSpec = resolveImageFormat(args.stringArg("format"))
        val quality = (args.intArg("quality") ?: 85).coerceIn(1, 100)
        return encodeResizedBitmap(blobCache, pluginId, src, target, formatSpec, quality)
    }

    private fun resolveTargetSize(srcW: Int, srcH: Int, reqW: Int?, reqH: Int?): Pair<Int, Int>? {
        if (srcW <= 0 || srcH <= 0) return null
        val w = reqW ?: reqH?.let { (srcW.toLong() * it / srcH).toInt().coerceAtLeast(1) } ?: return null
        val h = reqH ?: (srcH.toLong() * w / srcW).toInt().coerceAtLeast(1)
        return if (w in 1..MAX_IMAGE_DIMENSION && h in 1..MAX_IMAGE_DIMENSION) w to h else null
    }

    private data class ImageFormatSpec(
        val format: Bitmap.CompressFormat,
        val mimeType: String,
        val fileName: String,
    )

    private fun resolveImageFormat(raw: String?): ImageFormatSpec = when (raw?.trim()?.lowercase()) {
        "jpeg", "jpg" -> ImageFormatSpec(Bitmap.CompressFormat.JPEG, "image/jpeg", "resized.jpg")
        else -> ImageFormatSpec(Bitmap.CompressFormat.PNG, "image/png", "resized.png")
    }

    private fun encodeResizedBitmap(
        blobCache: PluginBlobCache,
        pluginId: String,
        src: Bitmap,
        target: Pair<Int, Int>,
        formatSpec: ImageFormatSpec,
        quality: Int,
    ): String {
        val (targetW, targetH) = target
        val scaled = Bitmap.createScaledBitmap(src, targetW, targetH, true)
        val out = ByteArrayOutputStream()
        val encoded = try {
            if (!scaled.compress(formatSpec.format, quality, out)) return errorJson("encode_failed")
            out.toByteArray()
        } finally {
            if (scaled !== src) scaled.recycle()
            src.recycle()
        }
        if (encoded.size > MAX_MEDIA_BLOB_BYTES) return errorJson("response_too_large")
        val stat = try {
            blobCache.put(pluginId, encoded, formatSpec.mimeType, formatSpec.fileName)
        } catch (_: IllegalArgumentException) {
            return errorJson("quota_exceeded")
        }
        return buildJsonObject {
            put("ok", true)
            put("blob", stat.toJsonObject())
            put("width", targetW)
            put("height", targetH)
            put("mimeType", formatSpec.mimeType)
            put("size", encoded.size)
        }.toString()
    }

    private fun readOwnedBlob(
        blobCache: PluginBlobCache,
        pluginId: String,
        blobId: String,
        maxBytes: Int = MAX_MEDIA_BLOB_BYTES,
    ): ByteArray? {
        val stat = blobCache.stat(pluginId, blobId) ?: return null
        if (stat.size < 0L || stat.size > maxBytes.toLong()) return null
        val total = stat.size.toInt()
        val out = ByteArray(total)
        var offset = 0
        while (offset < total) {
            val want = minOf(PluginBlobCache.MAX_RANGE_BYTES, total - offset)
            val chunk = blobCache.readRange(pluginId, blobId, offset.toLong(), want) ?: return null
            if (chunk.isEmpty()) return null
            chunk.copyInto(out, destinationOffset = offset)
            offset += chunk.size
        }
        return out
    }


    private fun parseJsonObject(raw: String): JsonObject? = runCatching {
        json.parseToJsonElement(raw.ifBlank { "{}" }) as? JsonObject
    }.getOrNull()

    private fun JsonObject.stringArg(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.intArg(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull || it.isString }?.intOrNull

    private fun BlobStat.toJsonObject(): JsonObject = buildJsonObject {
        put("blobId", blobId)
        put("size", size)
        put("mimeType", mimeType)
        put("name", name)
        put("createdAtMs", createdAtMs)
    }

    private fun errorJson(reason: String): String = buildJsonObject {
        put("ok", false)
        put("error", reason)
    }.toString()
}
