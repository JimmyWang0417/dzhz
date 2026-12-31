package com.xjtu.toolbox.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `keyValueStore(name)` 的 jvm actual 真落盘的守卫。 */
class KeyValueStoreJvmTest {

    private fun withTempRoot(block: (File) -> Unit) {
        val root = Files.createTempDirectory("xjtu-kv-root").toFile()
        keyValueStoreRootOverride = root
        try {
            block(root)
        } finally {
            keyValueStoreRootOverride = null
        }
    }

    @Test
    fun `第二实例从磁盘读回：写进去之后新开一份能读到同一个值`() = withTempRoot { root ->
        val name = "second_instance_roundtrip"
        val first = keyValueStore(name)
        first.putString("k", "v1")
        first.putInt("i", 42)
        first.putBoolean("b", true)
        first.putStringSet("s", setOf("a", "b"))

        val second = newJvmFileKeyValueStore(name)
        assertEquals("v1", second.getString("k"))
        assertEquals(42, second.getInt("i", -1))
        assertEquals(true, second.getBoolean("b", false))
        assertEquals(setOf("a", "b"), second.getStringSet("s"))
    }

    @Test
    fun `落盘文件确实存在且权限是 0600`() = withTempRoot { root ->
        val name = "permission_check"
        keyValueStore(name).putString("k", "v")

        val file = File(root, "$name.properties")
        assertTrue(file.exists(), "应当真的在临时根里写出 $name.properties")
        // 0600 只在能读到权限时断言：Windows 上 setPosixFilePermissions 抛 UnsupportedOperationException。
        if (Files.getFileStore(file.toPath()).supportsFileAttributeView("posix")) {
            assertEquals(
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(file.toPath()),
            )
        }
    }

    @Test
    fun `keys 列出本 store 的键，clear 之后为空`() = withTempRoot {
        val store = keyValueStore("keys_listing")
        store.clear()
        store.putString("a", "1")
        store.putInt("b", 2)
        store.putBoolean("c", true)
        assertEquals(setOf("a", "b", "c"), store.keys())
        store.remove("b")
        assertEquals(setOf("a", "c"), store.keys())
        store.clear()
        assertTrue(store.keys().isEmpty(), "清空之后不该还能列出键")
    }

    @Test
    fun replaceAllDurablyCommitsMultiEntryAndEmptySnapshotsOnce() = withTempRoot {
        val writes = mutableListOf<String>()
        val prevObserver = keyValueStoreWriteObserver
        keyValueStoreWriteObserver = { writes += it }
        try {
            val name = "bulk_replace_test"
            val store = keyValueStore(name)
            store.putString("old", "1")
            writes.clear()

            val batch = linkedMapOf("a" to "1", "b" to "2", "c" to "3")
            store.replaceAllDurably(batch)
            assertEquals(listOf(name), writes)
            val reopened = newJvmFileKeyValueStore(name)
            assertEquals(setOf("a", "b", "c"), reopened.keys())
            assertEquals("2", reopened.getString("b"))

            writes.clear()
            store.replaceAllDurably(emptyMap())
            assertEquals(listOf(name), writes)
            assertTrue(newJvmFileKeyValueStore(name).keys().isEmpty())
        } finally {
            keyValueStoreWriteObserver = prevObserver
        }
    }

    @Test
    fun failedReplacementKeepsCommittedMemory() = withTempRoot { root ->
        val store = keyValueStore("failed_write")
        store.putString("k", "old")
        val file = File(root, "failed_write.properties")
        val backup = File(root, "backup")
        assertTrue(file.renameTo(backup))
        assertTrue(file.mkdir())
        File(file, "sentinel").writeText("keep")
        kotlin.test.assertFailsWith<java.io.IOException> { store.putString("k", "new") }
        assertEquals("old", store.getString("k"), "S2_UNCOMMITTED_MEMORY: failed write changed the memory snapshot")
        assertEquals("keep", File(file, "sentinel").readText())
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        file.deleteRecursively()
        assertTrue(backup.renameTo(file))
        assertEquals("old", newJvmFileKeyValueStore("failed_write").getString("k"))
    }

    @Test
    fun disposableCacheDiscardsUnreadableDataWithoutLeavingACopy() = withTempRoot { root ->
        val file = File(root, "broken_exam_cache.properties")
        file.writeText("k=\\uZZZZ\n")

        val store = keyValueStore("broken_exam_cache", retainCorruptCopy = false)
        assertTrue(store.keys().isEmpty())
        assertTrue(root.listFiles().orEmpty().isEmpty())
        store.putStringDurably("k", "fresh")
        assertEquals("fresh", newJvmFileKeyValueStore("broken_exam_cache").getString("k"))
    }

    @Test
    fun unreadableFileIsKeptAsideInsteadOfCrashing() = withTempRoot { root ->
        val file = File(root, "broken.properties")
        file.writeText("k=\\uZZZZ\n")
        val store = newJvmFileKeyValueStore("broken")
        assertEquals(null, store.getString("k"))
        assertEquals("k=\\uZZZZ\n", File(root, "broken.properties.corrupt").readText())
        store.putString("k", "fresh")
        assertEquals("fresh", newJvmFileKeyValueStore("broken").getString("k"))
    }

    @Test
    fun putWithWrittenAtAndRemoveKeepValueAndTimestampConsistent() = withTempRoot { root ->
        val name = "atomic_written_at"
        val store = keyValueStore(name) as WrittenAtKeyValueStore
        val atKey = "theme$WRITTEN_AT_SUFFIX"
        val file = File(root, "$name.properties")

        store.putWithWrittenAt("theme", "dark", 123_456L)
        val afterImport = newJvmFileKeyValueStore(name)
        assertEquals("dark", afterImport.getString("theme"))
        assertEquals("123456", java.util.Properties().apply {
            file.inputStream().use { load(it) }
        }.getProperty(atKey))

        store.putWithWrittenAt("theme", "light", null)
        val propsNullAt = java.util.Properties().apply { file.inputStream().use { load(it) } }
        assertEquals("light", propsNullAt.getProperty("theme"))
        assertEquals(null, propsNullAt.getProperty(atKey))

        store.putWithWrittenAt("theme", "system", 999L)
        store.removeWithWrittenAt("theme")
        val propsRemoved = java.util.Properties().apply { file.inputStream().use { load(it) } }
        assertEquals(null, propsRemoved.getProperty("theme"))
        assertEquals(null, propsRemoved.getProperty(atKey))
    }

    @Test
    fun concurrentPutWithWrittenAtNeverLeavesMismatchedTimestamp() = withTempRoot { root ->
        val name = "atomic_written_at_race"
        val store = keyValueStore(name) as WrittenAtKeyValueStore
        val file = File(root, "$name.properties")
        val atKey = "k$WRITTEN_AT_SUFFIX"
        val iterations = 150
        val errors = java.util.concurrent.CopyOnWriteArrayList<String>()
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val observed = java.util.concurrent.atomic.AtomicInteger(0)
        val writersDone = java.util.concurrent.atomic.AtomicBoolean(false)

        // 先落一次，保证读线程开跑时文件已存在，不会整轮都跳过检查
        store.putWithWrittenAt("k", "a-9999", 9_999L)
        assertTrue(file.exists(), "seed write should create the file")

        val start = java.util.concurrent.CountDownLatch(1)
        fun worker(body: () -> Unit) = Thread {
            try {
                start.await()
                body()
            } catch (t: Throwable) {
                failures += t
            }
        }

        val t1 = worker {
            repeat(iterations) { i ->
                val ts = 10_000L + i
                store.putWithWrittenAt("k", "a-$ts", ts)
            }
        }
        val t2 = worker {
            repeat(iterations) { i ->
                val ts = 20_000L + i
                store.putWithWrittenAt("k", "b-$ts", ts)
            }
        }
        val reader = worker {
            // 读到写线程全部结束为止，并至少再读一轮
            do {
                val finished = writersDone.get()
                val props = java.util.Properties()
                val loaded = runCatching { props.load(java.io.ByteArrayInputStream(java.nio.file.Files.readAllBytes(file.toPath()))) }.isSuccess
                val value = if (loaded) props.getProperty("k") else null
                if (value != null) {
                    observed.incrementAndGet()
                    val ts = props.getProperty(atKey)
                    val expectedTs = value.substringAfter('-')
                    if (ts != expectedTs) {
                        errors += "value=$value ts=$ts"
                    }
                }
                Thread.sleep(1) // 降低与原子替换的争用（Windows 下读者持有句柄会让替换被拒）
            } while (!finished)
        }
        t1.start(); t2.start(); reader.start()
        start.countDown()
        t1.join(); t2.join()
        writersDone.set(true)
        reader.join()
        // Windows 上读者短暂持有文件句柄会让原子替换被拒，属于测试读者造成的争用，不是写入逻辑错误
        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val realFailures = failures.filterNot { isWindows && it is java.nio.file.FileSystemException }
        assertTrue(realFailures.isEmpty(), "Worker failures: $realFailures")
        assertTrue(observed.get() > 0, "Reader never observed a value/timestamp pair")
        assertTrue(errors.isEmpty(), "Observed mismatched value/timestamp pairs: $errors")
    }
}
