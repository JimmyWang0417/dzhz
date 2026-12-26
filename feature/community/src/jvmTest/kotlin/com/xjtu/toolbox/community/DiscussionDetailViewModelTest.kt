package com.xjtu.toolbox.community

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class DiscussionDetailViewModelTest {

    private val post = GithubDiscussion(
        id = "D1", number = 1, title = "帖（假）", body = "", url = "", author = "fixture",
        category = GithubDiscussionCategory("c", "综合讨论", false), comments = 0, answered = false,
    )

    @Test
    fun directEntryReusesFetchedPostAndLateReceiptsReachListWithoutScreenCollector() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val updates = mutableListOf<GithubDiscussion>()
        val removed = mutableListOf<String>()
        val vm = DiscussionDetailViewModel(post, repo, onChanged = { updates += it }, onRemoved = { removed += it }, fetched = true)
        try {
            vm.onShown(post, fetched = true)
            runCurrent()
            assertEquals(0, repo.detailReads)
            assertEquals(1, repo.commentReads)
            assertEquals(post, updates.single())
            val reply = CompletableDeferred<Result<String>>()
            repo.replyResult = reply
            vm.sendReply(EditorTarget.NewComment, "合成回复")
            runCurrent()
            reply.complete(Result.success("reply-id"))
            runCurrent()
            assertEquals(1, updates.last().comments)
            vm.deleteDiscussion()
            runCurrent()
            assertEquals(listOf(post.id), removed)
            vm.reloadAll()
            runCurrent()
            assertEquals(0, repo.detailReads)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun lateDetailCannotOverwriteReplyOrNewListCardWhenReopened() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val pending = CompletableDeferred<Result<GithubDiscussion>>()
        repo.pendingDetail = pending
        val updates = mutableListOf<GithubDiscussion>()
        val vm = DiscussionDetailViewModel(post, repo, onChanged = { updates += it })
        try {
            runCurrent()
            vm.sendReply(EditorTarget.NewComment, "合成回复")
            runCurrent()
            pending.complete(Result.success(post))
            runCurrent()
            assertEquals(1, vm.discussion.comments)
            val newer = post.copy(title = "列表已刷新", comments = 3)
            vm.onShown(newer)
            assertEquals(newer, vm.discussion)
            assertEquals(1, updates.single().comments)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun sameLoginWithNewGenerationDoesNotReceiveOldReplyOrDelete() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val reply = CompletableDeferred<Result<String>>()
        val deletion = CompletableDeferred<Result<Unit>>()
        repo.replyResult = reply
        repo.deleteResult = deletion
        val owner = GithubViewer("fixture", 1)
        var viewer = owner
        val updates = mutableListOf<GithubDiscussion>()
        val removed = mutableListOf<String>()
        val vm = DiscussionDetailViewModel(post, repo, { viewer == owner }, { updates += it }, { removed += it }, fetched = true)
        try {
            vm.sendReply(EditorTarget.NewComment, "合成回复")
            vm.deleteDiscussion()
            runCurrent()
            viewer = owner.copy(generation = 2)
            reply.complete(Result.success("reply-id"))
            deletion.complete(Result.success(Unit))
            runCurrent()
            assertEquals(emptyList(), updates)
            assertEquals(emptyList(), removed)
            assertEquals(post, vm.discussion)
            assertEquals(1, repo.commentReads)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun failedReactionDoesNotOverwriteWhatARefreshBroughtIn() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            val reacting = CompletableDeferred<Result<Unit>>()
            repo.reactResult = reacting
            vm.reactDiscussion("THUMBS_UP")
            runCurrent()
            assertEquals(1, vm.discussion.reactions.single().count)

            // 期间刷新到了新内容：别人改了标题，也有别人点了赞
            repo.detail = post.copy(title = "改过的标题（假）", reactions = listOf(GithubReaction("THUMBS_UP", 3, mine = false)))
            vm.reloadAll()
            runCurrent()
            reacting.complete(Result.failure(GithubDiscussionException("限流（假）")))
            runCurrent()

            assertEquals("改过的标题（假）", vm.discussion.title, "不能用点击前的快照盖回去")
            assertEquals(3, vm.discussion.reactions.single().count)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun replyInFlightBlocksSecondSendAndReportsSuccessOnce() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            val replying = CompletableDeferred<Result<String>>()
            repo.replyResult = replying
            vm.sendReply(EditorTarget.NewComment, "第一楼（假）")
            vm.sendReply(EditorTarget.NewComment, "第一楼（假）")
            runCurrent()
            assertEquals(1, repo.replies, "还在发时再点不重复发")
            assertEquals("第一楼（假）", vm.sendingReply)

            replying.complete(Result.success("C1"))
            runCurrent()
            assertNull(vm.sendingReply)
            assertEquals("第一楼（假）", vm.sentReply)
            vm.consumeSentReply()
            assertNull(vm.sentReply)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun sentReplyUsesItsIdAcrossFailedRefreshAndLaterPages() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val calls = mutableListOf<String?>()
        fun comment(id: String) = GithubDiscussionComment(id, id, "fixture", false)
        repo.page = { cursor ->
            calls += cursor
            when (calls.size) {
                1 -> Result.success(GithubDiscussionComments(listOf(comment("old")), "stale"))
                2, 4 -> Result.failure(GithubDiscussionException("重试"))
                3 -> Result.success(GithubDiscussionComments(listOf(comment("first")), "next"))
                else -> Result.success(GithubDiscussionComments(listOf(comment("C"), comment("later")), null))
            }
        }
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            vm.sendReply(EditorTarget.NewComment, "我的回复")
            runCurrent()
            assertEquals("C", vm.pendingReplyId)
            assertNull(vm.locateReply(vm.loader.state.value.items))
            vm.loader.retry()
            runCurrent()
            assertNull(vm.locateReply(vm.loader.state.value.items))
            runCurrent()
            vm.loader.retry()
            runCurrent()
            assertEquals(listOf(null, null, null, "next", "next"), calls)
            assertEquals(1, vm.locateReply(vm.loader.state.value.items))
            vm.replyLocated("old")
            assertEquals("C", vm.pendingReplyId)
            vm.replyLocated("C")
            assertNull(vm.pendingReplyId)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 删掉一条楼中楼再刷新：服务端的条数已经少了一条，不能再减一次，不然「展开」就没了。 */
    @Test
    fun deletedReplyIsNotCountedAgainAfterRefresh() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        fun comment(id: String) = GithubDiscussionComment(id = id, body = "内容（假）", author = "fixture", isAnswer = false)
        val floor = comment("F").copy(replyCount = 4, previewReplies = listOf(comment("R1"), comment("R2")))
        val repo = FakeRepo(post).apply { floors = listOf(floor) }
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            vm.replies(floor)
            vm.deleteComment(comment("R1"))
            runCurrent()
            assertEquals(3, vm.loader.state.value.items.single().replyCount)
            assertEquals(listOf("R2"), vm.replies(floor).preview.map { it.id })

            repo.floors = listOf(floor.copy(replyCount = 3))
            vm.reloadAll()
            runCurrent()
            assertEquals(3, vm.loader.state.value.items.single().replyCount)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class FakeRepo(var detail: GithubDiscussion) : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
        token = { null },
        transport = GithubHttpTransport { _, _, _ -> error("Unexpected network request") },
    ) {
        var reactResult = CompletableDeferred(Result.success(Unit))
        var replyResult = CompletableDeferred(Result.success("C"))
        var replies = 0
        var floors = emptyList<GithubDiscussionComment>()

        var pendingDetail: CompletableDeferred<Result<GithubDiscussion>>? = null
        var deleteResult = CompletableDeferred(Result.success(Unit))
        var detailReads = 0
        var commentReads = 0
        override suspend fun deleteDiscussion(id: String) = deleteResult.await()
        override suspend fun detail(owner: String, name: String, number: Int): Result<GithubDiscussion> {
            detailReads++
            return pendingDetail?.await() ?: Result.success(detail)
        }
        override suspend fun deleteComment(id: String) = Result.success(Unit)
        var page: (String?) -> Result<GithubDiscussionComments> = { Result.success(GithubDiscussionComments(floors, null)) }
        override suspend fun comments(id: String, cursor: String?) = page(cursor).also { commentReads++ }
        override suspend fun react(subjectId: String, content: String, add: Boolean) = reactResult.await()
        override suspend fun reply(discussionId: String, body: String): Result<String> {
            replies++
            return replyResult.await()
        }
    }
}
