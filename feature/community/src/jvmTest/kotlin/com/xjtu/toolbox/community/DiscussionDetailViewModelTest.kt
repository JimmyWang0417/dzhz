package com.xjtu.toolbox.community

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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

    /** 第一个请求没收到回应，不知道赞上没有：期间点的撤回仍要发出去。 */
    @Test
    fun withdrawalIsSentEvenWhenTheFirstRequestFailed() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            val reacting = CompletableDeferred<Result<Unit>>()
            repo.reactResult = reacting
            vm.reactDiscussion(LIKE)
            runCurrent()
            vm.reactDiscussion(LIKE)
            repo.reactResult = CompletableDeferred(Result.success(Unit))
            reacting.complete(Result.failure(java.net.SocketTimeoutException("断网（假）")))
            runCurrent()
            assertEquals(listOf(true, false), repo.calls.map { it.second })
            assertEquals(false, vm.discussion.reactions.mine(LIKE))
            assertNull(vm.message)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 服务端已经记下了赞、只是回应没收到：期间刷新到的结果留着，不能再撤掉。 */
    @Test
    fun failedReactionKeepsALikeTheRefreshConfirmed() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post.copy(reactions = listOf(GithubReaction(LIKE, 2, mine = false))))
        val vm = DiscussionDetailViewModel(repo.detail, repo)
        try {
            runCurrent()
            val reacting = CompletableDeferred<Result<Unit>>()
            repo.reactResult = reacting
            vm.reactDiscussion(LIKE)
            runCurrent()
            val confirmed = listOf(GithubReaction(LIKE, 4, mine = true))
            repo.detail = post.copy(reactions = confirmed)
            vm.reloadAll()
            runCurrent()
            reacting.complete(Result.failure(java.net.SocketTimeoutException("断网（假）")))
            runCurrent()
            assertEquals(confirmed, vm.discussion.reactions)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 赞的请求还没回来就点第二下：界面立刻撤回，等第一个请求回来再发撤回，不能两个一起在路上。 */
    @Test
    fun secondTapWhileTheFirstIsInFlightWins() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            val reacting = CompletableDeferred<Result<Unit>>()
            repo.reactResult = reacting
            vm.reactDiscussion(LIKE)
            runCurrent()
            vm.reactDiscussion(LIKE)
            assertEquals(false, vm.discussion.reactions.mine(LIKE), "第二下点了就变")
            runCurrent()
            assertEquals(listOf(true), repo.calls.map { it.second }, "第一个没回来之前不发第二个")

            reacting.complete(Result.success(Unit))
            runCurrent()
            assertEquals(listOf(true, false), repo.calls.map { it.second })
            assertEquals(false, vm.discussion.reactions.mine(LIKE))
            assertNull(vm.message)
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

    @Test
    fun rejectedDetailWithdrawalRestoresPendingListLikeOnBothPages() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val initial = post.copy(canReact = true)
        val repo = FakeRepo(initial)
        val forum = DiscussionsViewModel("fixture", "repo", repo)
        val detail = DiscussionDetailViewModel(initial, repo, forum)
        try {
            runCurrent()
            val first = CompletableDeferred<Result<Unit>>()
            repo.reactResult = first
            forum.toggleLike(post.id)
            runCurrent()
            detail.reactDiscussion(LIKE)
            runCurrent()
            assertEquals(listOf(LIKE to true), repo.calls)
            assertEquals(0, forum.state.value.items.single().reactions.count(LIKE))
            assertEquals(0, detail.discussion.reactions.count(LIKE))

            repo.reactResult = CompletableDeferred(Result.failure(GithubDiscussionException("withdraw failed")))
            first.complete(Result.success(Unit))
            runCurrent()
            assertEquals(listOf(LIKE to true, LIKE to false), repo.calls)
            for (item in listOf(detail.discussion, forum.state.value.items.single())) {
                assertEquals(1, item.reactions.count(LIKE))
                assertEquals(true, item.reactions.mine(LIKE))
            }
            assertEquals(true, detail.message.orEmpty().contains("withdraw failed"))
            assertNull(forum.state.value.message)
        } finally {
            detail.viewModelScope.cancel()
            forum.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun listLikeSurvivesOpeningAndReopeningDetailAndStaleReads() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val initial = post.copy(canReact = true)
        val repo = FakeRepo(initial)
        val forum = DiscussionsViewModel("fixture", "repo", repo)
        val detail = DiscussionDetailViewModel(initial, repo, forum)
        fun checkBoth(count: Int, mine: Boolean) {
            for (item in listOf(detail.discussion, forum.state.value.items.single())) {
                assertEquals(count, item.reactions.count(LIKE))
                assertEquals(mine, item.reactions.mine(LIKE))
            }
        }
        try {
            runCurrent()
            repo.reactResult = CompletableDeferred()
            forum.toggleLike(post.id)
            detail.onShown()
            checkBoth(1, true)
            // 跨页连点立即同步，旧详情和刷新不能覆盖最后一次点击。
            forum.replace(initial)
            detail.reactDiscussion(LIKE)
            checkBoth(0, false)
            forum.toggleLike(post.id)
            detail.reloadAll()
            forum.load()
            runCurrent()
            checkBoth(1, true)
            assertEquals(listOf(LIKE to true), repo.calls)
            repo.reactResult.complete(Result.success(Unit))
            runCurrent()
            detail.reloadAll()
            runCurrent()
            checkBoth(1, true)

            repo.detail = initial.copy(reactions = listOf(GithubReaction(LIKE, 4, true)))
            forum.load()
            runCurrent()
            checkBoth(4, true)
            repo.reactResult = CompletableDeferred()
            detail.reactDiscussion(LIKE)
            checkBoth(3, false)
            forum.load()
            runCurrent()
            checkBoth(3, false)
            repo.reactResult.complete(Result.failure(GithubDiscussionException("failed")))
            runCurrent()
            checkBoth(4, true)
        } finally {
            detail.viewModelScope.cancel()
            forum.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun firstOpenDuringLikeAndLaterFailureKeepOtherEmoji() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post.copy(canReact = true))
        val forum = DiscussionsViewModel("fixture", "repo", repo)
        runCurrent()
        val pending = CompletableDeferred<Result<Unit>>()
        repo.reactResult = pending
        forum.toggleLike(post.id)
        val detail = DiscussionDetailViewModel(forum.state.value.items.single(), repo, forum)
        try {
            runCurrent()
            assertEquals(1, detail.discussion.reactions.count(LIKE))
            repo.reactResult = CompletableDeferred(Result.success(Unit))
            detail.reactDiscussion("HEART")
            runCurrent()
            pending.complete(Result.failure(GithubDiscussionException("failed")))
            runCurrent()
            val expected = listOf(GithubReaction("HEART", 1, true))
            assertEquals(expected, detail.discussion.reactions)
            assertEquals(expected, forum.state.value.items.single().reactions)
        } finally {
            detail.viewModelScope.cancel()
            forum.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun replyLikeSurvivesExpandingStalePreviewAndRefresh() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val reply = GithubDiscussionComment(id = "R", body = "reply", author = "fixture", isAnswer = false)
        val floor = reply.copy(id = "F", previewReplies = listOf(reply), replyCount = 3)
        val repo = FakeRepo(post).apply { floors = listOf(floor) }
        val detail = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            val replies = detail.replies(floor)
            repo.reactResult = CompletableDeferred()
            detail.reactComment(reply, LIKE)
            replies.expand()
            runCurrent()
            assertEquals(1, replies.loader.state.value.items.single().reactions.count(LIKE))
            repo.reactResult.complete(Result.failure(GithubDiscussionException("failed")))
            runCurrent()
            assertEquals(0, replies.preview.single().reactions.count(LIKE))
            assertEquals(0, replies.loader.state.value.items.single().reactions.count(LIKE))
        } finally {
            detail.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun lateResponsesCannotUndoANewerWriteAndProtectionExpires() = runTest {
        val time = kotlin.time.TestTimeSource()
        val state = ReactionSender(FakeRepo(post), this, time) { _, _ -> }
        val stale = state.beginRead()
        state.toggle(post.id, LIKE, emptyList())
        runCurrent()
        val liked = listOf(GithubReaction(LIKE, 1, true))
        assertEquals(liked, state.receive(post.id, emptyList(), stale))
        assertEquals(liked, state.receive(post.id, emptyList(), state.beginRead()))
        time += kotlin.time.Duration.parse("16s")
        assertEquals(emptyList(), state.receive(post.id, emptyList(), state.beginRead()))
    }

    @Test
    fun timeoutAfterServerConfirmedLikeDoesNotRemoveIt() = runTest {
        val repo = FakeRepo(post).apply { reactResult = CompletableDeferred() }
        val state = ReactionSender(repo, this) { _, _ -> }
        state.toggle(post.id, LIKE, emptyList())
        runCurrent()
        val confirmed = listOf(GithubReaction(LIKE, 3, true))
        assertEquals(confirmed, state.receive(post.id, confirmed, state.beginRead()))
        repo.reactResult.complete(Result.failure(java.net.SocketTimeoutException()))
        runCurrent()
        assertEquals(confirmed, state.current(post.id, emptyList()))
    }

    @Test
    fun editResponsesUpdateTrackedCountsAndKeepPendingEmoji() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val likes = listOf(GithubReaction(LIKE, 6, false))
        val floor = GithubDiscussionComment(id = "F", body = "old", author = "fixture", isAnswer = false,
            reactions = likes)
        val repo = FakeRepo(post.copy(reactions = likes)).apply { floors = listOf(floor) }
        val vm = DiscussionDetailViewModel(repo.detail, repo)
        try {
            runCurrent()
            repo.reactResult = CompletableDeferred()
            vm.reactComment(floor, "HEART")
            vm.reactDiscussion("HEART")
            val updated = listOf(GithubReaction(LIKE, 7, false))
            repo.detail = post.copy(reactions = updated)
            repo.floors = listOf(floor.copy(reactions = updated))
            vm.submit(EditorTarget.EditComment(floor), null, "new").getOrThrow()
            vm.submit(EditorTarget.EditDiscussion, "new", "new").getOrThrow()
            val expected = updated.toggled("HEART")
            assertEquals(expected, vm.loader.state.value.items.single().reactions)
            assertEquals(expected, vm.discussion.reactions)
            repo.reactResult.complete(Result.success(Unit))
            runCurrent()
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 进帖的刷新还没回来就改了标题：旧内容晚到时不能把新标题盖掉。 */
    @Test
    fun lateReloadDoesNotUndoAnEdit() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = FakeRepo(post)
        val response = CompletableDeferred<GithubDiscussion>()
        repo.delayedDetail = response
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            vm.submit(EditorTarget.EditDiscussion, "新标题（假）", "新正文（假）").getOrThrow()
            response.complete(post)
            runCurrent()
            assertEquals("新标题（假）", vm.discussion.title)
            assertEquals("新正文（假）", vm.discussion.body)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 预览、展开后的列表各读各的：哪边读到新的回应，另一边也要跟上，收起来不能退回旧数字。 */
    @Test
    fun previewAndExpandedRepliesShowTheSameReactions() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        fun likes(count: Int, mine: Boolean) = listOf(GithubReaction(LIKE, count, mine))
        val reply = GithubDiscussionComment(id = "R", body = "reply", author = "fixture", isAnswer = false, reactions = likes(1, false))
        val floor = reply.copy(id = "F", previewReplies = listOf(reply), replyCount = 3)
        val repo = FakeRepo(post).apply { floors = listOf(floor) }
        val vm = DiscussionDetailViewModel(post, repo)
        try {
            runCurrent()
            val replies = vm.replies(floor)
            repo.floors = listOf(floor.copy(previewReplies = listOf(reply.copy(reactions = likes(4, true)))))
            replies.expand()
            runCurrent()
            assertEquals(likes(4, true), replies.preview.single().reactions)

            repo.floors = listOf(floor.copy(previewReplies = listOf(reply.copy(reactions = likes(5, true)))))
            vm.reloadAll()
            runCurrent()
            assertEquals(likes(5, true), replies.preview.single().reactions)
            assertEquals(likes(5, true), replies.loader.state.value.items.single().reactions)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun lateDetailReadUpdatesListWithoutScreenCallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val initial = post.copy(canReact = true, reactions = listOf(GithubReaction(LIKE, 6, false)))
        val repo = FakeRepo(initial)
        val forum = DiscussionsViewModel("fixture", "repo", repo)
        val response = CompletableDeferred<GithubDiscussion>()
        repo.delayedDetail = response
        val detail = DiscussionDetailViewModel(initial, repo, forum)
        try {
            runCurrent()
            val liked = listOf(GithubReaction(LIKE, 7, true))
            response.complete(initial.copy(reactions = liked))
            runCurrent()
            assertEquals(liked, forum.state.value.items.single().reactions)
            forum.toggleLike(post.id)
            runCurrent()
            assertEquals(listOf(LIKE to false), repo.calls)
            assertEquals(initial.reactions, detail.discussion.reactions)
        } finally {
            detail.viewModelScope.cancel()
            forum.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun readStartedBeforeToggleCannotConfirmTimedOutWrite() = runTest {
        val repo = FakeRepo(post).apply { reactResult = CompletableDeferred() }
        val state = ReactionSender(repo, this) { _, _ -> }
        val stale = state.beginRead()
        var failure: Throwable? = null
        state.toggle(post.id, LIKE, emptyList()) { failure = it }
        runCurrent()
        state.receive(post.id, listOf(GithubReaction(LIKE, 1, true)), stale)
        val timeout = java.net.SocketTimeoutException()
        repo.reactResult.complete(Result.failure(timeout))
        runCurrent()
        assertEquals(timeout, failure)
        assertEquals(emptyList(), state.current(post.id, emptyList()))
    }

    /** 赞还在路上就撤回，期间刷新读到的「没赞过」是旧状态，不能当成撤回已经生效。 */
    @Test
    fun readBeforeTheWithdrawalIsSentCannotConfirmIt() = runTest {
        val liking = CompletableDeferred<Result<Unit>>()
        val withdrawing = CompletableDeferred<Result<Unit>>()
        val repo = FakeRepo(post).apply { reactResult = liking }
        val state = ReactionSender(repo, this) { _, _ -> }
        var failure: Throwable? = null
        state.toggle(post.id, LIKE, emptyList())
        runCurrent()
        state.toggle(post.id, LIKE, emptyList()) { failure = it }
        state.receive(post.id, emptyList(), state.beginRead())
        repo.reactResult = withdrawing
        liking.complete(Result.success(Unit))
        runCurrent()
        val timeout = java.net.SocketTimeoutException()
        withdrawing.complete(Result.failure(timeout))
        runCurrent()
        assertEquals(timeout, failure)
        assertEquals(listOf(GithubReaction(LIKE, 1, true)), state.current(post.id, emptyList()))
    }

    /** 连点后立即退出社区：最后那一下照样送到 GitHub。 */
    @Test
    fun lastTapIsSentAfterLeavingThePage() = runTest {
        val liking = CompletableDeferred<Result<Unit>>()
        val repo = FakeRepo(post).apply { reactResult = liking }
        val page = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = ReactionSender(repo, page) { _, _ -> }
        state.toggle(post.id, LIKE, emptyList())
        runCurrent()
        state.toggle(post.id, LIKE, emptyList())
        page.cancel()
        liking.complete(Result.success(Unit))
        runCurrent()
        assertEquals(listOf(LIKE to true, LIKE to false), repo.calls)
    }

    @Test
    fun rejectedUnlikeRollsBackAndReportsErrorDespiteMatchingRead() = runTest {
        val repo = FakeRepo(post)
        val state = ReactionSender(repo, this) { _, _ -> }
        state.toggle(post.id, LIKE, emptyList())
        runCurrent()
        val liked = listOf(GithubReaction(LIKE, 1, true))
        assertEquals(liked, state.receive(post.id, emptyList(), state.beginRead()))
        var failure: Throwable? = null
        repo.reactResult = CompletableDeferred()
        state.toggle(post.id, LIKE, liked) { failure = it }
        runCurrent()
        assertEquals(emptyList(), state.receive(post.id, emptyList(), state.beginRead()))
        val denied = GithubApiException(403)
        repo.reactResult.complete(Result.failure(denied))
        runCurrent()
        assertEquals(denied, failure)
        assertEquals(liked, state.current(post.id, emptyList()))
    }

    private class FakeRepo(var detail: GithubDiscussion) : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
        token = { null },
        transport = GithubHttpTransport { _, _, _ -> error("Unexpected network request") },
    ) {
        var reactResult = CompletableDeferred(Result.success(Unit))
        var replyResult = CompletableDeferred(Result.success("C"))
        var replies = 0
        var floors = emptyList<GithubDiscussionComment>()

        var delayedDetail: CompletableDeferred<GithubDiscussion>? = null
        override suspend fun detail(owner: String, name: String, number: Int) =
            Result.success(delayedDetail?.await() ?: detail)
        override suspend fun edit(id: String, title: String, body: String) =
            Result.success(detail.copy(title = title, body = body))
        override suspend fun editComment(id: String, body: String) =
            Result.success(floors.single { it.id == id }.copy(body = body))
        override suspend fun comments(id: String, cursor: String?) = Result.success(GithubDiscussionComments(floors, null))
        override suspend fun deleteComment(id: String) = Result.success(Unit)
        val calls = mutableListOf<Pair<String, Boolean>>()
        override suspend fun react(subjectId: String, content: String, add: Boolean): Result<Unit> {
            calls += content to add
            return reactResult.await()
        }
        override suspend fun list(owner: String, name: String, cursor: String?, query: DiscussionQuery) =
            Result.success(GithubDiscussionPage("repo", listOf(detail), null))
        override suspend fun categories(owner: String, name: String) = Result.success(listOf(detail.category))
        override suspend fun replies(commentId: String, cursor: String?) =
            Result.success(GithubDiscussionComments(floors.single().previewReplies, null))
        override suspend fun reply(discussionId: String, body: String): Result<String> {
            replies++
            return replyResult.await()
        }
    }
}
