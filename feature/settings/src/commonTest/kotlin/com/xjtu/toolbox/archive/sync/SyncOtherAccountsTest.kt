package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.agent.AgentSession
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 几台设备共用一份云端备份、登录的账号不一样：没在本机登录的账号，内容一样都不能少。 */
class SyncOtherAccountsTest {
    private val a = ArchiveAccount("2210000001", "_2210000001", "UNDERGRADUATE", 1_000L)
    private val b = ArchiveAccount("2210000002", "_2210000002", "POSTGRADUATE", 2_000L)
    private val config = WebDavConfig("https://dav.example.com", "dzhz-sync", "alice", "dummy-pw")
    private val destination = "https://dav.example.com|dzhz-sync|alice"
    private val zip = JsonZipCodec()
    private val transport = FakeSyncTransport()

    private val convoPath = "agent_sessions/convo_1.json"
    private val indexPath = "agent_sessions/index.json"
    private val memory = "agent_memory"
    private val friends = "friend_timetables"

    private fun convo(account: ArchiveAccount, text: String = "你好") =
        """{"messages":[{"role":"user","content":"${account.accountId}$text"}],"llmHistory":"[]"}"""

    private fun index(updatedAt: Long = 10L) =
        AppJson.encodeToString(listOf(AgentSession(id = "1", title = "对话", updatedAt = updatedAt)))

    private fun course(accountId: String, location: String = "") = JsonObject(
        mapOf(
            "accountId" to JsonPrimitive(accountId), "courseName" to JsonPrimitive("自习$accountId"),
            "termCode" to JsonPrimitive("2026-2027-1"), "dayOfWeek" to JsonPrimitive(1), "startSection" to JsonPrimitive(1),
            "endSection" to JsonPrimitive(2), "weekBits" to JsonPrimitive("1"), "createdAt" to JsonPrimitive(5),
            "location" to JsonPrimitive(location),
        ),
    )

    /** 行的自增 id 是各设备自己的，比内容时不看。 */
    private fun List<JsonObject>.of(accountId: String): List<JsonObject> =
        filter { AccountDevice.ownerOf(it) == accountId }.map { JsonObject(it - "id") }

    private fun AccountDevice.fill(account: ArchiveAccount) {
        files[account.suffix to indexPath] = index()
        files[account.suffix to convoPath] = convo(account)
        rows = rows + course(account.accountId)
        avatars[account.suffix] = account.accountId.encodeToByteArray()
        stores[memory + account.suffix] = StoreSnapshot(memory + account.suffix, mapOf("facts" to StoreValue.S(account.accountId)))
        val shared = stores[friends]?.keys.orEmpty()
        stores[friends] = StoreSnapshot(friends, shared + ("list${account.suffix}" to StoreValue.S(account.accountId)))
    }

    private fun AccountDevice.wipe(account: ArchiveAccount) {
        files.keys.removeAll { it.first == account.suffix }
        rows = rows.filterNot { AccountDevice.ownerOf(it) == account.accountId }
        avatars.remove(account.suffix)
        stores.remove(memory + account.suffix)
        stores[friends]?.let { stores[friends] = it.copy(keys = it.keys - "list${account.suffix}") }
    }

    private fun AccountDevice.assertHas(account: ArchiveAccount) {
        assertEquals(convo(account), files[account.suffix to convoPath])
        assertEquals(index(), files[account.suffix to indexPath])
        assertEquals(listOf(course(account.accountId)), rows.of(account.accountId))
        assertContentEquals(account.accountId.encodeToByteArray(), avatars[account.suffix])
        assertEquals(StoreValue.S(account.accountId), stores[memory + account.suffix]?.keys?.get("facts"))
        assertEquals(StoreValue.S(account.accountId), stores[friends]?.keys?.get("list${account.suffix}"))
    }

    private fun AccountDevice.assertHasNothingOf(account: ArchiveAccount) {
        assertTrue(files.keys.none { it.first == account.suffix })
        assertTrue(rows.of(account.accountId).isEmpty())
        assertTrue(account.suffix !in avatars)
        assertTrue(memory + account.suffix !in stores)
        assertTrue("list${account.suffix}" !in stores[friends]?.keys.orEmpty())
    }

    private fun state() = checkNotNull(SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes))

    private suspend fun cloud(): Map<String, String> =
        zip.decode(transport.objects.getValue(state().sharedPath).bytes).mapValues { it.value.decodeToString() }

    private suspend fun cloudRows(): List<JsonObject> =
        cloud()[ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL)]
            ?.let { text -> (AppJson.parseToJsonElement(text) as JsonArray).map { it as JsonObject } }.orEmpty()

    private suspend fun cloudStore(base: String, suffix: String): Map<String, StoreValue> =
        cloud()[ArchivePaths.storePath(base, suffix)]?.let { ArchiveCodec.decodeStore(it).snapshot.keys }.orEmpty()

    private suspend fun assertCloudHasSessions(account: ArchiveAccount) {
        assertEquals(convo(account), cloud()[ArchivePaths.filePath(account.suffix, convoPath)])
        assertEquals(index(), cloud()[ArchivePaths.filePath(account.suffix, indexPath)])
    }

    private suspend fun assertCloudHasRows(account: ArchiveAccount) =
        assertEquals(listOf(course(account.accountId)), cloudRows().of(account.accountId))

    private suspend fun assertCloudHasStores(account: ArchiveAccount) {
        assertEquals(mapOf<String, StoreValue>("facts" to StoreValue.S(account.accountId)), cloudStore(memory, account.suffix))
        assertEquals(StoreValue.S(account.accountId), cloudStore(friends, "")["list${account.suffix}"])
    }

    private fun assertCloudHasAvatar(account: ArchiveAccount) {
        val path = ArchivePaths.filePath(account.suffix, ArchiveBinaryPaths.CUSTOM_AVATAR_REL)
        assertEquals(Sha256.hex(account.accountId.encodeToByteArray()), state().blobs.values.singleOrNull { it.key == path }?.sha256)
    }

    private suspend fun assertCloudHas(account: ArchiveAccount) {
        assertCloudHasSessions(account)
        assertCloudHasRows(account)
        assertCloudHasStores(account)
        assertCloudHasAvatar(account)
        assertTrue(account.accountId in state().accountIds)
    }

    /** 直接改云端快照，模拟别的端写上去的内容。 */
    private suspend fun editCloud(
        accountIds: List<String> = state().accountIds,
        edit: (Map<String, ByteArray>) -> Map<String, ByteArray>,
    ) {
        val old = state()
        val bytes = zip.encode(edit(zip.decode(transport.objects.getValue(old.sharedPath).bytes)))
        val path = SyncPaths.sharedSnapshotPath(old.rev + 1, "other", Sha256.hex(bytes))
        transport.putDirect(path, bytes)
        val next = old.copy(accountIds = accountIds, rev = old.rev + 1, sharedPath = path, sharedSha256 = Sha256.hex(bytes))
        transport.putDirect(SyncPaths.STATE_FILE, AppJson.encodeToString(next).encodeToByteArray())
    }

    private class Client(val device: AccountDevice, val baseline: MemoryBaselineStorage, val engine: UnifiedSyncEngine) {
        /** 登录的账号和云端不一样，要用户确认过才继续。 */
        suspend fun sync() {
            val outcome = engine.syncNow(SyncTrigger.MANUAL_SYNC, force = true)
            assertTrue(outcome is SyncOutcome.Synced || outcome is SyncOutcome.UpToDate, outcome.toString())
        }
    }

    private fun client(name: String, device: AccountDevice): Client {
        var now = 1_760_000_000_000L
        val baseline = MemoryBaselineStorage()
        val engine = UnifiedSyncEngine(
            formFactor = DeviceFormFactor.MOBILE_COMPACT,
            deviceId = name,
            transport = transport,
            loadConfig = { config },
            loadOptions = { SyncOptions(enabled = true, wifiOnly = false) },
            provider = device,
            zipCodec = zip,
            baselineStorage = baseline,
            rollbackStorage = MemoryRollbackStorage(),
            nowMs = { now++ },
        )
        return Client(device, baseline, engine)
    }

    /** 旧版本存下来的基线没有记「当时本机有哪些账号」。 */
    private fun Client.useBaselineFromOldVersion() {
        val text = AppJson.encodeToString(checkNotNull(baseline.load(destination)))
        val fields = AppJson.parseToJsonElement(text) as JsonObject
        baseline.save(destination, AppJson.decodeFromString(JsonObject(fields - "localAccountIds").toString()))
    }

    private suspend fun homeWithBoth(): Client = client("home", AccountDevice(listOf(a, b)).apply { fill(a); fill(b) }).also { it.sync() }

    @Test
    fun `没登录的账号的小岱对话和索引，连续同步后仍在云端，也不会从其他设备上删掉`() = runTest {
        val home = homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        repeat(2) { phone.sync() }
        assertCloudHasSessions(b)
        home.sync()
        home.device.assertHas(b)
    }

    @Test
    fun `没登录的账号的自建日程，连续同步后仍在云端，也不会从其他设备上删掉`() = runTest {
        val home = homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        repeat(2) { phone.sync() }
        assertCloudHasRows(b)
        home.sync()
        home.device.assertHas(b)
    }

    @Test
    fun `没登录的账号按后缀存的键值和头像，连续同步后仍在云端，也不会从其他设备上删掉`() = runTest {
        val home = homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a), perAccountStores = listOf(memory)))
        repeat(2) { phone.sync() }
        assertCloudHasStores(b)
        assertCloudHasAvatar(b)
        home.sync()
        home.device.assertHas(b)
    }

    @Test
    fun `账号不一致时先要确认，每次确认后继续同步都不丢没登录的账号`() = runTest {
        homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        repeat(3) {
            val before = transport.objects.getValue(SyncPaths.STATE_FILE).bytes
            assertIs<SyncOutcome.NeedsConfirmation>(phone.engine.syncNow(SyncTrigger.MANUAL_SYNC))
            assertContentEquals(before, transport.objects.getValue(SyncPaths.STATE_FILE).bytes)
            phone.device.stores["app_settings"] = StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("第$it 次")))
            phone.sync()
        }
        assertCloudHas(a)
        assertCloudHas(b)
        phone.device.assertHas(a)
        phone.device.assertHasNothingOf(b)
    }

    @Test
    fun `本机不认识的文件连续同步后仍在云端`() = runTest {
        homeWithBoth()
        val note = ArchivePaths.filePath(a.suffix, "notes/1.json")
        editCloud { it + (note to "随手记".encodeToByteArray()) }
        val phone = client("phone", AccountDevice(listOf(a)))
        repeat(2) {
            phone.device.stores["app_settings"] = StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("第$it 次")))
            phone.sync()
        }
        assertEquals("随手记", cloud()[note])
    }

    @Test
    fun `没登录的账号有本机解不开的存储时，照常同步并原样留在云端`() = runTest {
        homeWithBoth()
        val path = ArchivePaths.storePath("future_store", b.suffix)
        // 值的类型是更新的版本才有的
        val content = """{"store":"future_store","suffix":"${b.suffix}","keys":{"k":{"t":"new","v":1}}}"""
        editCloud { it + (path to content.encodeToByteArray()) }
        val phone = client("phone", AccountDevice(listOf(a)).apply { fill(a) })
        phone.device.stores["app_settings"] = StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")))
        phone.sync()
        assertEquals(content, cloud()[path])
        assertEquals(mapOf<String, StoreValue>("dark_mode" to StoreValue.S("dark")), cloudStore("app_settings", ""))
    }

    @Test
    fun `自己删掉的内容仍会同步到其他设备，别的账号不受影响`() = runTest {
        homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        val tablet = client("tablet", AccountDevice(listOf(a)))
        phone.sync()
        tablet.sync()
        tablet.device.assertHas(a)

        phone.device.wipe(a)
        phone.device.files[a.suffix to indexPath] = "[]"
        phone.sync()
        tablet.sync()
        assertEquals(null, tablet.device.files[a.suffix to convoPath])
        assertEquals("[]", tablet.device.files[a.suffix to indexPath])
        assertTrue(tablet.device.rows.isEmpty())
        assertTrue(tablet.device.avatars.isEmpty())
        assertTrue(tablet.device.stores.values.all { it.keys.isEmpty() })
        assertCloudHas(b)
    }

    @Test
    fun `没写账号的日程归本机，删掉后同步删除`() = runTest {
        val home = homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)).apply { rows = listOf(course("")) })
        phone.sync()
        home.sync()
        assertEquals(listOf(course("")), home.device.rows.of(""))

        phone.device.rows = phone.device.rows.filterNot { AccountDevice.ownerOf(it).isEmpty() }
        phone.sync()
        home.sync()
        assertTrue(home.device.rows.of("").isEmpty())
        assertCloudHasRows(a)
        assertCloudHasRows(b)
    }

    @Test
    fun `两台设备各登录一个账号，轮流同步互不影响`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a)).apply { fill(a) })
        val tablet = client("tablet", AccountDevice(listOf(b)).apply { fill(b) })
        repeat(3) {
            phone.sync()
            tablet.sync()
        }
        assertCloudHas(a)
        assertCloudHas(b)
        phone.device.assertHas(a)
        phone.device.assertHasNothingOf(b)
        tablet.device.assertHas(b)
        tablet.device.assertHasNothingOf(a)
    }

    @Test
    fun `删除账号但保留本地数据后，云端不删；重新登录以云端较新的内容为准`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a, b)).apply { fill(a); fill(b) })
        phone.sync()
        phone.device.saved = listOf(a)
        repeat(2) { phone.sync() }
        assertCloudHas(a)
        assertCloudHas(b)

        // 这期间另一台设备改了这个账号的日程和对话
        val tablet = client("tablet", AccountDevice(listOf(b)))
        tablet.sync()
        tablet.device.rows = listOf(course(b.accountId, "主楼"))
        tablet.device.files[b.suffix to convoPath] = convo(b, "新消息")
        tablet.device.files[b.suffix to indexPath] = index(updatedAt = 20L)
        tablet.sync()

        phone.device.saved = listOf(a, b)
        phone.sync()
        phone.device.assertHas(a)
        assertEquals(convo(b, "新消息"), phone.device.files[b.suffix to convoPath])
        assertEquals(listOf(course(b.accountId, "主楼")), phone.device.rows.of(b.accountId))
        assertEquals(listOf(course(b.accountId, "主楼")), cloudRows().of(b.accountId))
    }

    @Test
    fun `删除账号和本地数据后，云端不删，重新登录能取回`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a, b)).apply { fill(a); fill(b) })
        phone.sync()
        // 各端删除账号时都会作废同步记录
        phone.device.wipe(b)
        phone.device.saved = listOf(a)
        phone.baseline.clear(destination)
        repeat(2) { phone.sync() }
        assertCloudHas(b)
        phone.device.assertHasNothingOf(b)

        phone.device.saved = listOf(a, b)
        phone.sync()
        phone.device.assertHas(a)
        phone.device.assertHas(b)
    }

    @Test
    fun `换成另一个账号后同步，两个账号的内容都在`() = runTest {
        homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        phone.sync()
        phone.device.saved = listOf(b)
        repeat(2) { phone.sync() }
        phone.device.assertHas(b)
        assertCloudHas(a)
        phone.device.saved = listOf(a)
        repeat(2) { phone.sync() }
        phone.device.assertHas(a)
        assertCloudHas(a)
        assertCloudHas(b)
    }

    @Test
    fun `旧版本已把别的账号写进本机和基线，升级后第一次同步不删云端`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a, b)).apply { fill(a); fill(b) })
        phone.sync()
        phone.device.saved = listOf(a)
        phone.useBaselineFromOldVersion()
        repeat(2) { phone.sync() }
        assertCloudHas(a)
        assertCloudHas(b)
    }

    @Test
    fun `旧版本已从云端误删的内容，在保有它的设备升级后不会跟着删，并补回云端`() = runTest {
        val home = homeWithBoth()
        home.useBaselineFromOldVersion()
        editCloud { entries ->
            val rows = ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL)
            entries.filterKeys { b.suffix !in it } + (rows to JsonArray(listOf(course(a.accountId))).toString().encodeToByteArray())
        }
        home.sync()
        home.device.assertHas(b)
        assertCloudHas(b)
    }

    @Test
    fun `只有一个账号的旧基线，云端内容被别的账号的旧版设备误删后，升级不会删掉本机最后一份`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a)).apply { fill(a) })
        phone.sync()
        phone.useBaselineFromOldVersion()
        editCloud(listOf(a.accountId, b.accountId)) { entries ->
            entries.filterKeys { a.suffix !in it } +
                (ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL) to "[]".encodeToByteArray())
        }
        phone.sync()
        phone.device.assertHas(a)
        assertCloudHas(a)
    }

    @Test
    fun `旧版本的基线里没有的账号，升级后登录也能取回`() = runTest {
        homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        phone.sync()
        phone.useBaselineFromOldVersion()
        phone.device.saved = listOf(a, b)
        phone.sync()
        phone.device.assertHas(b)
    }

    @Test
    fun `旧基线只有整段日程没有按行的记录时，同一条日程以云端为准`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a)).apply { rows = listOf(course(a.accountId, "新地点")) })
        phone.sync()
        val serve = client("serve", AccountDevice(listOf(a)).apply { rows = listOf(course(a.accountId, "旧地点")) })
        val store = ArchiveRowFamilies.Family.CUSTOM_COURSES.key
        serve.baseline.save(
            destination,
            SyncBaseline(rev = 1L, accountIds = listOf(a.accountId), keys = mapOf(SyncValueCodec.entryKey(store, store) to BaselineKeyEntry("h"))),
        )
        serve.sync()
        assertEquals(listOf(course(a.accountId, "新地点")), serve.device.rows.of(a.accountId))
        assertEquals(listOf(course(a.accountId, "新地点")), cloudRows().of(a.accountId))
    }

    @Test
    fun `同步中途移除账号，云端不删它的内容`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a, b)).apply { fill(a); fill(b) })
        fun removeB() {
            phone.device.saved = listOf(a)
            phone.device.wipe(b)
        }
        transport.onAfterStatePut = { transport.onAfterStatePut = null; removeB() }
        phone.sync()
        assertEquals(listOf(a.accountId), phone.baseline.load(destination)?.localAccountIds)
        assertCloudHas(b)

        // 已经取回云端内容、还没合并时移除
        phone.device.saved = listOf(a, b)
        phone.sync()
        phone.device.assertHas(b)
        phone.device.stores["app_settings"] = StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")))
        transport.onGetShared = { transport.onGetShared = null; removeB() }
        phone.sync()
        phone.sync()
        assertCloudHas(a)
        assertCloudHas(b)
        phone.device.assertHasNothingOf(b)
    }

    @Test
    fun `同步中途登录账号，这一轮就取回它的内容`() = runTest {
        homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        transport.onGetShared = { transport.onGetShared = null; phone.device.saved = listOf(a, b) }
        phone.sync()
        phone.device.assertHas(a)
        phone.device.assertHas(b)
        assertCloudHas(b)
    }

    @Test
    fun `本机没有账号时同步，云端各账号的内容不动`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a, b)).apply { fill(a); fill(b) })
        phone.sync()
        phone.device.saved = emptyList()
        repeat(2) { phone.sync() }
        assertCloudHas(a)
        assertCloudHas(b)
    }

    @Test
    fun `撤销上次同步后再同步，没登录的账号不受影响`() = runTest {
        homeWithBoth()
        val phone = client("phone", AccountDevice(listOf(a)))
        phone.sync()
        phone.engine.undoLastAutoSync().getOrThrow()
        phone.sync()
        assertCloudHas(b)
    }

    @Test
    fun `基线的键坏了认不出来时，不推断删除`() = runTest {
        val phone = client("phone", AccountDevice(listOf(a)).apply { fill(a) })
        phone.sync()
        val good = checkNotNull(phone.baseline.load(destination))
        fun <V> Map<String, V>.broken() = mapKeys { "坏" + it.key }
        phone.baseline.save(
            destination,
            good.copy(
                keys = good.keys.broken(), files = good.files.broken(),
                binaryHashes = good.binaryHashes.broken(), rowHashes = good.rowHashes.broken(),
            ),
        )
        phone.device.wipe(a)
        phone.sync()
        phone.device.assertHas(a)
        assertCloudHas(a)
    }
}
