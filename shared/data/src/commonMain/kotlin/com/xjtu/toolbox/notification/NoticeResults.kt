package com.xjtu.toolbox.notification

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

/** 列表页保留各来源条目；搜索结果按相同链接去重合并。 */
object NoticeResults {
    fun merge(
        results: List<Pair<NotificationSource, Result<NotificationPage>>>,
        domainFailed: (NotificationSource) -> Boolean = { false },
    ): MergedNotificationPage {
        val skipped = mutableSetOf<NotificationSource>()
        val items = mutableListOf<Notification>()
        val reached = mutableMapOf<NotificationSource, LocalDate>()
        var more = false
        for ((source, result) in results) {
            val page = result.getOrNull()
            if (page == null || page.failed || (page.items.isEmpty() && domainFailed(source))) {
                skipped.add(source)
            } else {
                items.addAll(page.items)
                more = more || page.hasMore
                // 取站点原来顺序里的最后一条，不取最早的：置顶的旧通知排在页首，不代表翻到了那天
                if (page.hasMore) page.items.lastOrNull { it.dated }?.let { reached[source] = it.date }
            }
        }
        return MergedNotificationPage(items.sortedByDescending { it.date }, skipped, more, reached)
    }

    fun filterTitles(items: List<Notification>, keyword: String): List<Notification> {
        val terms = keyword.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return items.filter { item -> terms.all { item.title.contains(it, ignoreCase = true) } }
    }

    suspend fun searchSource(
        beforeRetry: () -> Unit = {},
        fetch: suspend () -> List<Notification>,
    ): Result<List<Notification>> {
        repeat(2) { attempt ->
            try {
                return Result.success(fetch())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (attempt == 1) return Result.failure(error)
                delay(1_200)
                beforeRetry()
            }
        }
        error("unreachable")
    }

    fun search(results: List<Pair<NotificationSource, Result<List<Notification>>>>): MergedNotificationPage {
        val skipped = results.filter { it.second.isFailure }.map { it.first }.toSet()
        val items = results.flatMap { it.second.getOrDefault(emptyList()) }
            .distinctBy { it.link }.sortedByDescending { it.date }
        return MergedNotificationPage(items, skipped, hasMore = false)
    }
}
