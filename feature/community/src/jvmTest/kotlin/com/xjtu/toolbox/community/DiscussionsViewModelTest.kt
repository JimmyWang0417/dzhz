package com.xjtu.toolbox.community

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.feedback.FeedbackDeviceDiagnostics
import com.xjtu.toolbox.feedback.FeedbackDeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DiscussionsViewModelTest {
    @Test
    fun publicDiagnosticsArePreviewedOnceAndNeverAddedToTheDraft() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val category = DiscussionSection.FEEDBACK.categoryIds.first()
        val repository = RenamingCategoryRepository().apply {
            extra = listOf(GithubDiscussionCategory(category, "反馈", false))
        }
        val saved = SavedStateHandle()
        val vm = DiscussionsViewModel("fixture", "community", repository, saved)
        try {
            runCurrent()
            vm.edit("标题", "正文", category)
            var reads = 0
            val selected = CommunityDeviceAttachment(category, FeedbackDeviceDiagnostics("1.2") {
                FeedbackDeviceInfo("device-${++reads}", "os")
            })
            assertEquals(0, reads)
            val expected = "应用版本 1.2\n机型 device-1\n系统版本 os"
            assertEquals(expected, selected.preview)
            runCurrent()
            assertFalse(vm.state.value.submitting)
            assertEquals(null, vm.state.value.created)
            vm.create(selected)
            assertEquals("正文", vm.state.value.body)
            assertEquals("正文", saved.get<ArrayList<String>>("discussion.draft")?.get(1))
            runCurrent()
            assertEquals(withDiagnostics("正文", expected), vm.state.value.created?.body)
            assertEquals(1, reads)

            // Deselecting drops the selection. Publishing without it cannot reuse a preview.
            vm.edit("标题", "下一篇", category)
            vm.create()
            runCurrent()
            assertEquals("下一篇", vm.state.value.created?.body)
            assertEquals(1, reads)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun publicDiagnosticsSkipIneligibleOrDuplicatePostsAndRespectFailedPreviews() {
        val feedback = DiscussionSection.FEEDBACK.categoryIds
        val chat = DiscussionSection.CHAT.categoryIds.first()
        var reads = 0
        val source = FeedbackDeviceDiagnostics("1.2") {
            reads++
            error("unavailable")
        }
        val selected = CommunityDeviceAttachment(feedback.first(), source)
        assertEquals("正文", selected.forPublication(feedback.last(), "正文"))
        assertEquals("正文", CommunityDeviceAttachment(chat, source).forPublication(chat, "正文"))
        val existing = withDiagnostics("正文", "旧诊断")
        assertEquals(existing, selected.forPublication(feedback.first(), existing))
        assertEquals(0, reads)
        assertEquals(null, selected.preview)
        assertEquals("正文", selected.forPublication(feedback.first(), "正文"))
        assertEquals(1, reads)
        assertEquals("正文", CommunityDeviceAttachment(feedback.first(), source).forPublication(feedback.first(), "正文"))
        assertEquals(2, reads)
    }

    @Test
    fun lateListRefreshPreservesReplyAndDoesNotRestoreDeletedOrClosedPosts() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = RenamingCategoryRepository()
        val kept = repo.create("repo", "category", "置顶", "正文").getOrThrow().copy(pinned = true)
        val deleted = kept.copy(id = "deleted", pinned = false)
        val closed = kept.copy(id = "closed", pinned = false)
        repo.listed = listOf(kept, deleted, closed)
        val vm = DiscussionsViewModel("fixture", "community", repo)
        try {
            runCurrent()
            vm.load()
            vm.replace(kept.copy(pinned = false, comments = 4))
            vm.remove(deleted.id)
            vm.replace(closed.copy(closedReason = "RESOLVED"))
            runCurrent()
            assertEquals(listOf(kept.copy(comments = 4)), vm.state.value.items)
            repo.listed = listOf(kept.copy(comments = 5))
            vm.load()
            runCurrent()
            assertEquals(repo.listed, vm.state.value.items)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun failedListLikeDoesNotUndoLaterDetailReactions() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = RenamingCategoryRepository().apply { failReact = true }
        val item = repo.create("repo", "category", "示例", "正文").getOrThrow().copy(canReact = true)
        repo.listed = listOf(item)
        val vm = DiscussionsViewModel("fixture", "community", repo)
        try {
            runCurrent()
            vm.toggleLike(item.id)
            val latest = item.copy(reactions = listOf(GithubReaction(LIKE, 5, mine = false)))
            vm.replace(latest)
            runCurrent()
            assertEquals(latest, vm.state.value.items.single())
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun detailUpdatesKeepTheListsPinnedStatus() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RenamingCategoryRepository()
        val pinned = repository.create("repo", "category", "置顶帖", "正文").getOrThrow().copy(pinned = true)
        val regular = repository.create("repo", "category", "普通帖", "正文").getOrThrow()
        repository.listed = listOf(pinned, regular)
        val viewModel = DiscussionsViewModel("fixture", "community", repository)
        try {
            runCurrent()
            viewModel.replace(pinned.copy(pinned = false, comments = 2))
            viewModel.replace(regular.copy(pinned = true, comments = 3))
            assertEquals(listOf(pinned.copy(comments = 2), regular.copy(comments = 3)), viewModel.state.value.items)
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun refreshingAnEmptyListStaysLoadedButRefilteringDoesNot() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = DiscussionsViewModel("fixture", "community", RenamingCategoryRepository())
        try {
            assertFalse(viewModel.state.value.loaded)
            runCurrent()
            assertTrue(viewModel.state.value.loaded)
            viewModel.load()
            assertTrue(viewModel.state.value.loading && viewModel.state.value.loaded, "下拉刷新时空列表不退回加载画面")
            runCurrent()
            viewModel.selectState(DiscussionStateFilter.CLOSED)
            assertFalse(viewModel.state.value.loaded, "换了筛选就是新的一份")
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun categoryRenameRestartsAuthorSearchWithoutReusingItsCursor() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RenamingCategoryRepository()
        try {
            val viewModel = DiscussionsViewModel("fixture", "community", repository)
            try {
                runCurrent()
                viewModel.selectFilter("category")
                runCurrent()

                repository.categoryName = "新分类名"
                repository.requests.clear()
                viewModel.loadCategories()
                runCurrent()
                assertTrue(repository.requests.isEmpty(), "按 ID 查帖时，改名无需重拉列表")

                viewModel.selectAuthor("fixture")
                runCurrent()
                assertEquals("新分类名-cursor", viewModel.state.value.nextCursor)

                repository.pauseSearch = true
                viewModel.load()
                runCurrent()
                repository.categoryName = "再次改名"
                repository.pauseSearch = false
                repository.requests.clear()
                viewModel.loadCategories()
                runCurrent()
                assertTrue(repository.cancelledSearch)
                assertEquals(listOf<Pair<String?, String?>>("再次改名" to null), repository.requests)
                assertEquals("再次改名-cursor", viewModel.state.value.nextCursor)

                viewModel.load(more = true)
                runCurrent()
                assertEquals<Pair<String?, String?>>("再次改名" to "再次改名-cursor", repository.requests.last())
            } finally {
                viewModel.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun multipleSectionsSearchByNamesAndCategoryNarrowsWithoutLosingThem() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RenamingCategoryRepository().apply {
            extra = (DiscussionSection.CHAT.categoryIds + DiscussionSection.FEEDBACK.categoryIds)
                .zip(listOf("校园闲聊", "功能建议", "求助与反馈")) { id, name -> GithubDiscussionCategory(id, name, false, slug = name) }
        }
        val ideas = DiscussionSection.FEEDBACK.categoryIds.first()
        val viewModel = DiscussionsViewModel("fixture", "community", repository)
        try {
            runCurrent()
            val picked = setOf(DiscussionSection.CHAT, DiscussionSection.FEEDBACK)
            viewModel.selectSections(picked)
            runCurrent()
            assertEquals(listOf("校园闲聊", "功能建议", "求助与反馈"), repository.queries.last().categoryNames)

            viewModel.selectFilter(ideas)
            runCurrent()
            assertEquals(DiscussionQuery(categoryId = ideas), repository.queries.last())
            assertEquals(picked, viewModel.state.value.sections)

            viewModel.selectFilter(null)
            runCurrent()
            assertEquals(3, repository.queries.last().categoryNames.size)

            viewModel.selectSections(emptySet())
            runCurrent()
            assertEquals(DiscussionQuery(), repository.queries.last())

            val loaded = repository.queries.size
            viewModel.selectSections(picked + DiscussionSection.OTHER)
            runCurrent()
            assertEquals(loaded, repository.queries.size, "勾满所有分区等于全部，不重新加载")
            viewModel.selectSections(emptySet())

            viewModel.selectFilter(ideas)
            runCurrent()
            assertEquals(setOf(DiscussionSection.FEEDBACK), viewModel.state.value.sections)
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun createdPostOnlyJoinsListsWhoseFiltersItMatches() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RenamingCategoryRepository()
        val viewModel = DiscussionsViewModel("fixture", "community", repository)
        suspend fun post(): List<String> {
            viewModel.edit("标题（假）", "正文（假）", "category")
            viewModel.create()
            runCurrent()
            return viewModel.state.value.items.map { it.id }
        }
        try {
            runCurrent()
            viewModel.selectAuthor("someone-else")
            runCurrent()
            assertTrue(post().isEmpty(), "只看其他作者时不插入自己的新帖")

            viewModel.selectAuthor(null)
            viewModel.selectState(DiscussionStateFilter.CLOSED)
            runCurrent()
            assertTrue(post().isEmpty(), "已关闭列表不插入新开的帖")

            viewModel.selectState(DiscussionStateFilter.OPEN)
            viewModel.selectSort(DiscussionSort.CREATED)
            runCurrent()
            assertEquals(listOf("new-3"), post(), "条件都对得上才插到最前")
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun categoryCacheProvidesInitialCategoriesAndRefreshesSilently() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val cached = listOf(
            GithubDiscussionCategory(DiscussionSection.CHAT.categoryIds.first(), "校园闲聊（旧）", false, slug = "chat"),
        )
        val cache = object : DiscussionCategoryCache {
            var stored: List<GithubDiscussionCategory> = cached
            override fun load(owner: String, name: String) = stored
            override fun save(owner: String, name: String, categories: List<GithubDiscussionCategory>) {
                stored = categories
            }
        }
        val repository = RenamingCategoryRepository().apply {
            failCategories = true
        }
        val viewModel = DiscussionsViewModel("fixture", "community", repository, categoryCache = cache)
        try {
            // 第一帧尚未拉网时即有缓存分类可用
            assertEquals(cached, viewModel.state.value.categories)
            runCurrent()
            // 后台静默刷新失败时保留缓存，不标 categoriesError
            assertEquals(cached, viewModel.state.value.categories)
            assertFalse(viewModel.state.value.categoriesError)

            // 恢复网络后刷新成功，覆盖状态并写回缓存
            repository.failCategories = false
            repository.categoryName = "最新分类"
            viewModel.loadCategories()
            runCurrent()
            assertEquals("最新分类", viewModel.state.value.categories.single().name)
            assertEquals("最新分类", cache.stored.single().name)
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun toggleLikeOptimisticallyUpdatesAndRollsBackOnFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = RenamingCategoryRepository()
        val target = repository.create("repo", "category", "测试点赞", "正文").getOrThrow().copy(canReact = true)
        repository.listed = listOf(target)
        val viewModel = DiscussionsViewModel("fixture", "community", repository)
        try {
            runCurrent()
            viewModel.toggleLike(target.id)
            assertEquals(1, viewModel.state.value.items.single().reactions.count(LIKE))
            assertTrue(viewModel.state.value.items.single().reactions.mine(LIKE))
            runCurrent()
            assertEquals(listOf(Triple(target.id, LIKE, true)), repository.reactCalls)

            repository.failReact = true
            viewModel.toggleLike(target.id)
            assertEquals(0, viewModel.state.value.items.single().reactions.count(LIKE))
            runCurrent()
            assertEquals(1, viewModel.state.value.items.single().reactions.count(LIKE))
            assertTrue(viewModel.state.value.items.single().reactions.mine(LIKE))
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class RenamingCategoryRepository : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
        token = { null },
        transport = GithubHttpTransport { _, _, _ -> error("Unexpected network request") },
    ) {
        var categoryName = "原分类名"
        var failCategories = false
        var failReact = false
        var pauseSearch = false
        var cancelledSearch = false
        val requests = mutableListOf<Pair<String?, String?>>()
        val queries = mutableListOf<DiscussionQuery>()
        val reactCalls = mutableListOf<Triple<String, String, Boolean>>()
        var extra = emptyList<GithubDiscussionCategory>()
        var listed = emptyList<GithubDiscussion>()

        private var created = 0

        override suspend fun create(repositoryId: String, categoryId: String, title: String, body: String) =
            Result.success(
                GithubDiscussion(
                    id = "new-${++created}", number = created, title = title, body = body, url = "",
                    author = "fixture", category = GithubDiscussionCategory(categoryId, categoryName, false), comments = 0, answered = false,
                ),
            )

        override suspend fun categories(owner: String, name: String) =
            if (failCategories) Result.failure(GithubDiscussionException("network down"))
            else Result.success(listOf(GithubDiscussionCategory("category", categoryName, false)) + extra)

        override suspend fun list(owner: String, name: String, cursor: String?, query: DiscussionQuery): Result<GithubDiscussionPage> {
            val searched = query.categoryNames.singleOrNull()
            queries += query
            requests += searched to cursor
            if (pauseSearch) {
                try {
                    awaitCancellation()
                } finally {
                    cancelledSearch = true
                }
            }
            val next = searched?.takeIf { cursor == null }?.let { "$it-cursor" }
            return Result.success(GithubDiscussionPage("repo", listed, next))
        }

        override suspend fun react(subjectId: String, content: String, add: Boolean): Result<Unit> {
            reactCalls += Triple(subjectId, content, add)
            return if (failReact) Result.failure(GithubDiscussionException("react failed")) else Result.success(Unit)
        }
    }
}
