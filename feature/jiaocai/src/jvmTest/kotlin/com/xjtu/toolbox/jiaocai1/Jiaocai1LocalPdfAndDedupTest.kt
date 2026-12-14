package com.xjtu.toolbox.jiaocai1

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class Jiaocai1LocalPdfAndDedupTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun teardown() {
        Dispatchers.resetMain()
    }

    private class FakeShelfStore : Jiaocai1ShelfStore {
        private val flow = MutableStateFlow<List<Jiaocai1ShelfRecord>>(emptyList())
        override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> = flow
        override suspend fun get(ssno: String): Jiaocai1ShelfRecord? = flow.value.firstOrNull { it.ssno == ssno }
        override suspend fun upsert(row: Jiaocai1ShelfRecord) {
            flow.value = flow.value.filterNot { it.ssno == row.ssno } + row
        }
        override suspend fun updateProgress(ssno: String, index: Int, at: Long, totalPages: Int) {}
        override suspend fun delete(ssno: String) {
            flow.value = flow.value.filterNot { it.ssno == ssno }
        }
        override fun saveProgressOnLeave(ssno: String, index: Int, at: Long, totalPages: Int) {}
    }

    private class FakeRemoteSource(
        private val pages: Map<Int, Jiaocai1SearchResult>,
    ) : Jiaocai1Source {
        val opened = mutableListOf<String>()
        override suspend fun classifyTree(): List<Jiaocai1Category> = emptyList()
        override suspend fun search(
            keyword: String,
            field: Jiaocai1SearchField,
            cls: String,
            page: Int,
        ): Jiaocai1SearchResult = pages[page] ?: Jiaocai1SearchResult()

        override suspend fun openBook(ssno: String): Jiaocai1BookHandle? {
            opened.add(ssno)
            return Jiaocai1BookHandle(ssno, "远程教材", "", listOf(IntRange.EMPTY, IntRange.EMPTY, IntRange.EMPTY, IntRange.EMPTY, IntRange.EMPTY, 1..10, IntRange.EMPTY, IntRange.EMPTY), 10)
        }
        override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? = byteArrayOf(1)
        override suspend fun coverBytes(url: String): ByteArray? = null
        override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {}
        override suspend fun evictBook(ssno: String) {}
        override fun closePages() {}
    }

    private class FakeLocalPdfStore : LocalPdfBookStore {
        val opened = mutableListOf<String>()
        val evicted = mutableListOf<String>()
        override suspend fun openBook(ssno: String): Jiaocai1BookHandle? {
            opened.add(ssno)
            return Jiaocai1BookHandle(ssno, "", "", listOf(IntRange.EMPTY, IntRange.EMPTY, IntRange.EMPTY, IntRange.EMPTY, IntRange.EMPTY, 1..5, IntRange.EMPTY, IntRange.EMPTY), 5)
        }
        override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? = byteArrayOf(9, page.index.toByte())
        override suspend fun coverBytes(url: String): ByteArray? = null
        override suspend fun cachedFirstPageBytes(ssno: String): ByteArray? = byteArrayOf(7)
        override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {}
        override suspend fun evictBook(ssno: String) { evicted.add(ssno) }
        val removed = mutableListOf<String>()
        override suspend fun removeBook(ssno: String, deleteRow: suspend () -> Unit): Boolean = removed.add(ssno).also { deleteRow() }
        override fun closePages() {}
    }

    @Test
    fun searchDeduplicatesBooksAcrossAndWithinPages() = runTest {
        val remote = FakeRemoteSource(
            mapOf(
                1 to Jiaocai1SearchResult(
                    books = listOf(
                        Jiaocai1Book("1001", "高数上"),
                        Jiaocai1Book("1002", "高数下"),
                        Jiaocai1Book("1001", "高数上重复"),
                    ),
                    totalRows = 3,
                    currentPage = 1,
                    totalPages = 2,
                ),
                2 to Jiaocai1SearchResult(
                    books = listOf(
                        Jiaocai1Book("1002", "高数下跨页重复"),
                        Jiaocai1Book("1003", "线代"),
                    ),
                    totalRows = 3,
                    currentPage = 2,
                    totalPages = 2,
                ),
            ),
        )
        val vm = Jiaocai1ViewModel(remote, FakeShelfStore())
        vm.keyword = "数学"
        vm.search(1)
        advanceUntilIdle()
        assertEquals(listOf("1001", "1002"), vm.books.map { it.ssno })

        vm.search(2)
        advanceUntilIdle()
        assertEquals(listOf("1001", "1002", "1003"), vm.books.map { it.ssno })
    }

    @Test
    fun localPdfSourceRoutesByPrefixAndWorksOffline() = runTest {
        assertTrue(isLocalPdfSsno("local:abc123"))
        assertFalse(isLocalPdfSsno("10012345"))

        val local = FakeLocalPdfStore()
        val offlineSource = LocalPdfJiaocai1Source(delegate = null, localPdf = local)
        val localHandle = assertNotNull(offlineSource.openBook("local:abc123"))
        assertEquals(5, localHandle.pages.size)
        assertEquals(listOf("local:abc123"), local.opened)
        assertEquals(listOf(9.toByte(), 2.toByte()), offlineSource.pageBytes(localHandle, localHandle.pages[2])!!.toList())
        assertEquals(listOf(7.toByte()), offlineSource.cachedFirstPageBytes("local:abc123")!!.toList())
        assertNull(offlineSource.openBook("10012345"))

        val remote = FakeRemoteSource(emptyMap())
        val onlineSource = LocalPdfJiaocai1Source(delegate = remote, localPdf = local)
        assertNotNull(onlineSource.openBook("10012345"))
        assertEquals(listOf("10012345"), remote.opened)
        onlineSource.evictBook("local:abc123")
        assertEquals(listOf("local:abc123"), local.evicted)
        // 清页缓存不动原件，只有移出书架才删
        assertTrue(local.removed.isEmpty())
        val shelf = FakeShelfStore()
        shelf.upsert(Jiaocai1ShelfRecord("local:abc123", "讲义", "本地 PDF", "", 5, 0, 0, 0))
        Jiaocai1ViewModel(onlineSource, shelf).removeFromShelf("local:abc123")
        assertNull(shelf.get("local:abc123"))
        assertEquals(listOf("local:abc123"), local.removed)
        assertEquals(1, local.evicted.size)
    }
}
