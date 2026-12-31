package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class PluginSubscriptionStoreConcurrencyTest {
    private val sha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

    private class AtomicKvStore : KeyValueStore {
        private val data = ConcurrentHashMap<String, Any>()
        override fun getString(key: String): String? = data[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { data[key] = value }
        override fun getInt(key: String, default: Int): Int = data[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { data[key] = value }
        override fun getStringSet(key: String): Set<String>? {
            @Suppress("UNCHECKED_CAST")
            return data[key] as? Set<String>
        }
        override fun putStringSet(key: String, value: Set<String>) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
        override fun contains(key: String): Boolean = data.containsKey(key)
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() { data.clear() }
    }

    @Test
    fun concurrentSubscribeBindAndRefreshLoseNoWrites() = runBlocking {
        val count = 30
        val versionCounter = AtomicInteger(10)
        val env = PluginHostEnvironment(
            platform = "android",
            supportedRuntimes = setOf("dex", "js-v1"),
            hostVersionCode = 120,
            supportedCapabilities = emptySet(),
        )
        val store = PluginSubscriptionStore(
            store = AtomicKvStore(),
            fetchJson = { url, _ ->
                val slug = url.substringAfter("repos/alice/").substringBefore("/")
                """
                    {
                      "schema": 1,
                      "id": "top.dzhz.plugin.$slug",
                      "name": "$slug",
                      "version": "1.0.${versionCounter.incrementAndGet()}",
                      "versionCode": ${versionCounter.get()},
                      "channel": "stable",
                      "type": "dex",
                      "download": "https://example.com/$slug.zip",
                      "sha256": "$sha"
                    }
                """.trimIndent()
            },
            clockMs = { 1000L },
        )

        val jobs = (0 until count).map { idx ->
            launch(Dispatchers.Default) {
                val slug = "plug$idx"
                val target = PluginRepoUrlParser.parse("https://plugins.example.org/repos/alice/$slug/dzhz.plugin-release.json")
                val entry = MarketEntry(
                    id = "top.dzhz.plugin.$slug",
                    name = slug,
                    summary = "",
                    isWeb = false,
                    version = "1.0.0",
                    author = "alice",
                    versionCode = 1,
                    download = "https://example.com/$slug.zip",
                    sha256 = sha,
                )
                val sub = store.subscribe(
                    SubscriptionPreview(
                        target = target,
                        trackBeta = false,
                        entry = entry,
                        releaseTag = "v1.0.0",
                        releaseNotes = "",
                        releaseUrl = target.canonicalUrl,
                        selection = ArtifactSelectionResult.Selected(
                            artifact = entry.effectiveArtifacts().single(),
                            entry = entry,
                            degradedOptionalCapabilities = emptyList(),
                        ),
                    ),
                )
                store.bindPluginSource(
                    "top.dzhz.plugin.$slug",
                    PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl),
                )
                store.setBetaChannel(sub.id, idx % 2 == 0)
                store.refreshOne(sub.id, env)
            }
        }
        jobs.joinAll()

        val subs = store.subscriptions()
        val bindings = store.sourceBindings()
        assertEquals(count, subs.size, "Expected all $count subscriptions to survive concurrent writes")
        assertEquals(count, bindings.size, "Expected all $count bindings to survive concurrent writes")
        for (idx in 0 until count) {
            val slug = "plug$idx"
            val sub = subs.first { it.cachedEntry?.id == "top.dzhz.plugin.$slug" }
            assertEquals(idx % 2 == 0, sub.trackBeta)
            assertEquals(sub.id, (bindings["top.dzhz.plugin.$slug"] as PluginUpdateSource.RepoSubscription).subscriptionId)
        }
    }
}
