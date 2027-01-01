package com.xjtu.toolbox.archive

/** store 名 → 分类表。 */
object ArchiveRegistry {

    enum class Scope { GLOBAL, ACCOUNT }

    enum class Carrier { PLAIN_KV, SECURE_KV, ROOM_ROWS, FILES }

    enum class Ttl { TERM, DAY, WEEK, FOREVER, NONE, UNKNOWN }

    enum class SyncClass { CORE_SYNC, OPTIONAL_HEAVY, PROFILE_SLOT, DEVICE_LOCAL, REBUILDABLE, EXCLUDED }

    enum class DeviceFormFactor(val slotId: String) {
        MOBILE_COMPACT("mobile-compact"),
        TABLET_WIDE("tablet-wide"),
        DESKTOP_WEB("desktop-web"),
    }

    data class Entry(
        val scope: Scope,
        val carrier: Carrier,
        val credential: Boolean = false,
        /** 端内私有，永不进档案，也不进 `redacted`。 */
        val excluded: Boolean = false,
        val ttl: Ttl = Ttl.UNKNOWN,
        val rebuildable: Boolean = false,
        val syncClass: SyncClass = when {
            credential || excluded -> SyncClass.EXCLUDED
            rebuildable -> SyncClass.REBUILDABLE
            else -> SyncClass.CORE_SYNC
        },
    )

    /** 凭据族前缀：`cookies_*` / `sites_*` / `agent_config_secure*`。 */
    private val credentialPrefixes = listOf("cookies_", "sites_", "agent_config_secure", "community_images_", "plugin_sec_")

    const val WEBDAV_CREDENTIALS_STORE = "webdav_credentials"
    const val WEBDAV_SYNC_STORE = "webdav_sync"
    const val WRITTEN_AT_STORE = "archive_written_at"

    /** 手账计数的旧数据在这台设备上并过没有（见 `DailyCounters`），带到别的设备上就不对了。 */
    const val COUNTERS_MOVED_STORE = "daily_counters_moved"

    /** 端内私有、永不进档案的前缀（与 `WrittenAtKeys.kt` 保持一致）。 */
    private val excludedPrefixes = listOf("plugin_kv_", "plugin_widget_", "mobile_schedule_", "home_care")

    /** 端内私有、永不进档案。 */
    private val excludedNames = setOf(
        "data_cache_meta",
        "serve",
        "serve_schedule",
        "cas_gate",
        "agent_config_fallback",
        WEBDAV_CREDENTIALS_STORE,
        WEBDAV_SYNC_STORE,
        WRITTEN_AT_STORE,
        COUNTERS_MOVED_STORE,
        SharedArchiveImport.LEDGER_STORE,
    )

    private val appSettingsProfileSlotKeys = setOf(
        "home_cards_layout",
        "home_layout",
        "bottom_bar_tabs",
        "default_tab",
        "nav_bar_style",
    )

    private val appSettingsOptionalHeavyKeys = setOf(
        "home_wallpaper_image",
        "hero_image_data",
        "home_background_image",
    )

    private val appSettingsDeviceLocalKeys = setOf(
        "dynamic_color",
        "reduced_effects",
        "home_liquid_refraction",
        "seamless_transition",
        "browser_follow_dark",
        "show_channel_banner",
        "translation_banner_dismissed",
        "eula_accepted_version",
        "home_plugin_group_added_v2",
        "home_background_mode",
        "home_background_blur",
        "home_widget_material",
        "last_seen_changelog_version",
        "last_run_version",
        "last_auto_update_check_at",
        "update_channel",
        "update_track",
        "receive_preview_updates",
        "account_type",
        "empty_room_cdn_tip",
        "site_usage",
        "recent_site_keys",
    )

    /**
     * 值语义是「字符串集合」的键：`store 名（base） → 键名`，键名以 `*` 结尾 = 前缀匹配。
     *
     * 为什么需要一张表：档案里的 `t` 是**反推**出来的——端内存储只有字符串（web 逗号 join、桌面 `\u0000` join、
     * Android 是 `getStringSet`），导出侧只能猜。猜错的代价是跨端导入 `ClassCastException`：
     * `favorite_venue_ids` 只收藏一个时猜到 `t="i"`（`42` 看着像 int）、空集合猜到 `t="s" v=""`，
     * 而 Android 读它用的是 `getStringSet` ⇒ 落成 Int/String 的键一读就崩。
     *
     * 所以“值语义已知”的键就在这里声明，导出侧（`StoreArchive.export`）对它们**强制**写 `t="set"` + 数组，
     * 不再猜。按 `store/key` 两级声明：同名键在不同 store 里完全可能是两种东西
     * （`venue_favorites` 里除了 `favorite_venue_ids` 还有 `last_venue` 这种普通字符串）。
     */
    private val setKeys: Map<String, Set<String>> = mapOf(
        "venue_favorites" to setOf("favorite_venue_ids"),
        "pidai_study" to setOf("targets"),
        "library_favorites" to setOf("favorite_seats"),
        "bulletin_store" to setOf("dismissed_ids", "acked_ids"),
        "feedback" to setOf("read_replies"),
        "tips" to setOf("dismissed"),
        "notice_watch" to setOf("sources", "baselined_sources"),
        // 课表快照键带学期/来源（`snap3_<term>_<source>`，旧格式是 `snap_*`）⇒ 前缀匹配。
        "schedule_diff" to setOf("snap*"),
        // 未排课的忽略记录，键带学期（`dismissed_<term>`）
        "schedule_unscheduled" to setOf("dismissed_*"),
        // 考试提醒记录按账号分（`seen_exam_<账号>`）；学堂游标同样是集合
        "reminder_watch" to setOf("seen_exam_*", "cursor_lms*"),
    )

    /** 手账计数：一份 JSON 存着这台设备的累计，两台设备整份互相覆盖只会算错，不自动同步。 */
    val usageCounters = setOf("app_usage", "game_playtime", "zyxf_usage", "room_queries")

    private val table: Map<String, Entry> = buildMap {
        // ── 全局档（无账号后缀） ──
        put("app_settings", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("xjtu_credentials", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true))
        // xjtu_accounts 密文、内含 password/指纹（Account 全文）⇒ 凭据族；账号列表经 manifest.accounts 走，不进档案。
        put("xjtu_accounts", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true))
        // xjtu_cookies：旧单账号迁移残留池，密文。
        put("xjtu_cookies", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true))
        put("github_community", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true))
        put("serve", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true, excluded = true))
        put("serve_schedule", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true, excluded = true))
        // 登录闸门：被拒密码的指纹、退避截止时间，只对这台设备有意义
        put("cas_gate", Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true, excluded = true))
        put(WEBDAV_CREDENTIALS_STORE, Entry(Scope.GLOBAL, Carrier.SECURE_KV, credential = true, excluded = true))
        put(WEBDAV_SYNC_STORE, Entry(Scope.GLOBAL, Carrier.PLAIN_KV, excluded = true))
        put(WRITTEN_AT_STORE, Entry(Scope.GLOBAL, Carrier.PLAIN_KV, excluded = true, syncClass = SyncClass.EXCLUDED))
        put(COUNTERS_MOVED_STORE, Entry(Scope.GLOBAL, Carrier.PLAIN_KV, excluded = true))
        // 后续自定义/混搭主题包预留，路径 `global/files/themes/<themeId>/theme.json` 及旁侧图片/字体。
        put("themes", Entry(Scope.GLOBAL, Carrier.FILES, syncClass = SyncClass.OPTIONAL_HEAVY))

        put("library_favorites", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("venue_favorites", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("empty_room", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("bulletin_store", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("feedback", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("games", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("haptics_prefs", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("privacy_veil_prefs", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("jiaocai1_reader_prefs", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("feature_hints", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("tips", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        // payment_code：Android/web 走 plain，桌面走 secure（跨端分歧）；按 Android 基准记 plain。
        put("payment_code", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("home_usage", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("home_stats_cursor", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("pidai_appearance", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("pidai_proactive", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("pidai_study", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("crash_reporter", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("onboarding", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("notice_watch", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("reminder_watch", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("session_keepalive", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("campus_probe", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("lms_downloads", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("schedule_widget_prefs", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        put("notice_widget_cache", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        // 端内私有：换包判据 install_stamp。
        put("data_cache_meta", Entry(Scope.GLOBAL, Carrier.PLAIN_KV, excluded = true))
        // Room 三张表：档案里是行数组，Android = Room，桌面 = secure，web = plain —— 记 Android 基准 ROOM_ROWS。
        put("download_tasks", Entry(Scope.GLOBAL, Carrier.ROOM_ROWS, rebuildable = true))
        put("jiaocai1_shelf", Entry(Scope.GLOBAL, Carrier.ROOM_ROWS))
        put("custom_courses", Entry(Scope.GLOBAL, Carrier.ROOM_ROWS))
        put("score_report", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("score_report_cache", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        // 店名不带后缀，账号写在键里（`list_<后缀>` / `overlay_<后缀>`），按店名记全局。
        put("friend_timetables", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))

        // ── 账号档（base，尾部还有账号 suffix） ──
        put("cookies_normal", Entry(Scope.ACCOUNT, Carrier.SECURE_KV, credential = true))
        put("cookies_webvpn", Entry(Scope.ACCOUNT, Carrier.SECURE_KV, credential = true))
        put("sites_normal", Entry(Scope.ACCOUNT, Carrier.SECURE_KV, credential = true))
        put("sites_webvpn", Entry(Scope.ACCOUNT, Carrier.SECURE_KV, credential = true))
        put("agent_config", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("agent_config_secure", Entry(Scope.ACCOUNT, Carrier.SECURE_KV, credential = true))
        put("agent_config_fallback", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV, excluded = true))
        put("pidai_card_visibility", Entry(Scope.GLOBAL, Carrier.PLAIN_KV))
        put("agent_memory", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("agent_sessions", Entry(Scope.ACCOUNT, Carrier.FILES, syncClass = SyncClass.OPTIONAL_HEAVY))
        for (name in usageCounters) {
            put(name, Entry(Scope.ACCOUNT, Carrier.PLAIN_KV, syncClass = SyncClass.DEVICE_LOCAL))
        }
        put("empty_room_cache", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV, rebuildable = true))
        put("campus_card", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("campus_card_data_cache", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("inbox", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("schedule_source", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("schedule_changes", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("schedule_diff", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("schedule_unscheduled", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("course_colors", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("attendance_records_ug", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("attendance_records_pg", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("score_cursor", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        put("schedule_cache", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV, rebuildable = true))
        put("self_todos", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        // 称呼和常用校区
        put("personal", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        // 首页关心的话：昨晚用到几点、这周说过哪几句，只留在本机
        put("home_care", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV, excluded = true))
        // 学业进度里用户自己确认的抵扣；进度本身每次现查，不落盘。
        put("degree", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        // 分享给小岱的材料：只存文字和图片路径，图片文件不随档案走。
        put("agent_shares", Entry(Scope.ACCOUNT, Carrier.PLAIN_KV))
        // 自定义头像，文件相对路径 `profile/avatar_custom.jpg`。
        put("profile_avatar", Entry(Scope.ACCOUNT, Carrier.FILES, syncClass = SyncClass.OPTIONAL_HEAVY))
    }

    /** 查分类；没登记的名字默认按全局 plain KV 对待（不猜、不拦）。 */
    fun entryFor(base: String): Entry = table[base] ?: Entry(Scope.GLOBAL, Carrier.PLAIN_KV)

    /** 按店名（base）与键名返回同步分层。 */
    fun syncClassForKey(base: String, key: String): SyncClass {
        if (isExcluded(base) || isCredential(base)) return SyncClass.EXCLUDED
        if (base == "app_settings") {
            return when {
                key in appSettingsProfileSlotKeys -> SyncClass.PROFILE_SLOT
                key in appSettingsOptionalHeavyKeys -> SyncClass.OPTIONAL_HEAVY
                key in appSettingsDeviceLocalKeys || key.startsWith("update_notice_") -> SyncClass.DEVICE_LOCAL
                else -> SyncClass.CORE_SYNC
            }
        }
        return entryFor(base).syncClass
    }

    /** 是否凭据族：默认不进档案，除非显式开关。 */
    fun isCredential(base: String): Boolean =
        entryFor(base).credential || credentialPrefixes.any { base.startsWith(it) }

    /** 是否端内私有：永不进档案，也不进 `redacted`。 */
    fun isExcluded(base: String): Boolean =
        base in excludedNames || excludedPrefixes.any { base.startsWith(it) }

    /**
     * 这个键的值语义是不是字符串集合（导出侧据此强制 `t="set"`，见 [setKeys]）。
     *
     * [base] 是 store 名去掉账号后缀；[key] 是 store 内的键名。没声明的就是 `false`。
     */
    fun isStringSet(base: String, key: String): Boolean =
        setKeys[base]?.any { pattern ->
            if (pattern.endsWith("*")) key.startsWith(pattern.dropLast(1)) else key == pattern
        } ?: false

    /** 全表（供守卫测试断言）。 */
    fun allEntries(): Map<String, Entry> = table
}
