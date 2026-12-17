package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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
