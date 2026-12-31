package com.xjtu.toolbox.plugin.sdk

import kotlin.test.Test
import kotlin.test.assertEquals

class PluginV3SdkTest {
    private fun noopContext(): CrossPlatformPluginContext = object : CrossPlatformPluginContext {
        override val pluginId = "top.dzhz.sdk.test"
        override val hostVersionCode = 120
        override val platform = "kmp"
        override val isDarkTheme = false
        override val primaryColor = 0
        override fun hasCapability(capId: String) = false
        override suspend fun invokeCapability(
            capId: String,
            method: String,
            argsJson: String,
            inUserGesture: Boolean,
        ) = "{}"
        override suspend fun readStorage(key: String): String? = null
        override suspend fun writeStorage(key: String, value: String) = true
        override suspend fun syncReminder(nextJson: String?, completedJson: String?, dismiss: Boolean) = true
        override suspend fun setFocusUntilMs(untilMs: Long?) = true
        override suspend fun schoolTool(name: String, argsJson: String) = "{}"
        override suspend fun currentUserProfile() = "{}"
        override suspend fun siteRequest(
            siteId: String,
            method: String,
            url: String,
            headersJson: String,
            body: String?,
        ) = "{}"
        override suspend fun openPackageFile(path: String): ByteArray? = null
        override fun toast(message: String) = Unit
        override fun log(message: String) = Unit
    }

    @Test
    fun sharedPageTracksPerSessionInvalidatorsWithoutOverwritingOrPrematureDestroy() {
        var destroyCount = 0
        val sharedPage = object : CrossPlatformPluginPage() {
            override fun id() = "main"
            override fun render() = """{"ok":true}"""
            fun trigger(seq: Long? = null) = invalidate(seq)
            override fun onDestroy() {
                destroyCount++
            }
        }
        val entry = object : CrossPlatformPluginEntry {
            override fun create(context: CrossPlatformPluginContext): CrossPlatformPlugin =
                object : CrossPlatformPlugin {
                    override fun pages() = listOf(sharedPage)
                }
        }
        val invalidated = mutableListOf<Pair<String, Long>>()
        val harness = CrossPlatformJsHarness(entry, noopContext()) { s, seq ->
            invalidated += s to seq
        }

        harness.openPage("main", "s1")
        harness.openPage("main", "s2")
        // Advance s1 seq to 5 while s2 stays at 0.
        harness.onAction("s1", 5L, "bump", null)

        // Both sessions stay wired independently; s2 must not be poisoned by s1's seq=5.
        sharedPage.trigger(5L)
        assertEquals(listOf("s1" to 5L, "s2" to 0L), invalidated)

        // Destroying s1 detaches only s1 and must NOT destroy the shared page while s2 is active.
        invalidated.clear()
        harness.onLifecycle("s1", "destroy")
        assertEquals(0, destroyCount)

        // Legacy slot stays isolated from session invalidators.
        var legacyCalls = 0
        sharedPage.attachInvalidator { legacyCalls++ }
        sharedPage.attachInvalidator(null)
        assertEquals(0, legacyCalls)

        // s2 invalidator still fires after s1 is destroyed and legacy slot is cleared.
        sharedPage.trigger()
        assertEquals(listOf("s2" to 0L), invalidated)

        // Destroying the last session destroys the shared page exactly once.
        harness.onLifecycle("s2", "destroy")
        assertEquals(1, destroyCount)

        // Re-open both and close harness: shared page destroyed once more (not twice).
        harness.openPage("main", "s3")
        harness.openPage("main", "s4")
        harness.close()
        assertEquals(2, destroyCount)
    }

    @Test
    fun createPageGivesEachSessionIsolatedInstanceAndLifecycle() {
        val pages = mutableMapOf<String, IsolatedTestPage>()
        val entry = object : CrossPlatformPluginEntry {
            override fun create(context: CrossPlatformPluginContext): CrossPlatformPlugin =
                object : CrossPlatformPlugin {
                    override fun pages() = emptyList<CrossPlatformPluginPage>()
                    override fun createPage(pageId: String, sessionId: String): CrossPlatformPluginPage? {
                        if (pageId != "detail") return null
                        return IsolatedTestPage(sessionId).also { pages[sessionId] = it }
                    }
                }
        }
        val invalidated = mutableListOf<Pair<String, Long>>()
        val harness = CrossPlatformJsHarness(entry, noopContext()) { s, seq ->
            invalidated += s to seq
        }

        harness.openPage("detail", "a")
        harness.openPage("detail", "b")
        harness.onAction("a", 1L, "set", "alpha")
        harness.onAction("b", 2L, "set", "beta")

        assertEquals("""{"session":"a","value":"alpha"}""", harness.renderJson("a"))
        assertEquals("""{"session":"b","value":"beta"}""", harness.renderJson("b"))

        pages.getValue("a").triggerAsync(1L)
        assertEquals(listOf("a" to 1L), invalidated)

        harness.onLifecycle("a", "destroy")
        assertEquals(1, pages.getValue("a").destroyed)
        assertEquals(0, pages.getValue("b").destroyed)

        invalidated.clear()
        pages.getValue("b").triggerAsync(2L)
        assertEquals(listOf("b" to 2L), invalidated)
        harness.close()
        assertEquals(1, pages.getValue("b").destroyed)
    }

    @Test
    fun asyncInvalidatePropagatesSeqAndDropsStaleOutOfOrderUpdates() {
        val pendingAsync = mutableMapOf<String, () -> Unit>()
        var pageRef: AsyncTestPage? = null
        val entry = object : CrossPlatformPluginEntry {
            override fun create(context: CrossPlatformPluginContext): CrossPlatformPlugin =
                object : CrossPlatformPlugin {
                    override fun pages() = listOf(
                        AsyncTestPage { key, trigger -> pendingAsync[key] = trigger }.also { pageRef = it },
                    )
                }
        }
        val invalidated = mutableListOf<Pair<String, Long>>()
        val harness = CrossPlatformJsHarness(entry, noopContext()) { s, seq ->
            invalidated += s to seq
        }

        harness.openPage("async", "s1")
        harness.onAction("s1", 1L, "fetch", "old")
        harness.onAction("s1", 2L, "fetch", "new")

        // Stale seq=1 async completion must be dropped instead of being promoted to seq=2.
        pendingAsync.getValue("old").invoke()
        assertEquals(emptyList(), invalidated)

        // Matching seq=2 completion delivers seq=2.
        pendingAsync.getValue("new").invoke()
        assertEquals(listOf("s1" to 2L), invalidated)

        // Direct page listener receives explicit seq (and null when omitted).
        val direct = mutableListOf<Pair<String, Long?>>()
        val page = pageRef!!
        page.attachInvalidator("direct") { seq -> direct += "direct" to seq }
        page.triggerDirect(9L)
        page.triggerDirect(null)
        assertEquals(listOf("direct" to 9L, "direct" to null), direct)

        // Legacy 2-arg onAction remains compatible via delegation.
        val legacyCalls = mutableListOf<Pair<String, String?>>()
        val legacyPage = object : CrossPlatformPluginPage() {
            override fun id() = "legacy"
            override fun render() = "{}"
            override fun onAction(actionId: String, value: String?) {
                legacyCalls += actionId to value
                invalidate()
            }
        }
        val legacyEvents = mutableListOf<Pair<String, Long>>()
        val legacyHarness = CrossPlatformJsHarness(
            object : CrossPlatformPluginEntry {
                override fun create(context: CrossPlatformPluginContext) = object : CrossPlatformPlugin {
                    override fun pages() = listOf(legacyPage)
                }
            },
            noopContext(),
        ) { s, seq -> legacyEvents += s to seq }
        legacyHarness.openPage("legacy", "l1")
        legacyHarness.onAction("l1", 3L, "tap", "ok")
        assertEquals(listOf<Pair<String, String?>>("tap" to "ok"), legacyCalls)
        assertEquals(listOf("l1" to 3L), legacyEvents)
        legacyHarness.close()
        harness.close()
    }

    private class IsolatedTestPage(private val session: String) : CrossPlatformPluginPage() {
        private var value: String = ""
        var destroyed: Int = 0
        override fun id() = "detail"
        override fun render() = """{"session":"$session","value":"$value"}"""
        override fun onAction(actionId: String, value: String?, seq: Long) {
            if (actionId == "set") {
                this.value = value.orEmpty()
            }
        }
        override fun onDestroy() {
            destroyed++
        }
        fun triggerAsync(seq: Long) = invalidate(seq)
    }

    private class AsyncTestPage(
        private val register: (key: String, trigger: () -> Unit) -> Unit,
    ) : CrossPlatformPluginPage() {
        override fun id() = "async"
        override fun render() = "{}"
        override fun onAction(actionId: String, value: String?, seq: Long) {
            if (actionId == "fetch" && value != null) {
                register(value) { invalidate(seq) }
            }
        }
        fun triggerDirect(seq: Long?) = invalidate(seq)
    }
}
