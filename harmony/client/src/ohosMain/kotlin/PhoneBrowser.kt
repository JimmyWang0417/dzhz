package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.browser.BrowserDocument
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.SCHOOL_COOKIE_HOSTS
import com.xjtu.toolbox.browser.SCHOOL_ROOT
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.browser.browserPublicActionUrl
import com.xjtu.toolbox.browser.isBrowserAuthHop
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.browser.isXjtuLinksNavigation
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.profile.publicCertificateDownloadOrigin
import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.mobile.KtorFaceCheckInPolicy
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.browser.BrowserDownload
import com.xjtu.toolbox.browser.browserDownload
import com.xjtu.toolbox.browser.browserDownloadSaveName
import com.xjtu.toolbox.browser.browserDownloadResult
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.network.APP_UA
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Holds private URL state only for the current navigation owner, never in the saved stack. */
internal class PhoneBrowser(
    startUrl: String,
    thenUrl: String,
    private val staticLink: Boolean,
    private val epoch: Long,
    private val accountId: String?,
    private val target: com.xjtu.toolbox.plugin.PluginWebTarget? = null,
    private val plugin: PluginArchiveStore.WebSession? = null,
    private val pluginVisible: () -> Boolean = { true },
    private val handoff: BrowserSessionHandoff? = null,
    private val runWindow: RunWindow? = null,
    private val exports: ExportedFileHistory? = null,
    val parentPage: PhoneBrowser? = null,
    val publicEntry: String? = null,
    private val followLinks: Boolean = false,
    private val originRect: OverlayOriginRect? = null,
    private val pluginCookieHosts: List<String>? = null,
    private val pageScript: ((String) -> String?)? = null,
    private val faceCheckIn: Boolean = false,
    canContinue: (String) -> Boolean = { !isBrowserAuthHop(it) },
) {
    init {
        if (publicEntry != null) {
            require(staticLink && publicEntry == startUrl && thenUrl.isEmpty() && handoff == null &&
                target == null && runWindow == null && parentPage == null && !faceCheckIn)
        }
        require((target == null) == (plugin == null))
        if (plugin != null) require(staticLink && thenUrl.isEmpty() && !faceCheckIn && (handoff == null || !pluginCookieHosts.isNullOrEmpty()))
        if (pluginCookieHosts != null) require(plugin != null && handoff != null && pluginCookieHosts.isNotEmpty() && pluginCookieHosts.size <= 32)
        if (pageScript != null) require(runWindow != null)
        if (runWindow != null) {
            require(staticLink && target == null && handoff == null && thenUrl.isEmpty() && !faceCheckIn &&
                accountId != null && SportsRunWeb.allows(startUrl))
        }
        if (faceCheckIn) {
            require(staticLink && target == null && plugin == null && runWindow == null &&
                thenUrl.isEmpty() && accountId != null &&
                KtorFaceCheckInPolicy.isStudentPage(startUrl))
        }
    }

    // Only native.readSession may consume this payload. Never put it in the command queue.
    private var session: List<BrowserCookieInstall> = emptyList()
    fun takeSession(destination: String): String {
        val lines = session
        session = emptyList()
        if (lines.isEmpty() || destination != url || !current() || accountId == null ||
            handoff?.validFor(destination) != true) return ""
        val allowed = if (faceCheckIn) {
            lines.filter { item ->
                val host = browserHost(item.url).removeSuffix(".")
                host in KtorFaceCheckInPolicy.LOGIN_HOSTS &&
                    item.line.startsWith("TGC=") &&
                    item.line.length > 4 &&
                    item.line.split(';').drop(1).none {
                        it.trim().substringBefore('=').trim().equals("domain", ignoreCase = true)
                    }
            }
        } else lines
        if (allowed.isEmpty()) return ""
        return JsonArray(allowed.map { item ->
            buildJsonObject {
                put("url", item.url)
                put("line", item.line)
            }
        }).toString()
    }

    private var exportScope: CoroutineScope? = null
    private var saving: Job? = null
    private val downloadOrigin = publicEntry?.takeUnless { followLinks }?.let(::publicCertificateDownloadOrigin)

    // Scripted window.close() must not cancel an in-flight system save. User Back is independent.
    fun canCloseFromPage(request: Int): Boolean =
        id == request && current() && exportScope?.isActive == true && saving?.isCompleted != false &&
            !menuOpen && failure == null && target == null && runWindow == null && !faceCheckIn &&
            (!staticLink || downloadOrigin != null)

    // The private controller owns the response stream. Never reissue the request.
    fun download(destination: String, suggested: String, token: String, mime: String): String {
        if (faceCheckIn) return ""
        val history = exports ?: return ""
        val scope = exportScope ?: return ""
        if (!scope.isActive || !current() || history.accountId != accountId || saving?.isActive == true ||
            runWindow != null || target != null || menuOpen || failure != null || bounds.isEmpty) return ""
        if (staticLink) {
            val origin = downloadOrigin ?: return ""
            if (!BrowserPreferences.matchesDownloadOrigin(url, origin) ||
                (token.isEmpty() && !BrowserPreferences.matchesDownloadOrigin(destination, origin))) return ""
        }
        if (token.isEmpty()) {
            val plan = browserDownload(destination, false, suggestedName = suggested)
            if (plan !is BrowserDownload.Http || !destination.startsWith("https://")) return ""
            showBriefMessage(plan.startMessage)
            return plan.fileName
        }
        if (destination.isNotEmpty() || !validWebStage(token, suggested)) return ""
        saving = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            saveWebStage(token, browserDownloadSaveName(suggested, mime), mime, history) { current() && scope.isActive }
        }
        return "accepted"
    }

    var requestedLink by mutableStateOf<String?>(null)
        private set

    private val directoryOrigin = browserHost(startUrl).takeIf {
        followLinks && staticLink && target == null && runWindow == null && handoff == null &&
            !it.endsWith('.') && isXjtuLinksNavigation(startUrl) && startUrl.startsWith("https://$it/")
    }?.let { "https://$it/" }
    private var directoryDocument: String? = null

    fun takeLink(): String? {
        val link = requestedLink
        requestedLink = null
        return link?.takeIf { current() && id != 0 && !menuOpen && failure == null }
    }

    private var id = 0
    private var lastArea: String? = null
    private var mountedOnce = false
    private var generation = 0
    var bounds by mutableStateOf(Rect.Zero)
    var menuOpen by mutableStateOf(false)
    var darkCover by mutableStateOf(false)
    var bgLocationBridge by mutableStateOf(false)
    var faceVisible by mutableStateOf(false)
        private set
    var pendingCameraToken by mutableStateOf<String?>(null)
        private set
    private var faceCommitted = false
    var shown by mutableStateOf(false)
        private set
    private val document = BrowserDocument(startUrl)
    private val continuation = com.xjtu.toolbox.webvpn.BrowserContinuation(thenUrl, canContinue)
    private val gatewayLogin = BrowserPreferences.allowsGatewayLogin(startUrl, restricted = staticLink)
    private val cookieHosts: List<String>? = when {
        faceCheckIn -> KtorFaceCheckInPolicy.LOGIN_HOSTS.toList()
        plugin != null && handoff != null -> pluginCookieHosts
        handoff != null && !staticLink -> {
            val host = browserHost(startUrl).removeSuffix(".")
            (SCHOOL_COOKIE_HOSTS + listOfNotNull(host.takeIf { it != SCHOOL_ROOT && isSchoolHost(it) })).distinct()
        }
        else -> null
    }
    private var mainFrameGet = false
    val url: String get() = document.url
    val actionLocation: String get() = document.actionLocation
    val title: String get() = document.title
    fun shareTitle(link: String): String = document.shareTitle(link)
    var progress by mutableStateOf<Float?>(0f)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var attempt by mutableIntStateOf(0)
        private set
    var desktop by mutableStateOf(BrowserPreferences.desktopByDefault(startUrl, CampusWebVpnCodec(::webVpnAesCfb128)))
        private set
    private var darkTheme = false
    var siteDark by mutableStateOf(BrowserPreferences.enabled(startUrl))
        private set

    val canUseVpn: Boolean
        get() {
            if (faceCheckIn) return false
            val host = browserHost(url).removeSuffix(".")
            return !staticLink && host != SCHOOL_ROOT && isSchoolHost(host)
        }

    fun current() = AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == accountId &&
        runWindow?.current() != false && (plugin == null || plugin.current() && pluginVisible())

    fun registered(id: Int) {
        requestedLink = null
        directoryDocument = url.takeIf { directoryOrigin != null }
        this.id = id
    }

    private fun area(): String = buildJsonObject {
        put("x", bounds.left)
        put("y", bounds.top)
        put("width", bounds.width)
        put("height", bounds.height)
        originRect?.sanitized()?.let { put("origin", it.toJsonObject()) }
        put("hidden", bounds.isEmpty || menuOpen || failure != null)
        put("staticLink", staticLink)
        downloadOrigin?.let { put("downloadOrigin", it) }
        if (!staticLink && target == null && runWindow == null && directoryOrigin == null && !faceCheckIn) {
            put("backHook", com.xjtu.toolbox.browser.BROWSER_BACK_HOOK)
        }
        if (directoryOrigin != null) put("followLinks", true)
        put("isolated", handoff != null || faceCheckIn)
        put("domain", SCHOOL_ROOT)
        cookieHosts?.let { put("cookieHosts", JsonArray(it.map(::JsonPrimitive))) }
        put("desktopWidth", BrowserPreferences.DESKTOP_WIDTH)
        put("userAgent", APP_UA)
        target?.let {
            put("origins", JsonArray(it.origins.map(::JsonPrimitive)))
            put("allowSubdomains", it.allowSubdomains)
        }
        if (faceCheckIn) {
            put("origins", JsonArray(KtorFaceCheckInPolicy.navigationOrigins.map(::JsonPrimitive)))
            put("allowSubdomains", false)
            put("faceCheckInOrigin", KtorFaceCheckInPolicy.ORIGIN)
            put("faceVisible", faceVisible)
            put("covered", pendingCameraToken != null)
            put("loginHosts", JsonArray(KtorFaceCheckInPolicy.LOGIN_HOSTS.map(::JsonPrimitive)))
        }
        if (runWindow != null) {
            put("origins", JsonArray(listOf(JsonPrimitive(SportsRunWeb.ORIGIN))))
            put("allowSubdomains", false)
            put("locationOrigin", SportsRunWeb.ORIGIN)
            if (pageScript != null) put("pageScriptOrigin", SportsRunWeb.ORIGIN)
            put("covered", pendingLeave != null || darkCover)
            put("bgLocationBridge", bgLocationBridge)
            put("leaveGuard", com.xjtu.toolbox.sports.sportsRunBackConfirmationScript())
            // The shared detector gates this lease until its APK-aligned start
            // signal is observed. The host maps the generic location capability.
            put("observation", com.xjtu.toolbox.sports.readRunState)
            put("locationLimit", com.xjtu.toolbox.sports.RUN_LEASE_LIMIT_MS)
        }
        put("desktop", desktop)
        put("dark", BrowserPreferences.darkChoice(url, darkTheme, siteDark) == true)
    }.toString()

    fun updateArea(darkTheme: Boolean = this.darkTheme) {
        this.darkTheme = darkTheme
        if (!current() || id == 0) return
        val area = area()
        if (lastArea == area) return
        lastArea = area
        Host.post("webBounds", id.toString(), area)
    }

    suspend fun show(lms: com.xjtu.toolbox.lms.KtorLmsIdentity? = null): Boolean {
        if (!current() || bounds.isEmpty) return false
        if (mountedOnce && isBrowserAuthHop(url)) {
            failure = "请从原入口重新打开需要验证的网页"
            progress = null
            return false
        }
        val owner = ++generation
        siteDark = BrowserPreferences.enabled(url)
        progress = 0f
        failure = null
        faceCommitted = false
        val lmsOwner = if (runWindow == null && !faceCheckIn) requireNotNull(lms) else null
        lmsOwner?.beginWeb()
        return try {
            if (handoff != null && !mountedOnce && (faceCheckIn || (!staticLink && target == null) || (plugin != null && pluginCookieHosts != null))) {
                val destination = url
                val lines = handoff.consume(destination)
                if (!current() || generation != owner || destination != url) return false
                session = lines
            }
            val firstArea = area()
            lastArea = firstArea
            coroutineScope {
                exportScope = this
                try {
                    Host.call("web", url, firstArea, browser = this@PhoneBrowser,
                        enqueueWith = runWindow?.let { it::enqueue } ?: plugin?.let { installed ->
                            { start: () -> Unit -> installed.enqueue { if (current()) start() } }
                        })
                } finally {
                    if (exportScope === this) {
                        exportScope = null
                        saving?.cancel()
                        saving = null
                    }
                }
            }
            generation == owner
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: HostError) {
            if (generation == owner && current()) failure = "无法打开网页，请重试"
            false
        } finally {
            if (generation == owner) {
                session = emptyList()
                requestedLink = null
                clearPendingCameraConfirm(sendDeny = faceCheckIn)
                faceCommitted = false
                if (faceCheckIn && id != 0) Host.post("webFaceStop", id.toString())
                id = 0
                menuOpen = false
                lastArea = null
            }
            lmsOwner?.endWeb()
        }
    }

    fun observeLocation(requestId: Int, url: String, raw: String, foreground: Boolean): Boolean {
        val window = runWindow ?: return false
        if (id != requestId) return false
        if (raw.isEmpty() || !current() || failure != null || menuOpen) return window.observe("", "", false)
        if (raw == "eligible") return com.xjtu.toolbox.sports.isRunPage(url)
        return window.observe(url, raw, foreground)
    }

    fun event(requestId: Int, kind: Int, value: String) {
        if (id == 0 || requestId != id || !current()) return
        when (kind) {
            10 -> document.receiveTitle(value.takeIf { it.length <= 512 })
            11, 21 -> {
                requestedLink = null
                if (value.length > 8192) return
                if (faceCheckIn) {
                    clearPendingCameraConfirm(sendDeny = true)
                    faceCommitted = false
                    if (!KtorFaceCheckInPolicy.isNavigationAllowed(value)) {
                        stopFaceCheckIn("网页跳转到了不允许的地址，已停止加载")
                        return
                    }
                }
                if (runWindow != null && !SportsRunWeb.allows(value)) return
                if (runWindow != null && value != url) dismissLeave()
                runWindow?.navigated(value)
                mainFrameGet = kind == 21
                continuation.start(value)
                mountedOnce = true
                directoryDocument = value.takeIf { directoryOrigin != null }
                document.navigate(value)
                if (plugin == null && runWindow == null && !faceCheckIn) {
                    BrowserPreferences.pageHint(browserHost(value))?.let { showBriefMessage(it) }
                }
                siteDark = BrowserPreferences.enabled(url)
                failure = null
                progress = 0f
            }
            12 -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { if (progress != null) progress = it / 100f }
            13 -> {
                if (faceCheckIn) {
                    clearPendingCameraConfirm(sendDeny = true)
                    faceCommitted = false
                    if (id != 0) Host.post("webFaceStop", id.toString())
                }
                continuation.fail(url)
                // Keep the server's own error page unless this load would trigger a second URL.
                if (value == "http") {
                    progress = null
                    if (failure != null || !continuation.awaitsDestination(url)) return
                }
                requestedLink = null
                failure = when (value) {
                    "tls" -> "学校网站的证书验证未通过"
                    "blocked" -> "网页跳转到了不允许的地址，已停止加载"
                    else -> "网页加载失败，请重试"
                }
                progress = null
            }
            14 -> {
                if (faceCheckIn && !KtorFaceCheckInPolicy.isNavigationAllowed(value)) {
                    stopFaceCheckIn("网页跳转到了不允许的地址，已停止加载")
                    return
                }
                if (value != url && value != directoryDocument) {
                    if (plugin != null || runWindow != null || faceCheckIn || directoryOrigin != null || value.length > 8192 ||
                        !continuation.isLoadingDocument(value)) return
                    // A fragment changed during loading. Update toolbar actions only, never the session URL.
                    document.history(value)
                }
                progress = null
                if (failure == null) {
                    if (faceCheckIn) {
                        faceCommitted = true
                        shown = true
                    }
                    syncPageScript()
                    if (!faceCheckIn) {
                        continuation.finish(value, allowGatewayLogin = mainFrameGet && gatewayLogin)?.let(::load)
                    }
                }
            }
            // Align with #1198: suppress toast when host marks a blocked navigation as silent
            // (e.g. non-gesture external scheme probes). ArkTS currently sends "" without the URL.
            15 -> if (value != "silent") showBriefMessage("已阻止跳转到未允许的网址")
            24 -> {
                if (staticLink || target != null || plugin != null || runWindow != null ||
                    menuOpen || failure != null || bounds.isEmpty) return
                val parts = value.split('\n', limit = 3)
                if (parts.size != 3 || !document.acceptsGestureFrom(parts[2])) return
                val token = parts[0].toLongOrNull() ?: return
                val digits = com.xjtu.toolbox.browser.browserDialNumber(parts[2], parts[1])
                val fallback = com.xjtu.toolbox.browser.browserIntentFallback(parts[2], parts[1])
                val destination = digits ?: fallback
                if (destination == null) {
                    showBriefMessage("已阻止跳转到未允许的网址")
                    return
                }
                exportScope?.launch {
                    if (!current() || requestId != id || !document.acceptsGestureFrom(parts[2]) || menuOpen || bounds.isEmpty) return@launch
                    val result = try {
                        Host.call(if (digits != null) "webDial" else "webFallback", requestId.toString(), "$token\n$destination")
                    } catch (_: HostError) { "unavailable" }
                    if (current() && requestId == id && result.isNotEmpty() && result != "ok") {
                        showBriefMessage(if (digits != null) "无法打开拨号盘" else "无法打开备用网页")
                    }
                }
            }
            16 -> guardedBack(history = value == "back")
            22 -> runWindow?.locationChanged(value)
            23 -> if (runWindow != null) {
                guardRevision = value
                dismissLeave()
            }
            17 -> showBriefMessage(if (value == "blob") BrowserDownload.Blob.message else browserDownloadResult(null))
            18 -> if (directoryOrigin != null && requestedLink == null && !menuOpen && failure == null) {
                val link = com.xjtu.toolbox.browser.directoryCampusLink(url, value)
                if (link != null) requestedLink = link else showBriefMessage("已阻止跳转到未允许的网址")
            }
            20 -> if (faceCheckIn) {
                if (!KtorFaceCheckInPolicy.isNavigationAllowed(value)) {
                    stopFaceCheckIn("网页跳转到了不允许的地址，已停止加载")
                } else {
                    document.history(value)
                    if (!KtorFaceCheckInPolicy.isStudentPage(value)) {
                        clearPendingCameraConfirm(sendDeny = true)
                        if (id != 0) Host.post("webFaceStop", id.toString())
                    }
                }
            } else if (plugin == null && runWindow == null) {
                document.history(value)
            }
            // pushState and hash changes update the address to restore, without starting a new load.
            19 -> if (faceCheckIn) {
                if (!KtorFaceCheckInPolicy.isNavigationAllowed(value)) {
                    stopFaceCheckIn("网页跳转到了不允许的地址，已停止加载")
                } else {
                    document.navigate(value)
                    if (!KtorFaceCheckInPolicy.isStudentPage(value)) {
                        clearPendingCameraConfirm(sendDeny = true)
                        if (id != 0) Host.post("webFaceStop", id.toString())
                    }
                }
            } else if (value != url && (plugin != null || (directoryOrigin != null && value.startsWith(directoryOrigin)))) {
                requestedLink = null
                if (value.length <= 8192 && value.none { it.isWhitespace() || it.isISOControl() || it == '\\' }) {
                    document.navigate(value)
                }
            }
            25 -> if (faceCheckIn && value.toLongOrNull()?.let { it > 0L } == true) {
                val eligible = faceVisible && faceCommitted && failure == null && !menuOpen &&
                    KtorFaceCheckInPolicy.isStudentPage(url) && !KtorFaceCheckInPolicy.isLoginPage(url)
                if (eligible && pendingCameraToken == null) {
                    pendingCameraToken = value
                    updateArea()
                } else if (pendingCameraToken != value) {
                    Host.post("webFaceCameraDecision", requestId.toString(), "$value\ndeny")
                }
            }
            26 -> if (faceCheckIn && pendingCameraToken == value) {
                pendingCameraToken = null
                updateArea()
            }
        }
    }

    private var guardRevision = ""
    private var checkingExit = false
    var pendingLeave by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun releaseRun() {
        if (runWindow == null) return
        dismissLeave()
        exportScope?.coroutineContext?.get(kotlinx.coroutines.Job)?.cancel()
    }

    fun dismissLeave() { pendingLeave = null }

    fun confirmLeave() {
        val action = pendingLeave
        dismissLeave()
        action?.invoke()
    }

    fun guardedBack(history: Boolean = true) {
        val window = runWindow ?: return
        if (checkingExit || pendingLeave != null || !current()) return
        val scope = exportScope
        val request = id
        val destination = url
        val revision = guardRevision
        val leave: () -> Unit = {
            if (current() && request == id && destination == url && revision == guardRevision) {
                if (history && request != 0 && failure == null) Host.post("webHistoryBack", request.toString(), revision)
                else window.leave()
            }
        }
        if (!window.running) return leave()
        if (scope == null || request == 0 || failure != null) {
            pendingLeave = leave
            return
        }
        scope.launch {
            if (checkingExit || !current() || request != id || pendingLeave != null) return@launch
            checkingExit = true
            try {
                val idle = try {
                    withTimeoutOrNull(1500L) { Host.call("webMayLeave", request.toString(), revision) } == "true"
                } catch (_: HostError) { false }
                if (current() && id == request && destination == url && revision == guardRevision && !menuOpen) {
                    if (idle && failure == null) leave() else pendingLeave = leave
                }
            } finally {
                checkingExit = false
            }
        }
    }

    private fun clearPendingCameraConfirm(sendDeny: Boolean = true) {
        val token = pendingCameraToken ?: return
        pendingCameraToken = null
        if (sendDeny && id != 0) {
            Host.post("webFaceCameraDecision", id.toString(), "$token\ndeny")
        }
        updateArea()
    }

    fun decideFaceCamera(allow: Boolean) {
        val token = pendingCameraToken ?: return
        pendingCameraToken = null
        updateArea()
        if (id == 0) return
        val permitted = allow && current() && faceCheckIn && faceVisible && faceCommitted &&
            failure == null && !menuOpen &&
            KtorFaceCheckInPolicy.isStudentPage(url) && !KtorFaceCheckInPolicy.isLoginPage(url)
        Host.post("webFaceCameraDecision", id.toString(), "$token\n${if (permitted) "allow" else "deny"}")
    }

    private fun stopFaceCheckIn(message: String) {
        clearPendingCameraConfirm(sendDeny = true)
        faceCommitted = false
        progress = null
        failure = message
        if (id != 0) Host.post("webFaceStop", id.toString())
    }

    fun setFaceVisible(visible: Boolean) {
        if (!faceCheckIn || faceVisible == visible) return
        faceVisible = visible
        if (!visible) {
            clearPendingCameraConfirm(sendDeny = true)
            if (id != 0) Host.post("webFaceStop", id.toString())
        }
        updateArea()
    }

    fun closeFaceCheckIn() {
        if (!faceCheckIn) return
        clearPendingCameraConfirm(sendDeny = true)
        faceVisible = false
        faceCommitted = false
        shown = false
        if (id != 0) Host.post("webFaceStop", id.toString())
    }

    private fun canRunFaceScript(): Boolean =
        faceCheckIn && id != 0 && !menuOpen &&
            KtorFaceCheckInPolicy.canInjectFaceScript(
                pageUrl = url,
                foreground = faceVisible,
                current = current(),
                committed = faceCommitted,
                hasFailure = failure != null,
            )

    suspend fun evaluateFaceScript(script: String): String? {
        if (!canRunFaceScript() || script.isEmpty() || script.length > 65_536) return null
        return try {
            val result = withTimeoutOrNull(2_000L) {
                Host.call("webFaceScript", id.toString(), script)
            }
            if (canRunFaceScript()) result?.takeIf { it.isNotEmpty() } else null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: HostError) {
            null
        }
    }

    fun retry() {
        if (!current()) return
        requestedLink = null
        failure = null
        progress = 0f
        if (faceCheckIn) {
            clearPendingCameraConfirm(sendDeny = true)
            faceCommitted = false
            shown = false
            if (id != 0) Host.post("webFaceStop", id.toString())
        }
        if (id == 0) attempt++
        else Host.post("webRefresh", id.toString())
    }

    fun load(url: String) {
        if (current() && id != 0 && url.length <= 8192) Host.post("webLoad", id.toString(), url)
    }

    fun syncPageScript() {
        val provider = pageScript ?: return
        if (!current() || id == 0 || failure != null || progress != null) return
        val script = provider(url) ?: return
        if (script.length !in 1..600_000) return
        Host.post("webPageScript", id.toString(), script)
    }

    fun toggleDesktop() {
        desktop = !desktop
        updateArea()
    }

    fun toggleDark() {
        BrowserPreferences.setEnabled(url, !siteDark)
        siteDark = BrowserPreferences.enabled(url)
        updateArea()
    }

    fun actionUrl(vpn: WebVpnCodec): String? =
        if (runWindow == null && !faceCheckIn) browserPublicActionUrl(actionLocation, vpn) else null
}

/** Explicitly opens an http/https URL in an external system browser (#1123, #1205). */
internal suspend fun openExternalBrowser(url: String): Boolean {
    if (!ExternalBrowserUrl.isAllowed(url)) {
        showBriefMessage("网址无效")
        return false
    }
    return try {
        val reply = Host.call("external", url)
        reply.isEmpty() || reply == "ok"
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: HostError) {
        showBriefMessage(error.message ?: "无法打开外部浏览器")
        false
    }
}
