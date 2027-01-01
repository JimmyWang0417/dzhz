package com.xjtu.toolbox.archive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 分类表的验收。 */
class ArchiveRegistryTest {
    @Test fun scheduleLogKeepsJsonAndLegacySnapshotsKeepTheirSetType() {
        val json = StoreValue.S("""{"records":[],"snapshots":{}}""")
        assertEquals(json, StoreArchive.declaredValue("schedule_diff", "change_log_v1", json))
        assertTrue(ArchiveRegistry.isStringSet("schedule_diff", "snap3_2026-2027-1_jwxt"))
    }


    @Test
    fun `A8 凭据族六类标为 credential，非凭据不误标`() {
        val credential = listOf(
            "xjtu_credentials", "xjtu_accounts", "xjtu_cookies", "github_community", "serve",
            "cookies_normal", "cookies_webvpn", "sites_normal", "sites_webvpn", "agent_config_secure",
            "community_images_alice", "community_images_bob",
        )
        credential.forEach { assertTrue(ArchiveRegistry.isCredential(it), "应为凭据族：$it") }

        val notCredential = listOf(
            "agent_config", "app_settings", "schedule_cache", "library_favorites", "venue_favorites",
        )
        notCredential.forEach { assertFalse(ArchiveRegistry.isCredential(it), "不应误标凭据族：$it") }
    }

    @Test
    fun `端内私有项标为 excluded：换包判据 门禁令牌 迁移残留`() {
        assertTrue(ArchiveRegistry.isExcluded("data_cache_meta"))
        assertTrue(ArchiveRegistry.isExcluded("serve"))
        assertTrue(ArchiveRegistry.isCredential("serve_schedule"))
        assertTrue(ArchiveRegistry.isExcluded("serve_schedule"))
        assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, ArchiveRegistry.syncClassForKey("serve_schedule", "web_schedule_secret"))
        assertTrue(ArchiveRegistry.isExcluded("cas_gate"))
        assertTrue(ArchiveRegistry.isExcluded("agent_config_fallback"))
        assertTrue(ArchiveRegistry.isExcluded("home_care"))
        assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, ArchiveRegistry.syncClassForKey("home_care", "late_night"))
        // 账号删了但留着缓存时，拆不出账号后缀，只剩整个文件名
        assertTrue(ArchiveRegistry.isExcluded("home_care_2203112345"))
        assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, ArchiveRegistry.syncClassForKey("home_care_2203112345", "late_night"))
        assertTrue(ArchiveRegistry.isExcluded("plugin_kv_top.dzhz.demo"))
        assertTrue(ArchiveRegistry.isExcluded("plugin_widget_top.dzhz.demo"))
        assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, ArchiveRegistry.syncClassForKey("plugin_kv_top.dzhz.demo", "k"))
        assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, ArchiveRegistry.syncClassForKey("plugin_widget_top.dzhz.demo", "k"))
        assertFalse(ArchiveRegistry.isCredential("plugin_kv_top.dzhz.demo"))
        assertFalse(ArchiveRegistry.isCredential("plugin_widget_top.dzhz.demo"))
        assertFalse(ArchiveRegistry.isExcluded("app_settings"))
    }

    @Test
    fun `dev 新加的本地店已登记：作用域与载体`() {
        val expected = mapOf(
            "friend_timetables" to ArchiveRegistry.Scope.GLOBAL,
            "self_todos" to ArchiveRegistry.Scope.ACCOUNT,
            "degree" to ArchiveRegistry.Scope.ACCOUNT,
            "agent_shares" to ArchiveRegistry.Scope.ACCOUNT,
        )
        expected.forEach { (name, scope) ->
            val entry = assertNotNull(ArchiveRegistry.allEntries()[name], "未登记：$name")
            assertEquals(scope, entry.scope, "作用域不对：$name")
            assertEquals(ArchiveRegistry.Carrier.PLAIN_KV, entry.carrier, "载体不对：$name")
            assertFalse(ArchiveRegistry.isCredential(name), "不应是凭据族：$name")
            assertFalse(ArchiveRegistry.isExcluded(name), "不应端内私有：$name")
        }
    }

    @Test
    fun `手账计数进存档但不自动同步，搬家标记哪儿都不去`() {
        for (name in listOf("app_usage", "game_playtime", "zyxf_usage", "room_queries")) {
            assertFalse(ArchiveRegistry.isExcluded(name), name)
            assertEquals(ArchiveRegistry.SyncClass.DEVICE_LOCAL, ArchiveRegistry.syncClassForKey(name, "counts"), name)
        }
        assertTrue(ArchiveRegistry.isExcluded("daily_counters_moved"))
    }

    @Test
    fun `守卫：没有任何 store 名同时是 plain 与 secure`() {
        val plain = ArchiveRegistry.allEntries()
            .filterValues { it.carrier == ArchiveRegistry.Carrier.PLAIN_KV }
            .keys
        val secure = ArchiveRegistry.allEntries()
            .filterValues { it.carrier == ArchiveRegistry.Carrier.SECURE_KV }
            .keys
        assertTrue(plain.intersect(secure).isEmpty(), "同名不得同时 plain 与 secure：${plain.intersect(secure)}")
    }

    @Test
    fun `WebDAV 凭据与同步状态永不进档案，头像与主题已登记为 FILES`() {
        val credEntry = assertNotNull(ArchiveRegistry.allEntries()[ArchiveRegistry.WEBDAV_CREDENTIALS_STORE])
        assertEquals(ArchiveRegistry.Scope.GLOBAL, credEntry.scope)
        assertEquals(ArchiveRegistry.Carrier.SECURE_KV, credEntry.carrier)
        assertTrue(credEntry.credential)
        assertTrue(credEntry.excluded)
        assertTrue(ArchiveRegistry.isCredential(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE))
        assertTrue(ArchiveRegistry.isExcluded(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE))

        val syncEntry = assertNotNull(ArchiveRegistry.allEntries()[ArchiveRegistry.WEBDAV_SYNC_STORE])
        assertEquals(ArchiveRegistry.Scope.GLOBAL, syncEntry.scope)
        assertEquals(ArchiveRegistry.Carrier.PLAIN_KV, syncEntry.carrier)
        assertFalse(syncEntry.credential)
        assertTrue(syncEntry.excluded)
        assertFalse(ArchiveRegistry.isCredential(ArchiveRegistry.WEBDAV_SYNC_STORE))
        assertTrue(ArchiveRegistry.isExcluded(ArchiveRegistry.WEBDAV_SYNC_STORE))

        val avatar = assertNotNull(ArchiveRegistry.allEntries()["profile_avatar"])
        assertEquals(ArchiveRegistry.Scope.ACCOUNT, avatar.scope)
        assertEquals(ArchiveRegistry.Carrier.FILES, avatar.carrier)

        val themes = assertNotNull(ArchiveRegistry.allEntries()["themes"])
        assertEquals(ArchiveRegistry.Scope.GLOBAL, themes.scope)
        assertEquals(ArchiveRegistry.Carrier.FILES, themes.carrier)

        val stores = listOf(
            StoreSnapshot(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE, mapOf("pass" to StoreValue.S("secret"))),
            StoreSnapshot(ArchiveRegistry.WEBDAV_SYNC_STORE, mapOf("etag" to StoreValue.S("v1"))),
            ArchiveFixture.appSettings,
        )
        listOf(false, true).forEach { includeCred ->
            val exported = StoreArchive.export(
                ArchiveFixture.accounts, "desktop-linux", "1.0", stores, emptyList(),
                ExportOptions(includeCredentials = includeCred, now = { ArchiveFixture.FIXED_NOW }),
            )
            assertTrue(exported.keys.none { it.contains("webdav_") }, "导出不得含 webdav_*（includeCredentials=$includeCred）")
            val manifest = ArchiveCodec.decodeManifest(exported.getValue("manifest.json"))
            assertTrue(manifest.redacted.none { it.contains("webdav_") }, "excluded 不应进 redacted")
            assertTrue(exported.containsKey("global/stores/app_settings.json"))
        }
    }

    @Test
    fun `默认培养方案与抵扣确认都参与核心同步 未剥离账号后缀时也能分类`() {
        for (store in listOf("degree", "degree_2210000001", "degree_a_b", "degree_fallback", "degreedefault")) {
            for (key in listOf("default_plan_abc", "confirmed")) {
                assertEquals(ArchiveRegistry.SyncClass.CORE_SYNC, ArchiveRegistry.syncClassForKey(store, key), store)
            }
        }
    }

    @Test
    fun `WRITTEN_AT_STORE 永不进档案且 syncClassForKey 分层正确`() {
        val writtenAt = assertNotNull(ArchiveRegistry.allEntries()[ArchiveRegistry.WRITTEN_AT_STORE])
        assertEquals(ArchiveRegistry.Scope.GLOBAL, writtenAt.scope)
        assertEquals(ArchiveRegistry.Carrier.PLAIN_KV, writtenAt.carrier)
        assertTrue(writtenAt.excluded)
        assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, writtenAt.syncClass)
        assertTrue(ArchiveRegistry.isExcluded(ArchiveRegistry.WRITTEN_AT_STORE))

        assertEquals("mobile-compact", ArchiveRegistry.DeviceFormFactor.MOBILE_COMPACT.slotId)
        assertEquals("tablet-wide", ArchiveRegistry.DeviceFormFactor.TABLET_WIDE.slotId)
        assertEquals("desktop-web", ArchiveRegistry.DeviceFormFactor.DESKTOP_WEB.slotId)

        assertEquals(ArchiveRegistry.SyncClass.OPTIONAL_HEAVY, ArchiveRegistry.syncClassForKey("agent_sessions", "index"))
        assertEquals(ArchiveRegistry.SyncClass.OPTIONAL_HEAVY, ArchiveRegistry.syncClassForKey("profile_avatar", "a"))
        assertEquals(ArchiveRegistry.SyncClass.OPTIONAL_HEAVY, ArchiveRegistry.syncClassForKey("themes", "t"))

        listOf(
            "home_usage", "home_stats_cursor", "onboarding", "tips", "feature_hints",
            "haptics_prefs", "crash_reporter", "notice_watch", "reminder_watch",
            "session_keepalive", "campus_probe", "schedule_widget_prefs",
            "notice_widget_cache", "lms_downloads",
        ).forEach { store ->
            assertEquals(ArchiveRegistry.SyncClass.DEVICE_LOCAL, ArchiveRegistry.syncClassForKey(store, "k"), store)
        }

        listOf("download_tasks", "empty_room_cache", "schedule_cache").forEach { store ->
            assertEquals(ArchiveRegistry.SyncClass.REBUILDABLE, ArchiveRegistry.syncClassForKey(store, "k"), store)
        }

        listOf(
            "xjtu_credentials", "cookies_normal", "agent_config_secure",
            ArchiveRegistry.WEBDAV_CREDENTIALS_STORE, ArchiveRegistry.WEBDAV_SYNC_STORE, ArchiveRegistry.WRITTEN_AT_STORE,
        ).forEach { store ->
            assertEquals(ArchiveRegistry.SyncClass.EXCLUDED, ArchiveRegistry.syncClassForKey(store, "k"), store)
        }

        listOf("self_todos", "course_colors", "custom_courses", "jiaocai1_shelf", "agent_memory", "agent_config").forEach { store ->
            assertEquals(ArchiveRegistry.SyncClass.CORE_SYNC, ArchiveRegistry.syncClassForKey(store, "k"), store)
        }

        listOf("home_cards_layout", "home_layout", "bottom_bar_tabs", "default_tab", "nav_bar_style").forEach { k ->
            assertEquals(ArchiveRegistry.SyncClass.PROFILE_SLOT, ArchiveRegistry.syncClassForKey("app_settings", k), k)
        }
        listOf("home_wallpaper_image", "hero_image_data", "home_background_image").forEach { k ->
            assertEquals(ArchiveRegistry.SyncClass.OPTIONAL_HEAVY, ArchiveRegistry.syncClassForKey("app_settings", k), k)
        }
        listOf(
            "dynamic_color", "reduced_effects", "home_liquid_refraction", "seamless_transition",
            "browser_follow_dark", "show_channel_banner", "translation_banner_dismissed", "eula_accepted_version",
            "home_plugin_group_added_v2", "home_background_mode", "home_background_blur",
            "home_widget_material", "last_seen_changelog_version", "last_run_version",
            "last_auto_update_check_at", "update_channel", "update_track",
            "receive_preview_updates", "account_type", "empty_room_cdn_tip",
            "site_usage", "recent_site_keys", "update_notice_500",
        ).forEach { k ->
            assertEquals(ArchiveRegistry.SyncClass.DEVICE_LOCAL, ArchiveRegistry.syncClassForKey("app_settings", k), k)
        }
        listOf("dark_mode", "skin_id", "custom_color_hex", "hero_background", "home_background", "schedule_start_week", "show_quick_actions").forEach { k ->
            assertEquals(ArchiveRegistry.SyncClass.CORE_SYNC, ArchiveRegistry.syncClassForKey("app_settings", k), k)
        }
    }
}
