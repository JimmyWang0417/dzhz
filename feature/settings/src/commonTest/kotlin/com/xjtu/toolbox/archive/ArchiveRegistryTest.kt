package com.xjtu.toolbox.archive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 分类表的验收。 */
class ArchiveRegistryTest {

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
        assertTrue(ArchiveRegistry.isExcluded("agent_config_fallback"))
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
}
