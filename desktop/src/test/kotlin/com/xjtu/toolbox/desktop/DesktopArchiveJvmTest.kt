package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.archive.ArchiveIo
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveDataRoot
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.archive.sync.SyncSourceSnapshot
import com.xjtu.toolbox.desktop.archive.ArchiveCheck
import com.xjtu.toolbox.desktop.archive.DesktopArchiveHost
import com.xjtu.toolbox.desktop.archive.DesktopArchiveIo
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.dataFilesDir
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 桌面（jvm）档案宿主的验收。 */
class DesktopArchiveJvmTest {

    private fun withRoot(block: (File) -> Unit) {
        val root = Files.createTempDirectory("xjtu-desktop-archive").toFile()
        dataRootOverride = root
        keyValueStoreRootOverride = root
        try {
            block(root)
        } finally {
            dataRootOverride = null
            keyValueStoreRootOverride = null
        }
    }

    /** 端内全部 store 的投影（= 合并导入前后要比的那份「端内现状」）。 */
    private fun storesNow(): Map<String, StoreSnapshot?> {
        val backend = archiveStoreBackend()
        return backend.storeNames().associateWith { backend.readStore(it) }
    }


    @Test
    fun syncSnapshotCollectsOncePerCallAndRejectsAnAccountSwitch() {
        val previous = AccountContext.activeAccountId
        val calls = mutableListOf<Pair<String?, Boolean>>()
        try {
            AccountContext.activeAccountId = "first"
            val provider = DesktopArchiveHost.desktopSnapshotProvider { account, sessions ->
                calls += account to sessions
                if (calls.size == 3) AccountContext.activeAccountId = "third"
                SyncSourceSnapshot(emptyList(), emptyList(), emptyList())
            }
            provider.snapshot(includeSessions = true)
            AccountContext.activeAccountId = "second"
            provider.snapshot(includeSessions = false)
            assertEquals(listOf<Pair<String?, Boolean>>("first" to true, "second" to false), calls)
            assertFailsWith<IllegalStateException> { provider.snapshot(includeSessions = true) }
        } finally {
            AccountContext.activeAccountId = previous
        }
    }

    @Test
    fun `同步快照里不读的存储，也不从云端接收`() = withRoot {
        val suffix = AccountContext.suffixFor(STUDENT_ID)
        val skipped = listOf("jiaocai1_shelf" to "", "download_tasks" to "", "score_report" to suffix, "schedule_cache" to suffix)
        for ((base, owner) in skipped + ("course_colors" to suffix)) keyValueStore(base + owner).putString("k", "v")
        wipeSecureStore("xjtu_accounts")
        AccountStore().upsert(Account(accountId = STUDENT_ID, password = PASSWORD, lastUsedAt = FIXED_NOW), setActive = false)

        val provider = DesktopArchiveHost.desktopSnapshotProvider()
        val read = provider.snapshot(includeSessions = false).stores.map { it.rawName }
        for ((base, owner) in skipped) {
            assertFalse(base + owner in read)
            assertFalse(provider.acceptsStore(base, owner), base)
        }
        assertTrue("course_colors$suffix" in read)
        assertTrue(provider.acceptsStore("course_colors", suffix))
    }

    @Test
    fun `A13 端内 store 名与档案路径是纯字符串拼接（正向）`() = withRoot { root ->
        val suffix = AccountContext.suffixFor(STUDENT_ID)
        assertEquals("_2253415556", suffix, "后缀规则照 AccountContext.suffixFor 逐字")

        // 判据用一个**仍然走 `stores/`** 的账号档店来钉：课表缓存族已按 B-9 收成 `files/schedule/`，
        // 它在档案里不再有 `stores/schedule_cache.json` 这条路径（见下面那条端到端用例）。
        keyValueStore("course_colors$suffix").putString("高等数学", "#1F8A70")
        val physical = File(root, "course_colors_2253415556.properties")
        assertTrue(physical.exists(), "端内那份文件应当真的落在这个根下：${physical.absolutePath}")

        val accounts = listOf(ArchiveAccount(STUDENT_ID, suffix, "UNDERGRADUATE", FIXED_NOW))
        val archive = DesktopArchiveHost.buildArchive(
            accounts = accounts,
            stores = DesktopArchiveHost.readStores(archiveStoreBackend()),
            files = emptyList(),
            now = { FIXED_NOW },
        )

        val path = "accounts/$suffix/stores/course_colors.json"
        assertEquals("accounts/_2253415556/stores/course_colors.json", path, "A13 逐字")
        assertTrue(path in archive, "档案里应当有这条路径（实际：${archive.keys.sorted()}）")
    }

    @Test
    fun `A13 档案路径到数据根文件名是纯字符串拼接（反向两个方向）`() = withRoot { root ->
        val suffixes = listOf("_2253415556", "default", "_")

        // 档案路径 → 数据根文件名（只有 `stores/` 那一层才拼得出端内文件名）
        assertEquals(
            File(root, "course_colors_2253415556.properties"),
            DesktopArchiveIo.dataRootTarget(root, "accounts/_2253415556/stores/course_colors.json"),
        )
        assertEquals(
            File(root, "app_settings.properties"),
            DesktopArchiveIo.dataRootTarget(root, "global/stores/app_settings.json"),
        )
        assertNull(DesktopArchiveIo.dataRootTarget(root, "manifest.json"))
        assertNull(DesktopArchiveIo.dataRootTarget(root, "global/files/agent_sessions/index.json"))
        // B-9 之后课表族走文件层 ⇒ 它这一条也不该拼出端内 store 文件名
        assertNull(
            DesktopArchiveIo.dataRootTarget(
                root,
                "accounts/_2253415556/files/schedule/schedule_current_term.json",
            ),
        )

        // 数据根文件名 → 档案路径（拆分要靠后缀清单）
        assertEquals(
            "accounts/_2253415556/stores/course_colors.json",
            DesktopArchiveIo.storeArchivePath("course_colors_2253415556", suffixes),
        )
        assertEquals(
            "global/stores/app_settings.json",
            DesktopArchiveIo.storeArchivePath("app_settings", suffixes),
        )

        // 两个方向互为逆：拼出来的名字再拆回去还是同一条路径
        val path = "accounts/_2253415556/stores/course_colors.json"
        val file = DesktopArchiveIo.dataRootTarget(root, path)!!
        assertEquals(path, DesktopArchiveIo.storeArchivePath(file.name.removeSuffix(".properties"), suffixes))
    }

    @Test
    fun `A13 端到端：导出到数据根后，课表族只剩 files schedule 一份且值与原读法同源`() = withRoot { root ->
        wipeSecureStore("xjtu_accounts")
        val suffix = AccountContext.suffixFor(STUDENT_ID)
        wipeSecureStore(DesktopScheduleHost.SCHEDULE_CACHE_STORE + suffix)
        AccountStore().upsert(
            Account(
                accountId = STUDENT_ID,
                password = PASSWORD,
                lastUsedAt = FIXED_NOW,
            ),
            setActive = true,
        )
        val cache = KeyValueScheduleCacheStore(
            secureKeyValueStore(DesktopScheduleHost.SCHEDULE_CACHE_STORE + suffix),
            nowMs = { FIXED_NOW },
        )
        ScheduleCache.writeCurrentTerm(cache, "2026-2027-1")

        val outcome = DesktopArchiveHost.exportToDataRoot(now = { FIXED_NOW })
        assertTrue(outcome.directory.isDirectory, "目录形态（档案本体）：${outcome.directory}")
        assertTrue(outcome.zip.isFile, "zip 运输形态：${outcome.zip}")
        assertEquals(root.absolutePath, archiveDataRoot(), "档案落在本用例的隔离根里")
        assertEquals(dataFilesDir().absolutePath, archiveDataRoot(), "A13 前半：与 :data 的数据根同值")

        // 端内原读法读出来的值（不是从档案里读的）
        assertEquals("2026-2027-1", ScheduleCache.readCurrentTerm(cache))

        val archive = ArchiveIo.readDirectory(outcome.directory)

        // B-9 收口：课表族在档案里**只有** `files/schedule/` 这一份（不再在 stores 里出现第二遍）
        assertFalse(
            "accounts/$suffix/stores/${DesktopScheduleHost.SCHEDULE_CACHE_STORE}.json" in archive,
            "课表族的店不进 stores（实际：${archive.keys.sorted()}）",
        )
        val path = "accounts/$suffix/files/schedule/schedule_current_term.json"
        // 值本身是 AppJson 编出来的 JSON 串（原样搬运、不重新建模）⇒ 档案里是带引号的原文
        assertEquals("\"2026-2027-1\"", outcome.directory.resolve(path).readText(), "档案里那份值：$path")
        assertTrue(
            "schedule/schedule_current_term.json" in ArchiveCodec
                .decodeManifest(outcome.directory.resolve("manifest.json").readText()).files,
            "manifest 的 files 清单里应当有这一条",
        )
        // A10 的同一句话在文件层也成立：侧挂的 `#written_at` 不落成条目（年龄只在端内）
        assertTrue(
            archive.keys.none { it.endsWith(ArchiveCodec.WRITTEN_AT_SUFFIX) },
            "档案里不该出现 *${ArchiveCodec.WRITTEN_AT_SUFFIX} 的条目（A10）",
        )
    }


    // ── 导出形态：目录 / zip ────────────────────────────────────────────────

    @Test
    fun `导出到目录与 zip 两份产物都能原样读回`() = withRoot { root ->
        val store = keyValueStore("s5_io_plain")
        store.putString("default_tab", "HOME")
        val suffix = AccountContext.suffixFor(STUDENT_ID)
        wipeSecureStore(DesktopScheduleHost.SCHEDULE_CACHE_STORE + suffix)
        val cache = KeyValueScheduleCacheStore(
            secureKeyValueStore(DesktopScheduleHost.SCHEDULE_CACHE_STORE + suffix),
        )
        ScheduleCache.writeCurrentTerm(cache, "2026-2027-1")

        val archive = DesktopArchiveHost.buildArchive(
            accounts = listOf(ArchiveAccount(STUDENT_ID, suffix, "UNDERGRADUATE", FIXED_NOW)),
            stores = DesktopArchiveHost.readStores(archiveStoreBackend()),
            files = emptyList(),
            now = { FIXED_NOW },
        )

        val dir = File(root, "io-check")
        ArchiveIo.writeDirectory(archive, dir)
        assertEquals(archive, ArchiveIo.readDirectory(dir))

        val zip = ArchiveIo.zip(archive)
        assertEquals(archive, ArchiveIo.unzip(zip))
        assertEquals(zip.toList(), ArchiveIo.zip(archive).toList(), "zip 字节可复现（条目时间是固定值）")
    }

    // ── 数据根扫描 + 一次性导入的闸门 ───────────────────────────────

    @Test
    fun `数据根扫描：没有档案时静默跳过；自己导出的不进待导入，拷进来的才算`() = withRoot { root ->
        assertTrue(DesktopArchiveHost.pendingArchives().isEmpty())
        assertNull(DesktopArchiveHost.maybeImportPendingArchive(), "没档案 ⇒ 静默跳过")
        assertEquals("没有待导入的存档", importStatusText())

        DesktopArchiveHost.exportToDataRoot(now = { FIXED_NOW })
        assertTrue(DesktopArchiveHost.pendingArchives().isEmpty(), "本机导出放在 export/ 下，不该被当成待导入（#1014）")

        // 模拟从别处拷来的存档：目录形态与 zip 形态都放到数据根的扫描位置
        DesktopArchiveHost.archiveRoot().copyRecursively(root.resolve(DesktopArchiveHost.ARCHIVE_DIR))
        DesktopArchiveHost.archiveZip().copyTo(root.resolve(DesktopArchiveHost.ARCHIVE_ZIP_NAME))
        root.resolve(DesktopArchiveHost.ARCHIVE_DIR).setLastModified(FIXED_NOW + 1_000)
        root.resolve(DesktopArchiveHost.ARCHIVE_ZIP_NAME).setLastModified(FIXED_NOW)

        val pending = DesktopArchiveHost.pendingArchives().map { it.name }
        assertEquals(listOf(DesktopArchiveHost.ARCHIVE_DIR, DesktopArchiveHost.ARCHIVE_ZIP_NAME), pending, "新拷进来的在前")

        // 目录形态与 zip 形态各自都自校验通过（zip 走的是真解包）
        val directory = DesktopArchiveHost.checkArchive(DesktopArchiveHost.archiveRoot())
        assertTrue(directory is ArchiveCheck.Ok, "目录形态自校验：$directory")
        assertTrue(DesktopArchiveHost.checkArchive(DesktopArchiveHost.archiveZip()) is ArchiveCheck.Ok)
        assertTrue(
            DesktopArchiveHost.archiveRoot().resolve("manifest.json").readText().isNotBlank(),
            "目录形态里得有 manifest.json：${root.absolutePath}",
        )

        val text = importStatusText()
        assertTrue(text.startsWith("存档 ${DesktopArchiveHost.ARCHIVE_DIR}"), text)
        assertTrue(text.contains("导入完成"), text)
    }


    @Test
    fun `A8 凭据族默认不进档案、点名列进 redacted，noAccount 如实置位`() = withRoot {
        wipeSecureStore("xjtu_credentials")
        wipeSecureStore("github_community")
        secureKeyValueStore("xjtu_credentials").putString("password", PASSWORD)
        secureKeyValueStore("github_community").putString("token", "t")
        val plain = keyValueStore("s5_a8_plain")
        plain.putString("dark_mode", "light")

        val archive = DesktopArchiveHost.buildArchive(
            accounts = emptyList(),
            stores = DesktopArchiveHost.readStores(archiveStoreBackend()),
            files = emptyList(),
            now = { FIXED_NOW },
        )
        val manifest = ArchiveCodec.decodeManifest(archive.getValue("manifest.json"))

        assertFalse("global/stores/xjtu_credentials.json" in archive, "凭据族默认不写")
        assertFalse("global/stores/github_community.json" in archive)
        assertTrue("global/stores/xjtu_credentials.json" in manifest.redacted)
        assertTrue("global/stores/github_community.json" in manifest.redacted)
        assertTrue(manifest.noAccount, "没有账号 ⇒ noAccount=true")
        assertTrue("global/stores/s5_a8_plain.json" in archive, "非凭据族的 global store 照写")
        assertEquals(listOf("s5_a8_plain"), manifest.stores)
    }

    private companion object {
        const val STUDENT_ID = "2253415556"
        const val PASSWORD = "s5-test-password"
        const val FIXED_NOW = 1_760_000_000_000L
    }
}
