package com.xjtu.toolbox.community

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class IssueRefResolverTest {
    @Test
    fun listPrefetchResolvesEveryBodyInOneQueryAndNeverAsksTwice() = runTest {
        val repo = RefRepo()
        val resolver = IssueRefResolver(repo, this)

        resolver.prefetch(listOf("见 #12 和 GH-7", "没有编号", "`#99` 在代码里不算，#12 重复"))
        advanceUntilIdle()
        assertEquals(listOf(setOf(12, 7)), repo.asked)
        assertEquals(mapOf(12 to GithubRefKind.DISCUSSION, 7 to GithubRefKind.DISCUSSION), resolver.kinds.toMap())

        // 点开帖子时正文再要一遍：已经查过，不再发请求
        resolver.request(setOf(12, 7))
        resolver.prefetch(listOf("#12"))
        advanceUntilIdle()
        assertEquals(1, repo.asked.size)
    }

    @Test
    fun failedLookupIsRetriedOnTheNextRequest() = runTest {
        val repo = RefRepo(failures = 1)
        val resolver = IssueRefResolver(repo, this)

        resolver.prefetch(listOf("见 #12"))
        advanceUntilIdle()
        assertEquals(emptyMap(), resolver.kinds.toMap())

        // 网络恢复后点开帖子：上次失败的编号要重新查
        resolver.request(setOf(12))
        advanceUntilIdle()
        assertEquals(listOf(setOf(12), setOf(12)), repo.asked)
        assertEquals(mapOf(12 to GithubRefKind.DISCUSSION), resolver.kinds.toMap())
    }

    private class RefRepo(private var failures: Int = 0) : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
        token = { null },
        transport = GithubHttpTransport { _, _, _ -> error("Unexpected network request") },
    ) {
        val asked = mutableListOf<Set<Int>>()
        override suspend fun referenceKinds(owner: String, name: String, numbers: Set<Int>): Result<Map<Int, GithubRefKind>> {
            asked += numbers
            if (failures > 0) {
                failures--
                return Result.failure(IllegalStateException("offline"))
            }
            return Result.success(numbers.associateWith { GithubRefKind.DISCUSSION })
        }
    }
}
