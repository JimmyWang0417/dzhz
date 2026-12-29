package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ProtectedKeyValueStore
import com.xjtu.toolbox.platform.SecretProtectionException
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.platform.XorSecretProtector
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.jvmFileKeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.wipeSecureStore
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 多账号那张表的落盘口径（`secureKeyValueStore`）。 */
class AccountStoreJvmTest {

    /** 按老存储名 `xjtu_accounts` 直接开一份，确认老数据仍读得到。 */
    private lateinit var raw: KeyValueStore
    private lateinit var root: File
    private var previousRoot: File? = null

    @BeforeTest
    fun setUp() {
        previousRoot = dataRootOverride
        root = Files.createTempDirectory("xjtu-account-store-test").toFile()
        dataRootOverride = root
        raw = secureKeyValueStore("xjtu_accounts")
    }

    @AfterTest
    fun tearDown() {
        try {
            wipeSecureStore("xjtu_accounts")
        } finally {
            dataRootOverride = previousRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun onlyActiveAccountRequiresAnIntactSingleAccountTable() {
        val store = AccountStore()
        assertFalse(store.isOnlyActiveAccount("alice"))
        store.upsert(Account("alice"), setActive = true)
        assertTrue(store.isOnlyActiveAccount("alice"))
        assertFalse(store.isOnlyActiveAccount("bob"))
        store.upsert(Account("bob"))
        assertFalse(store.isOnlyActiveAccount("alice"))
        raw.putString("accounts", """[{"accountId":"alice"},{}]""")
        assertFalse(runCatching { store.isOnlyActiveAccount("alice") }.getOrDefault(false))
    }

    @Test
    fun `解码：坏条目只丢自己，缺学号的丢掉，认不出的枚举落回默认`() {
        val rawJson = """[
            {"accountId":"2210000001","password":"p","accountType":"POSTGRADUATE","nickname":"张三","rsaKeyTime":1,"lastUsedAt":2},
            {"password":"no-id"},
            {"accountId":"2210000002","password":"q","accountType":"SOMETHING_NEW"},
            {"accountId":{"broken":true}}
        ]"""
        val accounts = AccountStore.decodeAccounts(rawJson)
        assertEquals(listOf("2210000001", "2210000002"), accounts.map { it.accountId })
        assertEquals(AccountType.POSTGRADUATE, accounts[0].accountType)
        assertEquals("张三", accounts[0].nickname)
        // 认不出的枚举值落回默认
        assertEquals(AccountType.UNDERGRADUATE, accounts[1].accountType)
    }

    @Test
    fun `整表坏掉时不抛，回空表`() {
        assertEquals(emptyList(), AccountStore.decodeAccounts("not json at all"))
        assertEquals(emptyList(), AccountStore.decodeAccounts("{}"))
    }

    @Test
    fun `坏条目不妨碍展示，恢复完整表后可以登录改密和删号`() {
        val store = AccountStore()
        val damaged = """[{"password":"no-id"},{"accountId":"2210000001","password":"p"}]"""
        raw.putString("accounts", damaged)
        assertEquals(listOf("2210000001"), store.list().map { it.accountId })
        assertFailsWith<SecureStoreUnavailable> { store.upsert(Account(accountId = "2210000002")) }
        assertEquals(damaged, raw.getString("accounts"))
        raw.putString("accounts", """[{"accountId":"2210000001","password":"p"}]""")
        store.upsert(Account(accountId = "2210000002", password = "q"), setActive = true)
        assertEquals("n", store.update("2210000001") { it.copy(password = "n") }?.password)
        store.remove("2210000001")
        assertEquals(listOf("2210000002"), store.list().map { it.accountId })
    }

    @Test
    fun `upsert 落盘并可选设为激活，update 只改指定字段`() {
        val store = AccountStore()
        assertTrue(store.isEmpty())
        store.upsert(Account(accountId = "2210000001", password = "p"), setActive = true)
        store.upsert(Account(accountId = "2210000002", password = "q"))

        assertEquals(listOf("2210000001", "2210000002"), store.list().map { it.accountId })
        assertEquals("2210000001", store.activeAccountId())
        assertTrue(store.activeAccount()?.password == "p", "激活账号的密码应保持")

        // 同一 accountId 再 upsert 是替换而不是追加
        store.upsert(Account(accountId = "2210000001", password = "p2", nickname = "李四"))
        assertEquals(2, store.list().size)
        assertEquals("李四", store.get("2210000001")?.nickname)

        val updated = store.update("2210000002") { it.copy(lastUsedAt = 7L) }
        assertEquals(7L, updated?.lastUsedAt)
        assertTrue(store.get("2210000002")?.password == "q", "更新其他字段应保留密码")
        assertTrue(store.update("2210999999") { it } == null)
    }

    @Test
    fun `删掉当前激活账号时激活指针一并清掉`() {
        val store = AccountStore()
        store.upsert(Account(accountId = "2210000001", password = "p"), setActive = true)
        store.upsert(Account(accountId = "2210000002", password = "q"))

        store.setActive("2210000002")
        assertEquals("2210000002", AccountStore().activeAccount()?.accountId)
        store.setActive("2210000001")
        assertEquals("2210000001", AccountStore().activeAccount()?.accountId)

        store.remove("2210000001")
        assertEquals(listOf("2210000002"), store.list().map { it.accountId })
        assertNull(store.activeAccountId())
        assertTrue(store.activeAccount() == null)

        // 删的不是激活账号时，指针不动
        store.setActive("2210000002")
        store.remove("2210999999")
        assertEquals("2210000002", store.activeAccountId())
    }

    @Test
    fun `写入的就是迁移闸门与键名那一份，换一份实例读得到同一张表`() {
        val store = AccountStore()
        store.upsert(Account(accountId = "2210000001", password = "p"), setActive = true)
        assertFalse(store.migrationDone)

        assertEquals("2210000001", raw.getString("active_account"))
        assertTrue(raw.getString("accounts")!!.contains("2210000001"))
        assertEquals(false, raw.getBoolean("migration_done", false))

        store.migrationDone = true
        assertTrue(AccountStore().migrationDone)
        // 新实例（同一份文件）看到同一张表
        assertEquals(listOf("2210000001"), AccountStore().list().map { it.accountId })

        store.clearActive()
        assertNull(AccountStore().activeAccountId())
    }

    @Test
    fun unreadableCiphertextIsPreservedWithoutBlockingAccountDisplay() {
        val disk = jvmFileKeyValueStore(File(root, "xjtu_accounts.properties"))
        val protectedPrefs = ProtectedKeyValueStore(disk, XorSecretProtector(), setOf("accounts"))
        val readable = AccountStore { protectedPrefs }
        val original = Account(accountId = "fixture-old", password = "synthetic-old")
        readable.upsert(original, setActive = true)
        val sealed = disk.getString("accounts")
        assertTrue(sealed != null && original.password !in sealed, "应保存密文")

        // 默认存储没有测试保护器，读这张表会失败。
        val unreadable = AccountStore()
        assertTrue(unreadable.list().isEmpty())
        assertTrue(unreadable.get(original.accountId) == null)
        assertTrue(unreadable.activeAccount() == null)
        assertTrue(unreadable.update(original.accountId) { error("读失败时不能执行更新") } == null)
        assertFailsWith<SecretProtectionException> {
            unreadable.upsert(Account(accountId = "fixture-new"), setActive = true)
        }
        assertEquals(original.accountId, unreadable.activeAccountId())
        assertTrue(disk.getString("accounts") == sealed, "新增失败后须保留原密文")

        unreadable.remove(original.accountId)
        assertNull(unreadable.activeAccountId())
        assertTrue(disk.getString("accounts") == sealed, "删除时读失败也须保留原密文")
        assertTrue(readable.get(original.accountId)?.password == original.password, "恢复读取后旧凭据应仍然可用")
    }

    @Test
    fun partialOrCorruptTablesCannotBeReplacedByAnEdit() {
        val store = AccountStore()
        for (input in listOf("{}", "truncated", """[{"accountId":"a"},{"accountId":{}}]""")) {
            raw.putString("accounts", input)
            assertFailsWith<SecureStoreUnavailable> { store.upsert(Account(accountId = "b")) }
            assertFailsWith<SecureStoreUnavailable> { store.remove("a") }
            assertFailsWith<SecureStoreUnavailable> { store.update("a") { it } }
            assertTrue(raw.getString("accounts") == input)
        }
    }

    @Test
    fun accessDenialIsNotAnEmptyAccountTable() {
        val existing = AccountStore()
        existing.upsert(Account(accountId = "fixture-present"), setActive = true)
        val denied = AccountStore {
            object : KeyValueStore by raw {
                override fun getString(key: String): String? = throw SecureStoreUnavailable("query", 201)
            }
        }
        assertFailsWith<SecureStoreUnavailable> { denied.list() }
        assertFailsWith<SecureStoreUnavailable> { denied.isEmpty() }
        assertFailsWith<SecureStoreUnavailable> { denied.remove("fixture-present") }
        assertFailsWith<SecureStoreUnavailable> { denied.update("fixture-present") { it } }
        assertFailsWith<SecureStoreUnavailable> { denied.upsert(Account(accountId = "fixture-replacement")) }
        assertEquals(listOf("fixture-present"), existing.list().map { it.accountId })
        assertEquals("fixture-present", existing.activeAccountId())
    }

    @Test
    fun rejectedTableWritesPreserveAccountAndActivePointer() {
        val store = AccountStore()
        val original = Account(accountId = "fixture-old", password = "synthetic-old")
        store.upsert(original, setActive = true)
        val oldValue = raw.getString("accounts")
        val rejecting = AccountStore {
            object : KeyValueStore by raw {
                override fun putString(key: String, value: String?) {
                    if (key == "accounts") throw AccessDeniedException("synthetic account table")
                    raw.putString(key, value)
                }
            }
        }

        assertFailsWith<AccessDeniedException> {
            rejecting.upsert(Account(accountId = "fixture-new"), setActive = true)
        }
        assertFailsWith<AccessDeniedException> {
            rejecting.update(original.accountId) { it.copy(nickname = "fixture-update") }
        }
        assertFailsWith<AccessDeniedException> { rejecting.remove(original.accountId) }
        assertTrue(raw.getString("accounts") == oldValue, "拒绝写入后须保留原表")
        assertEquals(original.accountId, AccountStore().activeAccountId())
        assertTrue(store.get(original.accountId)?.password == original.password, "拒绝写入后须保留旧凭据")
    }

    @Test
    fun concurrentUpdatesFromDifferentInstancesPreserveBothChanges() {
        val first = AccountStore()
        val second = AccountStore()
        first.upsert(Account(accountId = "A"))
        first.upsert(Account(accountId = "B"))
        val insideUpdate = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val firstThread = AtomicLong()
        val secondThread = AtomicLong()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val a = pool.submit {
                firstThread.set(Thread.currentThread().id)
                first.update("A") {
                    insideUpdate.countDown()
                    check(resume.await(15, TimeUnit.SECONDS))
                    it.copy(nickname = "first")
                }
            }
            assertTrue(insideUpdate.await(5, TimeUnit.SECONDS))
            val b = pool.submit {
                secondThread.set(Thread.currentThread().id)
                secondStarted.countDown()
                second.update("B") { it.copy(nickname = "second") }
            }
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS))
            // A 已读出旧表并暂停。等 B 确实完成写入，或确实被 A 的锁挡住，
            // 不用固定的睡眠时间猜测 B 是否已经执行。
            try {
                val threads = ManagementFactory.getThreadMXBean()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!b.isDone) {
                    val info = threads.getThreadInfo(secondThread.get())
                    if (info?.lockOwnerId == firstThread.get()) break
                    check(System.nanoTime() < deadline) { "第二个修改未完成，也没有等待第一个修改的锁" }
                    Thread.sleep(1)
                }
            } finally {
                resume.countDown()
            }
            a.get(5, TimeUnit.SECONDS)
            b.get(5, TimeUnit.SECONDS)
            assertEquals("first", first.get("A")?.nickname)
            assertEquals("second", first.get("B")?.nickname)
        } finally {
            resume.countDown()
            pool.shutdownNow()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }
    }
}
