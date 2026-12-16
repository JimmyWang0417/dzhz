package com.xjtu.toolbox.data

import com.xjtu.toolbox.update.AppUpdater
import com.xjtu.toolbox.update.UpdateTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class CredentialStoreChannelMigrationTest {

    @Test
    fun retiredChannelsFallBackToCloudflare() {
        val app = RuntimeEnvironment.getApplication()
        val store = CredentialStore(app)
        assertEquals(AppUpdater.CHANNEL_CLOUDFLARE, store.updateChannel)

        // Gitee、阿里云已下线：旧版本存下的值一律落到 Cloudflare。
        for (retired in listOf("gitee", "aliyun")) {
            store.updateChannel = AppUpdater.CHANNEL_GITHUB
            store.updateChannel = retired
            assertEquals(AppUpdater.CHANNEL_CLOUDFLARE, store.updateChannel)
        }

        store.updateChannel = AppUpdater.CHANNEL_GITHUB
        assertEquals(AppUpdater.CHANNEL_GITHUB, store.updateChannel)

        store.updateChannel = AppUpdater.CHANNEL_CLOUDFLARE
        assertEquals(AppUpdater.CHANNEL_CLOUDFLARE, store.updateChannel)
    }

    @Test
    fun legacyDevTrackMovesToBetaInMainApp() {
        // 单测跑的是主应用（没有 -PdevApp）
        org.junit.Assume.assumeFalse(com.xjtu.toolbox.BuildConfig.IS_DEV_APP)
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(CredentialStore.APP_SETTINGS_FILE, android.content.Context.MODE_PRIVATE)
            .edit().putString("update_track", "dev").putBoolean("receive_preview_updates", true).commit()
        val store = CredentialStore(app)

        // 同包名旧开发版留下的 dev：读出来就是 beta，迁移只提示一次
        assertEquals(UpdateTrack.BETA, store.updateTrack)
        assertTrue(store.migrateLegacyDevTrack())
        assertFalse(store.migrateLegacyDevTrack())
        assertEquals(UpdateTrack.BETA, store.updateTrack)

        // 主应用里设不成 dev
        store.updateTrack = UpdateTrack.DEV
        assertEquals(UpdateTrack.BETA, store.updateTrack)
        assertFalse(store.migrateLegacyDevTrack())

        store.updateTrack = UpdateTrack.STABLE
        assertEquals(UpdateTrack.STABLE, store.updateTrack)
        assertFalse(store.migrateLegacyDevTrack())
    }
}
