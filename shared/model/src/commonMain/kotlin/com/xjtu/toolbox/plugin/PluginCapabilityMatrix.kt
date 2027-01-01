package com.xjtu.toolbox.plugin

/** Target host platforms supported by the plugin capability matrix (#1431). */
enum class PluginPlatform {
    ANDROID,
    HARMONYOS,
    IOS,
    DESKTOP,
    WEB,
}

/** Support level of a capability on a given platform. */
enum class CapabilitySupport {
    SUPPORTED,
    DEGRADED,
    UNSUPPORTED,
}

/** Authorization policy required before a plugin can invoke a capability. */
enum class CapabilityAuthPolicy {
    IMPLICIT_CORE,
    DECLARED,
    USER_CONSENT,
    USER_GESTURE,
    RESERVED,
}

/** Per-platform capability availability metadata. */
data class PlatformCapabilitySupport(
    val status: CapabilitySupport,
    val minHostVersion: Int = 0,
    val minOsVersion: String = "",
    val fallback: String = "",
)

/** Specification entry describing one capability in [PluginCapabilityMatrix]. */
data class PluginCapabilitySpec(
    val id: String,
    val group: String,
    val auth: CapabilityAuthPolicy,
    val sensitive: Boolean,
    val platforms: Map<PluginPlatform, PlatformCapabilitySupport>,
    val notes: String = "",
)

/**
 * Canonical cross-platform plugin capability registry (#1431).
 *
 * Defines all 88 canonical shared-layer capabilities across 14 groups, alias mappings, the
 * reserved `cap.screen_guard` placeholder, the 12 host-reserved denylist entries, the 29
 * read-only school tools, the 21 granular school-tool capability mappings, and the safe
 * openable route IDs.
 */
object PluginCapabilityMatrix {
    const val CAP_SCREEN_GUARD = "cap.screen_guard"

    /** Compatibility aliases resolved before permission and matrix checks. */
    val CAPABILITY_ALIASES: Map<String, String> = mapOf(
        "cap.back_handler" to "core.ui",
    )

    /** Resolves an alias ID to its canonical capability ID. */
    fun canonicalId(id: String): String = CAPABILITY_ALIASES[id] ?: id

    /** Capabilities permanently reserved to the host and denied to all plugins (12 items). */
    val HOST_RESERVED_CAPABILITIES: Set<String> = setOf(
        "host.credentials",
        "host.full_session",
        "host.payment_code",
        "host.device_id",
        "host.biometrics",
        "host.full_calendar",
        "host.camera_stream",
        "host.bg_location",
        "host.ble",
        "host.page_snapshot",
        "host.app_update",
        "host.academic_mutation",
    )

    /**
     * Exact read-only school tool allowlist (29 tools).
     * Write/settings/schedule-mutation tools are deliberately excluded.
     */
    val READ_ONLY_SCHOOL_TOOLS: Set<String> = setOf(
        "get_calendar",
        "get_schedule",
        "get_exam_schedule",
        "search_school_courses",
        "get_empty_rooms",
        "get_attendance",
        "get_grades",
        "get_degree_progress",
        "get_card_info",
        "get_notifications",
        "search_yellow_page",
        "advisor_contact",
        "find_faculty",
        "get_library",
        "list_zyxf",
        "read_zyxf_file",
        "get_textbooks",
        "get_coupons",
        "get_lms",
        "get_lms_activity",
        "get_fitness_score",
        "get_campus_bus",
        "get_venue_slots",
        "campus_map",
        "get_campus_weather",
        "get_todos",
        "app_guide",
        "search_campus_guide",
        "calculate",
    )

    /**
     * Mapping from each granular read-only school-tool capability (21 items) to the strict
     * subset of [READ_ONLY_SCHOOL_TOOLS] it authorizes.
     */
    val GRANULAR_SCHOOL_TOOL_CAPABILITIES: Map<String, Set<String>> = mapOf(
        "cap.academic_calendar" to setOf("get_calendar"),
        "cap.academic_schedule" to setOf("get_schedule"),
        "cap.academic_exams" to setOf("get_exam_schedule"),
        "cap.academic_courses" to setOf("search_school_courses"),
        "cap.academic_grades" to setOf("get_grades"),
        "cap.academic_degree" to setOf("get_degree_progress"),
        "cap.academic_attendance" to setOf("get_attendance"),
        "cap.lms_read" to setOf("get_lms", "get_lms_activity"),
        "cap.zyxf_read" to setOf("list_zyxf", "read_zyxf_file"),
        "cap.textbook_catalog" to setOf("get_textbooks"),
        "cap.campus_card" to setOf("get_card_info"),
        "cap.campus_library" to setOf("get_library"),
        "cap.campus_empty_room" to setOf("get_empty_rooms"),
        "cap.campus_venue" to setOf("get_venue_slots"),
        "cap.campus_bus" to setOf("get_campus_bus"),
        "cap.campus_map" to setOf("campus_map"),
        "cap.campus_weather" to setOf("get_campus_weather"),
        "cap.campus_notices" to setOf("get_notifications"),
        "cap.campus_directory" to setOf("search_yellow_page", "find_faculty", "advisor_contact"),
        "cap.campus_sports" to setOf("get_fitness_score"),
        "cap.campus_coupons" to setOf("get_coupons"),
    )

    /**
     * Safe content route base IDs verified against `AppRoute.kt` for `cap.nav_page`.
     * Explicitly excludes `payment_code`, `accounts`, `settings`, `plugins`, `plugin-detail`,
     * `plugin-web`, `plugin-tools`, `plugin`, `browser`, `qr_scan`, and `main`.
     */
    val SAFE_OPENABLE_ROUTE_IDS: Set<String> = setOf(
        "schedule",
        "agent",
        "zyxf",
        "empty_room",
        "notification",
        "new_attendance",
        "judge",
        "ss_activity",
        "term_report",
        "jwapp_score",
        "library",
        "campus_card",
        "coupon",
        "transcript",
        "certificates",
        "student_info",
        "venue",
        "download_manager",
        "lms",
        "jiaocai",
        "jiaocai1",
        "jiaocai1_reader",
        "school_course",
        "school_calendar",
        "yellow_page",
        "degree_progress",
        "campus_map",
        "campus_bus",
        "fitness",
        "iclassface",
        "tips",
        "inbox",
        "community",
        "feedback",
        "faculty",
        "webvpn_converter",
        "official_services",
        "school_links",
        "notice_detail",
        "schedule_match",
        "games",
        "game_2048",
        "game_merge",
        "game_blocks",
        "game_hop",
        "game_gomoku",
        "game_go",
        "game_xiangqi",
    )

    private fun supported(minHostVersion: Int = 0, minOsVersion: String = "") =
        PlatformCapabilitySupport(CapabilitySupport.SUPPORTED, minHostVersion, minOsVersion)

    private fun degraded(fallback: String, minHostVersion: Int = 0, minOsVersion: String = "") =
        PlatformCapabilitySupport(CapabilitySupport.DEGRADED, minHostVersion, minOsVersion, fallback)

    private fun unsupported(fallback: String = "") =
        PlatformCapabilitySupport(CapabilitySupport.UNSUPPORTED, fallback = fallback)

    private fun allPlatforms(support: PlatformCapabilitySupport): Map<PluginPlatform, PlatformCapabilitySupport> =
        PluginPlatform.entries.associateWith { support }

    private fun matrix(
        android: PlatformCapabilitySupport = supported(),
        harmonyos: PlatformCapabilitySupport = supported(),
        ios: PlatformCapabilitySupport = supported(),
        desktop: PlatformCapabilitySupport = supported(),
        web: PlatformCapabilitySupport = supported(),
    ): Map<PluginPlatform, PlatformCapabilitySupport> = mapOf(
        PluginPlatform.ANDROID to android,
        PluginPlatform.HARMONYOS to harmonyos,
        PluginPlatform.IOS to ios,
        PluginPlatform.DESKTOP to desktop,
        PluginPlatform.WEB to web,
    )

    /** Reserved placeholder (not part of the 88 canonical capabilities). */
    val SCREEN_GUARD_SPEC: PluginCapabilitySpec = PluginCapabilitySpec(
        id = CAP_SCREEN_GUARD,
        group = "ui",
        auth = CapabilityAuthPolicy.RESERVED,
        sensitive = false,
        platforms = allPlatforms(unsupported("Reserved for a future version; degrade gracefully when absent")),
        notes = "Reserved screenshot/recording guard capability; unsupported across all platforms in v1",
    )

    /** All 88 canonical shared-layer capability specifications across 14 groups. */
    val specs: List<PluginCapabilitySpec> = listOf(
        // Group 1 — Core & Host (6)
        PluginCapabilitySpec(
            id = "core.ui",
            group = "core",
            auth = CapabilityAuthPolicy.IMPLICIT_CORE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Theme tokens and back navigation (alias: cap.back_handler)",
        ),
        PluginCapabilitySpec(
            id = "core.meta",
            group = "core",
            auth = CapabilityAuthPolicy.IMPLICIT_CORE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Plugin identity, version, platform, and active capability snapshot",
        ),
        PluginCapabilitySpec(
            id = "core.pkg_file",
            group = "core",
            auth = CapabilityAuthPolicy.IMPLICIT_CORE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Read-only access to signed package files",
        ),
        PluginCapabilitySpec(
            id = "core.i18n",
            group = "core",
            auth = CapabilityAuthPolicy.IMPLICIT_CORE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Active locale code, byte-size formatting, and cross-platform number formatting",
        ),
        PluginCapabilitySpec(
            id = "core.campus_time",
            group = "core",
            auth = CapabilityAuthPolicy.IMPLICIT_CORE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Beijing campus time, XJTU class period schedule, solar terms, and academic term code",
        ),
        PluginCapabilitySpec(
            id = "core.theme_skin",
            group = "core",
            auth = CapabilityAuthPolicy.IMPLICIT_CORE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Extended theme and skin surface/accent tokens for plugin UI consistency",
        ),
        // Group 2 — Navigation & Shared Content Pages (6)
        PluginCapabilitySpec(
            id = "cap.nav_page",
            group = "navigation",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "List and open safe host content routes in SAFE_OPENABLE_ROUTE_IDS",
        ),
        PluginCapabilitySpec(
            id = "cap.nav_plugin",
            group = "navigation",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Navigate to an installed plugin page after user gesture",
        ),
        PluginCapabilitySpec(
            id = "cap.campus_browser",
            group = "navigation",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = true,
            platforms = matrix(
                web = unsupported("In-app campus browser unavailable in browser sandbox"),
            ),
            notes = "Open an allowlisted *.xjtu.edu.cn or declared HTTPS URL in the host campus browser",
        ),
        PluginCapabilitySpec(
            id = "cap.webvpn_url",
            group = "navigation",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Bidirectional XJTU WebVPN URL encode and decode via shared AES-128-CFB codec",
        ),
        PluginCapabilitySpec(
            id = "cap.bundled_guide",
            group = "navigation",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Read and search bundled campus guide markdown and built-in app tips",
        ),
        PluginCapabilitySpec(
            id = "cap.home_shortcut",
            group = "navigation",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = matrix(
                desktop = degraded("In-app home pin only; OS launcher shortcut unavailable"),
                web = degraded("Browser shortcut pinning depends on PWA support"),
            ),
            notes = "Inspect or pin a safe content/plugin shortcut on the home surface",
        ),
        // Group 3 — Window, Feedback & Dialogs (4)
        PluginCapabilitySpec(
            id = "cap.feedback",
            group = "ui",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(web = degraded("Haptics unavailable on web; toast and log remain available")),
            notes = "Toast, failure banner, debug log, and best-effort haptics",
        ),
        PluginCapabilitySpec(
            id = "cap.haptic",
            group = "ui",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = matrix(
                desktop = unsupported("Haptics unavailable on desktop"),
                web = degraded("Best-effort vibration API only"),
            ),
            notes = "Trigger short haptic feedback styles on supported devices after user gesture",
        ),
        PluginCapabilitySpec(
            id = "cap.screen_ux",
            group = "ui",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(
                desktop = degraded("No-op when OS brightness or wake-lock API is unavailable"),
                web = degraded("Best-effort Screen Wake Lock only; brightness/sensitive flags ignored"),
            ),
            notes = "Scoped foreground screen wake-lock, brightness, and sensitive-content flag leases",
        ),
        PluginCapabilitySpec(
            id = "cap.dialog_sheet",
            group = "ui",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Present a host-styled confirmation alert or action sheet after user gesture",
        ),
        // Group 4 — Storage, Blob Cache & Backup (4)
        PluginCapabilitySpec(
            id = "cap.storage",
            group = "storage",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Isolated per-plugin key-value storage with 1 MiB UTF-8 quota",
        ),
        PluginCapabilitySpec(
            id = "cap.secure_storage",
            group = "storage",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = true,
            platforms = matrix(
                web = degraded("No hardware-backed keystore; degrade to disabled or session-only storage"),
            ),
            notes = "Isolated per-plugin encrypted key-value storage namespace",
        ),
        PluginCapabilitySpec(
            id = "cap.blob_cache",
            group = "storage",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Per-plugin isolated blob cache with 32 MiB quota and 8 MiB range reads",
        ),
        PluginCapabilitySpec(
            id = "cap.state_backup",
            group = "storage",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Export and import the plugin's own cap.storage snapshot via bounded JSON or blob",
        ),
        // Group 5 — Codec, Barcode, Crypto, Pinyin, HTML & Markdown (6)
        PluginCapabilitySpec(
            id = "cap.codec",
            group = "compute",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(
                web = degraded("QR decoding may be unavailable on web builds without decoder support"),
            ),
            notes = "Base64, Base64URL, zlib deflate/inflate, QR encode/decode, and Code128 encode",
        ),
        PluginCapabilitySpec(
            id = "cap.barcode",
            group = "compute",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(
                web = degraded("QR decoding may be unavailable on web builds without decoder support"),
            ),
            notes = "Dedicated QR encode/decode and Code128 barcode encode capability",
        ),
        PluginCapabilitySpec(
            id = "cap.crypto",
            group = "compute",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Standard hashing, HMAC, AES-CBC-128, AES-GCM-128/256, and CSPRNG (no host keys)",
        ),
        PluginCapabilitySpec(
            id = "cap.pinyin_search",
            group = "compute",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Chinese pinyin matching, initials matching, ranked search, and character readings",
        ),
        PluginCapabilitySpec(
            id = "cap.html_parse",
            group = "compute",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Pure-Kotlin tolerant HTML DOM text extraction, link listing, and element queries",
        ),
        PluginCapabilitySpec(
            id = "cap.markdown",
            group = "compute",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Pure-Kotlin markdown plain-text summary, headings, and inline link extraction",
        ),
        // Group 6 — Network, CAS & Campus Wi-Fi (6)
        PluginCapabilitySpec(
            id = "cap.http",
            group = "network",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = true,
            platforms = matrix(
                web = degraded("Subject to browser CORS restrictions"),
            ),
            notes = "Domain-allowlisted HTTPS requests without cookies or cross-domain redirects",
        ),
        PluginCapabilitySpec(
            id = "cap.bg_download",
            group = "network",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = true,
            platforms = matrix(
                ios = degraded("Subject to OS background execution time limits"),
                web = unsupported("Background transfer unavailable in browser sandbox"),
            ),
            notes = "Allowlisted HTTPS Range download directly into plugin blob cache (up to 16 MiB)",
        ),
        PluginCapabilitySpec(
            id = "cap.cas_site",
            group = "network",
            auth = CapabilityAuthPolicy.USER_CONSENT,
            sensitive = true,
            platforms = matrix(
                web = unsupported("Host-managed CAS cookie sessions are unavailable in browser sandbox"),
            ),
            notes = "Host-proxied requests to declared CAS sites without exposing session cookies",
        ),
        PluginCapabilitySpec(
            id = "cap.network_status",
            group = "network",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(
                web = degraded("Limited to browser online/offline state and coarse connection type"),
            ),
            notes = "Read online connectivity, transport type, and campus/WebVPN mode status",
        ),
        PluginCapabilitySpec(
            id = "cap.http_wifi_bind",
            group = "network",
            auth = CapabilityAuthPolicy.USER_CONSENT,
            sensitive = true,
            platforms = matrix(
                harmonyos = degraded("Depends on OS network-handle binding availability"),
                ios = unsupported("Scoped Wi-Fi binding is not available on iOS"),
                desktop = unsupported("No mobile Wi-Fi interface binding"),
                web = unsupported("Browser sandbox does not expose network binding"),
            ),
            notes = "Allowlisted HTTPS requests bound to the current Wi-Fi network",
        ),
        PluginCapabilitySpec(
            id = "cap.wifi_info",
            group = "network",
            auth = CapabilityAuthPolicy.USER_CONSENT,
            sensitive = true,
            platforms = matrix(
                harmonyos = degraded("Subject to OS permission and SSID redaction"),
                ios = degraded("Requires hotspot entitlement and OS permission"),
                desktop = unsupported("Wi-Fi metadata unavailable on desktop"),
                web = unsupported("Browser sandbox does not expose Wi-Fi metadata"),
            ),
            notes = "Read minimal current Wi-Fi connection metadata when permitted by the OS",
        ),
        // Group 7 — Files, PDF, Images & Archives (5)
        PluginCapabilitySpec(
            id = "cap.file_pick",
            group = "files",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "User-initiated file selection returning plugin-scoped blob handles",
        ),
        PluginCapabilitySpec(
            id = "cap.file_export",
            group = "files",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "User-initiated export of plugin bytes or owned blob to device storage",
        ),
        PluginCapabilitySpec(
            id = "cap.pdf_read",
            group = "files",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(
                web = unsupported("Native PDF reading pipeline unavailable on web"),
            ),
            notes = "Read text or metadata from a plugin-owned PDF blob",
        ),
        PluginCapabilitySpec(
            id = "cap.image_ops",
            group = "files",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = matrix(
                web = degraded("Album saving falls back to browser download"),
            ),
            notes = "Inspect, transform, resize, or user-confirmed album save for plugin-owned image blobs",
        ),
        PluginCapabilitySpec(
            id = "cap.archive_read",
            group = "files",
            auth = CapabilityAuthPolicy.DECLARED,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Safe read-only ZIP32 listing and bounded entry extraction via BoundedZip",
        ),
        // Group 8 — System Handoffs (4)
        PluginCapabilitySpec(
            id = "cap.clipboard",
            group = "system",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = matrix(
                web = degraded("Requires secure context and active user gesture"),
            ),
            notes = "Write-only clipboard access; read/get/paste operations are always rejected",
        ),
        PluginCapabilitySpec(
            id = "cap.share",
            group = "system",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = matrix(
                desktop = degraded("Falls back to clipboard copy or file save"),
                web = degraded("Uses Web Share API when supported or falls back to copy"),
            ),
            notes = "User-initiated share sheet for text or a plugin-owned blob",
        ),
        PluginCapabilitySpec(
            id = "cap.external_link",
            group = "system",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Open external https:// or tel: links only after user gesture",
        ),
        PluginCapabilitySpec(
            id = "cap.dialer",
            group = "system",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = matrix(
                desktop = degraded("Delegates to OS tel: handler when configured"),
                web = degraded("Delegates to browser tel: handler"),
            ),
            notes = "Normalize and hand off a validated phone number to the system dialer after gesture",
        ),
        // Group 9 — Reminders, Quiet, Calendar, Todo & Schedule Draft (5)
        PluginCapabilitySpec(
            id = "cap.reminder",
            group = "schedule",
            auth = CapabilityAuthPolicy.USER_CONSENT,
            sensitive = false,
            platforms = matrix(
                web = unsupported("Persistent background reminders unavailable on web"),
            ),
            notes = "Host-owned notification/reminder slot scoped to the plugin",
        ),
        PluginCapabilitySpec(
            id = "cap.focus_quiet",
            group = "schedule",
            auth = CapabilityAuthPolicy.USER_CONSENT,
            sensitive = true,
            platforms = matrix(
                ios = degraded("In-app quiet window only unless Focus filter is configured"),
                desktop = degraded("In-app quiet window only"),
                web = degraded("In-app quiet window only"),
            ),
            notes = "Temporary quiet/focus request released automatically on disable or uninstall",
        ),
        PluginCapabilitySpec(
            id = "cap.calendar_draft",
            group = "schedule",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = matrix(
                desktop = degraded("Falls back to exporting an .ics calendar draft"),
                web = degraded("Falls back to downloading an .ics calendar draft"),
            ),
            notes = "Generate RFC 5545 .ics drafts (buildIcs) or open a user-confirmed calendar draft",
        ),
        PluginCapabilitySpec(
            id = "cap.self_todo",
            group = "schedule",
            auth = CapabilityAuthPolicy.USER_CONSENT,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Read and manage plugin-scoped personal todo items in host todo inbox",
        ),
        PluginCapabilitySpec(
            id = "cap.custom_schedule_draft",
            group = "schedule",
            auth = CapabilityAuthPolicy.USER_GESTURE,
            sensitive = false,
            platforms = allPlatforms(supported()),
            notes = "Propose a user-confirmed custom schedule item without silent schedule mutation",
        ),
    ) + extendedPluginCapabilitySpecs

    val specsById: Map<String, PluginCapabilitySpec> = specs.associateBy { it.id }

    /** Exact set of all 88 canonical capability IDs. */
    val ALL_CAPABILITY_IDS: Set<String> = specsById.keys

    /** Capability IDs marked as sensitive and requiring explicit consent. */
    val SENSITIVE_CAPABILITY_IDS: Set<String> = specs.filter { it.sensitive }.map { it.id }.toSet()

    /** User consent also covers non-sensitive actions such as scheduling a reminder. */
    val CONSENT_CAPABILITY_IDS: Set<String> = specs
        .filter { it.sensitive || it.auth == CapabilityAuthPolicy.USER_CONSENT }
        .map { it.id }.toSet()

    /** Looks up a capability spec by canonical ID or alias. */
    fun specOf(id: String): PluginCapabilitySpec? = specsById[canonicalId(id)]

    /** Returns true if [id] is on the permanent host-only denylist. */
    fun isHostReserved(id: String): Boolean = id in HOST_RESERVED_CAPABILITIES

    /** Returns canonical capability IDs that are SUPPORTED or DEGRADED for [platform] and [hostVersion]. */
    fun supportedIdsFor(platform: PluginPlatform, hostVersion: Int): Set<String> =
        specs.filter { spec ->
            val support = spec.platforms[platform] ?: return@filter false
            (support.status == CapabilitySupport.SUPPORTED || support.status == CapabilitySupport.DEGRADED) &&
                hostVersion >= support.minHostVersion
        }.mapTo(linkedSetOf()) { it.id }
}
