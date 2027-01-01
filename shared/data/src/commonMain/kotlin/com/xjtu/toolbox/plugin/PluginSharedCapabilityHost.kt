package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.base64UrlDecode
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.code128Modules
import com.xjtu.toolbox.platform.deflateBytes
import com.xjtu.toolbox.platform.inflateBytes
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.platform.qrDecodeArgb
import com.xjtu.toolbox.platform.readBundledText
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.tips.Tips
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.toDialableTel
import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.github.xjtudzhz.pinyin.PinyinSearch
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Snapshot of declared, granted, and denied capabilities for an active plugin version. */
data class PluginCapabilityGrant(
    val pluginId: String,
    val versionCode: Int,
    val generation: Long,
    val requiredCapabilities: Set<String>,
    val optionalCapabilities: Set<String>,
    val grantedCapabilities: Set<String>,
    val deniedCapabilities: Set<String>,
    val httpDomains: Set<String> = emptySet(),
    val casSiteIds: Set<String> = emptySet(),
    val active: Boolean = true,
)

/** Per-invocation caller identity verified against the currently registered plugin grant. */
data class PluginCapabilityCall(
    val pluginId: String,
    val versionCode: Int,
    val generation: Long,
    val sessionId: String = "",
    val inUserGesture: Boolean = false,
)

/** Host UI feedback delegate backing `cap.feedback`. */
interface PluginFeedbackDelegate {
    fun toast(message: String)
    fun failure(message: String) = toast(message)
    fun log(level: String, tag: String, message: String)
    fun haptic(style: String): Boolean = false
}

/** Default cross-platform feedback delegate using shared `BriefMessages` and `Log`. */
class DefaultPluginFeedbackDelegate : PluginFeedbackDelegate {
    override fun toast(message: String) = showBriefMessage(message)
    override fun failure(message: String) = showFailure(message)
    override fun haptic(style: String): Boolean = false

    override fun log(level: String, tag: String, message: String) {
        when (level.trim().lowercase()) {
            "error" -> Log.e(tag, message)
            "warn", "warning" -> Log.w(tag, message)
            "info" -> Log.i(tag, message)
            else -> Log.d(tag, message)
        }
    }
}

/** Host delegate bridging `cap.screen_ux` to `PluginScreenUxLeases` or platform window flags. */
interface PluginScreenUxDelegate {
    fun update(
        pluginId: String,
        sessionId: String,
        keepScreenOn: Boolean?,
        brightness: Float?,
        sensitiveContent: Boolean?,
    ): String

    fun releaseSession(pluginId: String, sessionId: String)
    fun releasePlugin(pluginId: String)
}

/** Host delegate backing `cap.wifi_info` and `cap.http_wifi_bind`. */
interface PluginWifiDelegate {
    fun info(): String?
    suspend fun requestWifiBound(request: PluginHttpRequest): PluginHttpResponse
}

private val DEFAULT_SECURE_STORE_FACTORY: (String) -> KeyValueStore = { name ->
    secureKeyValueStore(name)
}

/** Pluggable platform capability implementations injected by each host shell. */
data class PluginPlatformDelegates(
    val platform: PluginPlatform,
    val hostVersion: Int,
    val isDarkTheme: () -> Boolean = { false },
    val primaryColor: () -> Int = { 0 },
    val readPackageFile: (pluginId: String, path: String) -> ByteArray? = { _, _ -> null },
    val httpTransport: (suspend (PluginHttpRequest) -> PluginHttpResponse)? = null,
    val wifi: PluginWifiDelegate? = null,
    val siteRequest: (suspend (pluginId: String, siteId: String, method: String, url: String, headersJson: String, body: String?) -> String)? = null,
    val feedback: PluginFeedbackDelegate = DefaultPluginFeedbackDelegate(),
    val screenUx: PluginScreenUxDelegate? = null,
    val filePick: (suspend (mimeTypes: List<String>, multiple: Boolean) -> List<BlobStat>)? = null,
    val fileExport: (suspend (name: String, mime: String, data: ByteArray) -> Boolean)? = null,
    val pdfRead: (suspend (pluginId: String, blobId: String?, pageIndex: Int?) -> String)? = null,
    val clipboardWrite: ((String) -> Boolean)? = null,
    val share: (suspend (title: String, text: String, blobId: String?) -> Boolean)? = null,
    val externalLink: ((url: String) -> Boolean)? = null,
    val reminderSync: ((pluginId: String, nextJson: String?, completedJson: String?, dismiss: Boolean) -> Boolean)? = null,
    val focusQuietSet: ((pluginId: String, untilMs: Long?) -> Boolean)? = null,
    val calendarDraft: (suspend (title: String, startMs: Long, endMs: Long, location: String, notes: String) -> Boolean)? = null,
    val offlineOcr: (suspend (pluginId: String, blobId: String) -> String)? = null,
    val offlineSpeech: (suspend (pluginId: String, blobId: String?) -> String)? = null,
    val schoolTool: (suspend (pluginId: String, toolName: String, argsJson: String) -> String)? = null,
    val userProfile: (() -> String)? = null,
    val readerExtension: ((pluginId: String) -> String)? = null,
    val secureStoreFactory: ((storeName: String) -> KeyValueStore)? = DEFAULT_SECURE_STORE_FACTORY,
    val keyValueFactory: (storeName: String) -> KeyValueStore = { name -> keyValueStore(name) },
    val agentTool: ((pluginId: String, method: String, argsJson: String) -> String)? = null,
    val themeSkin: (() -> String)? = null,
    val openRoute: ((routeId: String) -> Boolean)? = null,
    val openPluginPage: ((pluginId: String, page: String) -> Boolean)? = null,
    val openCampusBrowser: ((url: String) -> Boolean)? = null,
    val homeShortcut: ((pluginId: String, method: String, argsJson: String) -> String)? = null,
    val haptic: ((style: String) -> Boolean)? = null,
    val dialogSheet: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val networkStatus: (() -> String)? = null,
    val imageOps: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val dialer: ((phone: String) -> Boolean)? = null,
    val selfTodo: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val customScheduleDraft: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val judgeRead: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val campusActivity: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val communityRead: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val bulletinRead: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val agentHandoff: (suspend (pluginId: String, prompt: String, contextJson: String) -> Boolean)? = null,
    val qrScanPick: (suspend (pluginId: String) -> String?)? = null,
    val readerPageGrant: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val bundledGuide: (suspend (method: String, argsJson: String) -> String)? = null,
    val campusWeather: (suspend (argsJson: String) -> String)? = null,
    val campusMap: (suspend (method: String, argsJson: String) -> String)? = null,
    val zipCodec: BoundedZip.Codec? = null,
    val dzpzRead: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val iclassfaceRead: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val inboxRead: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val ywtbPortal: (suspend (method: String, argsJson: String) -> String)? = null,
    val ebookShelf: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val termStats: (suspend (pluginId: String, method: String, argsJson: String) -> String)? = null,
    val shareWithPlugin: (suspend (pluginId: String, title: String, text: String, blobId: String?) -> Boolean)? = null,
    val supportedCapabilitiesOverride: Set<String>? = null,
)

/**
 * Shared cross-platform capability router and policy gate (#1431).
 *
 * Enforces session generation checks, host-reserved denylist, reserved `cap.screen_guard`,
 * manifest declaration, explicit consent for sensitive/optional capabilities, user gestures,
 * clipboard write-only policy, external link scheme allowlist, read-only school tool allowlist,
 * CAS site allowlist, HTTP domain allowlist, and disable vs. uninstall storage lifecycle.
 */
class PluginSharedCapabilityHost(
    val delegates: PluginPlatformDelegates,
    val blobCache: PluginBlobCache = PluginBlobCache(),
) {
    private val lock = Any()
    private val secureLock = Any()
    private enum class Effect { SCREEN, FOCUS, REMINDER }
    private val inFlight = mutableMapOf<Pair<String, Effect>, Int>()
    private val retiring = mutableSetOf<Pair<String, Effect>>()
    private val grants = mutableMapOf<String, PluginCapabilityGrant>()
    private val storageStores = mutableMapOf<String, PluginStorageQuotaStore>()
    private val secureStores = mutableMapOf<String, KeyValueStore>()
    private val webVpnCodec = CampusWebVpnCodec { key, input, decrypt ->
        webVpnAesCfb128(key, input, decrypt)
    }

    fun registerPlugin(grant: PluginCapabilityGrant) {
        require(PLUGIN_ID_PATTERN.matches(grant.pluginId)) { "Invalid pluginId: ${grant.pluginId}" }
        require(grant.versionCode > 0) { "versionCode must be positive" }
        require(grant.generation >= 0L) { "generation must be non-negative" }
        val canonical = grant.copy(
            requiredCapabilities = canonicalSet(grant.requiredCapabilities),
            optionalCapabilities = canonicalSet(grant.optionalCapabilities),
            grantedCapabilities = canonicalSet(grant.grantedCapabilities),
            deniedCapabilities = canonicalSet(grant.deniedCapabilities),
        )
        val releases = synchronizedBlock(lock) {
            val previous = grants.put(canonical.pluginId, canonical)
            if (previous != null && (previous.versionCode != canonical.versionCode || previous.generation != canonical.generation)) {
                retireEffectsLocked(canonical.pluginId, replacing = true)
            } else emptyList()
        }
        releases.forEach { releaseEffect(canonical.pluginId, it) }
    }

    /**
     * Revokes an active plugin grant.
     *
     * Disabling (`uninstall = false`) releases foreground leases, focus quiet requests, and
     * reminders while preserving `cap.storage`, `cap.secure_storage`, and cached blobs.
     * Uninstalling (`uninstall = true`) also clears plugin storage, secure storage, and blobs.
     */
    fun revokePlugin(pluginId: String, uninstall: Boolean = false) {
        require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
        var cleanupFailure: Throwable? = null
        val releases = synchronizedBlock(lock) {
            grants.remove(pluginId)
            if (uninstall) {
                cleanupFailure = runCatching { clearPluginDataLocked(pluginId) }.exceptionOrNull()
            }
            retireEffectsLocked(pluginId, replacing = false)
        }
        releases.forEach { releaseEffect(pluginId, it) }
        cleanupFailure?.let { throw it }
    }

    // Reserve mutations under the grant lock, but never run platform callbacks while holding it.
    // If a callback re-enters revokePlugin, its last in-flight writer performs the release.
    private fun retireEffectsLocked(pluginId: String, replacing: Boolean): List<Effect> =
        Effect.entries.filter { effect ->
            val key = pluginId to effect
            val running = key in inFlight
            val needsRelease = !replacing || effect == Effect.SCREEN || running
            needsRelease && retiring.add(key) && !running
        }

    private fun releaseEffect(pluginId: String, effect: Effect) {
        try {
            runCatching {
                when (effect) {
                    Effect.SCREEN -> delegates.screenUx?.releasePlugin(pluginId)
                    Effect.FOCUS -> delegates.focusQuietSet?.invoke(pluginId, null)
                    Effect.REMINDER -> delegates.reminderSync?.invoke(pluginId, null, null, true)
                }
            }
        } finally {
            synchronizedBlock(lock) { retiring.remove(pluginId to effect) }
        }
    }

    private fun withActiveEffect(call: PluginCapabilityCall, effect: Effect, mutate: () -> String): String {
        val key = call.pluginId to effect
        val failure = synchronizedBlock(lock) {
            when {
                activeGrantForCallLocked(call) == null -> "session_expired"
                key in retiring -> "capability_busy"
                else -> {
                    inFlight[key] = (inFlight[key] ?: 0) + 1
                    null
                }
            }
        }
        if (failure != null) return err(failure)
        var expired = false
        val result = try {
            mutate()
        } finally {
            val release = synchronizedBlock(lock) {
                val remaining = inFlight.getValue(key) - 1
                if (remaining == 0) inFlight.remove(key) else inFlight[key] = remaining
                expired = key in retiring
                expired && remaining == 0
            }
            if (release) releaseEffect(call.pluginId, effect)
        }
        return if (expired) err("session_expired") else result
    }

    /** Returns true iff [pluginId] is currently active and permitted to invoke [capId]. */
    fun hasCapability(pluginId: String, capId: String): Boolean {
        if (!PLUGIN_ID_PATTERN.matches(pluginId)) return false
        val grant = synchronizedBlock(lock) { grants[pluginId] } ?: return false
        if (!grant.active) return false
        val canonical = PluginCapabilityMatrix.canonicalId(capId.trim())
        if (canonical in PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES) return false
        if (canonical == PluginCapabilityMatrix.CAP_SCREEN_GUARD) return false
        val spec = PluginCapabilityMatrix.specOf(canonical) ?: return false
        if (!isSupportedOnHost(spec)) return false
        return authorizationError(grant, spec, canonical) == null
    }

    suspend fun invoke(
        call: PluginCapabilityCall,
        capId: String,
        method: String,
        argsJson: String,
    ): String {
        val authorized = when (val result = resolveAuthorizedCall(call, capId, method)) {
            is AuthorizedCall.Denied -> return err(result.error)
            is AuthorizedCall.Ready -> result
        }
        val args = parseArgs(argsJson) ?: return err("invalid_arguments")
        return try {
            dispatch(
                authorized.grant,
                call,
                authorized.canonicalId,
                authorized.methodTrimmed,
                authorized.methodLower,
                args,
                argsJson,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalArgumentException) {
            err("invalid_arguments")
        } catch (_: Exception) {
            err("internal_error")
        }
    }

    private sealed class AuthorizedCall {
        data class Ready(
            val grant: PluginCapabilityGrant,
            val canonicalId: String,
            val methodTrimmed: String,
            val methodLower: String,
        ) : AuthorizedCall()

        data class Denied(val error: String) : AuthorizedCall()
    }

    private fun resolveAuthorizedCall(
        call: PluginCapabilityCall,
        capId: String,
        method: String,
    ): AuthorizedCall {
        val grant = activeGrantForCall(call) ?: return AuthorizedCall.Denied("session_expired")
        val canonical = PluginCapabilityMatrix.canonicalId(capId.trim())
        val methodTrimmed = method.trim()
        val methodLower = methodTrimmed.lowercase()
        val error = checkCapabilityPolicy(grant, call, canonical, methodLower)
        return if (error != null) {
            AuthorizedCall.Denied(error)
        } else {
            AuthorizedCall.Ready(grant, canonical, methodTrimmed, methodLower)
        }
    }

    private fun activeGrantForCall(call: PluginCapabilityCall): PluginCapabilityGrant? =
        synchronizedBlock(lock) { activeGrantForCallLocked(call) }

    private fun activeGrantForCallLocked(call: PluginCapabilityCall): PluginCapabilityGrant? {
        if (!PLUGIN_ID_PATTERN.matches(call.pluginId)) return null
        val grant = grants[call.pluginId] ?: return null
        return grant.takeIf { it.active && it.versionCode == call.versionCode && it.generation == call.generation }
    }

    private fun checkCapabilityPolicy(
        grant: PluginCapabilityGrant,
        call: PluginCapabilityCall,
        canonical: String,
        methodLower: String,
    ): String? {
        if (canonical in PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES) return "capability_reserved"
        if (canonical == PluginCapabilityMatrix.CAP_SCREEN_GUARD) return "capability_unsupported"
        val spec = PluginCapabilityMatrix.specOf(canonical) ?: return "capability_not_declared"
        authorizationError(grant, spec, canonical)?.let { return it }
        if (!isSupportedOnHost(spec)) return "capability_unsupported"
        // Enforce clipboard write-only policy before gesture check so read attempts always report write_only_capability.
        if (canonical == "cap.clipboard" && methodLower in CLIPBOARD_READ_METHODS) return "write_only_capability"
        if (canonical in USER_GESTURE_CAPABILITIES && !call.inUserGesture) return "user_gesture_required"
        return null
    }

    private suspend fun dispatch(
        grant: PluginCapabilityGrant,
        call: PluginCapabilityCall,
        capId: String,
        method: String,
        methodLower: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String = when (capId) {
        // Group 1 — Core & Host (6)
        "core.ui" -> handleCoreUi(methodLower)
        "core.meta" -> handleCoreMeta(grant)
        "core.pkg_file" -> handlePkgFile(call.pluginId, methodLower, args)
        "core.i18n" -> handleCoreI18n(methodLower, args)
        "core.campus_time" -> handleCoreCampusTime(methodLower, args)
        "core.theme_skin" -> handleCoreThemeSkin()
        // Group 2 — Navigation & Shared Content Pages (6)
        "cap.nav_page" -> handleNavPage(call, methodLower, args)
        "cap.nav_plugin" -> handleNavPlugin(call, args)
        "cap.campus_browser" -> handleCampusBrowser(grant, args)
        "cap.webvpn_url" -> handleWebVpnUrl(methodLower, args)
        "cap.bundled_guide" -> handleBundledGuide(method, methodLower, args, rawArgsJson)
        "cap.home_shortcut" -> handleHomeShortcut(call, method, methodLower, args, rawArgsJson)
        // Group 3 — Window, Feedback & Dialogs (5)
        "cap.feedback" -> handleFeedback(call.pluginId, methodLower, args)
        "cap.haptic" -> handleHaptic(args)
        "cap.screen_ux" -> handleScreenUx(call, methodLower, args)
        "cap.dialog_sheet" -> handleDialogSheet(call.pluginId, method, args, rawArgsJson)
        "cap.widget_slot" -> handleWidgetSlot(call, methodLower, args)
        // Group 4 — Storage, Blob Cache & Backup (4)
        "cap.storage" -> handleStorage(call, methodLower, args)
        "cap.secure_storage" -> handleSecureStorage(call, methodLower, args)
        "cap.blob_cache" -> handleBlobCache(call, methodLower, args)
        "cap.state_backup" -> handleStateBackup(call, methodLower, args)
        // Group 5 — Codec, Barcode, Crypto, Pinyin, HTML & Markdown (6)
        "cap.codec" -> handleCodec(methodLower, args)
        "cap.barcode" -> handleBarcode(methodLower, args) ?: err("unsupported_method")
        "cap.crypto" -> handleCrypto(methodLower, args)
        "cap.pinyin_search" -> handlePinyinSearch(methodLower, args)
        "cap.html_parse" -> handleHtmlParse(methodLower, args)
        "cap.markdown" -> handleMarkdown(methodLower, args)
        // Group 6 — Network, CAS & Campus Wi-Fi (6)
        "cap.http" -> handleHttp(call, grant.httpDomains, args, forceBlob = false)
        "cap.bg_download" -> handleHttp(call, grant.httpDomains, args, forceBlob = true)
        "cap.cas_site" -> handleCasSite(grant, args)
        "cap.network_status" -> handleNetworkStatus()
        "cap.http_wifi_bind" -> handleWifiHttp(call, grant.httpDomains, args)
        "cap.wifi_info" -> handleWifiInfo()
        // Group 7 — Files, PDF, Images & Archives (5)
        "cap.file_pick" -> handleFilePick(args)
        "cap.file_export" -> handleFileExport(call.pluginId, args)
        "cap.pdf_read" -> handlePdfRead(call.pluginId, args)
        "cap.image_ops" -> handleImageOps(call, method, methodLower, args, rawArgsJson)
        "cap.archive_read" -> handleArchiveRead(call, methodLower, args)
        // Group 8 — System Handoffs (4)
        "cap.clipboard" -> handleClipboard(methodLower, args)
        "cap.share" -> handleShare(call.pluginId, args)
        "cap.external_link" -> handleExternalLink(args)
        "cap.dialer" -> handleDialer(args)
        // Group 9 — Reminders, Quiet, Calendar, Todo & Schedule Draft (6)
        "cap.reminder" -> handleReminder(call, args)
        "cap.focus_quiet" -> handleFocusQuiet(call, args)
        "cap.calendar_draft" -> handleCalendarDraft(call, methodLower, args)
        "cap.self_todo" -> handleSelfTodo(call.pluginId, method, rawArgsJson)
        "cap.custom_schedule_draft" -> handleCustomScheduleDraft(call.pluginId, method, rawArgsJson)
        "cap.schedule_match" -> handleScheduleMatch(methodLower, args)
        // Group 10 — Academic Data (11)
        "cap.school_tool" -> handleSchoolTool(call.pluginId, method, args, rawArgsJson)
        "cap.user_profile" -> handleUserProfile()
        "cap.dzpz_read" -> handleDzpzRead(call.pluginId, method, rawArgsJson)
        "cap.iclassface_read" -> handleIclassfaceRead(call.pluginId, method, rawArgsJson)
        // Group 11 — Learning, LMS, Zyxf, Textbooks & Judge (8)
        "cap.ebook_shelf" -> handleEbookShelf(call.pluginId, method, rawArgsJson)
        "cap.term_stats" -> handleTermStats(call.pluginId, method, rawArgsJson)
        "cap.reader_extension" -> handleReaderExtension(call.pluginId)
        "cap.reader_page_grant" -> handleReaderPageGrant(call.pluginId, method, args, rawArgsJson)
        "cap.judge_read" -> handleJudgeRead(call.pluginId, method, rawArgsJson)
        // Group 12 — Campus Life, Map, Weather & Directory (13)
        "cap.campus_map" -> handleCampusMap(method, methodLower, args, rawArgsJson)
        "cap.campus_weather" -> handleCampusWeather(methodLower, args, rawArgsJson)
        "cap.campus_activity" -> handleCampusActivity(call.pluginId, method, rawArgsJson)
        "cap.ywtb_portal" -> handleYwtbPortal(method, methodLower, args, rawArgsJson)
        // Group 13 — Community, Bulletins, Pidai & QR Scan (6)
        "cap.community_read" -> handleCommunityRead(call.pluginId, method, rawArgsJson)
        "cap.bulletin_read" -> handleBulletinRead(call.pluginId, method, rawArgsJson)
        "cap.inbox_read" -> handleInboxRead(call.pluginId, method, rawArgsJson)
        "cap.agent_tool" -> handleAgentTool(call.pluginId, method, rawArgsJson)
        "cap.agent_handoff" -> handleAgentHandoff(call.pluginId, args)
        "cap.qr_scan_pick" -> handleQrScanPick(call.pluginId)
        // Group 14 — Offline Recognition (2)
        "cap.offline_ocr" -> handleOfflineOcr(call.pluginId, args)
        "cap.offline_speech" -> handleOfflineSpeech(call.pluginId, args)
        // Remaining 19 granular read-only school-tool capabilities (campus_map/campus_weather handled above)
        else -> {
            val allowed = PluginCapabilityMatrix.GRANULAR_SCHOOL_TOOL_CAPABILITIES[capId]
                ?: return err("capability_not_declared")
            handleGranularSchoolTool(call.pluginId, allowed, method, methodLower, args, rawArgsJson)
        }
    }

    private fun handleCoreUi(methodLower: String): String = when (methodLower) {
        "theme", "gettheme", "get" -> buildJsonObject {
            put("ok", true)
            put("isDark", delegates.isDarkTheme())
            put("primaryColor", delegates.primaryColor())
        }.toString()
        "back", "registerback", "unregisterback", "handleback" -> buildJsonObject {
            put("ok", true)
            put("handled", false)
        }.toString()
        else -> err("unsupported_method")
    }

    private fun handleCoreMeta(grant: PluginCapabilityGrant): String = buildJsonObject {
        put("ok", true)
        put("pluginId", grant.pluginId)
        put("versionCode", grant.versionCode)
        put("generation", grant.generation)
        put("platform", delegates.platform.name.lowercase())
        put("hostVersion", delegates.hostVersion)
        put("capabilities", buildJsonArray {
            PluginCapabilityMatrix.ALL_CAPABILITY_IDS
                .filter { hasCapability(grant.pluginId, it) }
                .sorted()
                .forEach { add(JsonPrimitive(it)) }
        })
    }.toString()

    private fun handlePkgFile(pluginId: String, methodLower: String, args: JsonObject): String {
        if (methodLower != "read" && methodLower != "open" && methodLower != "get") {
            return err("unsupported_method")
        }
        val path = args["path"].pluginStringValue ?: return err("invalid_arguments")
        if (!isSafePluginPath(path)) return err("bad_path")
        val bytes = delegates.readPackageFile(pluginId, path) ?: return err("file_not_found")
        return buildJsonObject {
            put("ok", true)
            put("path", path)
            put("size", bytes.size)
            put("base64", Base64.encode(bytes))
        }.toString()
    }

    private fun handleFeedback(pluginId: String, methodLower: String, args: JsonObject): String =
        when (methodLower) {
            "toast", "message", "brief" -> {
                val msg = args["message"].pluginStringValue ?: return err("invalid_arguments")
                delegates.feedback.toast(msg)
                okEmpty()
            }
            "failure", "error" -> {
                val msg = args["message"].pluginStringValue ?: return err("invalid_arguments")
                delegates.feedback.failure(msg)
                okEmpty()
            }
            "log" -> {
                val msg = args["message"].pluginStringValue ?: return err("invalid_arguments")
                val level = args["level"].pluginStringValue ?: "debug"
                delegates.feedback.log(level, "Plugin/$pluginId", msg)
                okEmpty()
            }
            "haptic" -> {
                val style = args["style"].pluginStringValue ?: "light"
                buildJsonObject {
                    put("ok", true)
                    put("supported", delegates.feedback.haptic(style))
                }.toString()
            }
            else -> err("unsupported_method")
        }

    private fun handleScreenUx(
        call: PluginCapabilityCall,
        methodLower: String,
        args: JsonObject,
    ): String {
        val ux = delegates.screenUx ?: return err("capability_unsupported")
        return when (methodLower) {
            "update", "acquire", "set" -> {
                val keepScreenOn = args["keepScreenOn"].pluginBoolValue
                val brightness = args["brightness"].strictDoubleOrNull()?.toFloat()
                val sensitiveContent = args["sensitiveContent"].pluginBoolValue
                withActiveEffect(call, Effect.SCREEN) {
                    ux.update(call.pluginId, call.sessionId, keepScreenOn, brightness, sensitiveContent)
                }
            }
            "release", "clear" -> withActiveEffect(call, Effect.SCREEN) {
                ux.releaseSession(call.pluginId, call.sessionId)
                okEmpty()
            }
            else -> err("unsupported_method")
        }
    }

    internal fun withActiveWidget(call: PluginCapabilityCall, action: () -> String): String =
        synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) err("session_expired") else action()
        }

    private fun handleStorage(call: PluginCapabilityCall, methodLower: String, args: JsonObject): String {
        val pluginId = call.pluginId
        return when (methodLower) {
            "read", "get" -> {
                val key = args["key"].pluginStringValue ?: return err("invalid_arguments")
                val value = storageStoreFor(pluginId).read(key)
                buildJsonObject {
                    put("ok", true)
                    if (value == null) put("value", JsonNull) else put("value", value)
                }.toString()
            }
            "write", "set", "put" -> writeStorageEntry(call, args)
            "remove", "delete" -> removeStorageEntry(call, args)
            "keys", "list" -> buildJsonObject {
                put("ok", true)
                put("keys", buildJsonArray { storageStoreFor(pluginId).keys().forEach { add(JsonPrimitive(it)) } })
            }.toString()
            "stat", "usage" -> {
                val store = storageStoreFor(pluginId)
                buildJsonObject {
                    put("ok", true)
                    put("usedBytes", store.usedBytes())
                    put("maxBytes", store.maxTotalBytes)
                }.toString()
            }
            else -> err("unsupported_method")
        }
    }

    private fun writeStorageEntry(call: PluginCapabilityCall, args: JsonObject): String {
        val key = args["key"].pluginStringValue ?: return err("invalid_arguments")
        if (!PluginStorageQuotaStore.isValidKey(key)) return err("invalid_arguments")
        val value = args["value"].pluginStringValue ?: return err("invalid_arguments")
        var usedBytes = 0
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                val store = storageStoreForLocked(call.pluginId)
                try {
                    store.write(key, value)
                    usedBytes = store.usedBytes()
                    null
                } catch (_: IllegalArgumentException) {
                    "quota_exceeded"
                }
            }
        }
        if (error != null) return err(error)
        return buildJsonObject {
            put("ok", true)
            put("usedBytes", usedBytes)
        }.toString()
    }

    private fun removeStorageEntry(call: PluginCapabilityCall, args: JsonObject): String {
        val key = args["key"].pluginStringValue ?: return err("invalid_arguments")
        val allowed = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                false
            } else {
                storageStoreForLocked(call.pluginId).remove(key)
                true
            }
        }
        return if (allowed) okEmpty() else err("session_expired")
    }

    private fun handleSecureStorage(call: PluginCapabilityCall, methodLower: String, args: JsonObject): String {
        if (delegates.secureStoreFactory == null) return err("capability_unsupported")
        val pluginId = call.pluginId
        return when (methodLower) {
            "read", "get" -> {
                val key = args["key"].pluginStringValue ?: return err("invalid_arguments")
                validateSecureKey(key) ?: return err("invalid_arguments")
                val store = secureStoreFor(pluginId) ?: return err("capability_unsupported")
                val value = synchronizedBlock(secureLock) { store.withFreshSnapshot { store.getString(key) } }
                buildJsonObject {
                    put("ok", true)
                    if (value == null) put("value", JsonNull) else put("value", value)
                }.toString()
            }
            "write", "set", "put" -> writeSecureStorageEntry(call, args)
            "remove", "delete" -> removeSecureStorageEntry(call, args)
            "keys", "list" -> {
                val store = secureStoreFor(pluginId) ?: return err("capability_unsupported")
                buildJsonObject {
                    put("ok", true)
                    put("keys", buildJsonArray {
                        synchronizedBlock(secureLock) {
                            store.withFreshSnapshot {
                                store.keys()
                                    .filterNot { it.endsWith(RESERVED_WRITTEN_AT_SUFFIX) }
                                    .sorted()
                                    .forEach { add(JsonPrimitive(it)) }
                            }
                        }
                    })
                }.toString()
            }
            else -> err("unsupported_method")
        }
    }

    private fun writeSecureStorageEntry(call: PluginCapabilityCall, args: JsonObject): String {
        val key = args["key"].pluginStringValue ?: return err("invalid_arguments")
        val value = args["value"].pluginStringValue ?: return err("invalid_arguments")
        validateSecureKey(key) ?: return err("invalid_arguments")
        val keyBytes = key.encodeToByteArray().size.toLong()
        val valueBytes = value.encodeToByteArray().size.toLong()
        if (valueBytes > MAX_SECURE_VALUE_BYTES.toLong()) return err("quota_exceeded")
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                val store = secureStoreForLocked(call.pluginId)
                if (store == null) {
                    "capability_unsupported"
                } else {
                    val written = synchronizedBlock(secureLock) {
                        writeSecureEntryWithQuota(store, key, value, keyBytes, valueBytes)
                    }
                    if (written) null else "quota_exceeded"
                }
            }
        }
        return if (error != null) err(error) else okEmpty()
    }

    private fun writeSecureEntryWithQuota(
        store: KeyValueStore,
        key: String,
        value: String,
        keyBytes: Long,
        valueBytes: Long,
    ): Boolean = store.withFreshSnapshot {
        val currentTotal = store.keys()
            .asSequence()
            .filterNot { it.endsWith(RESERVED_WRITTEN_AT_SUFFIX) }
            .sumOf { k ->
                val existingVal = store.getString(k) ?: return@sumOf 0L
                k.encodeToByteArray().size.toLong() + existingVal.encodeToByteArray().size.toLong()
            }
        val existingBytes = store.getString(key)
            ?.let { keyBytes + it.encodeToByteArray().size.toLong() } ?: 0L
        val projected = currentTotal - existingBytes + keyBytes + valueBytes
        if (projected > MAX_SECURE_TOTAL_BYTES.toLong()) {
            false
        } else {
            store.putStringDurably(key, value)
            true
        }
    }

    private fun removeSecureStorageEntry(call: PluginCapabilityCall, args: JsonObject): String {
        val key = args["key"].pluginStringValue ?: return err("invalid_arguments")
        validateSecureKey(key) ?: return err("invalid_arguments")
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                val store = secureStoreForLocked(call.pluginId)
                if (store == null) {
                    "capability_unsupported"
                } else {
                    synchronizedBlock(secureLock) { store.withFreshSnapshot { store.remove(key) } }
                    null
                }
            }
        }
        return if (error != null) err(error) else okEmpty()
    }

    private fun handleCodec(methodLower: String, args: JsonObject): String = when (methodLower) {
        "base64encode" -> {
            val bytes = readBytesArg(args) ?: return err("invalid_arguments")
            buildJsonObject {
                put("ok", true)
                put("result", Base64.encode(bytes))
            }.toString()
        }
        "base64decode" -> {
            val encoded = args["data"].pluginStringValue ?: return err("invalid_arguments")
            val decoded = runCatching { Base64.decode(encoded) }.getOrNull() ?: return err("decode_failed")
            buildJsonObject {
                put("ok", true)
                put("base64", Base64.encode(decoded))
                put("size", decoded.size)
            }.toString()
        }
        "base64urlencode" -> {
            val bytes = readBytesArg(args) ?: return err("invalid_arguments")
            buildJsonObject {
                put("ok", true)
                put("result", base64UrlEncode(bytes))
            }.toString()
        }
        "base64urldecode" -> {
            val encoded = args["data"].pluginStringValue ?: return err("invalid_arguments")
            val decoded = base64UrlDecode(encoded) ?: return err("decode_failed")
            buildJsonObject {
                put("ok", true)
                put("base64", Base64.encode(decoded))
                put("size", decoded.size)
            }.toString()
        }
        "deflate" -> {
            val bytes = readBytesArg(args) ?: return err("invalid_arguments")
            val compressed = deflateBytes(bytes) ?: return err("encode_failed")
            buildJsonObject {
                put("ok", true)
                put("base64", Base64.encode(compressed))
                put("size", compressed.size)
            }.toString()
        }
        "inflate" -> {
            val b64 = args["dataBase64"].pluginStringValue ?: return err("invalid_arguments")
            val maxBytes = (args["maxBytes"].strictLongOrNull() ?: DEFAULT_INFLATE_MAX_BYTES.toLong())
                .coerceIn(1L, MAX_INFLATE_BYTES.toLong())
                .toInt()
            val compressed = runCatching { Base64.decode(b64) }.getOrNull() ?: return err("decode_failed")
            val raw = inflateBytes(compressed, maxBytes) ?: return err("decode_failed")
            buildJsonObject {
                put("ok", true)
                put("base64", Base64.encode(raw))
                put("size", raw.size)
            }.toString()
        }
        else -> handleBarcode(methodLower, args) ?: err("unsupported_method")
    }

    private fun handleBarcode(methodLower: String, args: JsonObject): String? = when (methodLower) {
        "qrencode" -> {
            val text = args["text"].pluginStringValue ?: return err("invalid_arguments")
            val matrix = qrCodeModules(text) ?: return err("encode_failed")
            buildJsonObject {
                put("ok", true)
                put("width", matrix.width)
                put("height", matrix.height)
                put("rows", buildJsonArray {
                    for (y in 0 until matrix.height) {
                        val row = CharArray(matrix.width) { x -> if (matrix[x, y]) '1' else '0' }.concatToString()
                        add(JsonPrimitive(row))
                    }
                })
            }.toString()
        }
        "code128encode" -> {
            val text = args["text"].pluginStringValue ?: return err("invalid_arguments")
            val matrix = code128Modules(text) ?: return err("encode_failed")
            val bits = CharArray(matrix.width) { x -> if (matrix[x, 0]) '1' else '0' }.concatToString()
            buildJsonObject {
                put("ok", true)
                put("width", matrix.width)
                put("height", matrix.height)
                put("bits", bits)
            }.toString()
        }
        "qrdecode" -> qrDecodeJson(args)
        else -> null
    }

    private fun qrDecodeJson(args: JsonObject): String {
        val width = args["width"].strictIntOrNull() ?: return err("invalid_arguments")
        val height = args["height"].strictIntOrNull() ?: return err("invalid_arguments")
        if (width <= 0 || height <= 0 || width.toLong() * height.toLong() > MAX_QR_PIXELS) {
            return err("invalid_arguments")
        }
        val arr = args["pixels"] as? JsonArray ?: return err("invalid_arguments")
        if (arr.size != width * height) return err("invalid_arguments")
        val pixels = IntArray(arr.size)
        for (i in arr.indices) {
            pixels[i] = arr[i].strictIntOrNull() ?: return err("invalid_arguments")
        }
        val text = qrDecodeArgb(pixels, width, height)
        return buildJsonObject {
            put("ok", true)
            if (text == null) put("text", JsonNull) else put("text", text)
        }.toString()
    }

    private fun handleCrypto(methodLower: String, args: JsonObject): String = when (methodLower) {
        "sha1" -> digestJson(PluginCryptoOps.sha1(readBytesArg(args) ?: return err("invalid_arguments")))
        "sha256" -> digestJson(PluginCryptoOps.sha256(readBytesArg(args) ?: return err("invalid_arguments")))
        "md5" -> digestJson(PluginCryptoOps.md5(readBytesArg(args) ?: return err("invalid_arguments")))
        "hmacmd5" -> {
            val key = readBytesArg(args, base64Key = "keyBase64", textKey = "key") ?: return err("invalid_arguments")
            val data = readBytesArg(args, base64Key = "dataBase64", textKey = "data") ?: return err("invalid_arguments")
            digestJson(PluginCryptoOps.hmacMd5(key, data))
        }
        "hmacsha256" -> {
            val key = readBytesArg(args, base64Key = "keyBase64", textKey = "key") ?: return err("invalid_arguments")
            val data = readBytesArg(args, base64Key = "dataBase64", textKey = "data") ?: return err("invalid_arguments")
            digestJson(PluginCryptoOps.hmacSha256(key, data))
        }
        "aescbc128encrypt" -> {
            val key = decodeBase64Arg(args, "keyBase64") ?: return err("invalid_arguments")
            val iv = decodeBase64Arg(args, "ivBase64") ?: return err("invalid_arguments")
            val data = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
            bytesJson(PluginCryptoOps.aesCbc128Encrypt(key, iv, data))
        }
        "aescbc128decrypt" -> {
            val key = decodeBase64Arg(args, "keyBase64") ?: return err("invalid_arguments")
            val iv = decodeBase64Arg(args, "ivBase64") ?: return err("invalid_arguments")
            val data = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
            bytesJson(PluginCryptoOps.aesCbc128Decrypt(key, iv, data))
        }
        "aesgcmencrypt" -> {
            val key = decodeBase64Arg(args, "keyBase64") ?: return err("invalid_arguments")
            val iv = decodeBase64Arg(args, "ivBase64") ?: return err("invalid_arguments")
            val aad = args["aadBase64"].pluginStringValue?.let {
                runCatching { Base64.decode(it) }.getOrNull() ?: return err("invalid_arguments")
            } ?: ByteArray(0)
            val data = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
            bytesJson(PluginCryptoOps.aesGcmEncrypt(key, iv, aad, data))
        }
        "aesgcmdecrypt" -> {
            val key = decodeBase64Arg(args, "keyBase64") ?: return err("invalid_arguments")
            val iv = decodeBase64Arg(args, "ivBase64") ?: return err("invalid_arguments")
            val aad = args["aadBase64"].pluginStringValue?.let {
                runCatching { Base64.decode(it) }.getOrNull() ?: return err("invalid_arguments")
            } ?: ByteArray(0)
            val data = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
            bytesJson(PluginCryptoOps.aesGcmDecrypt(key, iv, aad, data))
        }
        "randombytes" -> {
            val length = args["length"].strictIntOrNull() ?: return err("invalid_arguments")
            val bytes = PluginCryptoOps.randomBytes(length)
            buildJsonObject {
                put("ok", true)
                put("base64", Base64.encode(bytes))
                put("hex", bytes.toHex())
            }.toString()
        }
        else -> err("unsupported_method")
    }

    private suspend fun handleHttp(
        call: PluginCapabilityCall,
        allowedDomains: Set<String>,
        args: JsonObject,
        forceBlob: Boolean,
    ): String {
        val transport = delegates.httpTransport ?: return err("capability_unsupported")
        return executeHttpWithTransport(call, allowedDomains, args, forceBlob, transport)
    }

    private suspend fun handleWifiHttp(
        call: PluginCapabilityCall,
        allowedDomains: Set<String>,
        args: JsonObject,
    ): String {
        val wifi = delegates.wifi ?: return err("capability_unsupported")
        return executeHttpWithTransport(call, allowedDomains, args, forceBlob = false, wifi::requestWifiBound)
    }

    private suspend fun executeHttpWithTransport(
        call: PluginCapabilityCall,
        allowedDomains: Set<String>,
        args: JsonObject,
        forceBlob: Boolean,
        transport: suspend (PluginHttpRequest) -> PluginHttpResponse,
    ): String {
        val url = args["url"].pluginStringValue ?: return err("bad_url")
        val method = args["method"].pluginStringValue ?: "GET"
        val headersObj = args["headers"]
        val headers = if (headersObj == null || headersObj is JsonNull) {
            emptyMap()
        } else if (headersObj is JsonObject) {
            val map = LinkedHashMap<String, String>(headersObj.size)
            for ((k, v) in headersObj) {
                map[k] = v.pluginStringValue ?: return err("bad_headers")
            }
            map
        } else {
            return err("bad_headers")
        }
        val body = args["body"]?.takeUnless { it is JsonNull }?.let {
            it.pluginStringValue ?: return err("invalid_arguments")
        }
        val responseToBlob = forceBlob || args["responseToBlob"].pluginBoolValue == true
        val fileName = args["fileName"].pluginStringValue.orEmpty()
        return PluginHttpCapability.execute(
            pluginId = call.pluginId,
            allowedDomains = allowedDomains,
            method = method,
            url = url,
            headers = headers,
            body = body,
            responseToBlob = responseToBlob,
            fileName = fileName,
            blobCache = blobCache,
            transport = transport,
            storeBlob = { data, mimeType, name -> storeBlobIfActive(call, data, mimeType, name) },
        )
    }

    private fun storeBlobIfActive(
        call: PluginCapabilityCall,
        data: ByteArray,
        mimeType: String,
        name: String,
    ): BlobStat? = synchronizedBlock(lock) {
        if (activeGrantForCallLocked(call) == null) return@synchronizedBlock null
        blobCache.put(call.pluginId, data, mimeType = mimeType, name = name)
    }

    private suspend fun handleCasSite(grant: PluginCapabilityGrant, args: JsonObject): String {
        val siteId = args["siteId"].pluginStringValue?.trim() ?: return err("unknown_site")
        if (siteId !in grant.casSiteIds) return err("unknown_site")
        val method = (args["method"].pluginStringValue ?: "GET").trim().uppercase()
        if (method !in PluginHttpCapability.ALLOWED_METHODS) return err("bad_method")
        val body = args["body"]?.takeUnless { it is JsonNull }?.pluginStringValue
        if (body != null && method in PluginHttpCapability.BODYLESS_METHODS) return err("bad_request")
        val url = args["url"].pluginStringValue ?: return err("bad_url")
        val parsedUrl = PluginHttpCapability.parseHttpsUrl(url) ?: return err("bad_url")
        val rawHeaders = args["headers"]?.takeUnless { it is JsonNull }
        val headerMap = if (rawHeaders == null) {
            emptyMap()
        } else {
            val obj = rawHeaders as? JsonObject ?: return err("bad_headers")
            buildMap(obj.size) {
                for ((k, v) in obj) {
                    val strVal = v.pluginStringValue ?: return err("bad_headers")
                    put(k, strVal)
                }
            }
        }
        val normalizedHeaders = PluginHttpCapability.validateRequestHeaders(
            headerMap,
            PluginHttpCapability.CAS_SITE_FORBIDDEN_HEADERS,
        ) ?: return err("bad_headers")
        val headersJson = buildJsonObject {
            for ((k, v) in normalizedHeaders) put(k, v)
        }.toString()
        val siteFn = delegates.siteRequest ?: return err("capability_unsupported")
        return siteFn(grant.pluginId, siteId, method, parsedUrl.normalizedUrl, headersJson, body)
    }

    private fun handleWifiInfo(): String {
        val wifi = delegates.wifi ?: return err("capability_unsupported")
        val info = wifi.info() ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("info", runCatching { Json.parseToJsonElement(info) }.getOrElse { JsonPrimitive(info) })
        }.toString()
    }

    private suspend fun handleFilePick(args: JsonObject): String {
        val picker = delegates.filePick ?: return err("capability_unsupported")
        val mimeTypes = (args["mimeTypes"] as? JsonArray)?.mapNotNull { it.pluginStringValue }.orEmpty()
        val multiple = args["multiple"].pluginBoolValue ?: false
        val files = picker(mimeTypes, multiple)
        return buildJsonObject {
            put("ok", true)
            put("files", buildJsonArray {
                files.forEach { stat -> add(stat.toJson()) }
            })
        }.toString()
    }

    private suspend fun handleFileExport(pluginId: String, args: JsonObject): String {
        val exporter = delegates.fileExport ?: return err("capability_unsupported")
        val name = args["name"].pluginStringValue?.takeIf { it.isNotBlank() } ?: return err("invalid_arguments")
        val mime = args["mimeType"].pluginStringValue.orEmpty().ifBlank { "application/octet-stream" }
        val blobId = args["blobId"].pluginStringValue
        val data = if (blobId != null) {
            val stat = blobCache.stat(pluginId, blobId) ?: return err("blob_not_found")
            readFullOwnedBlob(pluginId, blobId, stat.size) ?: return err("blob_not_found")
        } else {
            val decoded = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
            if (decoded.size > PluginHttpCapability.MAX_BLOB_RESPONSE_BYTES) return err("response_too_large")
            decoded
        }
        val exported = exporter(name, mime, data)
        return buildJsonObject {
            put("ok", true)
            put("exported", exported)
        }.toString()
    }

    private suspend fun handlePdfRead(pluginId: String, args: JsonObject): String {
        val reader = delegates.pdfRead ?: return err("capability_unsupported")
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null && blobCache.stat(pluginId, blobId) == null) return err("blob_not_found")
        val pageIndex = args["pageIndex"]?.takeUnless { it is JsonNull }?.strictIntOrNull()
        return reader(pluginId, blobId, pageIndex)
    }

    private fun handleBlobCache(call: PluginCapabilityCall, methodLower: String, args: JsonObject): String {
        val pluginId = call.pluginId
        return when (methodLower) {
            "put" -> putBlobCacheEntry(call, args)
            "append" -> appendBlobCacheEntry(call, args)
            "stat" -> {
                val blobId = args["blobId"].pluginStringValue ?: return err("invalid_arguments")
                val stat = blobCache.stat(pluginId, blobId) ?: return err("blob_not_found")
                buildJsonObject {
                    put("ok", true)
                    put("blob", stat.toJson())
                }.toString()
            }
            "readrange", "read" -> {
                val blobId = args["blobId"].pluginStringValue ?: return err("invalid_arguments")
                val offset = args["offset"].strictLongOrNull() ?: 0L
                val length = args["length"].strictIntOrNull() ?: return err("invalid_arguments")
                val chunk = blobCache.readRange(pluginId, blobId, offset, length) ?: return err("blob_not_found")
                buildJsonObject {
                    put("ok", true)
                    put("offset", offset)
                    put("size", chunk.size)
                    put("base64", Base64.encode(chunk))
                }.toString()
            }
            "release", "delete", "remove" -> {
                val blobId = args["blobId"].pluginStringValue ?: return err("invalid_arguments")
                if (!blobCache.release(pluginId, blobId)) return err("blob_not_found")
                buildJsonObject {
                    put("ok", true)
                    put("released", true)
                }.toString()
            }
            "usage", "quota" -> buildJsonObject {
                put("ok", true)
                put("usedBytes", blobCache.usedBytes(pluginId))
                put("maxBytes", blobCache.maxBytesPerPlugin)
            }.toString()
            else -> err("unsupported_method")
        }
    }

    private fun putBlobCacheEntry(call: PluginCapabilityCall, args: JsonObject): String {
        val data = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
        val mime = args["mimeType"].pluginStringValue.orEmpty()
        val name = args["name"].pluginStringValue.orEmpty()
        if (!PluginBlobCache.isValidMetadata(mime, name)) return err("invalid_arguments")
        var stat: BlobStat? = null
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                try {
                    stat = blobCache.put(call.pluginId, data, mime, name)
                    null
                } catch (_: IllegalArgumentException) {
                    "quota_exceeded"
                }
            }
        }
        if (error != null) return err(error)
        return buildJsonObject {
            put("ok", true)
            put("blob", checkNotNull(stat).toJson())
        }.toString()
    }

    private fun appendBlobCacheEntry(call: PluginCapabilityCall, args: JsonObject): String {
        val blobId = args["blobId"].pluginStringValue ?: return err("invalid_arguments")
        val chunk = decodeBase64Arg(args, "dataBase64") ?: return err("invalid_arguments")
        var stat: BlobStat? = null
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                try {
                    val updated = blobCache.append(call.pluginId, blobId, chunk)
                    if (updated == null) {
                        "blob_not_found"
                    } else {
                        stat = updated
                        null
                    }
                } catch (_: IllegalArgumentException) {
                    "quota_exceeded"
                }
            }
        }
        if (error != null) return err(error)
        return buildJsonObject {
            put("ok", true)
            put("blob", checkNotNull(stat).toJson())
        }.toString()
    }

    private fun handleClipboard(methodLower: String, args: JsonObject): String {
        if (methodLower !in CLIPBOARD_WRITE_METHODS) return err("unsupported_method")
        val text = args["text"].pluginStringValue ?: return err("invalid_arguments")
        val writer = delegates.clipboardWrite ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("written", writer(text))
        }.toString()
    }

    private suspend fun handleShare(pluginId: String, args: JsonObject): String {
        val shareWithPluginFn = delegates.shareWithPlugin
        val shareFn = delegates.share
        if (shareWithPluginFn == null && shareFn == null) return err("capability_unsupported")
        val title = args["title"].pluginStringValue.orEmpty()
        val text = args["text"].pluginStringValue.orEmpty()
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null && blobCache.stat(pluginId, blobId) == null) return err("blob_not_found")
        val shared = if (shareWithPluginFn != null) {
            shareWithPluginFn(pluginId, title, text, blobId)
        } else {
            shareFn?.invoke(title, text, blobId) ?: return err("capability_unsupported")
        }
        return buildJsonObject {
            put("ok", true)
            put("shared", shared)
        }.toString()
    }

    private fun handleExternalLink(args: JsonObject): String {
        val url = args["url"].pluginStringValue?.trim() ?: return err("invalid_arguments")
        if (!isAllowedExternalLink(url)) return err("scheme_not_allowed")
        val opener = delegates.externalLink ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("opened", opener(url))
        }.toString()
    }

    private fun handleReminder(call: PluginCapabilityCall, args: JsonObject): String {
        val syncFn = delegates.reminderSync ?: return err("capability_unsupported")
        val nextJson = args["next"]?.takeUnless { it is JsonNull }?.toString()
        val completedJson = args["completed"]?.takeUnless { it is JsonNull }?.toString()
        val dismiss = args["dismiss"].pluginBoolValue ?: false
        return withActiveEffect(call, Effect.REMINDER) {
            buildJsonObject {
                put("ok", true)
                put("synced", syncFn(call.pluginId, nextJson, completedJson, dismiss))
            }.toString()
        }
    }

    private fun handleFocusQuiet(call: PluginCapabilityCall, args: JsonObject): String {
        val setter = delegates.focusQuietSet ?: return err("capability_unsupported")
        val untilEl = args["untilMs"]
        val untilMs = if (untilEl == null || untilEl is JsonNull) null else untilEl.strictLongOrNull() ?: return err("invalid_arguments")
        return withActiveEffect(call, Effect.FOCUS) {
            buildJsonObject {
                put("ok", true)
                put("updated", setter(call.pluginId, untilMs))
            }.toString()
        }
    }

    private suspend fun handleCalendarDraft(
        call: PluginCapabilityCall,
        methodLower: String,
        args: JsonObject,
    ): String {
        val title = args["title"].pluginStringValue?.takeIf { it.isNotBlank() } ?: return err("invalid_arguments")
        val startMs = args["startMs"].strictLongOrNull() ?: return err("invalid_arguments")
        val endMs = args["endMs"].strictLongOrNull() ?: return err("invalid_arguments")
        if (endMs < startMs) return err("invalid_arguments")
        val location = args["location"].pluginStringValue.orEmpty()
        val notes = args["notes"].pluginStringValue.orEmpty()
        return when (methodLower) {
            "buildics", "ics" -> {
                val allDay = args["allDay"].pluginBoolValue ?: false
                val uid = args["uid"].pluginStringValue?.takeIf { it.isNotBlank() }
                    ?: "${call.pluginId}-${startMs}@xjtu-toolbox"
                val ics = buildCalendarIcs(
                    uid = uid,
                    title = title,
                    startMs = startMs,
                    endMs = endMs,
                    location = location,
                    notes = notes,
                    allDay = allDay,
                )
                buildJsonObject {
                    put("ok", true)
                    put("ics", ics)
                    put("fileName", "event.ics")
                    put("mimeType", "text/calendar")
                }.toString()
            }
            "create", "open", "opendraft", "draft" -> {
                if (!call.inUserGesture) return err("user_gesture_required")
                val draftFn = delegates.calendarDraft ?: return err("capability_unsupported")
                buildJsonObject {
                    put("ok", true)
                    put("opened", draftFn(title, startMs, endMs, location, notes))
                }.toString()
            }
            else -> err("unsupported_method")
        }
    }

    private suspend fun handleOfflineOcr(pluginId: String, args: JsonObject): String {
        val ocr = delegates.offlineOcr ?: return err("capability_unsupported")
        val blobId = args["blobId"].pluginStringValue ?: return err("invalid_arguments")
        if (blobCache.stat(pluginId, blobId) == null) return err("blob_not_found")
        return ocr(pluginId, blobId)
    }

    private suspend fun handleOfflineSpeech(pluginId: String, args: JsonObject): String {
        val speech = delegates.offlineSpeech ?: return err("capability_unsupported")
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null && blobCache.stat(pluginId, blobId) == null) return err("blob_not_found")
        return speech(pluginId, blobId)
    }

    private suspend fun handleSchoolTool(
        pluginId: String,
        method: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        val methodLower = method.lowercase()
        val explicitTool = explicitToolSelector(methodLower, args)
        val toolName = (explicitTool ?: method.takeUnless { methodLower in GENERIC_CALL_METHODS }).orEmpty().trim()
        if (toolName !in PluginCapabilityMatrix.READ_ONLY_SCHOOL_TOOLS) {
            return err("tool_not_allowed")
        }
        val toolFn = delegates.schoolTool ?: return err("capability_unsupported")
        val toolArgsJson = args["args"]?.toString() ?: rawArgsJson.ifBlank { "{}" }
        return toolFn(pluginId, toolName, toolArgsJson)
    }

    private fun handleUserProfile(): String {
        val profileFn = delegates.userProfile ?: return err("capability_unsupported")
        return profileFn()
    }

    private fun handleAgentTool(pluginId: String, method: String, rawArgsJson: String): String {
        val agentFn = delegates.agentTool ?: return err("capability_unsupported")
        return agentFn(pluginId, method, rawArgsJson)
    }

    private fun handleReaderExtension(pluginId: String): String {
        val readerFn = delegates.readerExtension ?: return err("capability_unsupported")
        return readerFn(pluginId)
    }

    private fun handleNavPage(call: PluginCapabilityCall, methodLower: String, args: JsonObject): String {
        if (methodLower == "listopenablepages" || methodLower == "list" || methodLower == "listpages") {
            return buildJsonObject {
                put("ok", true)
                put("routes", buildJsonArray {
                    PluginCapabilityMatrix.SAFE_OPENABLE_ROUTE_IDS.sorted().forEach { add(JsonPrimitive(it)) }
                })
            }.toString()
        }
        if (!call.inUserGesture) return err("user_gesture_required")
        if (methodLower != "open" && methodLower != "navigate" && methodLower != "go") {
            return err("unsupported_method")
        }
        val route = args["route"].pluginStringValue?.trim()
            ?: args["page"].pluginStringValue?.trim()
            ?: args["id"].pluginStringValue?.trim()
            ?: return err("invalid_arguments")
        if (!isSafeOpenableRoute(route)) return err("route_not_allowed")
        val parsed = appRouteOf(route) ?: return err("route_not_allowed")
        if (!isSafeOpenableRoute(parsed.id)) return err("route_not_allowed")
        val opener = delegates.openRoute ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("opened", opener(parsed.id))
            put("route", parsed.id)
        }.toString()
    }

    private fun handleNavPlugin(call: PluginCapabilityCall, args: JsonObject): String {
        val targetPluginId = args["pluginId"].pluginStringValue?.trim() ?: call.pluginId
        if (!PLUGIN_ID_PATTERN.matches(targetPluginId)) return err("invalid_arguments")
        val page = args["page"].pluginStringValue?.trim().orEmpty()
        if (page.isNotEmpty() && !isSafePluginPath(page)) return err("bad_path")
        val opener = delegates.openPluginPage ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("opened", opener(targetPluginId, page))
            put("pluginId", targetPluginId)
            put("page", page)
        }.toString()
    }

    private fun handleCampusBrowser(grant: PluginCapabilityGrant, args: JsonObject): String {
        val url = args["url"].pluginStringValue?.trim() ?: return err("bad_url")
        val parsed = PluginHttpCapability.parseHttpsUrl(url) ?: return err("bad_url")
        val allowedHosts = LinkedHashSet<String>()
        allowedHosts.add("xjtu.edu.cn")
        allowedHosts.add("*.xjtu.edu.cn")
        allowedHosts.addAll(grant.httpDomains)
        if (!PluginHttpCapability.isHostAllowed(parsed.host, allowedHosts)) {
            return err("domain_not_allowed")
        }
        val opener = delegates.openCampusBrowser ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("opened", opener(parsed.normalizedUrl))
            put("url", parsed.normalizedUrl)
        }.toString()
    }

    private fun handleWebVpnUrl(methodLower: String, args: JsonObject): String {
        val url = args["url"].pluginStringValue?.trim() ?: return err("invalid_arguments")
        if (url.isEmpty() || url.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) {
            return err("bad_url")
        }
        return when (methodLower) {
            "encode", "tovpnurl", "tovpn" -> {
                if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                    return err("bad_url")
                }
                val converted = webVpnCodec.toVpnUrl(url)
                buildJsonObject {
                    put("ok", true)
                    put("url", converted)
                    put("isWebVpn", WebVpnUrl.isWebVpnUrl(converted))
                }.toString()
            }
            "decode", "fromvpnurl", "fromvpn" -> {
                val decoded = webVpnCodec.fromVpnUrl(url)?.let(::stripLoneRootSlash) ?: return err("decode_failed")
                buildJsonObject {
                    put("ok", true)
                    put("url", decoded)
                }.toString()
            }
            "iswebvpnurl", "check" -> buildJsonObject {
                put("ok", true)
                put("isWebVpn", WebVpnUrl.isWebVpnUrl(url))
            }.toString()
            else -> err("unsupported_method")
        }
    }

    private suspend fun handleBundledGuide(
        method: String,
        methodLower: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        delegates.bundledGuide?.let { return it(method, rawArgsJson) }
        return when (methodLower) {
            "tips", "listtips" -> handleBundledGuideTips(args)
            "read", "get" -> handleBundledGuideRead(args)
            "search" -> handleBundledGuideSearch(args)
            else -> err("unsupported_method")
        }
    }

    private fun handleBundledGuideTips(args: JsonObject): String {
        val query = args["query"].pluginStringValue?.trim().orEmpty()
        val safeOnly = args["safeOnly"].pluginBoolValue ?: true
        val tips = Tips.all.filter { tip ->
            val routeOk = !safeOnly || tip.route?.id?.let(::isSafeOpenableRoute) != false
            val queryOk = query.isEmpty() || PinyinSearch.bestMatch(listOf(tip.title, tip.body), query) != null
            routeOk && queryOk
        }
        return buildJsonObject {
            put("ok", true)
            put("tips", buildJsonArray {
                tips.forEach { tip ->
                    val routeId = tip.route?.id?.takeIf { !safeOnly || isSafeOpenableRoute(it) }
                    add(buildJsonObject {
                        put("id", tip.id)
                        put("kind", tip.kind.name.lowercase())
                        put("title", tip.title)
                        put("body", tip.body)
                        if (routeId == null) put("route", JsonNull) else put("route", routeId)
                    })
                }
            })
        }.toString()
    }

    private suspend fun handleBundledGuideRead(args: JsonObject): String {
        val name = args["name"].pluginStringValue?.trim()?.ifEmpty { "campus-guide.md" } ?: "campus-guide.md"
        if (name !in ALLOWED_BUNDLED_GUIDES) return err("file_not_found")
        val text = runCatching { readBundledText(name) }.getOrNull() ?: return err("guide_unavailable")
        return buildJsonObject {
            put("ok", true)
            put("name", name)
            put("size", text.encodeToByteArray().size)
            put("text", text)
        }.toString()
    }

    private suspend fun handleBundledGuideSearch(args: JsonObject): String {
        val query = args["query"].pluginStringValue?.trim()?.takeIf { it.isNotEmpty() }
            ?: return err("invalid_arguments")
        val matchedTips = Tips.all.mapNotNull { tip ->
            PinyinSearch.bestMatch(listOf(tip.title, tip.body), query)?.let { kind -> Triple(tip, kind, tip.route?.id) }
        }.sortedBy { it.second }.take(20)
        val guideText = runCatching { readBundledText("campus-guide.md") }.getOrNull()
        val sections = guideText?.let { extractGuideSections(it, query) }.orEmpty()
        return buildJsonObject {
            put("ok", true)
            put("tips", buildJsonArray {
                matchedTips.forEach { (tip, kind, routeId) ->
                    val safeRoute = routeId?.takeIf(::isSafeOpenableRoute)
                    add(buildJsonObject {
                        put("id", tip.id)
                        put("title", tip.title)
                        put("body", tip.body)
                        put("kind", kind.name.lowercase())
                        if (safeRoute == null) put("route", JsonNull) else put("route", safeRoute)
                    })
                }
            })
            put("guideSections", buildJsonArray { sections.forEach { add(JsonPrimitive(it)) } })
        }.toString()
    }

    private fun extractGuideSections(guideText: String, query: String): List<String> =
        guideText.split("\n#").mapNotNull { block ->
            val trimmed = block.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val header = trimmed.lineSequence().firstOrNull().orEmpty()
            val matches = trimmed.contains(query, ignoreCase = true) || PinyinSearch.match(header, query) != null
            if (matches) trimmed.take(500) else null
        }.take(10)

    private fun handleHomeShortcut(
        call: PluginCapabilityCall,
        method: String,
        methodLower: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        val isPin = methodLower in HOME_SHORTCUT_PIN_METHODS
        if (isPin && !call.inUserGesture) return err("user_gesture_required")
        if (isPin) {
            args["route"].pluginStringValue?.trim()?.takeIf { it.isNotEmpty() }?.let { route ->
                if (!isSafeOpenableRoute(route) || appRouteOf(route) == null) return err("route_not_allowed")
            }
        }
        val delegate = delegates.homeShortcut ?: return err("capability_unsupported")
        return delegate(call.pluginId, method, rawArgsJson)
    }

    private fun handleHaptic(args: JsonObject): String {
        val style = args["style"].pluginStringValue ?: "light"
        val supported = delegates.haptic?.invoke(style) ?: delegates.feedback.haptic(style)
        return buildJsonObject {
            put("ok", true)
            put("style", style)
            put("supported", supported)
        }.toString()
    }

    private suspend fun handleDialogSheet(
        pluginId: String,
        method: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        val title = args["title"].pluginStringValue
        val message = args["message"].pluginStringValue
        if (title.isNullOrBlank() && message.isNullOrBlank()) return err("invalid_arguments")
        val delegate = delegates.dialogSheet ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private fun handleStateBackup(call: PluginCapabilityCall, methodLower: String, args: JsonObject): String =
        when (methodLower) {
            "exportsnapshot", "export", "backup" -> exportStateSnapshot(call)
            "importsnapshot", "import", "restore" -> importStateSnapshot(call, args)
            else -> err("unsupported_method")
        }

    private fun exportStateSnapshot(call: PluginCapabilityCall): String {
        val pluginId = call.pluginId
        val store = storageStoreFor(pluginId)
        val keys = store.keys().sorted()
        val snapshotJson = buildJsonObject {
            put("formatVersion", STATE_BACKUP_VERSION)
            put("pluginId", pluginId)
            put("entries", buildJsonObject {
                for (key in keys) {
                    store.read(key)?.let { put(key, it) }
                }
            })
        }.toString()
        val bytes = snapshotJson.encodeToByteArray()
        if (bytes.size.toLong() > blobCache.maxBytesPerPlugin) return err("quota_exceeded")
        var stat: BlobStat? = null
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                try {
                    stat = blobCache.put(pluginId, bytes, "application/json", "state-backup.json")
                    null
                } catch (_: IllegalArgumentException) {
                    "quota_exceeded"
                }
            }
        }
        if (error != null) return err(error)
        return buildJsonObject {
            put("ok", true)
            put("formatVersion", STATE_BACKUP_VERSION)
            put("entryCount", keys.size)
            put("sizeBytes", bytes.size)
            put("blob", checkNotNull(stat).toJson())
            put("json", snapshotJson)
        }.toString()
    }

    private fun importStateSnapshot(call: PluginCapabilityCall, args: JsonObject): String {
        val pluginId = call.pluginId
        val rawJson = readBackupJsonArg(pluginId, args) ?: return err(lastBackupError(pluginId, args))
        if (rawJson.encodeToByteArray().size > MAX_STATE_BACKUP_BYTES) return err("quota_exceeded")
        val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return err("invalid_arguments")
        if (root["formatVersion"].strictIntOrNull() != STATE_BACKUP_VERSION) return err("invalid_arguments")
        val sourcePluginId = root["pluginId"].pluginStringValue
        if (sourcePluginId != null && sourcePluginId != pluginId) return err("plugin_mismatch")
        val incoming = parseBackupEntries(root["entries"]) ?: return err("invalid_arguments")
        val replace = args["replace"].pluginBoolValue ?: true
        var usedBytes = 0
        val error = synchronizedBlock(lock) {
            if (activeGrantForCallLocked(call) == null) {
                "session_expired"
            } else {
                val store = storageStoreForLocked(pluginId)
                try {
                    store.importEntries(incoming, replace = replace)
                    usedBytes = store.usedBytes()
                    null
                } catch (_: IllegalArgumentException) {
                    "quota_exceeded"
                }
            }
        }
        if (error != null) return err(error)
        return buildJsonObject {
            put("ok", true)
            put("importedCount", incoming.size)
            put("usedBytes", usedBytes)
        }.toString()
    }

    private fun readBackupJsonArg(pluginId: String, args: JsonObject): String? {
        val blobId = args["blobId"].pluginStringValue ?: return args["json"].pluginStringValue
        val stat = blobCache.stat(pluginId, blobId) ?: return null
        val bytes = readFullOwnedBlob(pluginId, blobId, stat.size) ?: return null
        return runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
    }

    private fun lastBackupError(pluginId: String, args: JsonObject): String {
        val blobId = args["blobId"].pluginStringValue ?: return "invalid_arguments"
        val stat = blobCache.stat(pluginId, blobId) ?: return "blob_not_found"
        readFullOwnedBlob(pluginId, blobId, stat.size) ?: return "blob_not_found"
        return "decode_failed"
    }

    private fun parseBackupEntries(element: JsonElement?): Map<String, String>? {
        val entriesObj = element as? JsonObject ?: return null
        val incoming = LinkedHashMap<String, String>(entriesObj.size)
        for ((k, v) in entriesObj) {
            if (validateSecureKey(k) == null) return null
            val str = v.pluginStringValue ?: return null
            incoming[k] = str
        }
        return incoming
    }

    private fun handleNetworkStatus(): String {
        val statusFn = delegates.networkStatus ?: return err("capability_unsupported")
        return statusFn()
    }

    private suspend fun handleImageOps(
        call: PluginCapabilityCall,
        method: String,
        methodLower: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        if (methodLower in IMAGE_SAVE_METHODS && !call.inUserGesture) return err("user_gesture_required")
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null && blobCache.stat(call.pluginId, blobId) == null) return err("blob_not_found")
        val delegate = delegates.imageOps ?: return err("capability_unsupported")
        return delegate(call.pluginId, method, rawArgsJson)
    }

    private fun handleArchiveRead(call: PluginCapabilityCall, methodLower: String, args: JsonObject): String {
        val isList = methodLower == "list" || methodLower == "entries"
        val isRead = methodLower == "readentry" || methodLower == "read"
        if (!isList && !isRead) return err("unsupported_method")
        val requestedName = if (isRead) {
            val name = args["path"].pluginStringValue ?: args["name"].pluginStringValue ?: return err("invalid_arguments")
            if (!ArchivePaths.isSafeRelativePath(name)) return err("bad_path")
            name
        } else {
            null
        }
        val zipBytes = resolveArchiveBytes(call.pluginId, args) ?: return err(archiveBytesError(args))
        val zip = openValidatedZip(zipBytes) ?: return err("archive_invalid")
        validateArchiveEntries(zip)?.let { return err(it) }
        return if (requestedName == null) {
            listArchiveEntriesJson(zip)
        } else {
            readArchiveEntry(call, zip, requestedName, args)
        }
    }

    private fun resolveArchiveBytes(pluginId: String, args: JsonObject): ByteArray? {
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null) {
            val stat = blobCache.stat(pluginId, blobId) ?: return null
            return readFullOwnedBlob(pluginId, blobId, stat.size)
        }
        return decodeBase64Arg(args, "dataBase64")?.takeIf { it.size <= PluginHttpCapability.MAX_BLOB_RESPONSE_BYTES }
    }

    private fun archiveBytesError(args: JsonObject): String {
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null) {
            return "blob_not_found"
        }
        val decoded = decodeBase64Arg(args, "dataBase64") ?: return "invalid_arguments"
        return if (decoded.size > PluginHttpCapability.MAX_BLOB_RESPONSE_BYTES) "response_too_large" else "invalid_arguments"
    }

    private fun openValidatedZip(zipBytes: ByteArray): BoundedZip? = try {
        BoundedZip(zipBytes, MAX_ZIP_ENTRIES, MAX_ZIP_ENTRY_BYTES, delegates.zipCodec ?: DEFAULT_ZIP_CODEC)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun validateArchiveEntries(zip: BoundedZip): String? {
        var totalUncompressed = 0L
        for (entryName in zip.names) {
            if (!ArchivePaths.isSafeRelativePath(entryName.removeSuffix("/"))) return "bad_path"
            totalUncompressed += zip.size(entryName).toLong()
            if (totalUncompressed > MAX_ZIP_TOTAL_BYTES) return "archive_too_large"
        }
        return null
    }

    private fun listArchiveEntriesJson(zip: BoundedZip): String = buildJsonObject {
        put("ok", true)
        put("entries", buildJsonArray {
            for (entryName in zip.names) {
                add(buildJsonObject {
                    put("name", entryName)
                    put("size", zip.size(entryName))
                    put("isDirectory", entryName.endsWith('/'))
                })
            }
        })
    }.toString()

    private fun readArchiveEntry(
        call: PluginCapabilityCall,
        zip: BoundedZip,
        requestedName: String,
        args: JsonObject,
    ): String {
        if (requestedName !in zip.names) return err("file_not_found")
        val entrySize = zip.size(requestedName)
        val asBlob = args["asBlob"].pluginBoolValue ?: false
        val asBase64 = args["asBase64"].pluginBoolValue ?: false
        if (!asBlob && !asBase64 && entrySize > MAX_ARCHIVE_TEXT_BYTES) return err("response_too_large")
        val out = readZipEntryBytes(zip, requestedName, entrySize) ?: return err("archive_invalid")
        return formatArchiveEntry(call, requestedName, out, asBlob, asBase64, args)
    }

    private fun readZipEntryBytes(zip: BoundedZip, entryName: String, entrySize: Int): ByteArray? {
        val out = ByteArray(entrySize)
        var offset = 0
        return try {
            zip.read(entryName) { chunk, count ->
                chunk.copyInto(out, destinationOffset = offset, startIndex = 0, endIndex = count)
                offset += count
            }
            out
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun formatArchiveEntry(
        call: PluginCapabilityCall,
        requestedName: String,
        out: ByteArray,
        asBlob: Boolean,
        asBase64: Boolean,
        args: JsonObject,
    ): String = when {
        asBlob -> {
            val stat = try {
                storeBlobIfActive(call, out, args["mimeType"].pluginStringValue.orEmpty(), requestedName.substringAfterLast('/'))
                    ?: return err("session_expired")
            } catch (_: IllegalArgumentException) {
                return err("quota_exceeded")
            }
            buildJsonObject {
                put("ok", true)
                put("name", requestedName)
                put("size", out.size)
                put("blob", stat.toJson())
            }.toString()
        }
        asBase64 -> buildJsonObject {
            put("ok", true)
            put("name", requestedName)
            put("size", out.size)
            put("base64", Base64.encode(out))
        }.toString()
        else -> {
            val text = runCatching { out.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
                ?: return err("decode_failed")
            buildJsonObject {
                put("ok", true)
                put("name", requestedName)
                put("size", out.size)
                put("text", text)
            }.toString()
        }
    }

    private fun handleDialer(args: JsonObject): String {
        val raw = args["phone"].pluginStringValue
            ?: args["number"].pluginStringValue
            ?: args["tel"].pluginStringValue
            ?: return err("invalid_arguments")
        val normalized = raw.toDialableTel()
        if (normalized.isEmpty()) return err("invalid_arguments")
        val dialerFn = delegates.dialer ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("opened", dialerFn(normalized))
            put("phone", normalized)
        }.toString()
    }

    private suspend fun handleSelfTodo(pluginId: String, method: String, rawArgsJson: String): String {
        val delegate = delegates.selfTodo ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private suspend fun handleCustomScheduleDraft(pluginId: String, method: String, rawArgsJson: String): String {
        val delegate = delegates.customScheduleDraft ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private suspend fun handleJudgeRead(pluginId: String, method: String, rawArgsJson: String): String {
        val delegate = delegates.judgeRead ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private suspend fun handleCampusActivity(pluginId: String, method: String, rawArgsJson: String): String {
        val delegate = delegates.campusActivity ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private suspend fun handleCommunityRead(pluginId: String, method: String, rawArgsJson: String): String {
        val delegate = delegates.communityRead ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private suspend fun handleBulletinRead(pluginId: String, method: String, rawArgsJson: String): String {
        val delegate = delegates.bulletinRead ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private suspend fun handleAgentHandoff(pluginId: String, args: JsonObject): String {
        val prompt = args["prompt"].pluginStringValue?.takeIf { it.isNotBlank() }
            ?: args["message"].pluginStringValue?.takeIf { it.isNotBlank() }
            ?: return err("invalid_arguments")
        val contextJson = args["context"]?.takeUnless { it is JsonNull }?.toString() ?: "{}"
        val delegate = delegates.agentHandoff ?: return err("capability_unsupported")
        return buildJsonObject {
            put("ok", true)
            put("handedOff", delegate(pluginId, prompt, contextJson))
        }.toString()
    }

    private suspend fun handleQrScanPick(pluginId: String): String {
        val delegate = delegates.qrScanPick ?: return err("capability_unsupported")
        val text = delegate(pluginId)
        return buildJsonObject {
            put("ok", true)
            if (text == null) put("text", JsonNull) else put("text", text)
        }.toString()
    }

    private suspend fun handleReaderPageGrant(
        pluginId: String,
        method: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        val blobId = args["blobId"].pluginStringValue
        if (blobId != null && blobCache.stat(pluginId, blobId) == null) return err("blob_not_found")
        val delegate = delegates.readerPageGrant ?: return err("capability_unsupported")
        return delegate(pluginId, method, rawArgsJson)
    }

    private fun explicitToolSelector(methodLower: String, args: JsonObject): String? =
        args["tool"].pluginStringValue
            ?: if (methodLower in GENERIC_CALL_METHODS) args["name"].pluginStringValue else null

    private suspend fun handleGranularSchoolTool(
        pluginId: String,
        allowedTools: Set<String>,
        method: String,
        methodLower: String,
        args: JsonObject,
        rawArgsJson: String,
    ): String {
        val explicitTool = explicitToolSelector(methodLower, args)
        val resolved = when {
            explicitTool != null -> explicitTool.trim()
            methodLower !in GENERIC_CALL_METHODS -> {
                if (method in allowedTools) method
                else if (allowedTools.size == 1 && methodLower in DEFAULT_TOOL_QUERY_METHODS) allowedTools.first()
                else method
            }
            allowedTools.size == 1 -> allowedTools.first()
            else -> ""
        }
        if (resolved !in allowedTools) return err("tool_not_allowed")
        val toolFn = delegates.schoolTool ?: return err("capability_unsupported")
        val toolArgsJson = args["args"]?.toString() ?: rawArgsJson.ifBlank { "{}" }
        return toolFn(pluginId, resolved, toolArgsJson)
    }

    private fun authorizationError(
        grant: PluginCapabilityGrant,
        spec: PluginCapabilitySpec,
        canonical: String,
    ): String? {
        if (spec.auth == CapabilityAuthPolicy.IMPLICIT_CORE) return null
        val declared = canonical in grant.requiredCapabilities || canonical in grant.optionalCapabilities
        if (!declared) return "capability_not_declared"
        if (canonical in grant.deniedCapabilities) return "permission_denied"
        val requiresExplicitGrant =
            canonical in PluginCapabilityMatrix.CONSENT_CAPABILITY_IDS || canonical in grant.optionalCapabilities
        if (requiresExplicitGrant && canonical !in grant.grantedCapabilities) {
            return "permission_denied"
        }
        return null
    }

    private fun isSupportedOnHost(spec: PluginCapabilitySpec): Boolean {
        val override = delegates.supportedCapabilitiesOverride
        if (override != null && spec.id !in override) return false
        val support = spec.platforms[delegates.platform] ?: return false
        return (support.status == CapabilitySupport.SUPPORTED || support.status == CapabilitySupport.DEGRADED) &&
            delegates.hostVersion >= support.minHostVersion
    }

    private fun storageStoreFor(pluginId: String): PluginStorageQuotaStore =
        synchronizedBlock(lock) { storageStoreForLocked(pluginId) }

    private fun storageStoreForLocked(pluginId: String): PluginStorageQuotaStore =
        storageStores.getOrPut(pluginId) {
            PluginStorageQuotaStore(pluginId = pluginId, storeFactory = delegates.keyValueFactory)
        }

    private fun secureStoreFor(pluginId: String): KeyValueStore? {
        if (delegates.secureStoreFactory == null) return null
        return synchronizedBlock(lock) { secureStoreForLocked(pluginId) }
    }

    private fun secureStoreForLocked(pluginId: String): KeyValueStore? {
        val factory = delegates.secureStoreFactory ?: return null
        val storeName = secureStoreNameFor(pluginId)
        return secureStores.getOrPut(pluginId) { factory(storeName) }
    }

    private fun clearPluginDataLocked(pluginId: String) {
        val failures = mutableListOf<Throwable>()
        val cachedStorage = storageStores.remove(pluginId)
        val cachedSecure = secureStores.remove(pluginId)

        runCatching {
            val storage = cachedStorage
                ?: PluginStorageQuotaStore(pluginId = pluginId, storeFactory = delegates.keyValueFactory)
            storage.clear()
        }.onFailure { failures += it }

        val secureFactory = delegates.secureStoreFactory
        if (secureFactory != null) {
            val storeName = secureStoreNameFor(pluginId)
            runCatching {
                val target = cachedSecure ?: secureFactory(storeName)
                synchronizedBlock(secureLock) { target.clear() }
            }.onFailure { failures += it }
            if (secureFactory === DEFAULT_SECURE_STORE_FACTORY) {
                runCatching { wipeSecureStore(storeName) }.onFailure { failures += it }
            }
        }

        runCatching { blobCache.clearPlugin(pluginId) }.onFailure { failures += it }
        runCatching { delegates.keyValueFactory(widgetStoreNameFor(pluginId)).clear() }.onFailure { failures += it }

        if (failures.isNotEmpty()) {
            val first = failures.first()
            for (i in 1 until failures.size) {
                first.addSuppressed(failures[i])
            }
            throw IllegalStateException("Incomplete uninstall cleanup for $pluginId (${failures.size} failure(s))", first)
        }
    }

    private fun readFullOwnedBlob(pluginId: String, blobId: String, size: Long): ByteArray? {
        if (size !in 0L..minOf(blobCache.maxBytesPerPlugin, Int.MAX_VALUE.toLong())) return null
        val total = size.toInt()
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

    private fun isAllowedExternalLink(url: String): Boolean {
        if (url.any { it.isISOControl() || it == '\\' }) return false
        return if (url.startsWith("tel:", ignoreCase = true)) {
            val number = url.substring(4)
            number.isNotBlank() && TEL_LINK_PATTERN.matches(number)
        } else {
            PluginHttpCapability.parseHttpsUrl(url) != null
        }
    }

    private fun canonicalSet(ids: Set<String>): Set<String> =
        ids.mapTo(linkedSetOf()) { PluginCapabilityMatrix.canonicalId(it.trim()) }

    private fun validateSecureKey(key: String): String? =
        key.takeIf { it.isNotEmpty() && !it.endsWith(RESERVED_WRITTEN_AT_SUFFIX) && it.none { c -> c.isISOControl() } }

    private fun parseArgs(argsJson: String): JsonObject? {
        if (argsJson.isBlank()) return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull()
    }

    private fun readBytesArg(
        args: JsonObject,
        base64Key: String = "dataBase64",
        textKey: String = "text",
    ): ByteArray? {
        args[base64Key].pluginStringValue?.let { b64 ->
            return runCatching { Base64.decode(b64) }.getOrNull()
        }
        args[textKey].pluginStringValue?.let { text ->
            return text.encodeToByteArray()
        }
        return null
    }

    private fun decodeBase64Arg(args: JsonObject, key: String): ByteArray? {
        val b64 = args[key].pluginStringValue ?: return null
        return runCatching { Base64.decode(b64) }.getOrNull()
    }

    private fun digestJson(bytes: ByteArray): String = buildJsonObject {
        put("ok", true)
        put("hex", bytes.toHex())
        put("base64", Base64.encode(bytes))
    }.toString()

    private fun bytesJson(bytes: ByteArray): String = buildJsonObject {
        put("ok", true)
        put("base64", Base64.encode(bytes))
    }.toString()

    private fun BlobStat.toJson(): JsonObject = buildJsonObject {
        put("blobId", blobId)
        put("size", size)
        put("mimeType", mimeType)
        put("name", name)
        put("createdAtMs", createdAtMs)
    }

    internal fun JsonElement?.strictLongOrNull(): Long? {
        val primitive = (this as? JsonPrimitive)?.takeUnless { it is JsonNull || it.isString } ?: return null
        return primitive.content.toLongOrNull()
    }

    internal fun JsonElement?.strictIntOrNull(): Int? {
        val value = strictLongOrNull() ?: return null
        return if (value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) value.toInt() else null
    }

    internal fun JsonElement?.strictDoubleOrNull(): Double? {
        val primitive = (this as? JsonPrimitive)?.takeUnless { it is JsonNull || it.isString } ?: return null
        return primitive.content.toDoubleOrNull()
    }

    private fun okEmpty(): String = """{"ok":true}"""

    internal fun err(reason: String): String = buildJsonObject {
        put("ok", false)
        put("error", reason)
    }.toString()

    internal fun isSafeOpenableRoute(route: String): Boolean {
        if (route.isEmpty() || route.any { it.isISOControl() || it == '\\' }) return false
        val baseId = route.substringBefore('?').substringBefore('/')
        return baseId in PluginCapabilityMatrix.SAFE_OPENABLE_ROUTE_IDS
    }

    private fun stripLoneRootSlash(url: String): String {
        val schemeIdx = url.indexOf("://")
        if (schemeIdx < 0) return url
        val pathStart = url.indexOf('/', schemeIdx + 3)
        return if (pathStart == url.lastIndex) url.dropLast(1) else url
    }

    internal fun parseOptionalLocalDate(element: JsonElement?): LocalDate? {
        if (element == null || element is JsonNull) return nowOnCampus().date
        val raw = element.pluginStringValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { LocalDate.parse(raw) }.getOrNull()
    }

    internal fun formatArgbHex(argb: Int): String =
        "#" + argb.toUInt().toString(16).uppercase().padStart(8, '0')

    private fun buildCalendarIcs(
        uid: String,
        title: String,
        startMs: Long,
        endMs: Long,
        location: String,
        notes: String,
        allDay: Boolean,
    ): String {
        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//XJTU Toolbox//Plugin Capability Host//EN",
            "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT",
            "UID:${escapeIcsText(uid)}",
            "DTSTAMP:${formatIcsUtc(Clock.System.now().toEpochMilliseconds())}",
        )
        if (allDay) {
            val startDate = campusDateTimeOf(startMs).date
            val rawEndDate = campusDateTimeOf(endMs).date
            val endDate = if (rawEndDate > startDate) rawEndDate else startDate.plus(1, DateTimeUnit.DAY)
            lines += "DTSTART;VALUE=DATE:${formatIcsDate(startDate)}"
            lines += "DTEND;VALUE=DATE:${formatIcsDate(endDate)}"
        } else {
            lines += "DTSTART:${formatIcsUtc(startMs)}"
            lines += "DTEND:${formatIcsUtc(endMs)}"
        }
        lines += "SUMMARY:${escapeIcsText(title)}"
        if (location.isNotEmpty()) lines += "LOCATION:${escapeIcsText(location)}"
        if (notes.isNotEmpty()) lines += "DESCRIPTION:${escapeIcsText(notes)}"
        lines += "END:VEVENT"
        lines += "END:VCALENDAR"
        return lines.joinToString("\r\n", postfix = "\r\n") { foldIcsLine(it) }
    }

    private fun formatIcsUtc(epochMs: Long): String {
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.UTC)
        return dt.year.toString().padStart(4, '0') +
            formatTwoDigits(dt.month.ordinal + 1) +
            formatTwoDigits(dt.day) +
            "T" +
            formatTwoDigits(dt.hour) +
            formatTwoDigits(dt.minute) +
            formatTwoDigits(dt.second) +
            "Z"
    }

    private fun formatIcsDate(date: LocalDate): String =
        date.year.toString().padStart(4, '0') +
            formatTwoDigits(date.month.ordinal + 1) +
            formatTwoDigits(date.day)

    private fun escapeIcsText(value: String): String = buildString(value.length) {
        val normalized = value.replace("\r\n", "\n").replace('\r', '\n')
        for (ch in normalized) {
            when (ch) {
                '\\' -> append("\\\\")
                ';' -> append("\\;")
                ',' -> append("\\,")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
    }

    companion object {
        const val SECURE_STORE_PREFIX: String = "plugin_sec_"
        const val MAX_SECURE_VALUE_BYTES: Int = 64 * 1024
        const val MAX_SECURE_TOTAL_BYTES: Int = 256 * 1024
        private const val RESERVED_WRITTEN_AT_SUFFIX: String = "#written_at"
        private const val DEFAULT_INFLATE_MAX_BYTES: Int = 1024 * 1024
        private const val MAX_INFLATE_BYTES: Int = 8 * 1024 * 1024
        private const val MAX_QR_PIXELS: Long = 4_096L * 4_096L
        private const val STATE_BACKUP_VERSION: Int = 1
        private const val MAX_STATE_BACKUP_BYTES: Int = 8 * 1024 * 1024
        private const val MAX_ZIP_ENTRIES: Int = 2_000
        private const val MAX_ZIP_ENTRY_BYTES: Long = 16L * 1024 * 1024
        private const val MAX_ZIP_TOTAL_BYTES: Long = 32L * 1024 * 1024
        private const val MAX_ARCHIVE_TEXT_BYTES: Int = 2 * 1024 * 1024

        private val USER_GESTURE_CAPABILITIES = setOf(
            "cap.clipboard",
            "cap.share",
            "cap.external_link",
            "cap.file_pick",
            "cap.file_export",
            "cap.nav_plugin",
            "cap.campus_browser",
            "cap.haptic",
            "cap.dialog_sheet",
            "cap.dialer",
            "cap.agent_handoff",
            "cap.qr_scan_pick",
            "cap.custom_schedule_draft",
        )
        private val HOME_SHORTCUT_PIN_METHODS = setOf("pinpage", "pin", "add", "create")
        private val IMAGE_SAVE_METHODS = setOf("save", "savetoalbum", "exporttoalbum")
        private val CLIPBOARD_READ_METHODS = setOf("read", "get", "paste", "readtext", "gettext")
        private val CLIPBOARD_WRITE_METHODS = setOf("write", "set", "copy", "writetext")
        internal val GENERIC_CALL_METHODS = setOf("call", "execute", "invoke")
        internal val DEFAULT_TOOL_QUERY_METHODS = setOf("get", "query", "list", "read", "fetch", "search")
        private val ALLOWED_BUNDLED_GUIDES = setOf("campus-guide.md", "changelog.json", "library-plans.json")
        private val TEL_LINK_PATTERN = Regex("^[0-9+*#().,;\\- ]+$")

        private val DEFAULT_ZIP_CODEC: BoundedZip.Codec = object : BoundedZip.Codec {
            override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
                if (length <= 0) return
                val wrapped = ByteArray(length + 2)
                wrapped[0] = 0x78.toByte()
                wrapped[1] = 0x9C.toByte()
                input.copyInto(wrapped, destinationOffset = 2, startIndex = offset, endIndex = offset + length)
                val inflated = inflateBytes(wrapped, MAX_ZIP_ENTRY_BYTES.toInt())
                    ?: throw IllegalArgumentException("Failed to inflate archive entry")
                if (inflated.isNotEmpty()) {
                    emit(inflated, inflated.size)
                }
            }

            override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
                var crc = previous.inv()
                for (i in 0 until count) {
                    crc = crc xor (chunk[i].toInt() and 0xFF).toUInt()
                    repeat(8) {
                        val mask = if (crc and 1u != 0u) 0xEDB88320u else 0u
                        crc = (crc shr 1) xor mask
                    }
                }
                return crc.inv()
            }
        }

        internal val HOST_STORE_NAMES = setOf(
            "webdav_credentials",
            "webdav_sync",
            "data_cache_meta",
            "serve",
            "serve_schedule",
            "agent_config_fallback",
            "archive_written_at",
            "xjtu_credentials",
            "xjtu_accounts",
            "xjtu_cookies",
            "github_community",
        )

        fun secureStoreNameFor(pluginId: String): String {
            require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
            val name = "$SECURE_STORE_PREFIX${pluginId.replace('.', '-')}"
            require(name !in HOST_STORE_NAMES) { "Plugin secure store collides with host store" }
            return name
        }
    }
}

/** Fold an iCalendar content line at 75 UTF-8 octets, counting the space on each continuation. */
fun foldIcsLine(line: String): String {
    val bytes = line.encodeToByteArray()
    if (bytes.size <= 75) return line
    return buildString {
        var start = 0
        while (start < bytes.size) {
            val limit = if (start == 0) 75 else 74
            var end = start + minOf(limit, bytes.size - start)
            // A UTF-8 continuation byte (10xxxxxx) cannot start the next physical line.
            while (end < bytes.size && (bytes[end].toInt() and 0xC0) == 0x80) end--
            if (start > 0) append("\r\n ")
            append(bytes.decodeToString(start, end))
            start = end
        }
    }
}
