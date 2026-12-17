package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.community.CommunityFakeUpstream
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.GithubDevicePollResult
import com.xjtu.toolbox.community.GithubNetwork
import com.xjtu.toolbox.community.GithubOAuthDeviceAuthRepository
import com.xjtu.toolbox.community.HttpGithubDiscussionsRepository
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.secureKeyValueStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 社区（GitHub）在桌面端的装配验收：桌面用的是同一份 `:data` 实现。 */
class DesktopAuthCommunityJvmTest {

    private lateinit var fake: FakeCampusProxy

    private fun withFakeCampus(block: () -> Unit) {
        fake = FakeCampusProxy(casEnabled = false)

        dataRootOverride = Files.createTempDirectory("xjtu-desktop-community-test").toFile()
        // ⚠️ 只清键，不 `wipeSecureStore`：`SecureGithubSession` 单例记着那份存储实例。
        val store = secureKeyValueStore("github_community")
        store.remove("token")
        store.remove("login")

        FakeCampusProxy.installFakeUpstreams()
        fake.start()
        try {
            block()
        } finally {
            fake.close()
            SecureGithubSession.get().signOut()
            dataRootOverride = null
        }
    }

    @Test
    fun `没有令牌时取数如实失败，不会静默给空列表`() = withFakeCampus {
        SecureGithubSession.get().signOut()
        val repo = HttpGithubDiscussionsRepository(token = { null })
        val result = runBlocking { repo.viewerLogin() }
        assertTrue(result.isFailure, "没令牌时应当失败（不是空列表）")
        // 连请求都不该发出去：共享层在拿不到令牌时先抛 `GithubSignedOutException`
        assertEquals(0, fake.community.graphQlPosts.get())
    }
}
