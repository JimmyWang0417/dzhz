package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProjectStoryDataTest {
    @Test
    fun storedSnapshotStillWorksAfterAReadErrorOrInvalidPublicResponse() = runTest {
        val store = keyValueStore("project-story-test-${UUID.randomUUID()}")
        val latest = ProjectStory(date = "2030-01-02", born = "2026-02-18", commits = 3)
        try {
            assertEquals(latest, resolveProjectStory(store, refresh = true) { url ->
                assertEquals("https://dl.dzhz.top/project_story.json", url)
                AppJson.encodeToString(latest)
            })
            assertEquals(latest, resolveProjectStory(store, refresh = true) { error("offline") })
            assertEquals(latest, resolveProjectStory(store, refresh = true) { "<html>unavailable</html>" })
            assertEquals(latest, resolveProjectStory(store, refresh = false) { error("must not be requested") })
        } finally {
            store.clear()
        }
    }

    @Test
    fun invalidDatesNeverReplaceTheLastGoodStory() = runTest {
        val store = keyValueStore("project-story-test-${UUID.randomUUID()}")
        val good = ProjectStory(
            date = "2030-03-01", born = "2026-02-18T23:10",
            stars = listOf("2028-02-29"),
            firstIssue = ProjectStory.IssueRef(1, "首条反馈", "2026-03-04"),
            hottestIssue = ProjectStory.IssueRef(2, "热门反馈", comments = 7),
        )
        val newer = good.copy(date = "2030-03-02")
        val impossible = "2030-02-29"
        val invalid = listOf(
            newer.copy(date = "2030-13-01"),
            newer.copy(born = "${impossible}T23:10"),
            newer.copy(born = "2026-02-18T25:30"),
            newer.copy(stars = listOf("2028-02-29", impossible, "2030-03-01")),
            newer.copy(releases = listOf(ProjectStory.Release("1", "2027-02-18"), ProjectStory.Release("2", impossible))),
            newer.copy(firstIssue = ProjectStory.IssueRef(1, "无日期")),
            newer.copy(firstIssue = ProjectStory.IssueRef(1, "日期错误", impossible)),
            newer.copy(hottestIssue = ProjectStory.IssueRef(2, "日期错误", impossible)),
        )
        val raw = AppJson.encodeToString(good)
        try {
            assertEquals(good, resolveProjectStory(store, true) { raw })
            for (item in invalid) {
                val response = AppJson.encodeToString(item)
                assertNull(parseProjectStory(response))
                assertEquals(good, resolveProjectStory(store, true) { response })
                assertEquals(raw, store.getString("json"))
            }
            assertEquals(good, resolveProjectStory(store, true) { AppJson.encodeToString(good.copy(date = "2030-02-28")) })
            assertEquals(raw, store.getString("json"))
        } finally { store.clear() }
    }

    @Test
    fun invalidStoredDatesFallBackToTheBundledStoryOffline() = runTest {
        val store = keyValueStore("project-story-test-${UUID.randomUUID()}")
        val bundled = assertNotNull(parseProjectStory(reportAsset("project-story-snapshot.json")))
        val bad = AppJson.encodeToString(bundled.copy(date = "2099-01-01", stars = listOf("invalid")))
        try {
            store.putString("json", bad)
            assertEquals(bundled, resolveProjectStory(store, false) { error("offline") })
            assertEquals(bundled, resolveProjectStory(store, true) { bad })
            store.clear()
            assertEquals(bundled, resolveProjectStory(store, true) { bad })
            assertNull(store.getString("json"))
        } finally { store.clear() }
    }

    @Test
    fun cancellationDoesNotPublishFreshCacheOrFallBackToBundledReport() = runTest {
        val store = keyValueStore("project-story-test-${UUID.randomUUID()}")
        try {
            assertFailsWith<CancellationException> {
                resolveProjectStory(store, refresh = true) { throw CancellationException("leave") }
            }
            assertEquals(null, store.getString("json"))
        } finally {
            store.clear()
        }
    }
}
