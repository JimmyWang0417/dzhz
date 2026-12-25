package com.xjtu.toolbox.auth

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.platform.dataRootOverride
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** 插件站点注销时按账号清快照（#631）：只删指定站点，两种访问方式都清，同账号其它站点不动。 */
class RemoveSnapshotsJvmTest {
    // 进程级的网络客户端会在这里建出来：先装好假上游，不连累同一进程里后面的登录测试
    init { FakeCampusProxy.installFakeUpstreams() }

    private lateinit var root: File
    private var previousRoot: File? = null

    @BeforeTest
    fun setUp() {
        previousRoot = dataRootOverride
        root = Files.createTempDirectory("xjtu-remove-snapshots").toFile()
        dataRootOverride = root
    }

    @AfterTest
    fun tearDown() {
        SiteSnapshots.awaitPending()
        dataRootOverride = previousRoot
        root.deleteRecursively()
    }

    @Test
    fun `只清掉指定站点`() {
        AccessMode.entries.forEach { mode ->
            val snapshots = SessionBackend.create(mode, "_a").snapshots
            snapshots.save("plugin:p:s", mapOf("t" to "1"))
            snapshots.save("jwxt", mapOf("t" to "2"))
        }
        SiteSnapshots.awaitPending()

        SessionBackend.removeSnapshots("_a", setOf("plugin:p:s"))
        SiteSnapshots.awaitPending()

        AccessMode.entries.forEach { mode ->
            val snapshots = SessionBackend.create(mode, "_a").snapshots
            assertNull(snapshots.load("plugin:p:s"))
            assertNotNull(snapshots.load("jwxt"))
        }
    }
}
