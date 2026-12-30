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
            reacting.complete(Result.failure(GithubDiscussionException("断网（假）")))
            runCurrent()
            assertEquals(listOf(true, false), repo.reactions)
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
            reacting.complete(Result.failure(GithubDiscussionException("断网（假）")))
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
            assertEquals(listOf(true), repo.reactions, "第一个没回来之前不发第二个")

            reacting.complete(Result.success(Unit))
            runCurrent()
            assertEquals(listOf(true, false), repo.reactions)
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

    private class FakeRepo(var detail: GithubDiscussion) : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
        token = { null },
        transport = GithubHttpTransport { _, _, _ -> error("Unexpected network request") },
    ) {
        var reactResult = CompletableDeferred(Result.success(Unit))
        var replyResult = CompletableDeferred(Result.success("C"))
        var replies = 0
        var floors = emptyList<GithubDiscussionComment>()

        override suspend fun detail(owner: String, name: String, number: Int) = Result.success(detail)
        override suspend fun comments(id: String, cursor: String?) = Result.success(GithubDiscussionComments(floors, null))
        override suspend fun deleteComment(id: String) = Result.success(Unit)
        val reactions = mutableListOf<Boolean>()
        override suspend fun react(subjectId: String, content: String, add: Boolean): Result<Unit> {
            reactions += add
            return reactResult.await()
        }
        override suspend fun reply(discussionId: String, body: String): Result<String> {
            replies++
            return replyResult.await()
        }
    }
}
