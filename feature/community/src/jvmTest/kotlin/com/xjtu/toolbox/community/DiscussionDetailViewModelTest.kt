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

    private class FakeRepo(var detail: GithubDiscussion) : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
        token = { null },
        transport = GithubHttpTransport { _, _, _ -> error("Unexpected network request") },
    ) {
        var reactResult = CompletableDeferred(Result.success(Unit))
        var replyResult = CompletableDeferred(Result.success("C"))
        var replies = 0

        override suspend fun detail(owner: String, name: String, number: Int) = Result.success(detail)
        override suspend fun comments(id: String, cursor: String?) = Result.success(GithubDiscussionComments(emptyList(), null))
        override suspend fun react(subjectId: String, content: String, add: Boolean) = reactResult.await()
        override suspend fun reply(discussionId: String, body: String): Result<String> {
            replies++
            return replyResult.await()
        }
    }
}
