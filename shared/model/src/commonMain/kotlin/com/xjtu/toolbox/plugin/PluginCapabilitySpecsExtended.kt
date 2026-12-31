package com.xjtu.toolbox.plugin

private fun specSupported(minHostVersion: Int = 0, minOsVersion: String = "") =
    PlatformCapabilitySupport(CapabilitySupport.SUPPORTED, minHostVersion, minOsVersion)

private fun specDegraded(fallback: String, minHostVersion: Int = 0, minOsVersion: String = "") =
    PlatformCapabilitySupport(CapabilitySupport.DEGRADED, minHostVersion, minOsVersion, fallback)

private fun specUnsupported(fallback: String = "") =
    PlatformCapabilitySupport(CapabilitySupport.UNSUPPORTED, fallback = fallback)

private fun specAllPlatforms(support: PlatformCapabilitySupport): Map<PluginPlatform, PlatformCapabilitySupport> =
    PluginPlatform.entries.associateWith { support }

private fun specMatrix(
    android: PlatformCapabilitySupport = specSupported(),
    harmonyos: PlatformCapabilitySupport = specSupported(),
    ios: PlatformCapabilitySupport = specSupported(),
    desktop: PlatformCapabilitySupport = specSupported(),
    web: PlatformCapabilitySupport = specSupported(),
): Map<PluginPlatform, PlatformCapabilitySupport> = mapOf(
    PluginPlatform.ANDROID to android,
    PluginPlatform.HARMONYOS to harmonyos,
    PluginPlatform.IOS to ios,
    PluginPlatform.DESKTOP to desktop,
    PluginPlatform.WEB to web,
)

/** Groups 10–14 of [PluginCapabilityMatrix.specs] (split to keep per-file literal totals under HardcodedDataGuardTest limits). */
internal val extendedPluginCapabilitySpecs: List<PluginCapabilitySpec> = listOf(
    // Group 10 — Academic Data (11)
    PluginCapabilitySpec(
        id = "cap.school_tool",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for read-only campus tools"),
        ),
        notes = "Restricted access to the 29 read-only school tools only",
    ),
    PluginCapabilitySpec(
        id = "cap.user_profile",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Unavailable when host session is not signed in"),
        ),
        notes = "Redacted plugin-facing user profile without sensitive credentials or card ID",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_calendar",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Granular read-only access to get_calendar",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_schedule",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy or cached schedule snapshot"),
        ),
        notes = "Granular read-only access to get_schedule",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_exams",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy or cached exam snapshot"),
        ),
        notes = "Granular read-only access to get_exam_schedule",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_courses",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for course catalog search"),
        ),
        notes = "Granular read-only access to search_school_courses",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_grades",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy or cached grade snapshot"),
        ),
        notes = "Granular read-only access to get_grades",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_degree",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for degree progress"),
        ),
        notes = "Granular read-only access to get_degree_progress",
    ),
    PluginCapabilitySpec(
        id = "cap.academic_attendance",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for attendance records"),
        ),
        notes = "Granular read-only access to get_attendance",
    ),
    PluginCapabilitySpec(
        id = "cap.dzpz_read",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for electronic credential records"),
        ),
        notes = "Read-only electronic credential application status and list summary (no unconsented stamped PDF export)",
    ),
    PluginCapabilitySpec(
        id = "cap.iclassface_read",
        group = "academic",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for classroom check-in records"),
        ),
        notes = "Read-only iclassface classroom check-in attendance course summary and records",
    ),
    // Group 11 — Learning, LMS, Zyxf, Textbooks & Judge (8)
    PluginCapabilitySpec(
        id = "cap.lms_read",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for LMS courses and activities"),
        ),
        notes = "Granular read-only access to get_lms and get_lms_activity",
    ),
    PluginCapabilitySpec(
        id = "cap.zyxf_read",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for Zyxf archive browsing"),
        ),
        notes = "Granular read-only access to list_zyxf and read_zyxf_file",
    ),
    PluginCapabilitySpec(
        id = "cap.textbook_catalog",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for textbook catalog"),
        ),
        notes = "Granular read-only access to get_textbooks",
    ),
    PluginCapabilitySpec(
        id = "cap.ebook_shelf",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for online textbook catalog"),
        ),
        notes = "Read-only jiaocai1 online textbook e-book catalog search and shelf metadata",
    ),
    PluginCapabilitySpec(
        id = "cap.term_stats",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Read-only anonymized term and local feature usage aggregate summary",
    ),
    PluginCapabilitySpec(
        id = "cap.reader_extension",
        group = "learning",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specMatrix(
            web = specUnsupported("Native textbook reader extensions unavailable on web"),
        ),
        notes = "Textbook reader assistant and annotation extension hooks",
    ),
    PluginCapabilitySpec(
        id = "cap.reader_page_grant",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specUnsupported("Scoped reader page grants unavailable on web"),
        ),
        notes = "Read-only access to user-granted pages of the currently open textbook",
    ),
    PluginCapabilitySpec(
        id = "cap.judge_read",
        group = "learning",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for teaching evaluation status"),
        ),
        notes = "Read-only teaching evaluation pending/completion status",
    ),
    // Group 12 — Campus Life, Map, Weather & Directory (13)
    PluginCapabilitySpec(
        id = "cap.campus_card",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for redacted campus card info"),
        ),
        notes = "Granular read-only access to get_card_info (never exposes payment codes)",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_library",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for library loans and seats"),
        ),
        notes = "Granular read-only access to get_library",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_empty_room",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for empty classroom queries"),
        ),
        notes = "Granular read-only access to get_empty_rooms",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_venue",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for sports venue slots"),
        ),
        notes = "Granular read-only access to get_venue_slots",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_bus",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for live shuttle timetables"),
        ),
        notes = "Granular read-only access to get_campus_bus",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_map",
        group = "campus_life",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Offline XJTU campus map lookup, nearest POI, and road walking route planner",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_weather",
        group = "campus_life",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Read cached campus weather snapshot without triggering unconsented network fetches",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_notices",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for campus announcements"),
        ),
        notes = "Granular read-only access to get_notifications",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_directory",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for yellow pages and faculty directory"),
        ),
        notes = "Granular read-only access to search_yellow_page, find_faculty, and advisor_contact",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_sports",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for fitness score records"),
        ),
        notes = "Granular read-only access to get_fitness_score",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_activity",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for campus activity listings"),
        ),
        notes = "Read-only access to campus student-affairs activity feed and enrollment status",
    ),
    PluginCapabilitySpec(
        id = "cap.campus_coupons",
        group = "campus_life",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for campus coupons"),
        ),
        notes = "Granular read-only access to get_coupons",
    ),
    PluginCapabilitySpec(
        id = "cap.ywtb_portal",
        group = "campus_life",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Read-only XJTU ywtb one-stop service portal catalog and curated official campus links",
    ),
    // Group 13 — Community, Bulletins, Pidai & QR Scan (6)
    PluginCapabilitySpec(
        id = "cap.community_read",
        group = "community",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = false,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for community threads"),
        ),
        notes = "Read-only access to campus community feed and post details",
    ),
    PluginCapabilitySpec(
        id = "cap.bulletin_read",
        group = "community",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Read-only access to in-app host bulletins and service status notices",
    ),
    PluginCapabilitySpec(
        id = "cap.inbox_read",
        group = "community",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Requires host backend proxy for campus inbox messages"),
        ),
        notes = "Read-only campus message center / inbox summary",
    ),
    PluginCapabilitySpec(
        id = "cap.agent_tool",
        group = "community",
        auth = CapabilityAuthPolicy.USER_CONSENT,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Limited to host-supported web tool dispatch"),
        ),
        notes = "Register and invoke host-mediated agent tools declared in manifest",
    ),
    PluginCapabilitySpec(
        id = "cap.agent_handoff",
        group = "community",
        auth = CapabilityAuthPolicy.USER_GESTURE,
        sensitive = true,
        platforms = specMatrix(
            web = specDegraded("Opens in-app Pidai panel when available"),
        ),
        notes = "User-initiated handoff of a draft prompt or context into the Pidai agent screen",
    ),
    PluginCapabilitySpec(
        id = "cap.qr_scan_pick",
        group = "community",
        auth = CapabilityAuthPolicy.USER_GESTURE,
        sensitive = false,
        platforms = specMatrix(
            desktop = specUnsupported("Camera QR scanner unavailable on desktop"),
            web = specUnsupported("Camera QR scanner unavailable on web"),
        ),
        notes = "One-shot user-initiated QR scan result picker without raw camera stream access",
    ),
    // Group 14 — Offline Recognition (2)
    PluginCapabilitySpec(
        id = "cap.offline_ocr",
        group = "ai_local",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specMatrix(
            desktop = specDegraded("Depends on optional local OCR engine"),
            web = specUnsupported("Offline OCR unavailable on web"),
        ),
        notes = "On-device OCR over a plugin-owned image blob",
    ),
    PluginCapabilitySpec(
        id = "cap.offline_speech",
        group = "ai_local",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specMatrix(
            desktop = specUnsupported("Offline speech recognition unavailable on desktop"),
            web = specUnsupported("Offline speech recognition unavailable on web"),
        ),
        notes = "On-device speech-to-text over a plugin-owned audio blob or microphone session",
    ),
    // Extended Schedule & UI capabilities (2)
    PluginCapabilitySpec(
        id = "cap.schedule_match",
        group = "schedule",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specAllPlatforms(specSupported()),
        notes = "Pure-Kotlin free-slot and common-availability intersection calculator over 7x11 XJTU period grids",
    ),
    PluginCapabilitySpec(
        id = "cap.widget_slot",
        group = "ui",
        auth = CapabilityAuthPolicy.DECLARED,
        sensitive = false,
        platforms = specMatrix(
            desktop = specDegraded("In-app widget slot storage only; OS home widget unavailable"),
            web = specDegraded("In-app widget slot storage only; OS home widget unavailable"),
        ),
        notes = "Publish, read, or clear a bounded plugin widget summary card in isolated plugin storage",
    ),
)
