package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class PluginCapabilityAcceptanceTest {
    private class MapPrefs : KeyValueStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = data[key]?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) { data[key] = value.toString() }
        override fun getInt(key: String, default: Int): Int = data[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) { data[key] = value.toString() }
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = Unit
        override fun remove(key: String) { data.remove(key) }
        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() { data.clear() }
    }

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun buildZipBase64(entries: Map<String, ByteArray>): String {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                val entry = ZipEntry(name)
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return Base64.getEncoder().encodeToString(baos.toByteArray())
    }

    private fun allCapabilitiesGrant(
        pluginId: String = "plugin.test",
        versionCode: Int = 1,
        generation: Long = 1L,
        httpDomains: Set<String> = setOf("api.example.com", "*.sub.example.com"),
        casSiteIds: Set<String> = setOf("campus"),
    ): PluginCapabilityGrant = PluginCapabilityGrant(
        pluginId = pluginId,
        versionCode = versionCode,
        generation = generation,
        requiredCapabilities = PluginCapabilityMatrix.ALL_CAPABILITY_IDS,
        optionalCapabilities = emptySet(),
        grantedCapabilities = PluginCapabilityMatrix.ALL_CAPABILITY_IDS,
        deniedCapabilities = emptySet(),
        httpDomains = httpDomains,
        casSiteIds = casSiteIds,
    )

    private fun baseFeedbackDelegate(): PluginFeedbackDelegate = object : PluginFeedbackDelegate {
        override fun toast(message: String) = Unit
        override fun log(level: String, tag: String, message: String) = Unit
        override fun haptic(style: String): Boolean = true
    }

    private fun createMinimalDelegates(
        platform: PluginPlatform,
        kvStores: MutableMap<String, MapPrefs>,
        bundledGuideOverride: (suspend (String, String) -> String)?,
    ): PluginPlatformDelegates = PluginPlatformDelegates(
        platform = platform,
        hostVersion = 100,
        isDarkTheme = { true },
        primaryColor = { 0xFF1565C0.toInt() },
        readPackageFile = { _, path -> if (path == "res/hello.txt") "hello".encodeToByteArray() else null },
        feedback = baseFeedbackDelegate(),
        secureStoreFactory = null,
        keyValueFactory = { name -> kvStores.getOrPut(name) { MapPrefs() } },
        bundledGuide = bundledGuideOverride,
    )

    private fun createHost(
        platform: PluginPlatform = PluginPlatform.ANDROID,
        kvStores: MutableMap<String, MapPrefs> = mutableMapOf(),
        secStores: MutableMap<String, MapPrefs> = mutableMapOf(),
        httpHandler: suspend (PluginHttpRequest) -> PluginHttpResponse = {
            PluginHttpResponse(status = 200, headers = mapOf("Content-Type" to "text/plain"), bodyBytes = "ok".encodeToByteArray(), mimeType = "text/plain")
        },
        releasedPlugins: MutableList<String> = mutableListOf(),
        focusUpdates: MutableList<Pair<String, Long?>> = mutableListOf(),
        reminderDismissals: MutableList<String> = mutableListOf(),
        omitOptionalDelegates: Boolean = false,
        bundledGuideOverride: (suspend (String, String) -> String)? = null,
        ywtbPortalOverride: (suspend (String, String) -> String)? = null,
        termStatsOverride: (suspend (String, String, String) -> String)? = null,
        siteRequestOverride: (suspend (String, String, String, String, String, String?) -> String)? = null,
    ): PluginSharedCapabilityHost {
        val blobCache = PluginBlobCache(maxBytesPerPlugin = 32L * 1024 * 1024)
        val delegates = if (omitOptionalDelegates) {
            createMinimalDelegates(platform, kvStores, bundledGuideOverride)
        } else {
            createFullDelegates(
                platform = platform,
                kvStores = kvStores,
                secStores = secStores,
                blobCache = blobCache,
                httpHandler = httpHandler,
                releasedPlugins = releasedPlugins,
                focusUpdates = focusUpdates,
                reminderDismissals = reminderDismissals,
                bundledGuideOverride = bundledGuideOverride,
                ywtbPortalOverride = ywtbPortalOverride,
                termStatsOverride = termStatsOverride,
                siteRequestOverride = siteRequestOverride,
            )
        }
        return PluginSharedCapabilityHost(delegates, blobCache)
    }

    private fun createFullDelegates(
        platform: PluginPlatform,
        kvStores: MutableMap<String, MapPrefs>,
        secStores: MutableMap<String, MapPrefs>,
        blobCache: PluginBlobCache,
        httpHandler: suspend (PluginHttpRequest) -> PluginHttpResponse,
        releasedPlugins: MutableList<String>,
        focusUpdates: MutableList<Pair<String, Long?>>,
        reminderDismissals: MutableList<String>,
        bundledGuideOverride: (suspend (String, String) -> String)?,
        ywtbPortalOverride: (suspend (String, String) -> String)?,
        termStatsOverride: (suspend (String, String, String) -> String)?,
        siteRequestOverride: (suspend (String, String, String, String, String, String?) -> String)?,
    ): PluginPlatformDelegates = PluginPlatformDelegates(
        platform = platform,
        hostVersion = 100,
        isDarkTheme = { true },
        primaryColor = { 0xFF1565C0.toInt() },
        readPackageFile = { _, path -> if (path == "res/hello.txt") "hello".encodeToByteArray() else null },
        httpTransport = httpHandler,
        wifi = object : PluginWifiDelegate {
            override fun info(): String = """{"connected":true}"""
            override suspend fun requestWifiBound(request: PluginHttpRequest): PluginHttpResponse =
                PluginHttpResponse(status = 200, bodyBytes = "wifi-ok".encodeToByteArray(), mimeType = "text/plain")
        },
        siteRequest = siteRequestOverride ?: { _, siteId, _, _, _, _ -> """{"ok":true,"siteId":"$siteId"}""" },
        feedback = baseFeedbackDelegate(),
        screenUx = object : PluginScreenUxDelegate {
            override fun update(
                pluginId: String,
                sessionId: String,
                keepScreenOn: Boolean?,
                brightness: Float?,
                sensitiveContent: Boolean?,
            ): String = """{"ok":true,"keepScreenOn":${keepScreenOn ?: false}}"""
            override fun releaseSession(pluginId: String, sessionId: String) = Unit
            override fun releasePlugin(pluginId: String) { releasedPlugins += pluginId }
        },
        filePick = { _, _ -> listOf(blobCache.put("plugin.test", "picked".encodeToByteArray(), "text/plain", "a.txt")) },
        fileExport = { _, _, _ -> true },
        pdfRead = { _, _, page -> """{"ok":true,"page":${page ?: 0}}""" },
        clipboardWrite = { _ -> true },
        share = { _, _, _ -> true },
        externalLink = { _ -> true },
        reminderSync = { id, _, _, dismiss ->
            if (dismiss) reminderDismissals += id
            true
        },
        focusQuietSet = { id, untilMs ->
            focusUpdates += id to untilMs
            true
        },
        calendarDraft = { _, _, _, _, _ -> true },
        offlineOcr = { _, _ -> """{"ok":true,"text":"ocr"}""" },
        offlineSpeech = { _, _ -> """{"ok":true,"text":"speech"}""" },
        schoolTool = { _, tool, _ -> """{"ok":true,"tool":"$tool"}""" },
        userProfile = { -> """{"ok":true,"profile":{"name":"Demo"}}""" },
        readerExtension = { _ -> """{"ok":true,"hook":"reader"}""" },
        secureStoreFactory = { name -> secStores.getOrPut(name) { MapPrefs() } },
        keyValueFactory = { name -> kvStores.getOrPut(name) { MapPrefs() } },
        agentTool = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        openRoute = { _ -> true },
        openPluginPage = { _, _ -> true },
        openCampusBrowser = { _ -> true },
        homeShortcut = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        haptic = { _ -> true },
        dialogSheet = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        networkStatus = { -> """{"ok":true,"online":true,"transport":"wifi"}""" },
        imageOps = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        dialer = { _ -> true },
        selfTodo = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        customScheduleDraft = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        judgeRead = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        campusActivity = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        communityRead = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        bulletinRead = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        agentHandoff = { _, _, _ -> true },
        qrScanPick = { _ -> "qr-result" },
        readerPageGrant = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        bundledGuide = bundledGuideOverride,
        dzpzRead = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        iclassfaceRead = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        inboxRead = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        ywtbPortal = ywtbPortalOverride,
        ebookShelf = { _, method, _ -> """{"ok":true,"method":"$method"}""" },
        termStats = termStatsOverride,
    )

    @Test fun invokesAllEightyEightCapabilitiesAndAliasSuccessfully() = runTest {
        val host = createHost(
            bundledGuideOverride = { method, _ -> """{"ok":true,"method":"$method"}""" },
        )
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", versionCode = 1, generation = 1L, sessionId = "s1", inUserGesture = true)

        // Alias cap.back_handler resolves to core.ui.
        assertTrue(host.hasCapability("plugin.test", "cap.back_handler"))
        assertTrue(parse(host.invoke(call, "cap.back_handler", "back", "{}")).getValue("ok").jsonPrimitive.boolean)

        val blobPut = parse(
            host.invoke(
                call,
                "cap.blob_cache",
                "put",
                """{"dataBase64":"${Base64.getEncoder().encodeToString("hello".encodeToByteArray())}","mimeType":"text/plain","name":"f.txt"}""",
            ),
        )
        val blobId = blobPut.getValue("blob").jsonObject.getValue("blobId").jsonPrimitive.content
        val zipB64 = buildZipBase64(mapOf("hello.txt" to "zip-ok".encodeToByteArray()))

        val calls = listOf(
            // Group 1 — Core & Host (6)
            Triple("core.ui", "theme", "{}"),
            Triple("core.meta", "info", "{}"),
            Triple("core.pkg_file", "read", """{"path":"res/hello.txt"}"""),
            Triple("core.i18n", "locale", "{}"),
            Triple("core.campus_time", "now", "{}"),
            Triple("core.theme_skin", "get", "{}"),
            // Group 2 — Navigation & Shared Content Pages (6)
            Triple("cap.nav_page", "open", """{"route":"schedule"}"""),
            Triple("cap.nav_plugin", "open", """{"pluginId":"plugin.test","page":"index.html"}"""),
            Triple("cap.campus_browser", "open", """{"url":"https://ehall.xjtu.edu.cn/"}"""),
            Triple("cap.webvpn_url", "encode", """{"url":"https://ehall.xjtu.edu.cn/index"}"""),
            Triple("cap.bundled_guide", "tips", "{}"),
            Triple("cap.home_shortcut", "pinPage", """{"route":"schedule"}"""),
            // Group 3 — Window, Feedback & Dialogs (5)
            Triple("cap.feedback", "toast", """{"message":"hi"}"""),
            Triple("cap.haptic", "trigger", """{"style":"light"}"""),
            Triple("cap.screen_ux", "update", """{"keepScreenOn":true,"brightness":0.7}"""),
            Triple("cap.dialog_sheet", "alert", """{"title":"Notice","message":"Body"}"""),
            Triple("cap.widget_slot", "set", """{"title":"Next","value":"CS101"}"""),
            // Group 4 — Storage, Blob Cache & Backup (4)
            Triple("cap.storage", "write", """{"key":"k","value":"v"}"""),
            Triple("cap.secure_storage", "write", """{"key":"tok","value":"secret"}"""),
            Triple("cap.blob_cache", "stat", """{"blobId":"$blobId"}"""),
            Triple("cap.state_backup", "exportSnapshot", "{}"),
            // Group 5 — Codec, Barcode, Crypto, Pinyin, HTML & Markdown (6)
            Triple("cap.codec", "base64UrlEncode", """{"text":"abc"}"""),
            Triple("cap.barcode", "qrEncode", """{"text":"https://xjtu.edu.cn"}"""),
            Triple("cap.crypto", "sha1", """{"text":"abc"}"""),
            Triple("cap.pinyin_search", "match", """{"text":"成绩查询","query":"cjcx"}"""),
            Triple("cap.html_parse", "extractText", """{"html":"<p>Hello <b>XJTU</b></p>"}"""),
            Triple("cap.markdown", "plainText", """{"markdown":"# Title\n\nBody"}"""),
            // Group 6 — Network, CAS & Campus Wi-Fi (6)
            Triple("cap.http", "request", """{"method":"GET","url":"https://api.example.com/v1"}"""),
            Triple("cap.bg_download", "download", """{"url":"https://api.example.com/big.bin","fileName":"big.bin"}"""),
            Triple("cap.cas_site", "request", """{"siteId":"campus","method":"GET","url":"https://ehall.xjtu.edu.cn/a"}"""),
            Triple("cap.network_status", "get", "{}"),
            Triple("cap.http_wifi_bind", "request", """{"method":"GET","url":"https://api.example.com/w"}"""),
            Triple("cap.wifi_info", "get", "{}"),
            // Group 7 — Files, PDF, Images & Archives (5)
            Triple("cap.file_pick", "pick", """{"mimeTypes":["text/plain"],"multiple":false}"""),
            Triple("cap.file_export", "export", """{"name":"out.txt","mimeType":"text/plain","blobId":"$blobId"}"""),
            Triple("cap.pdf_read", "read", """{"blobId":"$blobId","pageIndex":1}"""),
            Triple("cap.image_ops", "inspect", """{"blobId":"$blobId"}"""),
            Triple("cap.archive_read", "list", """{"dataBase64":"$zipB64"}"""),
            // Group 8 — System Handoffs (4)
            Triple("cap.clipboard", "write", """{"text":"copied"}"""),
            Triple("cap.share", "share", """{"title":"t","text":"body","blobId":"$blobId"}"""),
            Triple("cap.external_link", "open", """{"url":"https://xjtu.edu.cn"}"""),
            Triple("cap.dialer", "dial", """{"phone":"029-8266 8888"}"""),
            // Group 9 — Reminders, Quiet, Calendar, Todo & Schedule Draft (6)
            Triple("cap.reminder", "sync", """{"dismiss":false}"""),
            Triple("cap.focus_quiet", "set", """{"untilMs":9999}"""),
            Triple("cap.calendar_draft", "create", """{"title":"Exam","startMs":100,"endMs":200}"""),
            Triple("cap.self_todo", "list", "{}"),
            Triple("cap.custom_schedule_draft", "propose", """{"title":"Lab"}"""),
            Triple("cap.schedule_match", "matchFreeSlots", """{"participants":[{"name":"A","busy":[[1,1]]}]}"""),
            // Group 10 — Academic Data (11)
            Triple("cap.school_tool", "call", """{"tool":"get_grades","args":{}}"""),
            Triple("cap.user_profile", "get", "{}"),
            Triple("cap.academic_calendar", "get", "{}"),
            Triple("cap.academic_schedule", "get", "{}"),
            Triple("cap.academic_exams", "get", "{}"),
            Triple("cap.academic_courses", "get", "{}"),
            Triple("cap.academic_grades", "get", "{}"),
            Triple("cap.academic_degree", "get", "{}"),
            Triple("cap.academic_attendance", "get", "{}"),
            Triple("cap.dzpz_read", "list", "{}"),
            Triple("cap.iclassface_read", "list", "{}"),
            // Group 11 — Learning, LMS, Zyxf, Textbooks & Judge (8)
            Triple("cap.lms_read", "call", """{"tool":"get_lms","args":{}}"""),
            Triple("cap.zyxf_read", "call", """{"tool":"list_zyxf","args":{}}"""),
            Triple("cap.textbook_catalog", "get", "{}"),
            Triple("cap.ebook_shelf", "search", """{"query":"高数"}"""),
            Triple("cap.term_stats", "summary", "{}"),
            Triple("cap.reader_extension", "info", "{}"),
            Triple("cap.reader_page_grant", "read", """{"blobId":"$blobId"}"""),
            Triple("cap.judge_read", "list", "{}"),
            // Group 12 — Campus Life, Map, Weather & Directory (13)
            Triple("cap.campus_card", "get", "{}"),
            Triple("cap.campus_library", "get", "{}"),
            Triple("cap.campus_empty_room", "get", "{}"),
            Triple("cap.campus_venue", "get", "{}"),
            Triple("cap.campus_bus", "get", "{}"),
            Triple("cap.campus_map", "find", """{"query":"主楼A"}"""),
            Triple("cap.campus_weather", "get", "{}"),
            Triple("cap.campus_notices", "get", "{}"),
            Triple("cap.campus_directory", "call", """{"tool":"search_yellow_page","args":{}}"""),
            Triple("cap.campus_sports", "get", "{}"),
            Triple("cap.campus_activity", "list", "{}"),
            Triple("cap.campus_coupons", "get", "{}"),
            Triple("cap.ywtb_portal", "list", "{}"),
            // Group 13 — Community, Bulletins, Pidai & QR Scan (6)
            Triple("cap.community_read", "list", "{}"),
            Triple("cap.bulletin_read", "list", "{}"),
            Triple("cap.inbox_read", "list", "{}"),
            Triple("cap.agent_tool", "invoke", "{}"),
            Triple("cap.agent_handoff", "send", """{"prompt":"Help me check schedule"}"""),
            Triple("cap.qr_scan_pick", "scan", "{}"),
            // Group 14 — Offline Recognition (2)
            Triple("cap.offline_ocr", "recognize", """{"blobId":"$blobId"}"""),
            Triple("cap.offline_speech", "transcribe", """{"blobId":"$blobId"}"""),
        )

        assertEquals(88, calls.size)
        val coveredIds = calls.map { it.first }.toSet()
        assertEquals(PluginCapabilityMatrix.ALL_CAPABILITY_IDS, coveredIds)
        for ((cap, method, args) in calls) {
            val res = parse(host.invoke(call, cap, method, args))
            assertTrue(res.getValue("ok").jsonPrimitive.boolean, "Expected ok for $cap.$method, got $res")
        }
    }

    @Test fun enforcesReservedDenylistUndeclaredDeniedAndUnsupportedDegradation() = runTest {
        val host = createHost(omitOptionalDelegates = true)
        host.registerPlugin(
            PluginCapabilityGrant(
                pluginId = "plugin.policy",
                versionCode = 1,
                generation = 1L,
                requiredCapabilities = setOf("cap.storage", "cap.wifi_info", "cap.school_tool"),
                optionalCapabilities = setOf("cap.pdf_read", "cap.crypto"),
                grantedCapabilities = setOf("cap.wifi_info"),
                deniedCapabilities = setOf("cap.pdf_read"),
            ),
        )
        val call = PluginCapabilityCall("plugin.policy", 1, 1L, inUserGesture = true)

        // All 12 host-reserved capabilities rejected with capability_reserved.
        assertEquals(12, PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES.size)
        for (reserved in PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES) {
            assertFalse(host.hasCapability("plugin.policy", reserved))
            val res = parse(host.invoke(call, reserved, "get", "{}"))
            assertEquals("capability_reserved", res.getValue("error").jsonPrimitive.content)
        }

        // Reserved cap.screen_guard always unsupported.
        assertFalse(host.hasCapability("plugin.policy", PluginCapabilityMatrix.CAP_SCREEN_GUARD))
        assertEquals(
            "capability_unsupported",
            parse(host.invoke(call, PluginCapabilityMatrix.CAP_SCREEN_GUARD, "enable", "{}")).getValue("error").jsonPrimitive.content,
        )

        // Undeclared capability rejected.
        assertEquals(
            "capability_not_declared",
            parse(host.invoke(call, "cap.clipboard", "write", """{"text":"x"}""")).getValue("error").jsonPrimitive.content,
        )

        // Denied optional capability rejected.
        assertEquals(
            "permission_denied",
            parse(host.invoke(call, "cap.pdf_read", "read", "{}")).getValue("error").jsonPrimitive.content,
        )

        // Unconsented optional capability rejected.
        assertEquals(
            "permission_denied",
            parse(host.invoke(call, "cap.crypto", "sha1", """{"text":"abc"}""")).getValue("error").jsonPrimitive.content,
        )

        // Unconsented sensitive required capability rejected.
        assertEquals(
            "permission_denied",
            parse(host.invoke(call, "cap.school_tool", "get_grades", "{}")).getValue("error").jsonPrimitive.content,
        )

        // Missing platform delegate degrades cleanly to capability_unsupported.
        assertEquals(
            "capability_unsupported",
            parse(host.invoke(call, "cap.wifi_info", "get", "{}")).getValue("error").jsonPrimitive.content,
        )

        // Implicit core works without being listed in requiredCapabilities.
        assertTrue(parse(host.invoke(call, "core.meta", "info", "{}")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "core.campus_time", "now", "{}")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "core.i18n", "locale", "{}")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "core.theme_skin", "get", "{}")).getValue("ok").jsonPrimitive.boolean)

        // Package path traversal blocked.
        assertEquals(
            "bad_path",
            parse(host.invoke(call, "core.pkg_file", "read", """{"path":"../secret"}""")).getValue("error").jsonPrimitive.content,
        )
    }

    @Test fun enforcesUserGesturesClipboardWriteOnlyAndExternalLinkSchemes() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val noGesture = PluginCapabilityCall("plugin.test", 1, 1L, inUserGesture = false)
        val withGesture = noGesture.copy(inUserGesture = true)

        val gestureCalls = listOf(
            Triple("cap.clipboard", "write", """{"text":"x"}"""),
            Triple("cap.share", "share", """{"text":"x"}"""),
            Triple("cap.external_link", "open", """{"url":"https://xjtu.edu.cn"}"""),
            Triple("cap.calendar_draft", "openDraft", """{"title":"t","startMs":1,"endMs":2}"""),
            Triple("cap.calendar_draft", "create", """{"title":"t","startMs":1,"endMs":2}"""),
            Triple("cap.file_pick", "pick", "{}"),
            Triple("cap.file_export", "export", """{"name":"a.txt","dataBase64":"aGk="}"""),
            Triple("cap.nav_page", "open", """{"route":"schedule"}"""),
            Triple("cap.nav_plugin", "open", """{"pluginId":"plugin.test"}"""),
            Triple("cap.campus_browser", "open", """{"url":"https://ehall.xjtu.edu.cn/"}"""),
            Triple("cap.haptic", "trigger", """{"style":"light"}"""),
            Triple("cap.dialog_sheet", "alert", """{"title":"t"}"""),
            Triple("cap.dialer", "dial", """{"phone":"029-82668888"}"""),
            Triple("cap.agent_handoff", "send", """{"prompt":"hi"}"""),
            Triple("cap.qr_scan_pick", "scan", "{}"),
            Triple("cap.custom_schedule_draft", "propose", """{"title":"Study"}"""),
            Triple("cap.home_shortcut", "pinPage", """{"route":"schedule"}"""),
            Triple("cap.image_ops", "saveToAlbum", "{}"),
        )
        for ((cap, method, args) in gestureCalls) {
            assertEquals(
                "user_gesture_required",
                parse(host.invoke(noGesture, cap, method, args)).getValue("error").jsonPrimitive.content,
                "Expected gesture check for $cap.$method",
            )
        }

        // Pure read-only / generator methods on gesture-bearing capabilities work without gesture.
        assertTrue(parse(host.invoke(noGesture, "cap.nav_page", "listOpenablePages", "{}")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(noGesture, "cap.calendar_draft", "buildIcs", """{"title":"t","startMs":1000,"endMs":2000}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(noGesture, "cap.home_shortcut", "status", "{}")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(noGesture, "cap.image_ops", "inspect", "{}")).getValue("ok").jsonPrimitive.boolean)

        // Clipboard read/get/paste always rejected with write_only_capability.
        for (method in listOf("read", "get", "paste")) {
            assertEquals(
                "write_only_capability",
                parse(host.invoke(withGesture, "cap.clipboard", method, "{}")).getValue("error").jsonPrimitive.content,
            )
            assertEquals(
                "write_only_capability",
                parse(host.invoke(noGesture, "cap.clipboard", method, "{}")).getValue("error").jsonPrimitive.content,
            )
        }

        // External link allows https:// and tel:, rejects other schemes.
        assertTrue(parse(host.invoke(withGesture, "cap.external_link", "open", """{"url":"https://www.xjtu.edu.cn"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(withGesture, "cap.external_link", "open", """{"url":"tel:029-82668888"}""")).getValue("ok").jsonPrimitive.boolean)
        for (bad in listOf("http://xjtu.edu.cn", "javascript:alert(1)", "file:///etc/passwd", "intent://scan")) {
            assertEquals(
                "scheme_not_allowed",
                parse(host.invoke(withGesture, "cap.external_link", "open", """{"url":"$bad"}""")).getValue("error").jsonPrimitive.content,
            )
        }
    }

    @Test fun enforcesHttpAllowlistHeadersRedirectsAndRangeBlobDownloads() = runTest {
        var transportCalls = 0
        val host = createHost(
            httpHandler = { req ->
                transportCalls++
                when (req.url) {
                    "https://api.example.com/redir-evil" -> PluginHttpResponse(
                        status = 302,
                        headers = mapOf("Location" to "https://evil.org/steal"),
                    )
                    "https://api.example.com/redir-same" -> PluginHttpResponse(
                        status = 302,
                        headers = mapOf("Location" to "/next"),
                    )
                    "https://a.sub.example.com/file" -> PluginHttpResponse(
                        status = 206,
                        headers = mapOf("Content-Range" to "bytes 0-4/10", "Content-Type" to "application/octet-stream"),
                        bodyBytes = "hello".encodeToByteArray(),
                        mimeType = "application/octet-stream",
                    )
                    "https://api.example.com/huge-text" -> PluginHttpResponse(
                        status = 200,
                        bodyBytes = ByteArray(PluginHttpCapability.MAX_TEXT_RESPONSE_BYTES + 1),
                    )
                    else -> PluginHttpResponse(status = 200, bodyBytes = "ok".encodeToByteArray())
                }
            },
        )
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // Reject http://, userinfo, non-allowlisted domain, and suffix spoofing.
        assertEquals("bad_url", parse(host.invoke(call, "cap.http", "request", """{"url":"http://api.example.com"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("bad_url", parse(host.invoke(call, "cap.http", "request", """{"url":"https://user:pass@api.example.com"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("domain_not_allowed", parse(host.invoke(call, "cap.http", "request", """{"url":"https://evil.com"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("domain_not_allowed", parse(host.invoke(call, "cap.http", "request", """{"url":"https://sub.example.com"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("domain_not_allowed", parse(host.invoke(call, "cap.http", "request", """{"url":"https://notapi.example.com"}""")).getValue("error").jsonPrimitive.content)

        // Reject forbidden headers.
        for (h in listOf("Cookie", "Host", "Content-Length", "Transfer-Encoding")) {
            val res = parse(host.invoke(call, "cap.http", "request", """{"url":"https://api.example.com/x","headers":{"$h":"v"}}"""))
            assertEquals("bad_headers", res.getValue("error").jsonPrimitive.content, "Expected forbidden header $h rejected")
        }

        // Reject cross-domain redirect without following.
        transportCalls = 0
        val redirEvil = parse(host.invoke(call, "cap.http", "request", """{"url":"https://api.example.com/redir-evil"}"""))
        assertEquals("redirect_not_allowed", redirEvil.getValue("error").jsonPrimitive.content)
        assertEquals(1, transportCalls)

        // Same-origin relative 302 returned directly without following.
        transportCalls = 0
        val redirSame = parse(host.invoke(call, "cap.http", "request", """{"url":"https://api.example.com/redir-same"}"""))
        assertTrue(redirSame.getValue("ok").jsonPrimitive.boolean)
        assertEquals(302, redirSame.getValue("status").jsonPrimitive.int)
        assertEquals(1, transportCalls)

        // Wildcard subdomain Range download -> blobId.
        val dl = parse(
            host.invoke(
                call,
                "cap.bg_download",
                "download",
                """{"url":"https://a.sub.example.com/file","headers":{"Range":"bytes=0-4"},"fileName":"part.bin"}""",
            ),
        )
        assertTrue(dl.getValue("ok").jsonPrimitive.boolean)
        assertEquals(206, dl.getValue("status").jsonPrimitive.int)
        assertEquals(5L, dl.getValue("size").jsonPrimitive.long)
        val blobId = dl.getValue("blobId").jsonPrimitive.content
        val readBack = parse(host.invoke(call, "cap.blob_cache", "readRange", """{"blobId":"$blobId","offset":0,"length":10}"""))
        assertEquals("hello", Base64.getDecoder().decode(readBack.getValue("base64").jsonPrimitive.content).decodeToString())

        // Reject oversized text response.
        val huge = parse(host.invoke(call, "cap.http", "request", """{"url":"https://api.example.com/huge-text"}"""))
        assertEquals("response_too_large", huge.getValue("error").jsonPrimitive.content)
    }

    @Test fun enforcesSchoolToolAllowlistGranularSubsetsAndCasSiteAllowlist() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant(casSiteIds = setOf("campus")))
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // All 29 read-only tools succeed.
        assertEquals(29, PluginCapabilityMatrix.READ_ONLY_SCHOOL_TOOLS.size)
        for (tool in PluginCapabilityMatrix.READ_ONLY_SCHOOL_TOOLS) {
            val res = parse(host.invoke(call, "cap.school_tool", "call", """{"tool":"$tool","args":{}}"""))
            assertTrue(res.getValue("ok").jsonPrimitive.boolean, "Expected $tool allowed")
        }

        // Write tools denied on cap.school_tool.
        for (bad in listOf("add_schedule_event", "set_alarm", "preference", "app_setting", "save_file", "activity")) {
            assertEquals(
                "tool_not_allowed",
                parse(host.invoke(call, "cap.school_tool", "call", """{"tool":"$bad","args":{}}""")).getValue("error").jsonPrimitive.content,
                "Expected write tool $bad denied",
            )
        }

        // Granular cap.campus_empty_room allows get_empty_rooms and rejects get_grades.
        assertTrue(parse(host.invoke(call, "cap.campus_empty_room", "get_empty_rooms", "{}")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "cap.campus_empty_room", "call", """{"tool":"get_empty_rooms"}""")).getValue("ok").jsonPrimitive.boolean)
        assertEquals(
            "tool_not_allowed",
            parse(host.invoke(call, "cap.campus_empty_room", "call", """{"tool":"get_grades"}""")).getValue("error").jsonPrimitive.content,
        )
        assertEquals(
            "tool_not_allowed",
            parse(host.invoke(call, "cap.campus_empty_room", "get_grades", "{}")).getValue("error").jsonPrimitive.content,
        )

        // Multi-tool granular cap.campus_directory allows advisor_contact and rejects get_grades / missing tool.
        assertEquals(
            "advisor_contact",
            parse(host.invoke(call, "cap.campus_directory", "call", """{"tool":"advisor_contact"}""")).getValue("tool").jsonPrimitive.content,
        )
        assertEquals(
            "tool_not_allowed",
            parse(host.invoke(call, "cap.campus_directory", "call", """{"tool":"get_grades"}""")).getValue("error").jsonPrimitive.content,
        )
        assertEquals(
            "tool_not_allowed",
            parse(host.invoke(call, "cap.campus_directory", "call", "{}")).getValue("error").jsonPrimitive.content,
        )

        // Built-in granular cap.campus_map and cap.campus_weather also reject foreign explicit tools.
        assertEquals(
            "tool_not_allowed",
            parse(host.invoke(call, "cap.campus_map", "call", """{"tool":"get_grades"}""")).getValue("error").jsonPrimitive.content,
        )
        assertEquals(
            "tool_not_allowed",
            parse(host.invoke(call, "cap.campus_weather", "call", """{"tool":"get_grades"}""")).getValue("error").jsonPrimitive.content,
        )

        // Undeclared CAS site denied.
        assertEquals(
            "unknown_site",
            parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"other","url":"https://ehall.xjtu.edu.cn/"}""")).getValue("error").jsonPrimitive.content,
        )
    }

    @Test fun enforcesDisableVsUninstallLifecycleAndUpdateGenerationInvalidation() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val secStores = mutableMapOf<String, MapPrefs>()
        val releasedPlugins = mutableListOf<String>()
        val focusUpdates = mutableListOf<Pair<String, Long?>>()
        val reminderDismissals = mutableListOf<String>()
        val host = createHost(
            kvStores = kvStores,
            secStores = secStores,
            releasedPlugins = releasedPlugins,
            focusUpdates = focusUpdates,
            reminderDismissals = reminderDismissals,
        )
        host.registerPlugin(allCapabilitiesGrant(versionCode = 1, generation = 1L))
        val gen1 = PluginCapabilityCall("plugin.test", versionCode = 1, generation = 1L)

        assertTrue(parse(host.invoke(gen1, "cap.storage", "write", """{"key":"k","value":"v1"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(gen1, "cap.secure_storage", "write", """{"key":"s","value":"sec1"}""")).getValue("ok").jsonPrimitive.boolean)
        val blobId = parse(host.invoke(gen1, "cap.blob_cache", "put", """{"dataBase64":"aGk="}"""))
            .getValue("blob").jsonObject.getValue("blobId").jsonPrimitive.content

        // Disable keeps storage, secure storage, and blobs while revoking session/focus/reminders.
        host.revokePlugin("plugin.test", uninstall = false)
        assertEquals("session_expired", parse(host.invoke(gen1, "cap.storage", "read", """{"key":"k"}""")).getValue("error").jsonPrimitive.content)
        assertTrue("plugin.test" in releasedPlugins)
        assertTrue("plugin.test" to null in focusUpdates)
        assertTrue("plugin.test" in reminderDismissals)

        // Update to version 2 / generation 2 invalidates generation 1 call.
        host.registerPlugin(allCapabilitiesGrant(versionCode = 2, generation = 2L))
        val gen2 = PluginCapabilityCall("plugin.test", versionCode = 2, generation = 2L)
        assertEquals("session_expired", parse(host.invoke(gen1, "cap.storage", "read", """{"key":"k"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("v1", parse(host.invoke(gen2, "cap.storage", "read", """{"key":"k"}""")).getValue("value").jsonPrimitive.content)
        assertEquals("sec1", parse(host.invoke(gen2, "cap.secure_storage", "read", """{"key":"s"}""")).getValue("value").jsonPrimitive.content)
        assertTrue(parse(host.invoke(gen2, "cap.blob_cache", "stat", """{"blobId":"$blobId"}""")).getValue("ok").jsonPrimitive.boolean)

        // Uninstall wipes storage, secure storage, and blobs.
        host.revokePlugin("plugin.test", uninstall = true)
        assertEquals(0L, host.blobCache.usedBytes("plugin.test"))
        assertTrue(kvStores.getValue(PluginStorageQuotaStore.slotStoreNameFor("plugin.test", 0)).data.isEmpty())
        assertTrue(kvStores.getValue(PluginStorageQuotaStore.slotStoreNameFor("plugin.test", 1)).data.isEmpty())
        assertTrue(kvStores.getValue(PluginStorageQuotaStore.metaStoreNameFor("plugin.test")).data.isEmpty())
        assertTrue(secStores.getValue("plugin_sec_plugin-test").data.isEmpty())
    }

    @Test fun codecBarcodeAndCryptoDispatchWorkEndToEnd() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        val deflated = parse(host.invoke(call, "cap.codec", "deflate", """{"text":"hello hello hello"}"""))
            .getValue("base64").jsonPrimitive.content
        val inflated = parse(host.invoke(call, "cap.codec", "inflate", """{"dataBase64":"$deflated","maxBytes":1024}"""))
            .getValue("base64").jsonPrimitive.content
        assertEquals("hello hello hello", Base64.getDecoder().decode(inflated).decodeToString())

        val qr = parse(host.invoke(call, "cap.codec", "qrEncode", """{"text":"https://xjtu.edu.cn"}"""))
        assertTrue(qr.getValue("rows").jsonArray.size > 0)
        val qr2 = parse(host.invoke(call, "cap.barcode", "qrEncode", """{"text":"https://xjtu.edu.cn"}"""))
        assertEquals(qr.getValue("rows"), qr2.getValue("rows"))

        val code128 = parse(host.invoke(call, "cap.barcode", "code128Encode", """{"text":"XJTU1234"}"""))
        assertTrue(code128.getValue("bits").jsonPrimitive.content.isNotEmpty())

        val sha1 = parse(host.invoke(call, "cap.crypto", "sha1", """{"text":"abc"}""")).getValue("hex").jsonPrimitive.content
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1)

        val keyB64 = Base64.getEncoder().encodeToString(ByteArray(16) { 1 })
        val ivB64 = Base64.getEncoder().encodeToString(ByteArray(12) { 2 })
        val ptB64 = Base64.getEncoder().encodeToString("secret".encodeToByteArray())
        val ctB64 = parse(host.invoke(call, "cap.crypto", "aesGcmEncrypt", """{"keyBase64":"$keyB64","ivBase64":"$ivB64","dataBase64":"$ptB64"}"""))
            .getValue("base64").jsonPrimitive.content
        val decB64 = parse(host.invoke(call, "cap.crypto", "aesGcmDecrypt", """{"keyBase64":"$keyB64","ivBase64":"$ivB64","dataBase64":"$ctB64"}"""))
            .getValue("base64").jsonPrimitive.content
        assertEquals("secret", Base64.getDecoder().decode(decB64).decodeToString())
    }

    @Test fun coreCampusTimeI18nAndThemeSkinWorkInCommonMain() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // 2026-06-21T00:00:00Z = 2026-06-21T08:00:00+08:00 (Summer Solstice / 夏至).
        val solsticeMs = java.time.Instant.parse("2026-06-21T00:00:00Z").toEpochMilli()
        val timeRes = parse(host.invoke(call, "core.campus_time", "now", """{"epochMs":$solsticeMs}"""))
        assertEquals("Asia/Shanghai", timeRes.getValue("timeZoneId").jsonPrimitive.content)
        assertEquals("2026-06-21", timeRes.getValue("isoDate").jsonPrimitive.content)
        assertEquals(8, timeRes.getValue("hour").jsonPrimitive.int)
        assertTrue(timeRes.getValue("isSummerTime").jsonPrimitive.boolean)
        assertEquals("2025-2026-2", timeRes.getValue("expectedTermCode").jsonPrimitive.content)
        assertEquals("夏至", timeRes.getValue("solarTerm").jsonPrimitive.content)

        val periods = parse(host.invoke(call, "core.campus_time", "periods", """{"summer":false}"""))
        assertEquals(11, periods.getValue("periods").jsonArray.size)
        val term = parse(host.invoke(call, "core.campus_time", "term", """{"label":"2025-2026-1"}"""))
        assertEquals(2025, term.getValue("academicYear").jsonPrimitive.int)

        val byteFmt = parse(host.invoke(call, "core.i18n", "formatByteSize", """{"bytes":1536}"""))
        assertEquals("1 KB", byteFmt.getValue("formatted").jsonPrimitive.content)
        val numFmt = parse(host.invoke(call, "core.i18n", "formatNumber", """{"value":3.14159,"digits":2}"""))
        assertEquals("3.14", numFmt.getValue("formatted").jsonPrimitive.content)

        val skin = parse(host.invoke(call, "core.theme_skin", "get", "{}"))
        assertTrue(skin.getValue("isDark").jsonPrimitive.boolean)
        assertEquals("#FF1565C0", skin.getValue("primaryHex").jsonPrimitive.content)
    }

    @Test fun navigationWebVpnDialerAndStateBackupWorkEndToEnd() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L, inUserGesture = true)

        // Safe route listing and opening vs forbidden routes.
        val listed = parse(host.invoke(call, "cap.nav_page", "listOpenablePages", "{}"))
            .getValue("routes").jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertTrue("schedule" in listed)
        assertFalse("payment_code" in listed)
        assertFalse("accounts" in listed)
        assertFalse("settings" in listed)

        assertTrue(parse(host.invoke(call, "cap.nav_page", "open", """{"route":"campus_map?place=main"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "cap.nav_page", "open", """{"route":"community/42"}""")).getValue("ok").jsonPrimitive.boolean)
        for (badRoute in listOf("payment_code", "accounts", "settings", "plugin-detail/foo", "plugin-web/foo", "browser?url=https://evil.com")) {
            assertEquals(
                "route_not_allowed",
                parse(host.invoke(call, "cap.nav_page", "open", """{"route":"$badRoute"}""")).getValue("error").jsonPrimitive.content,
                "Expected route $badRoute blocked",
            )
        }

        // Campus browser allows *.xjtu.edu.cn and declared domains, rejects unrelated hosts & http://.
        assertTrue(parse(host.invoke(call, "cap.campus_browser", "open", """{"url":"https://jwxt.xjtu.edu.cn/path"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "cap.campus_browser", "open", """{"url":"https://api.example.com/ok"}""")).getValue("ok").jsonPrimitive.boolean)
        assertEquals("domain_not_allowed", parse(host.invoke(call, "cap.campus_browser", "open", """{"url":"https://evil.org/phish"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("bad_url", parse(host.invoke(call, "cap.campus_browser", "open", """{"url":"http://jwxt.xjtu.edu.cn/"}""")).getValue("error").jsonPrimitive.content)

        // WebVPN URL encode/decode round-trip.
        val originalUrl = "https://ehall.xjtu.edu.cn/new/index.html?a=1"
        val encoded = parse(host.invoke(call, "cap.webvpn_url", "encode", """{"url":"$originalUrl"}""")).getValue("url").jsonPrimitive.content
        assertTrue(encoded.startsWith("https://webvpn.xjtu.edu.cn/"))
        assertTrue(parse(host.invoke(call, "cap.webvpn_url", "isWebVpnUrl", """{"url":"$encoded"}""")).getValue("isWebVpn").jsonPrimitive.boolean)
        val decoded = parse(host.invoke(call, "cap.webvpn_url", "decode", """{"url":"$encoded"}""")).getValue("url").jsonPrimitive.content
        assertEquals(originalUrl, decoded)

        // Dialer normalizes valid numbers and rejects non-dialable text.
        val dialed = parse(host.invoke(call, "cap.dialer", "dial", """{"phone":"82668888"}"""))
        assertEquals("02982668888", dialed.getValue("phone").jsonPrimitive.content)
        assertEquals("invalid_arguments", parse(host.invoke(call, "cap.dialer", "dial", """{"phone":"no phone here"}""")).getValue("error").jsonPrimitive.content)

        // State backup round-trip + pluginId mismatch guard.
        assertTrue(parse(host.invoke(call, "cap.storage", "write", """{"key":"alpha","value":"one"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "cap.storage", "write", """{"key":"beta","value":"two"}""")).getValue("ok").jsonPrimitive.boolean)
        val exported = parse(host.invoke(call, "cap.state_backup", "exportSnapshot", "{}"))
        assertEquals(2, exported.getValue("entryCount").jsonPrimitive.int)
        val backupBlobId = exported.getValue("blob").jsonObject.getValue("blobId").jsonPrimitive.content

        assertTrue(parse(host.invoke(call, "cap.storage", "remove", """{"key":"alpha"}""")).getValue("ok").jsonPrimitive.boolean)
        val imported = parse(host.invoke(call, "cap.state_backup", "importSnapshot", """{"blobId":"$backupBlobId","replace":true}"""))
        assertEquals(2, imported.getValue("importedCount").jsonPrimitive.int)
        assertEquals("one", parse(host.invoke(call, "cap.storage", "read", """{"key":"alpha"}""")).getValue("value").jsonPrimitive.content)

        val mismatch = parse(
            host.invoke(
                call,
                "cap.state_backup",
                "importSnapshot",
                """{"json":"{\"formatVersion\":1,\"pluginId\":\"plugin.other\",\"entries\":{\"x\":\"y\"}}"}""",
            ),
        )
        assertEquals("plugin_mismatch", mismatch.getValue("error").jsonPrimitive.content)
        assertEquals("one", parse(host.invoke(call, "cap.storage", "read", """{"key":"alpha"}""")).getValue("value").jsonPrimitive.content)
    }

    @Test fun pinyinHtmlMarkdownArchiveCalendarAndCampusMapWorkEndToEnd() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // Pinyin search matching, ranking, and character readings.
        val matchRes = parse(host.invoke(call, "cap.pinyin_search", "match", """{"text":"成绩查询","query":"cjcx"}"""))
        assertTrue(matchRes.getValue("matched").jsonPrimitive.boolean)
        assertEquals("initials", matchRes.getValue("kind").jsonPrimitive.content)

        val rankRes = parse(
            host.invoke(
                call,
                "cap.pinyin_search",
                "search",
                """{"query":"kb","items":["课表","kb助手","kebiao"]}""",
            ),
        ).getValue("results").jsonArray
        assertEquals(2, rankRes.size)
        assertEquals("kb助手", rankRes[0].jsonObject.getValue("item").jsonPrimitive.content)
        assertEquals("literal", rankRes[0].jsonObject.getValue("kind").jsonPrimitive.content)
        assertEquals("课表", rankRes[1].jsonObject.getValue("item").jsonPrimitive.content)
        assertEquals("initials", rankRes[1].jsonObject.getValue("kind").jsonPrimitive.content)

        val pinyinTier = parse(
            host.invoke(
                call,
                "cap.pinyin_search",
                "search",
                """{"query":"kebiao","items":["课表","kebiao"]}""",
            ),
        ).getValue("results").jsonArray
        assertEquals("kebiao", pinyinTier[0].jsonObject.getValue("item").jsonPrimitive.content)
        assertEquals("literal", pinyinTier[0].jsonObject.getValue("kind").jsonPrimitive.content)
        assertEquals("课表", pinyinTier[1].jsonObject.getValue("item").jsonPrimitive.content)
        assertEquals("pinyin", pinyinTier[1].jsonObject.getValue("kind").jsonPrimitive.content)

        val readings = parse(host.invoke(call, "cap.pinyin_search", "readings", """{"text":"行"}"""))
            .getValue("readings").jsonArray[0].jsonObject.getValue("readings").jsonArray.map { it.jsonPrimitive.content }
        assertTrue("xing" in readings && "hang" in readings)

        // HTML parsing strips scripts, extracts text, links, and selectors.
        val sampleHtml = """<div><script>alert(1)</script><p class="lead">Hello &amp; Welcome</p><a id="home" href="https://xjtu.edu.cn">XJTU</a></div>"""
        val htmlText = parse(host.invoke(call, "cap.html_parse", "extractText", Json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("html" to kotlinx.serialization.json.JsonPrimitive(sampleHtml))))))
        assertEquals("Hello & Welcome XJTU", htmlText.getValue("text").jsonPrimitive.content)
        val htmlLinks = parse(host.invoke(call, "cap.html_parse", "links", Json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("html" to kotlinx.serialization.json.JsonPrimitive(sampleHtml))))))
            .getValue("links").jsonArray
        assertEquals("https://xjtu.edu.cn", htmlLinks[0].jsonObject.getValue("href").jsonPrimitive.content)
        val htmlQuery = parse(
            host.invoke(
                call,
                "cap.html_parse",
                "query",
                Json.encodeToString(
                    JsonObject.serializer(),
                    JsonObject(
                        mapOf(
                            "html" to kotlinx.serialization.json.JsonPrimitive(sampleHtml),
                            "selector" to kotlinx.serialization.json.JsonPrimitive("a#home"),
                        ),
                    ),
                ),
            ),
        ).getValue("elements").jsonArray
        assertEquals(1, htmlQuery.size)
        assertEquals("XJTU", htmlQuery[0].jsonObject.getValue("text").jsonPrimitive.content)

        // Markdown plainText, headings, and links (ignoring fenced code blocks).
        val sampleMd = "# Main Heading\n\nSee [XJTU](https://xjtu.edu.cn) and **bold**.\n\n```md\n# Ignored\n[No](https://ignore.test)\n```\n"
        val mdArgs = Json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("markdown" to kotlinx.serialization.json.JsonPrimitive(sampleMd))))
        val mdRes = parse(host.invoke(call, "cap.markdown", "analyze", mdArgs))
        assertEquals(1, mdRes.getValue("headings").jsonArray.size)
        assertEquals("Main Heading", mdRes.getValue("headings").jsonArray[0].jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals(1, mdRes.getValue("links").jsonArray.size)
        assertEquals("https://xjtu.edu.cn", mdRes.getValue("links").jsonArray[0].jsonObject.getValue("url").jsonPrimitive.content)
        assertTrue(mdRes.getValue("text").jsonPrimitive.content.contains("See XJTU and bold."))

        // Archive read: real DEFLATE ZIP listing + readEntry + reject zip-slip ../evil.
        val safeZip = buildZipBase64(mapOf("docs/note.txt" to "Hello Archive".encodeToByteArray()))
        val entries = parse(host.invoke(call, "cap.archive_read", "list", """{"dataBase64":"$safeZip"}"""))
            .getValue("entries").jsonArray
        assertEquals(1, entries.size)
        assertEquals("docs/note.txt", entries[0].jsonObject.getValue("name").jsonPrimitive.content)
        val readText = parse(host.invoke(call, "cap.archive_read", "readEntry", """{"dataBase64":"$safeZip","path":"docs/note.txt"}"""))
        assertEquals("Hello Archive", readText.getValue("text").jsonPrimitive.content)
        val readBlob = parse(host.invoke(call, "cap.archive_read", "readEntry", """{"dataBase64":"$safeZip","path":"docs/note.txt","asBlob":true}"""))
        val archiveId = readBlob.getValue("blob").jsonObject.getValue("blobId").jsonPrimitive.content
        assertEquals("Hello Archive", host.blobCache.readRange(call.pluginId, archiveId, 0L, 32)?.decodeToString())
        assertEquals("bad_path", parse(host.invoke(call, "cap.archive_read", "readEntry", """{"dataBase64":"$safeZip","path":"../evil"}""")).getValue("error").jsonPrimitive.content)

        val evilZip = buildZipBase64(mapOf("../evil.txt" to "nope".encodeToByteArray()))
        assertEquals("bad_path", parse(host.invoke(call, "cap.archive_read", "list", """{"dataBase64":"$evilZip"}""")).getValue("error").jsonPrimitive.content)

        // Calendar buildIcs works without gesture and emits RFC 5545 VEVENT.
        val startMs = java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val endMs = java.time.Instant.parse("2026-01-01T01:00:00Z").toEpochMilli()
        val ics = parse(
            host.invoke(
                call,
                "cap.calendar_draft",
                "buildIcs",
                """{"title":"Exam; Room, A","startMs":$startMs,"endMs":$endMs,"notes":"L1\nL2"}""",
            ),
        ).getValue("ics").jsonPrimitive.content
        assertTrue(ics.contains("BEGIN:VCALENDAR\r\n"))
        assertTrue(ics.contains("BEGIN:VEVENT\r\n"))
        assertTrue(ics.contains("DTSTART:20260101T000000Z\r\n"))
        assertTrue(ics.contains("DTEND:20260101T010000Z\r\n"))
        assertTrue(ics.contains("SUMMARY:Exam\\; Room\\, A\r\n"))
        assertTrue(ics.contains("DESCRIPTION:L1\\nL2\r\n"))

        // Offline campus map lookup, road route, and nearest canteen.
        val found = parse(host.invoke(call, "cap.campus_map", "find", """{"query":"主楼A"}"""))
        assertTrue(found.getValue("found").jsonPrimitive.boolean)
        assertEquals("主楼A座", found.getValue("place").jsonObject.getValue("name").jsonPrimitive.content)
        val route = parse(host.invoke(call, "cap.campus_map", "route", """{"from":"主楼A","to":"钱学森图书馆"}"""))
        assertTrue(route.getValue("distanceMeters").jsonPrimitive.int > 0)
        assertTrue(route.getValue("walkMinutes").jsonPrimitive.int >= 1)
        val near = parse(host.invoke(call, "cap.campus_map", "nearest", """{"from":"主楼A","near":"canteen","count":2}"""))
        assertTrue(near.getValue("results").jsonArray.isNotEmpty())

        // Weather reads cache gracefully without triggering network.
        val weather = parse(host.invoke(call, "cap.campus_weather", "get", "{}"))
        assertTrue(weather.getValue("ok").jsonPrimitive.boolean)
    }

    @Test fun scheduleMatchComputesCommonFreeSlotsAndRejectsInvalidInputs() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // Two participants: A busy Mon 1-3 & Tue 5; B busy Mon 2-4 & Mon 11.
        // Mon free slots: 5..10 (6 slots). Tue free slots: 1..4, 6..11 (10 slots). Days 3..7: 5 * 11 = 55 slots. Total = 71.
        val matchArgs = """{"participants":[
            {"name":"Alice","busy":[{"day":1,"startPeriod":1,"endPeriod":3},[2,5]]},
            {"name":"Bob","busy":[{"day":1,"startPeriod":2,"endPeriod":4},{"day":1,"period":11}]}
        ]}"""
        val matchRes = parse(host.invoke(call, "cap.schedule_match", "matchFreeSlots", matchArgs))
        assertTrue(matchRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals(2, matchRes.getValue("participantCount").jsonPrimitive.int)
        assertEquals(71, matchRes.getValue("freeSlotCount").jsonPrimitive.int)
        val freePairs = matchRes.getValue("freeSlots").jsonArray.map {
            it.jsonArray[0].jsonPrimitive.int to it.jsonArray[1].jsonPrimitive.int
        }.toSet()
        assertFalse(1 to 1 in freePairs)
        assertFalse(1 to 4 in freePairs)
        assertTrue(1 to 5 in freePairs)
        assertFalse(1 to 11 in freePairs)
        assertFalse(2 to 5 in freePairs)
        val monRanges = matchRes.getValue("byDay").jsonArray[0].jsonObject.getValue("ranges").jsonArray
        assertEquals(1, monRanges.size)
        assertEquals(5, monRanges[0].jsonObject.getValue("startPeriod").jsonPrimitive.int)
        assertEquals(10, monRanges[0].jsonObject.getValue("endPeriod").jsonPrimitive.int)

        val invertedEmpty = parse(host.invoke(call, "cap.schedule_match", "invertBusySlots", """{"busy":[]}"""))
        assertEquals(77, invertedEmpty.getValue("freeSlotCount").jsonPrimitive.int)
        val invertedBusy = parse(host.invoke(call, "cap.schedule_match", "invertBusySlots", """{"busy":[[1,1],[7,11]]}"""))
        assertEquals(75, invertedBusy.getValue("freeSlotCount").jsonPrimitive.int)

        val tooMany = (1..33).joinToString(",") { """{"name":"P$it","busy":[]}""" }
        assertEquals(
            "invalid_arguments",
            parse(host.invoke(call, "cap.schedule_match", "matchFreeSlots", """{"participants":[$tooMany]}"""))
                .getValue("error").jsonPrimitive.content,
        )
        assertEquals(
            "invalid_arguments",
            parse(host.invoke(call, "cap.schedule_match", "matchFreeSlots", """{"participants":[]}"""))
                .getValue("error").jsonPrimitive.content,
        )
        assertEquals(
            "invalid_arguments",
            parse(host.invoke(call, "cap.schedule_match", "invertBusySlots", """{"busy":[[8,1]]}"""))
                .getValue("error").jsonPrimitive.content,
        )
        assertEquals(
            "invalid_arguments",
            parse(host.invoke(call, "cap.schedule_match", "invertBusySlots", """{"busy":[{"day":1,"startPeriod":5,"endPeriod":2}]}"""))
                .getValue("error").jsonPrimitive.content,
        )
    }

    @Test fun widgetSlotValidatesBoundsAndFollowsDisableVsUninstallLifecycle() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val host = createHost(kvStores = kvStores)
        host.registerPlugin(allCapabilitiesGrant(versionCode = 1, generation = 1L))
        val gen1 = PluginCapabilityCall("plugin.test", versionCode = 1, generation = 1L)

        val setRes = parse(
            host.invoke(
                gen1,
                "cap.widget_slot",
                "set",
                """{"title":"Next Class","value":"CS101","subtitle":"Main A","endsAtMs":123456,"routePage":"schedule"}""",
            ),
        )
        assertTrue(setRes.getValue("ok").jsonPrimitive.boolean)
        val got = parse(host.invoke(gen1, "cap.widget_slot", "get", "{}")).getValue("widget").jsonObject
        assertEquals("Next Class", got.getValue("title").jsonPrimitive.content)
        assertEquals("CS101", got.getValue("value").jsonPrimitive.content)
        assertEquals("Main A", got.getValue("subtitle").jsonPrimitive.content)
        assertEquals(123456L, got.getValue("endsAtMs").jsonPrimitive.long)
        assertEquals("schedule", got.getValue("routePage").jsonPrimitive.content)

        val longTitle = "t".repeat(49)
        val longValue = "v".repeat(49)
        val longSubtitle = "s".repeat(81)
        assertEquals("invalid_arguments", parse(host.invoke(gen1, "cap.widget_slot", "set", """{"title":"$longTitle","value":"x"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("invalid_arguments", parse(host.invoke(gen1, "cap.widget_slot", "set", """{"title":"t","value":"$longValue"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("invalid_arguments", parse(host.invoke(gen1, "cap.widget_slot", "set", """{"title":"t","value":"v","subtitle":"$longSubtitle"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("route_not_allowed", parse(host.invoke(gen1, "cap.widget_slot", "set", """{"title":"t","value":"v","routePage":"payment_code"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("invalid_arguments", parse(host.invoke(gen1, "cap.widget_slot", "set", """{"title":"t","value":"v","endsAtMs":"bad"}""")).getValue("error").jsonPrimitive.content)

        // Disable preserves widget slot storage.
        host.revokePlugin("plugin.test", uninstall = false)
        assertFalse(kvStores.getValue("plugin_widget_plugin-test").data.isEmpty())
        host.registerPlugin(allCapabilitiesGrant(versionCode = 2, generation = 2L))
        val gen2 = PluginCapabilityCall("plugin.test", versionCode = 2, generation = 2L)
        assertEquals("Next Class", parse(host.invoke(gen2, "cap.widget_slot", "get", "{}")).getValue("widget").jsonObject.getValue("title").jsonPrimitive.content)

        // Clear removes widget card.
        assertTrue(parse(host.invoke(gen2, "cap.widget_slot", "clear", "{}")).getValue("cleared").jsonPrimitive.boolean)
        assertEquals("null", parse(host.invoke(gen2, "cap.widget_slot", "get", "{}")).getValue("widget").toString())

        // Re-set then uninstall wipes widget slot storage.
        assertTrue(parse(host.invoke(gen2, "cap.widget_slot", "set", """{"title":"Temp","value":"1"}""")).getValue("ok").jsonPrimitive.boolean)
        host.revokePlugin("plugin.test", uninstall = true)
        assertTrue(kvStores.getValue("plugin_widget_plugin-test").data.isEmpty())
    }

    @Test fun ywtbPortalAndTermStatsSupportBuiltInFallbacksAndDelegateOverrides() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val host = createHost(kvStores = kvStores)
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // Default ywtb_portal catalog & search.
        val portalList = parse(host.invoke(call, "cap.ywtb_portal", "list", "{}"))
        assertEquals("builtin", portalList.getValue("source").jsonPrimitive.content)
        val items = portalList.getValue("items").jsonArray
        val ids = items.map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()
        assertEquals(setOf("ehall", "jwxt", "lms", "library", "webvpn", "card", "ywtb", "mail"), ids)
        assertTrue(items.all { it.jsonObject.getValue("url").jsonPrimitive.content.startsWith("https://") })

        val searchZh = parse(host.invoke(call, "cap.ywtb_portal", "search", """{"query":"教务"}""")).getValue("items").jsonArray
        assertEquals(1, searchZh.size)
        assertEquals("jwxt", searchZh[0].jsonObject.getValue("id").jsonPrimitive.content)
        val searchEn = parse(host.invoke(call, "cap.ywtb_portal", "search", """{"query":"card"}""")).getValue("items").jsonArray
        assertEquals("card", searchEn[0].jsonObject.getValue("id").jsonPrimitive.content)

        // Default term_stats cache_empty -> seeded cache -> delegate override.
        val emptyStats = parse(host.invoke(call, "cap.term_stats", "summary", "{}"))
        assertEquals("cache_empty", emptyStats.getValue("source").jsonPrimitive.content)
        assertTrue(emptyStats.getValue("summary").jsonObject.isEmpty())

        kvStores.getOrPut("plugin_term_stats_cache") { MapPrefs() }
            .putString("summary", """{"term":"2025-2026-2","opens":42}""")
        val cachedStats = parse(host.invoke(call, "cap.term_stats", "summary", "{}"))
        assertEquals("cache", cachedStats.getValue("source").jsonPrimitive.content)
        assertEquals(42, cachedStats.getValue("summary").jsonObject.getValue("opens").jsonPrimitive.int)

        val overrideHost = createHost(
            ywtbPortalOverride = { method, _ -> """{"ok":true,"source":"delegate","method":"$method"}""" },
            termStatsOverride = { _, method, _ -> """{"ok":true,"source":"delegate","method":"$method"}""" },
        )
        overrideHost.registerPlugin(allCapabilitiesGrant())
        assertEquals("delegate", parse(overrideHost.invoke(call, "cap.ywtb_portal", "list", "{}")).getValue("source").jsonPrimitive.content)
        assertEquals("delegate", parse(overrideHost.invoke(call, "cap.term_stats", "summary", "{}")).getValue("source").jsonPrimitive.content)
    }

    @Test fun consentGatesAndUnsupportedFallbackProtectNewDataCapabilities() = runTest {
        val protectedCaps = listOf("cap.dzpz_read", "cap.iclassface_read", "cap.inbox_read", "cap.ebook_shelf")
        val call = PluginCapabilityCall("plugin.gates", 1, 1L)

        // Undeclared -> capability_not_declared.
        val undeclaredHost = createHost()
        undeclaredHost.registerPlugin(
            PluginCapabilityGrant("plugin.gates", 1, 1L, emptySet(), emptySet(), emptySet(), emptySet()),
        )
        for (cap in protectedCaps) {
            assertEquals("capability_not_declared", parse(undeclaredHost.invoke(call, cap, "list", "{}")).getValue("error").jsonPrimitive.content)
        }

        // Declared without USER_CONSENT grant -> permission_denied.
        val unconsentedHost = createHost()
        unconsentedHost.registerPlugin(
            PluginCapabilityGrant("plugin.gates", 1, 1L, protectedCaps.toSet(), emptySet(), emptySet(), emptySet()),
        )
        for (cap in protectedCaps) {
            assertFalse(unconsentedHost.hasCapability("plugin.gates", cap))
            assertEquals("permission_denied", parse(unconsentedHost.invoke(call, cap, "list", "{}")).getValue("error").jsonPrimitive.content)
        }

        // Granted with missing delegates -> capability_unsupported.
        val minimalHost = createHost(omitOptionalDelegates = true)
        minimalHost.registerPlugin(
            PluginCapabilityGrant("plugin.gates", 1, 1L, protectedCaps.toSet(), emptySet(), protectedCaps.toSet(), emptySet()),
        )
        for (cap in protectedCaps) {
            assertEquals("capability_unsupported", parse(minimalHost.invoke(call, cap, "list", "{}")).getValue("error").jsonPrimitive.content)
        }

        // Granted with delegates present -> ok.
        val fullHost = createHost()
        fullHost.registerPlugin(
            PluginCapabilityGrant("plugin.gates", 1, 1L, protectedCaps.toSet(), emptySet(), protectedCaps.toSet(), emptySet()),
        )
        for (cap in protectedCaps) {
            assertTrue(fullHost.hasCapability("plugin.gates", cap))
            assertTrue(parse(fullHost.invoke(call, cap, "list", "{}")).getValue("ok").jsonPrimitive.boolean)
        }
    }

    @Test fun httpRejectsOversizedHostnameAndUsesContentTypeHeaderDefault() = runTest {
        var transportCalls = 0
        val host = createHost(
            httpHandler = {
                transportCalls++
                PluginHttpResponse(
                    status = 200,
                    headers = mapOf("Content-Type" to "image/png; charset=binary"),
                    bodyBytes = byteArrayOf(1, 2, 3),
                )
            },
        )
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        val hugeHost = "a.".repeat(5_000) + "example.com"
        val rejected = parse(host.invoke(call, "cap.http", "request", """{"method":"GET","url":"https://$hugeHost/x"}"""))
        assertEquals("bad_url", rejected.getValue("error").jsonPrimitive.content)
        assertEquals(0, transportCalls)

        val blobRes = parse(
            host.invoke(
                call,
                "cap.http",
                "request",
                """{"method":"GET","url":"https://api.example.com/img","responseToBlob":true,"fileName":"pic.png"}""",
            ),
        )
        assertTrue(blobRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("image/png", blobRes.getValue("mimeType").jsonPrimitive.content)
        assertEquals(1, transportCalls)
    }

    @Test fun pinyinHtmlMarkdownAndStorageBoundsGuardAgainstDosAndDataLoss() = runTest {
        val backing = mutableMapOf<String, MapPrefs>()
        var failWriteKey: String? = null
        val host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                keyValueFactory = { name ->
                    val raw = backing.getOrPut(name) { MapPrefs() }
                    object : com.xjtu.toolbox.platform.KeyValueStore by raw {
                        override fun putStringDurably(key: String, value: String?) {
                            if (key == failWriteKey) error("simulated_disk_full")
                            raw.putString(key, value)
                        }

                        override fun replaceAllDurably(entries: Map<String, String>) {
                            raw.clear()
                            for ((k, v) in entries) {
                                putStringDurably(k, v)
                            }
                        }
                    }
                },
            ),
        )
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // Major #1: bounded pinyin match/search inputs.
        val bigText = "汉".repeat(2_000)
        assertEquals(
            "input_too_large",
            parse(host.invoke(call, "cap.pinyin_search", "match", """{"text":"$bigText","query":"h"}""")).getValue("error").jsonPrimitive.content,
        )
        val bigQuery = "z".repeat(200)
        assertEquals(
            "input_too_large",
            parse(host.invoke(call, "cap.pinyin_search", "search", """{"query":"$bigQuery","items":["test"]}""")).getValue("error").jsonPrimitive.content,
        )

        // Major #2: bounded HTML nesting depth prevents StackOverflowError.
        val deepHtml = "<div>".repeat(5_000) + "hi"
        assertEquals(
            "input_too_large",
            parse(host.invoke(call, "cap.html_parse", "text", """{"html":"$deepHtml"}""")).getValue("error").jsonPrimitive.content,
        )

        // Major #3: unmatched markdown brackets run in linear time.
        val brackets = "[".repeat(100_000)
        val startNs = System.nanoTime()
        val mdRes = parse(host.invoke(call, "cap.markdown", "plainText", """{"markdown":"$brackets"}"""))
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue(mdRes.getValue("ok").jsonPrimitive.boolean)
        assertTrue(elapsedMs < 2_000L, "Markdown bracket scan took ${elapsedMs}ms")

        // Minors #967 & #1035: ATX heading hashes and matching code fence delimiters.
        val fenceMd = "# C#\n```\n~~~\n# hidden\n```\n# Real Heading"
        val headings = parse(host.invoke(call, "cap.markdown", "headings", """{"markdown":"${fenceMd.replace("\n", "\\n")}"}"""))
            .getValue("headings").jsonArray
            .map { it.jsonObject.getValue("text").jsonPrimitive.content }
        assertEquals(listOf("C#", "Real Heading"), headings)

        // 4-backtick fence ignores inner 3-backtick lines and closing lines with trailing info text.
        val nestedFenceMd = listOf(
            "````md",
            "```",
            "# Inner Heading",
            "[Inner Link](https://inner.example.com)",
            "```` trailing",
            "````",
            "# Outer Heading",
            "[Outer Link](https://outer.example.com)",
        ).joinToString("\n")
        val nestedArgs = Json.encodeToString(
            JsonObject.serializer(),
            JsonObject(mapOf("markdown" to JsonPrimitive(nestedFenceMd))),
        )
        val nestedAnalyze = parse(host.invoke(call, "cap.markdown", "analyze", nestedArgs))
        assertEquals(
            listOf("Outer Heading"),
            nestedAnalyze.getValue("headings").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content },
        )
        assertEquals(
            listOf("https://outer.example.com"),
            nestedAnalyze.getValue("links").jsonArray.map { it.jsonObject.getValue("url").jsonPrimitive.content },
        )
        val nestedPlain = nestedAnalyze.getValue("text").jsonPrimitive.content
        assertTrue(nestedPlain.contains("# Inner Heading"), "Inner fenced heading should remain literal in plainText")
        assertTrue(nestedPlain.contains("[Inner Link](https://inner.example.com)"), "Inner fenced link should remain literal in plainText")
        assertTrue(nestedPlain.contains("```"), "Inner 3-backtick line should remain literal in plainText")
        assertTrue(nestedPlain.contains("```` trailing"), "Closing fence with trailing info text must not close outer fence")
        assertTrue(nestedPlain.contains("Outer Heading"))
        assertTrue(nestedPlain.contains("Outer Link"))
        assertFalse(nestedPlain.contains("# Outer Heading"))

        // Minor #553: invalid storage key returns invalid_arguments instead of quota_exceeded.
        assertEquals(
            "invalid_arguments",
            parse(host.invoke(call, "cap.storage", "write", """{"key":"bad\nkey","value":"v"}""")).getValue("error").jsonPrimitive.content,
        )

        // Major #5: failed replace=true state_backup import preserves original snapshot.
        assertTrue(parse(host.invoke(call, "cap.storage", "write", """{"key":"orig","value":"keep"}""")).getValue("ok").jsonPrimitive.boolean)
        failWriteKey = "k2"
        val failedImport = parse(
            host.invoke(
                call,
                "cap.state_backup",
                "importSnapshot",
                """{"replace":true,"json":"{\"formatVersion\":1,\"pluginId\":\"plugin.test\",\"entries\":{\"k1\":\"v1\",\"k2\":\"v2\"}}"}""",
            ),
        )
        assertEquals("internal_error", failedImport.getValue("error").jsonPrimitive.content)
        failWriteKey = null
        assertEquals("keep", parse(host.invoke(call, "cap.storage", "read", """{"key":"orig"}""")).getValue("value").jsonPrimitive.content)
    }

    @Test fun numericOverflowGuardHtmlSelectorsAndNullSnowCoverWorkCleanly() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // Numeric formatting guard prevents Long scaling overflow and preserves non-finite toString().
        assertEquals("1.0E16", parse(host.invoke(call, "core.i18n", "formatNumber", """{"value":1e16,"digits":2}""")).getValue("formatted").jsonPrimitive.content)
        assertEquals("1.0E15", parse(host.invoke(call, "core.i18n", "formatNumber", """{"value":1e15,"digits":8}""")).getValue("formatted").jsonPrimitive.content)
        assertEquals("-1.0E16", parse(host.invoke(call, "core.i18n", "formatNumber", """{"value":-1e16,"digits":2}""")).getValue("formatted").jsonPrimitive.content)
        assertEquals("Infinity", parse(host.invoke(call, "core.i18n", "formatNumber", """{"value":1e309,"digits":2}""")).getValue("formatted").jsonPrimitive.content)
        assertEquals("3.14", parse(host.invoke(call, "core.i18n", "formatNumber", """{"value":3.14159,"digits":2}""")).getValue("formatted").jsonPrimitive.content)

        // Pure tag selectors inside <head> (e.g. <base>) match consistently with tag#id selectors.
        val baseHtml = """<html><head><base id="b" href="https://xjtu.edu.cn/"></head><body><p>Body</p></body></html>"""
        for (selector in listOf("base", "base#b")) {
            val args = Json.encodeToString(
                JsonObject.serializer(),
                JsonObject(mapOf("html" to JsonPrimitive(baseHtml), "selector" to JsonPrimitive(selector))),
            )
            val elements = parse(host.invoke(call, "cap.html_parse", "query", args)).getValue("elements").jsonArray
            assertEquals(1, elements.size, "Expected 1 match for selector $selector")
            assertEquals("base", elements[0].jsonObject.getValue("tag").jsonPrimitive.content)
            assertEquals("b", elements[0].jsonObject.getValue("attrs").jsonObject.getValue("id").jsonPrimitive.content)
        }

        // Tag-independent #id, .class, and wildcard selectors search the full document including <head>.
        val fullHtml = """<html><head><meta id="meta-id" class="meta-cls" name="author" content="xjtu"><title class="doc-title">Demo</title></head><body><p class="lead">Hi</p></body></html>"""
        for ((selector, expectedTag) in listOf("#meta-id" to "meta", ".meta-cls" to "meta", ".doc-title" to "title", "*.lead" to "p")) {
            val args = Json.encodeToString(
                JsonObject.serializer(),
                JsonObject(mapOf("html" to JsonPrimitive(fullHtml), "selector" to JsonPrimitive(selector))),
            )
            val elements = parse(host.invoke(call, "cap.html_parse", "query", args)).getValue("elements").jsonArray
            assertEquals(1, elements.size, "Expected 1 match for selector $selector")
            assertEquals(expectedTag, elements[0].jsonObject.getValue("tag").jsonPrimitive.content)
        }

        // Absent snow depth stays JsonNull instead of coalescing to false.
        val weatherPrefs = keyValueStore("campus_weather")
        val previous = weatherPrefs.getString("snapshot")
        try {
            val nowSec = System.currentTimeMillis() / 1000L
            weatherPrefs.putString(
                "snapshot",
                """{"checkedAt":$nowSec,"snapshot":{"fetchedAt":$nowSec,"current":{"time":$nowSec,"code":0,"temperature":10.0},"hourly":[]}}""",
            )
            val res = parse(host.invoke(call, "cap.campus_weather", "get", "{}"))
            assertTrue(res.getValue("ok").jsonPrimitive.boolean)
            assertTrue(res.getValue("available").jsonPrimitive.boolean)
            assertEquals(JsonNull, res.getValue("weather").jsonObject.getValue("hasSnowCover"))
        } finally {
            if (previous == null) weatherPrefs.remove("snapshot") else weatherPrefs.putString("snapshot", previous)
        }
    }

    @Test fun retiredPluginHttpBlobBackHandlerAndIcsEmojiFoldingAreHandledSafely() = runTest {
        var onHttp: () -> Unit = {}
        val host = createHost(
            httpHandler = {
                onHttp()
                PluginHttpResponse(
                    status = 200,
                    headers = mapOf("Content-Type" to "application/octet-stream"),
                    bodyBytes = "late-data".encodeToByteArray(),
                )
            },
        )
        host.registerPlugin(allCapabilitiesGrant(versionCode = 1, generation = 1L))
        val gen1 = PluginCapabilityCall("plugin.test", versionCode = 1, generation = 1L)

        // Revoking/uninstalling during transport prevents responseToBlob from restoring cached data.
        onHttp = { host.revokePlugin("plugin.test", uninstall = true) }
        val revokedRes = parse(
            host.invoke(gen1, "cap.http", "request", """{"url":"https://api.example.com/file","responseToBlob":true,"fileName":"late.bin"}"""),
        )
        assertEquals("plugin_retired", revokedRes.getValue("error").jsonPrimitive.content)
        assertEquals(0L, host.blobCache.usedBytes("plugin.test"))

        // Replacing grant generation during bg_download also rejects blob caching.
        host.registerPlugin(allCapabilitiesGrant(versionCode = 1, generation = 1L))
        onHttp = { host.registerPlugin(allCapabilitiesGrant(versionCode = 2, generation = 2L)) }
        val staleGenRes = parse(
            host.invoke(gen1, "cap.bg_download", "download", """{"url":"https://api.example.com/big.bin","fileName":"big.bin"}"""),
        )
        assertEquals("plugin_retired", staleGenRes.getValue("error").jsonPrimitive.content)
        assertEquals(0L, host.blobCache.usedBytes("plugin.test"))

        // No back delegate wired -> handled must be false (not true).
        val gen2 = PluginCapabilityCall("plugin.test", versionCode = 2, generation = 2L)
        val backRes = parse(host.invoke(gen2, "cap.back_handler", "back", "{}"))
        assertTrue(backRes.getValue("ok").jsonPrimitive.boolean)
        assertFalse(backRes.getValue("handled").jsonPrimitive.boolean)
        val coreBackRes = parse(host.invoke(gen2, "core.ui", "back", "{}"))
        assertTrue(coreBackRes.getValue("ok").jsonPrimitive.boolean)
        assertFalse(coreBackRes.getValue("handled").jsonPrimitive.boolean)

        // ICS folding stays <= 75 UTF-8 bytes per line and never splits emoji surrogate pairs.
        val startMs = java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val endMs = java.time.Instant.parse("2026-01-01T01:00:00Z").toEpochMilli()
        for (prefixLen in listOf(63, 64)) {
            val title = "A".repeat(prefixLen) + "🎓".repeat(25)
            val icsArgs = Json.encodeToString(
                JsonObject.serializer(),
                JsonObject(
                    mapOf(
                        "title" to JsonPrimitive(title),
                        "startMs" to JsonPrimitive(startMs),
                        "endMs" to JsonPrimitive(endMs),
                    ),
                ),
            )
            val ics = parse(host.invoke(gen2, "cap.calendar_draft", "buildIcs", icsArgs)).getValue("ics").jsonPrimitive.content
            assertValidIcsFolding(ics, title)
        }
    }

    @Test fun calendarFoldingKeepsWholeUtf8CodePointsAtTheFirstAndContinuedLineLimits() {
        val exact = "SUMMARY:" + "A".repeat(63) + "🎓"
        val overflow = "SUMMARY:" + "A".repeat(64)
        assertEquals(exact, foldIcsLine(exact))
        assertEquals("$overflow\r\n 🎓", foldIcsLine(overflow + "🎓"))
        val middle = "课".repeat(23) + "A🎓"
        val folded = foldIcsLine(exact + middle + "👋")
        assertEquals("$exact\r\n $middle\r\n 👋", folded)
        assertEquals(listOf(75, 75, 5), folded.split("\r\n").map { it.encodeToByteArray().size })
        assertEquals(exact + middle + "👋", folded.encodeToByteArray().decodeToString().replace("\r\n ", ""))
    }

    @Test fun secureStorageQuotaCasSiteValidationAndDomainAllowlistBlockIps() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val secStores = mutableMapOf<String, MapPrefs>()
        var capturedSiteMethod = ""
        var capturedSiteHeaders = ""
        val host = createHost(
            kvStores = kvStores,
            secStores = secStores,
            siteRequestOverride = { _, _, method, _, headersJson, _ ->
                capturedSiteMethod = method
                capturedSiteHeaders = headersJson
                """{"ok":true,"status":200}"""
            },
        )
        host.registerPlugin(allCapabilitiesGrant(casSiteIds = setOf("ehall")))
        val call = PluginCapabilityCall("plugin.test", 1, 1L)

        // 1. Secure storage total byte quota (256 KiB): 4 * 60 KiB fits, 5th write exceeding 256 KiB fails cleanly.
        val chunk = "x".repeat(60 * 1024)
        for (i in 1..4) {
            val res = parse(host.invoke(call, "cap.secure_storage", "write", """{"key":"k$i","value":"$chunk"}"""))
            assertTrue(res.getValue("ok").jsonPrimitive.boolean)
        }
        val overflow = parse(host.invoke(call, "cap.secure_storage", "write", """{"key":"k5","value":"$chunk"}"""))
        assertEquals("quota_exceeded", overflow.getValue("error").jsonPrimitive.content)
        assertEquals(JsonNull, parse(host.invoke(call, "cap.secure_storage", "read", """{"key":"k5"}""")).getValue("value"))
        // Overwriting an existing key subtracts its previous size and succeeds.
        val overwrite = parse(host.invoke(call, "cap.secure_storage", "write", """{"key":"k1","value":"$chunk"}"""))
        assertTrue(overwrite.getValue("ok").jsonPrimitive.boolean)
        // Sidecar #written_at keys do not count toward quota.
        secStores.getValue("plugin_sec_plugin-test").data["k1#written_at"] = "999999"
        val overwrite2 = parse(host.invoke(call, "cap.secure_storage", "write", """{"key":"k2","value":"$chunk"}"""))
        assertTrue(overwrite2.getValue("ok").jsonPrimitive.boolean)

        // 2. cas_site validates HTTP method, bodyless methods, forbidden headers, and CRLF injection.
        val badMethod = parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"ehall","method":"TRACE","url":"https://ehall.xjtu.edu.cn/"}"""))
        assertEquals("bad_method", badMethod.getValue("error").jsonPrimitive.content)
        val bodyOnGet = parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"ehall","method":"GET","url":"https://ehall.xjtu.edu.cn/","body":"x"}"""))
        assertEquals("bad_request", bodyOnGet.getValue("error").jsonPrimitive.content)
        for (h in listOf("Cookie", "Authorization", "Host", "Origin", "Referer", "Content-Length", "Transfer-Encoding")) {
            val res = parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"ehall","url":"https://ehall.xjtu.edu.cn/","headers":{"$h":"v"}}"""))
            assertEquals("bad_headers", res.getValue("error").jsonPrimitive.content, "Expected cas_site to block $h")
        }
        val crlfHeader = parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"ehall","url":"https://ehall.xjtu.edu.cn/","headers":{"X-Custom":"a\r\nX-Evil: 1"}}"""))
        assertEquals("bad_headers", crlfHeader.getValue("error").jsonPrimitive.content)
        val nonObjHeaders = parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"ehall","url":"https://ehall.xjtu.edu.cn/","headers":["bad"]}"""))
        assertEquals("bad_headers", nonObjHeaders.getValue("error").jsonPrimitive.content)
        val validCas = parse(host.invoke(call, "cap.cas_site", "request", """{"siteId":"ehall","method":"post","url":"https://ehall.xjtu.edu.cn/api","headers":{"X-App":"1"},"body":"{}"}"""))
        assertTrue(validCas.getValue("ok").jsonPrimitive.boolean)
        assertEquals("POST", capturedSiteMethod)
        assertTrue("X-App" in capturedSiteHeaders)

        // 3. Domain allowlists reject raw IPv4, non-canonical numeric/hex/octal IPs, IPv6, and localhost.
        val blockedDomains = listOf(
            "127.0.0.1",
            "8.8.8.8",
            "10.0.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "127.0.0.0x1",
            "0177.0.0.1",
            "0x7f.0.0.1",
            "127.1",
            "2130706433",
            "[::1]",
            "::1",
            "*.127.0.0.1",
            "localhost",
            "foo.local",
            "foo.internal",
        )
        for (bad in blockedDomains) {
            assertNotNull(PluginHttpCapability.validateHttpDomains(setOf(bad)), "Should reject domain: $bad")
            assertFalse(PluginHttpCapability.isHostAllowed(bad, setOf(bad)), "isHostAllowed should reject: $bad")
        }
        assertNull(PluginHttpCapability.validateHttpDomains(setOf("api.example.com", "*.xjtu.edu.cn", "f1.de")))
        assertTrue(PluginHttpCapability.isHostAllowed("sub.xjtu.edu.cn", setOf("*.xjtu.edu.cn")))
        assertTrue(PluginHttpCapability.isHostAllowed("f1.de", setOf("f1.de")))
    }

    @Test fun shareWithPluginReceivesPluginIdAndFallsBackToLegacyShare() = runTest {
        val pluginAwareCalls = mutableListOf<List<String?>>()
        val legacyCalls = mutableListOf<List<String?>>()
        val blobCache = PluginBlobCache(maxBytesPerPlugin = 1024L * 1024L)
        val blob = blobCache.put("plugin.share", "payload".encodeToByteArray(), "text/plain", "note.txt")

        // When shareWithPlugin is set, it receives pluginId and takes precedence over share.
        val pluginAwareHost = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                share = { title, text, blobId ->
                    legacyCalls += listOf(title, text, blobId)
                    false
                },
                shareWithPlugin = { pluginId, title, text, blobId ->
                    pluginAwareCalls += listOf(pluginId, title, text, blobId)
                    true
                },
            ),
            blobCache,
        )
        pluginAwareHost.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.share"))
        val call = PluginCapabilityCall("plugin.share", versionCode = 1, generation = 1L, inUserGesture = true)
        val awareRes = parse(
            pluginAwareHost.invoke(
                call,
                "cap.share",
                "share",
                """{"title":"T","text":"Body","blobId":"${blob.blobId}"}""",
            ),
        )
        assertTrue(awareRes.getValue("ok").jsonPrimitive.boolean)
        assertTrue(awareRes.getValue("shared").jsonPrimitive.boolean)
        assertEquals(listOf<List<String?>>(listOf("plugin.share", "T", "Body", blob.blobId)), pluginAwareCalls)
        assertTrue(legacyCalls.isEmpty())

        // When shareWithPlugin is unset, handleShare falls back cleanly to share.
        val fallbackHost = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                share = { title, text, blobId ->
                    legacyCalls += listOf(title, text, blobId)
                    true
                },
            ),
            blobCache,
        )
        fallbackHost.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.share"))
        val fallbackRes = parse(
            fallbackHost.invoke(
                call,
                "cap.share",
                "share",
                """{"title":"Legacy","text":"Fallback","blobId":"${blob.blobId}"}""",
            ),
        )
        assertTrue(fallbackRes.getValue("ok").jsonPrimitive.boolean)
        assertTrue(fallbackRes.getValue("shared").jsonPrimitive.boolean)
        assertEquals(listOf<List<String?>>(listOf("Legacy", "Fallback", blob.blobId)), legacyCalls)

        // When both delegates are unset, cap.share reports capability_unsupported.
        val unsupportedHost = PluginSharedCapabilityHost(
            PluginPlatformDelegates(platform = PluginPlatform.ANDROID, hostVersion = 100),
            blobCache,
        )
        unsupportedHost.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.share"))
        val unsupportedRes = parse(unsupportedHost.invoke(call, "cap.share", "share", """{"text":"x"}"""))
        assertEquals("capability_unsupported", unsupportedRes.getValue("error").jsonPrimitive.content)
    }

    @Test fun markdownHandlesFiveThousandAsterisksWithoutStackOverflow() = runTest {
        val host = createHost()
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", versionCode = 1, generation = 1L)
        val payload = "*".repeat(5_000)

        val plainRes = parse(host.invoke(call, "cap.markdown", "plaintext", """{"markdown":"$payload"}"""))
        assertTrue(plainRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("", plainRes.getValue("text").jsonPrimitive.content)

        val analyzeRes = parse(host.invoke(call, "cap.markdown", "analyze", """{"markdown":"$payload"}"""))
        assertTrue(analyzeRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("", analyzeRes.getValue("text").jsonPrimitive.content)

        val mixedRes = parse(
            host.invoke(
                call,
                "cap.markdown",
                "plaintext",
                """{"markdown":"---\n* * *\n___\n--\n--x--\nkeep"}""",
            ),
        )
        assertTrue(mixedRes.getValue("ok").jsonPrimitive.boolean)
        val lines = mixedRes.getValue("text").jsonPrimitive.content.split('\n')
        assertEquals(listOf("--", "--x--", "keep"), lines)
    }

    @Test fun schoolToolKeepsNameAsArgumentForDirectMethodsAndUsesExplicitToolForWrappers() = runTest {
        val recorded = mutableListOf<Pair<String, String>>()
        val host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                schoolTool = { _, tool, argsJson ->
                    recorded += tool to argsJson
                    """{"ok":true,"tool":"$tool","args":$argsJson}"""
                },
            ),
        )
        val granularCap = PluginCapabilityMatrix.GRANULAR_SCHOOL_TOOL_CAPABILITIES.entries
            .first { "find_faculty" in it.value }
            .key
        host.registerPlugin(
            allCapabilitiesGrant().copy(
                requiredCapabilities = setOf("cap.school_tool", granularCap),
                grantedCapabilities = setOf("cap.school_tool", granularCap),
            ),
        )
        val call = PluginCapabilityCall("plugin.test", versionCode = 1, generation = 1L)

        // Direct method on cap.school_tool keeps `name` as a tool argument.
        val directRes = parse(host.invoke(call, "cap.school_tool", "find_faculty", """{"name":"张三"}"""))
        assertTrue(directRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("find_faculty", recorded.last().first)
        assertEquals("张三", parse(recorded.last().second).getValue("name").jsonPrimitive.content)

        // Direct method on granular school tool capability also keeps `name` as an argument.
        val granularRes = parse(host.invoke(call, granularCap, "find_faculty", """{"name":"李四"}"""))
        assertTrue(granularRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("find_faculty", recorded.last().first)
        assertEquals("李四", parse(recorded.last().second).getValue("name").jsonPrimitive.content)

        // Generic wrapper uses `name` as tool selector when `tool` is absent.
        val wrapperRes = parse(host.invoke(call, "cap.school_tool", "call", """{"name":"find_faculty","args":{"name":"王五"}}"""))
        assertTrue(wrapperRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("find_faculty", recorded.last().first)
        assertEquals("王五", parse(recorded.last().second).getValue("name").jsonPrimitive.content)

        // Explicit `tool` always stays authoritative over `name`.
        val explicitRes = parse(host.invoke(call, "cap.school_tool", "call", """{"tool":"find_faculty","name":"not_a_tool"}"""))
        assertTrue(explicitRes.getValue("ok").jsonPrimitive.boolean)
        assertEquals("find_faculty", recorded.last().first)
    }

    @Test fun uninstallRunsAllCleanupsIndependentlyAndReportsIncompleteCleanup() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val secStores = mutableMapOf<String, MapPrefs>()
        var failStorageFactory = false
        val blobCache = PluginBlobCache()
        val host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                secureStoreFactory = { name -> secStores.getOrPut(name) { MapPrefs() } },
                keyValueFactory = { name ->
                    if (failStorageFactory && name.startsWith(PluginStorageQuotaStore.STORE_PREFIX)) {
                        error("storage_unavailable")
                    }
                    kvStores.getOrPut(name) { MapPrefs() }
                },
            ),
            blobCache,
        )
        host.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.cleanup"))
        val call = PluginCapabilityCall("plugin.cleanup", versionCode = 1, generation = 1L)

        // Write secure storage, blob cache, and widget slot without opening cap.storage.
        assertTrue(parse(host.invoke(call, "cap.secure_storage", "write", """{"key":"tok","value":"secret"}""")).getValue("ok").jsonPrimitive.boolean)
        val b64 = Base64.getEncoder().encodeToString("blob-data".encodeToByteArray())
        assertTrue(parse(host.invoke(call, "cap.blob_cache", "put", """{"dataBase64":"$b64","mimeType":"text/plain","name":"a.txt"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call, "cap.widget_slot", "set", """{"title":"Next","value":"CS101"}""")).getValue("ok").jsonPrimitive.boolean)

        // Even when storage store construction throws, secure/blob/widget cleanup still runs and failure propagates.
        failStorageFactory = true
        val err = kotlin.test.assertFailsWith<IllegalStateException> {
            host.revokePlugin("plugin.cleanup", uninstall = true)
        }
        assertTrue(err.message.orEmpty().contains("plugin.cleanup"))
        assertTrue(secStores.getValue("plugin_sec_plugin-cleanup").data.isEmpty())
        assertEquals(0L, blobCache.usedBytes("plugin.cleanup"))
        assertTrue(kvStores.getValue(widgetStoreNameFor("plugin.cleanup")).data.isEmpty())
    }

    @Test fun staleWritesAfterRevokeOrReregisterAreRejectedUnderHostLock() = runTest {
        val kvStores = java.util.concurrent.ConcurrentHashMap<String, MapPrefs>()
        val secStores = java.util.concurrent.ConcurrentHashMap<String, MapPrefs>()
        val host = createHost(kvStores = kvStores, secStores = secStores)
        host.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.race", generation = 1L))
        val staleCall = PluginCapabilityCall("plugin.race", versionCode = 1, generation = 1L)

        // Revoke + uninstall, then re-register with generation 2.
        host.revokePlugin("plugin.race", uninstall = true)
        val kvKeysAfterUninstall = kvStores.keys.toSet()
        val secKeysAfterUninstall = secStores.keys.toSet()
        host.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.race", generation = 2L))

        val b64 = Base64.getEncoder().encodeToString("stale".encodeToByteArray())
        assertEquals("session_expired", parse(host.invoke(staleCall, "cap.storage", "write", """{"key":"k","value":"v"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("session_expired", parse(host.invoke(staleCall, "cap.secure_storage", "write", """{"key":"s","value":"v"}""")).getValue("error").jsonPrimitive.content)
        assertEquals("session_expired", parse(host.invoke(staleCall, "cap.blob_cache", "put", """{"dataBase64":"$b64","mimeType":"text/plain","name":"s.txt"}""")).getValue("error").jsonPrimitive.content)
        assertEquals(kvKeysAfterUninstall, kvStores.keys.toSet())
        assertEquals(secKeysAfterUninstall, secStores.keys.toSet())
        assertTrue(kvStores.values.all { it.data.isEmpty() })
        assertTrue(secStores.values.all { it.data.isEmpty() })
        assertEquals(0L, host.blobCache.usedBytes("plugin.race"))

        // Concurrent write + revoke stress: after revokePlugin finishes, no stale generation-1 data may exist.
        val zip = buildZipBase64(mapOf("entry" to "stale".encodeToByteArray()))
        val extract = """{"dataBase64":"$zip","path":"entry","asBlob":true}"""
        repeat(50) { i ->
            val pluginId = "plugin.stress$i"
            host.registerPlugin(allCapabilitiesGrant(pluginId = pluginId, generation = 1L))
            val c = PluginCapabilityCall(pluginId, versionCode = 1, generation = 1L)
            val start = java.util.concurrent.CountDownLatch(1)
            val t1 = Thread {
                start.await()
                kotlinx.coroutines.runBlocking {
                    if (i % 2 == 0) host.invoke(c, "cap.archive_read", "read", extract)
                    host.invoke(c, "cap.storage", "write", """{"key":"k","value":"v"}""")
                    host.invoke(c, "cap.secure_storage", "write", """{"key":"s","value":"v"}""")
                    host.invoke(c, "cap.blob_cache", "put", """{"dataBase64":"$b64","mimeType":"text/plain","name":"b.txt"}""")
                }
            }
            val t2 = Thread {
                start.await()
                host.revokePlugin(pluginId, uninstall = true)
            }
            t1.start()
            t2.start()
            start.countDown()
            t1.join()
            t2.join()
            val kvStore = PluginStorageQuotaStore(pluginId, storeFactory = { name -> kvStores.getOrPut(name) { MapPrefs() } })
            assertTrue(kvStore.keys().isEmpty(), "Stale storage persisted for $pluginId")
            assertTrue(secStores[PluginSharedCapabilityHost.secureStoreNameFor(pluginId)]?.data.isNullOrEmpty(), "Stale secure storage persisted for $pluginId")
            assertEquals(0L, host.blobCache.usedBytes(pluginId), "Stale blob persisted for $pluginId")
        }
    }

    @Test fun widgetSetAndClearRecheckTheGrantAfterOpeningTheStore() = runTest {
        val widget = MapPrefs()
        lateinit var host: PluginSharedCapabilityHost
        var replaceOnOpen = false
        var generation = 1L
        host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                keyValueFactory = {
                    if (replaceOnOpen) {
                        replaceOnOpen = false
                        host.registerPlugin(allCapabilitiesGrant(generation = ++generation))
                    }
                    widget
                },
            ),
        )
        host.registerPlugin(allCapabilitiesGrant())
        fun call() = PluginCapabilityCall("plugin.test", 1, generation)
        val initial = """{"title":"Current","value":"saved"}"""
        assertTrue(parse(host.invoke(call(), "cap.widget_slot", "set", initial)).getValue("ok").jsonPrimitive.boolean)
        for (method in listOf("set", "clear")) {
            replaceOnOpen = true
            val stale = host.invoke(call(), "cap.widget_slot", method, """{"title":"Retired","value":"x"}""")
            assertEquals("session_expired", parse(stale).getValue("error").jsonPrimitive.content)
            val current = parse(host.invoke(call(), "cap.widget_slot", "get", "{}")).getValue("widget").jsonObject
            assertEquals("saved", current.getValue("value").jsonPrimitive.content)
        }
    }

    @Test fun reentrantRevocationCannotLeaveScreenFocusOrReminderStateBehind() = runTest {
        lateinit var host: PluginSharedCapabilityHost
        val applied = mutableSetOf<String>()
        fun change(id: String, key: String, active: Boolean): Boolean {
            if (active) {
                host.revokePlugin(id)
                applied += key
            } else {
                applied -= key
            }
            return true
        }
        host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                screenUx = object : PluginScreenUxDelegate {
                    override fun update(
                        pluginId: String, sessionId: String, keepScreenOn: Boolean?,
                        brightness: Float?, sensitiveContent: Boolean?,
                    ): String {
                        change(pluginId, "screen", true)
                        return """{"ok":true}"""
                    }
                    override fun releaseSession(pluginId: String, sessionId: String) = Unit
                    override fun releasePlugin(pluginId: String) { change(pluginId, "screen", false) }
                },
                focusQuietSet = { id, until -> change(id, "focus", until != null) },
                reminderSync = { id, _, _, dismiss -> change(id, "reminder", !dismiss) },
            ),
        )
        val calls = listOf(
            Triple("cap.screen_ux", "update", """{"keepScreenOn":true}"""),
            Triple("cap.focus_quiet", "set", """{"untilMs":12345}"""),
            Triple("cap.reminder", "sync", """{"dismiss":false}"""),
        )
        for ((cap, method, args) in calls) {
            host.registerPlugin(allCapabilitiesGrant())
            val call = PluginCapabilityCall("plugin.test", 1, 1L, "screen", inUserGesture = true)
            val result = parse(host.invoke(call, cap, method, args))
            assertEquals("session_expired", result.getValue("error").jsonPrimitive.content, cap)
            assertTrue(applied.isEmpty(), "Retired delegate restored $applied")
        }
    }

    @Test fun newerFocusSettingCanRetryAfterRetiredCallbackFinishes() = runTest {
        val entered = java.util.concurrent.CountDownLatch(1)
        val unblock = java.util.concurrent.CountDownLatch(1)
        val updates = java.util.concurrent.CopyOnWriteArrayList<Long?>()
        val host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                focusQuietSet = { _, until ->
                    if (until == 1L) {
                        entered.countDown()
                        check(unblock.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    }
                    updates += until
                    true
                },
            ),
        )
        host.registerPlugin(allCapabilitiesGrant())
        suspend fun set(generation: Long) = parse(
            host.invoke(
                PluginCapabilityCall("plugin.test", 1, generation, inUserGesture = true),
                "cap.focus_quiet", "set", """{"untilMs":$generation}""",
            ),
        )
        val old = java.util.concurrent.CompletableFuture.supplyAsync { kotlinx.coroutines.runBlocking { set(1L) } }
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            host.revokePlugin("plugin.test")
            host.registerPlugin(allCapabilitiesGrant(generation = 2L))
            assertEquals("capability_busy", set(2L).getValue("error").jsonPrimitive.content)
        } finally {
            unblock.countDown()
        }
        val retired = old.get(5, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals("session_expired", retired.getValue("error").jsonPrimitive.content)
        assertTrue(set(2L).getValue("updated").jsonPrimitive.boolean)
        assertEquals(listOf(1L, null, 2L), updates.toList())
    }

    @Test fun ownedBlobAboveHttpLimitIsStillReadableForExportAndArchiveValidation() = runTest {
        var exportedBytes = 0
        val host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                fileExport = { _, _, bytes ->
                    exportedBytes = bytes.size
                    true
                },
            ),
        )
        host.registerPlugin(allCapabilitiesGrant())
        val call = PluginCapabilityCall("plugin.test", 1, 1L, inUserGesture = true)
        val size = PluginHttpCapability.MAX_BLOB_RESPONSE_BYTES + 1
        val blob = host.blobCache.put(call.pluginId, ByteArray(size))
        val args = """{"name":"large.bin","blobId":"${blob.blobId}"}"""
        assertTrue(parse(host.invoke(call, "cap.file_export", "export", args)).getValue("exported").jsonPrimitive.boolean)
        assertEquals(size, exportedBytes)
        val invalid = parse(host.invoke(call, "cap.archive_read", "list", args))
        assertEquals("archive_invalid", invalid.getValue("error").jsonPrimitive.content)
    }

    @Test fun uninstallDoesNotWipeDataWrittenByNewerRegistrationDuringDelegates() = runTest {
        val kvStores = java.util.concurrent.ConcurrentHashMap<String, MapPrefs>()
        val secStores = java.util.concurrent.ConcurrentHashMap<String, MapPrefs>()
        val blobCache = PluginBlobCache()
        lateinit var host: PluginSharedCapabilityHost
        var registeredGen2 = false
        var sawOldStorageInGen2 = true
        var sawOldSecureInGen2 = true
        var sawOldBlobInGen2 = true
        val b64Gen1 = Base64.getEncoder().encodeToString("gen1".encodeToByteArray())
        val b64Gen2 = Base64.getEncoder().encodeToString("gen2".encodeToByteArray())

        host = PluginSharedCapabilityHost(
            PluginPlatformDelegates(
                platform = PluginPlatform.ANDROID,
                hostVersion = 100,
                screenUx = object : PluginScreenUxDelegate {
                    override fun update(pluginId: String, sessionId: String, keepScreenOn: Boolean?, brightness: Float?, sensitiveContent: Boolean?): String = """{"ok":true}"""
                    override fun releaseSession(pluginId: String, sessionId: String) = Unit
                    override fun releasePlugin(pluginId: String) {
                        if (!registeredGen2 && pluginId == "plugin.reinstall") {
                            registeredGen2 = true
                            host.registerPlugin(allCapabilitiesGrant(pluginId = pluginId, generation = 2L))
                            val call2 = PluginCapabilityCall(pluginId, versionCode = 1, generation = 2L)
                            kotlinx.coroutines.runBlocking {
                                sawOldStorageInGen2 = parse(host.invoke(call2, "cap.storage", "read", """{"key":"k1"}""")).getValue("value") != JsonNull
                                sawOldSecureInGen2 = parse(host.invoke(call2, "cap.secure_storage", "read", """{"key":"s1"}""")).getValue("value") != JsonNull
                                sawOldBlobInGen2 = host.blobCache.usedBytes(pluginId) != 0L
                                assertTrue(parse(host.invoke(call2, "cap.storage", "write", """{"key":"k2","value":"v2"}""")).getValue("ok").jsonPrimitive.boolean)
                                assertTrue(parse(host.invoke(call2, "cap.secure_storage", "write", """{"key":"s2","value":"sec2"}""")).getValue("ok").jsonPrimitive.boolean)
                                assertTrue(parse(host.invoke(call2, "cap.blob_cache", "put", """{"dataBase64":"$b64Gen2","mimeType":"text/plain","name":"g2.txt"}""")).getValue("ok").jsonPrimitive.boolean)
                            }
                        }
                    }
                },
                secureStoreFactory = { name -> secStores.getOrPut(name) { MapPrefs() } },
                keyValueFactory = { name -> kvStores.getOrPut(name) { MapPrefs() } },
            ),
            blobCache,
        )

        host.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.reinstall", generation = 1L))
        val call1 = PluginCapabilityCall("plugin.reinstall", versionCode = 1, generation = 1L)
        assertTrue(parse(host.invoke(call1, "cap.storage", "write", """{"key":"k1","value":"v1"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call1, "cap.secure_storage", "write", """{"key":"s1","value":"sec1"}""")).getValue("ok").jsonPrimitive.boolean)
        assertTrue(parse(host.invoke(call1, "cap.blob_cache", "put", """{"dataBase64":"$b64Gen1","mimeType":"text/plain","name":"g1.txt"}""")).getValue("ok").jsonPrimitive.boolean)

        host.revokePlugin("plugin.reinstall", uninstall = true)

        assertTrue(registeredGen2)
        assertFalse(sawOldStorageInGen2)
        assertFalse(sawOldSecureInGen2)
        assertFalse(sawOldBlobInGen2)
        val call2 = PluginCapabilityCall("plugin.reinstall", versionCode = 1, generation = 2L)
        assertEquals("v2", parse(host.invoke(call2, "cap.storage", "read", """{"key":"k2"}""")).getValue("value").jsonPrimitive.content)
        assertEquals("sec2", parse(host.invoke(call2, "cap.secure_storage", "read", """{"key":"s2"}""")).getValue("value").jsonPrimitive.content)
        assertEquals(4L, host.blobCache.usedBytes("plugin.reinstall"))
    }

    @Test
    fun horizontalRuleMarkdownHandlesVeryLongLineWithoutStackOverflow() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val host = PluginSharedCapabilityHost(
            delegates = createMinimalDelegates(PluginPlatform.IOS, kvStores, null),
            blobCache = PluginBlobCache(),
        )
        host.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.md"))
        val call = PluginCapabilityCall(pluginId = "plugin.md", versionCode = 1, generation = 1L)
        val dashes = "-".repeat(100_000)
        val args = JsonObject(mapOf("markdown" to JsonPrimitive("top\n$dashes\nbottom"))).toString()
        val res = parse(host.invoke(call, "cap.markdown", "plainText", args))
        assertTrue(res.getValue("ok").jsonPrimitive.boolean)
        assertEquals("top\nbottom", res.getValue("text").jsonPrimitive.content)
    }

    @Test
    fun supportedCapabilitiesOverrideExcludesUnimplementedCapabilities() = runTest {
        val kvStores = mutableMapOf<String, MapPrefs>()
        val allowed = PluginCapabilityMatrix.supportedIdsFor(PluginPlatform.IOS, 100) - "cap.dialog_sheet"
        val host = PluginSharedCapabilityHost(
            delegates = createMinimalDelegates(PluginPlatform.IOS, kvStores, null).copy(
                supportedCapabilitiesOverride = allowed,
            ),
            blobCache = PluginBlobCache(),
        )
        host.registerPlugin(allCapabilitiesGrant(pluginId = "plugin.override"))
        assertFalse(host.hasCapability("plugin.override", "cap.dialog_sheet"))
        val call = PluginCapabilityCall(pluginId = "plugin.override", versionCode = 1, generation = 1L)
        val res = parse(host.invoke(call, "cap.dialog_sheet", "alert", """{"title":"t"}"""))
        assertEquals("capability_unsupported", res.getValue("error").jsonPrimitive.content)
    }

    private fun assertValidIcsFolding(ics: String, expectedTitle: String) {
        val lines = ics.split("\r\n").filter { it.isNotEmpty() }
        for (line in lines) {
            assertTrue(line.encodeToByteArray().size <= 75, "ICS line exceeded 75 UTF-8 bytes: ${line.encodeToByteArray().size}")
            assertFalse(hasUnpairedSurrogate(line), "ICS line contains a split surrogate pair")
        }
        assertTrue(ics.replace("\r\n ", "").contains("SUMMARY:$expectedTitle\r\n"))
    }

    private fun hasUnpairedSurrogate(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return true
                i += 2
            } else if (ch.isLowSurrogate()) {
                return true
            } else {
                i++
            }
        }
        return false
    }
}
