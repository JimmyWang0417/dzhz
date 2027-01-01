package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

data class ProtocolEndpoint(
    val protocol: RepoApiProtocol,
    val url: String,
)

data class RepoReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val size: Long = 0L,
)

data class RepoRelease(
    val tag: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val prerelease: Boolean,
    val draft: Boolean,
    val publishedAt: String = "",
    val assets: List<RepoReleaseAsset> = emptyList(),
)

data class DiscoveredRepoRelease(
    val target: RepoSubscriptionTarget,
    val entry: MarketEntry,
    val releaseTag: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val selection: ArtifactSelectionResult,
    val usesPlaceholderId: Boolean = false,
)

/**
 * Protocol-driven release discovery across GitHub/GHE REST v3, Gitea/Forgejo/Codeberg v1,
 * Gitee/GitCode v5, GitLab v4 (including self-hosted nested subgroups), and direct HTTPS
 * `dzhz.plugin-release.json` manifest URLs.
 */
object PluginRepoAdapters {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val VERSION_CODE_COMMENT_REGEX = Regex("<!--\\s*versionCode\\s*:\\s*(\\d+)\\s*-->")
    private val SHA256_SUMS_NAMES = setOf("sha256sums", "sha256sums.txt")

    fun candidateEndpoints(target: RepoSubscriptionTarget): List<ProtocolEndpoint> {
        val protocol = resolveProtocol(target)
        return when (protocol) {
            RepoApiProtocol.GITHUB_REST -> listOf(githubEndpoint(target))
            RepoApiProtocol.GITEA_V1 -> listOf(giteaEndpoint(target))
            RepoApiProtocol.GITEE_V5 -> listOf(giteeEndpoint(target))
            RepoApiProtocol.GITLAB_V4 -> listOf(gitlabEndpoint(target))
            RepoApiProtocol.DIRECT_MANIFEST -> listOf(ProtocolEndpoint(protocol, target.canonicalUrl))
            RepoApiProtocol.AUTO -> autoEndpoints(target)
        }
    }

    fun releasesApiUrl(target: RepoSubscriptionTarget): String = candidateEndpoints(target).first().url

    fun parseReleases(forge: RepoForge, jsonText: String): List<RepoRelease> =
        parseReleasesByProtocol(protocolForForge(forge), jsonText)

    fun parseReleasesByProtocol(protocol: RepoApiProtocol, jsonText: String): List<RepoRelease> {
        val array = runCatching { json.parseToJsonElement(jsonText) as? JsonArray }.getOrNull()
            ?: throw IOException(NetworkStrings.current.repoReleaseInvalidJson)
        return array.mapNotNull { element -> parseReleaseElement(protocol, element) }
    }

    suspend fun discoverLatest(
        target: RepoSubscriptionTarget,
        trackBeta: Boolean,
        env: PluginHostEnvironment,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): DiscoveredRepoRelease {
        val endpoints = candidateEndpoints(target)
        var lastError: Throwable? = null
        for (endpoint in endpoints) {
            val result = tryDiscoverFromEndpoint(target, endpoint, trackBeta, env, fetchJson)
            if (result.isSuccess) return result.getOrThrow()
            val failure = result.exceptionOrNull()
            if (failure is CancellationException) throw failure
            lastError = failure
        }
        throw lastError as? IOException
            ?: IOException(lastError?.message ?: NetworkStrings.current.repoReleaseNoneAvailable, lastError)
    }

    private fun resolveProtocol(target: RepoSubscriptionTarget): RepoApiProtocol {
        if (target.protocol != RepoApiProtocol.AUTO) return target.protocol
        return protocolForForge(target.forge)
    }

    private fun protocolForForge(forge: RepoForge): RepoApiProtocol = when (forge) {
        RepoForge.GITHUB -> RepoApiProtocol.GITHUB_REST
        RepoForge.GITEE, RepoForge.GITCODE -> RepoApiProtocol.GITEE_V5
        RepoForge.GITLAB -> RepoApiProtocol.GITLAB_V4
        RepoForge.CODEBERG, RepoForge.FORGEJO_GITEA -> RepoApiProtocol.GITEA_V1
        RepoForge.DIRECT_MANIFEST -> RepoApiProtocol.DIRECT_MANIFEST
        RepoForge.CUSTOM_FORGE -> RepoApiProtocol.AUTO
    }

    private fun githubEndpoint(target: RepoSubscriptionTarget): ProtocolEndpoint {
        val url = if (target.host == "github.com") {
            "https://api.github.com/repos/${target.projectPath}/releases?per_page=15"
        } else {
            "https://${target.host}/api/v3/repos/${target.projectPath}/releases?per_page=15"
        }
        return ProtocolEndpoint(RepoApiProtocol.GITHUB_REST, url)
    }

    private fun giteeEndpoint(target: RepoSubscriptionTarget): ProtocolEndpoint {
        val url = if (target.host == "gitcode.com") {
            "https://api.gitcode.com/api/v5/repos/${target.projectPath}/releases?per_page=15"
        } else {
            "https://${target.host}/api/v5/repos/${target.projectPath}/releases?per_page=15"
        }
        return ProtocolEndpoint(RepoApiProtocol.GITEE_V5, url)
    }

    private fun giteaEndpoint(target: RepoSubscriptionTarget): ProtocolEndpoint =
        ProtocolEndpoint(
            RepoApiProtocol.GITEA_V1,
            "https://${target.host}/api/v1/repos/${target.projectPath}/releases?limit=15",
        )

    private fun gitlabEndpoint(target: RepoSubscriptionTarget): ProtocolEndpoint {
        val encoded = PluginRepoUrlParser.percentEncodePath(target.projectPath)
        return ProtocolEndpoint(
            RepoApiProtocol.GITLAB_V4,
            "https://${target.host}/api/v4/projects/$encoded/releases?per_page=15",
        )
    }

    private fun autoEndpoints(target: RepoSubscriptionTarget): List<ProtocolEndpoint> {
        val isNested = target.projectPath.count { it == '/' } >= 2
        val latestStd = "https://${target.host}/${target.projectPath}/releases/latest/download/dzhz.plugin-release.json"
        if (isNested) {
            val latestGl = "https://${target.host}/${target.projectPath}/-/releases/permalink/latest/downloads/dzhz.plugin-release.json"
            return listOf(
                gitlabEndpoint(target),
                ProtocolEndpoint(RepoApiProtocol.DIRECT_MANIFEST, latestGl),
                ProtocolEndpoint(RepoApiProtocol.DIRECT_MANIFEST, latestStd),
            )
        }
        return listOf(
            giteaEndpoint(target),
            gitlabEndpoint(target),
            githubEndpoint(target),
            giteeEndpoint(target),
            ProtocolEndpoint(RepoApiProtocol.DIRECT_MANIFEST, latestStd),
        )
    }

    private suspend fun tryDiscoverFromEndpoint(
        target: RepoSubscriptionTarget,
        endpoint: ProtocolEndpoint,
        trackBeta: Boolean,
        env: PluginHostEnvironment,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): Result<DiscoveredRepoRelease> = runCatching {
        val raw = fetchJson(endpoint.url, "application/json")
        if (endpoint.protocol == RepoApiProtocol.DIRECT_MANIFEST) {
            return@runCatching discoverFromDirectManifest(target, endpoint.url, raw, trackBeta, env)
        }
        val releases = parseReleasesByProtocol(endpoint.protocol, raw)
        discoverFromReleases(target, releases, trackBeta, env, fetchJson)
    }

    private fun discoverFromDirectManifest(
        target: RepoSubscriptionTarget,
        manifestUrl: String,
        manifestText: String,
        trackBeta: Boolean,
        env: PluginHostEnvironment,
    ): DiscoveredRepoRelease {
        val manifest = PluginReleaseManifestParser.parse(manifestText)
        val baseEntry = manifest.toMarketEntry()
        if (!trackBeta && baseEntry.channel.equals("beta", ignoreCase = true)) {
            throw IOException(NetworkStrings.current.repoReleaseNoMatchingChannel(NetworkStrings.current.repoChannelStable))
        }
        val entry = baseEntry.copy(
            notesUrl = baseEntry.notesUrl.ifBlank { manifestUrl },
            projectUrl = baseEntry.projectUrl.ifBlank { target.canonicalUrl },
        )
        return DiscoveredRepoRelease(
            target = target,
            entry = entry,
            releaseTag = "v${manifest.version}",
            releaseNotes = entry.notes,
            releaseUrl = entry.notesUrl,
            selection = MarketArtifactSelector.select(entry, env),
        )
    }

    private suspend fun discoverFromReleases(
        target: RepoSubscriptionTarget,
        releases: List<RepoRelease>,
        trackBeta: Boolean,
        env: PluginHostEnvironment,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): DiscoveredRepoRelease {
        val sorted = selectChannelReleases(releases, trackBeta)
        for (release in sorted) {
            val manifestAsset = release.assets.firstOrNull { PluginReleaseManifestParser.isManifestAssetName(it.name) }
            if (manifestAsset != null) {
                val found = resolveManifestRelease(target, release, manifestAsset, trackBeta, env, fetchJson)
                if (found != null) return found
                continue
            }
            return discoverFromAssetsFallback(target, release, env, fetchJson)
        }
        throw IOException(NetworkStrings.current.repoReleaseNoMatchingChannel(NetworkStrings.current.repoChannelStable))
    }

    private fun selectChannelReleases(releases: List<RepoRelease>, trackBeta: Boolean): List<RepoRelease> {
        val nonDraft = releases.filterNot { it.draft }
        if (nonDraft.isEmpty()) throw IOException(NetworkStrings.current.repoReleaseNoneAvailable)
        val filtered = if (trackBeta) nonDraft else nonDraft.filterNot {
            it.prerelease || PluginSemVer.isPrereleaseTag(it.tag)
        }
        if (filtered.isEmpty()) {
            val label = if (trackBeta) NetworkStrings.current.repoChannelBeta else NetworkStrings.current.repoChannelStable
            throw IOException(NetworkStrings.current.repoReleaseNoMatchingChannel(label))
        }
        return filtered.sortedWith { a, b ->
            PluginSemVer.compare(b.tag, a.tag).takeIf { it != 0 } ?: b.publishedAt.compareTo(a.publishedAt)
        }
    }

    private suspend fun resolveManifestRelease(
        target: RepoSubscriptionTarget,
        release: RepoRelease,
        manifestAsset: RepoReleaseAsset,
        trackBeta: Boolean,
        env: PluginHostEnvironment,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): DiscoveredRepoRelease? {
        val manifestText = fetchJson(manifestAsset.downloadUrl, "application/json")
        val manifest = PluginReleaseManifestParser.parse(manifestText)
        if (!trackBeta && manifest.channel == "beta") return null
        val baseEntry = manifest.toMarketEntry()
        val resolvedNotes = baseEntry.notes.ifBlank { release.body.take(2000) }
        val resolvedUrl = release.htmlUrl.ifBlank { target.canonicalUrl }
        val entry = baseEntry.copy(
            notes = resolvedNotes,
            notesUrl = baseEntry.notesUrl.ifBlank { release.htmlUrl },
            projectUrl = baseEntry.projectUrl.ifBlank { target.canonicalUrl },
        )
        return DiscoveredRepoRelease(
            target = target,
            entry = entry,
            releaseTag = release.tag,
            releaseNotes = resolvedNotes,
            releaseUrl = resolvedUrl,
            selection = MarketArtifactSelector.select(entry, env),
        )
    }

    private suspend fun discoverFromAssetsFallback(
        target: RepoSubscriptionTarget,
        release: RepoRelease,
        env: PluginHostEnvironment,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): DiscoveredRepoRelease {
        val zipAssets = release.assets.filter { it.name.endsWith(".zip", ignoreCase = true) }
        if (zipAssets.isEmpty()) throw IOException(NetworkStrings.current.repoReleaseNoZipAsset)
        val sumsMap = collectSha256Sums(release, fetchJson)
        val artifacts = zipAssets.mapNotNull { zip ->
            val sha256 = resolveZipChecksum(zip, release, sumsMap, fetchJson)
            if (sha256 == null || !MarketIndexParser.isValidSha256(sha256)) return@mapNotNull null
            val (platform, runtime) = inferPlatformAndRuntime(zip.name)
            MarketArtifact(platform = platform, runtime = runtime, download = zip.downloadUrl, sha256 = sha256, size = zip.size)
        }
        if (artifacts.isEmpty()) throw IOException(NetworkStrings.current.repoReleaseNoChecksum)
        val entry = buildFallbackEntry(target, release, artifacts)
        return DiscoveredRepoRelease(
            target = target,
            entry = entry,
            releaseTag = release.tag,
            releaseNotes = release.body.take(2000),
            releaseUrl = release.htmlUrl.ifBlank { target.canonicalUrl },
            selection = MarketArtifactSelector.select(entry, env),
            usesPlaceholderId = true,
        )
    }

    private suspend fun collectSha256Sums(
        release: RepoRelease,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): Map<String, String> {
        val sumsMap = linkedMapOf<String, String>()
        val sumsAssets = release.assets.filter { it.name.lowercase() in SHA256_SUMS_NAMES }
        for (sumsAsset in sumsAssets) {
            mergeSha256Entries(sumsMap, parseSha256Sums(fetchJson(sumsAsset.downloadUrl, "text/plain")))
        }
        return sumsMap
    }

    private fun mergeSha256Entries(sumsMap: MutableMap<String, String>, parsed: Map<String, String>) {
        for ((file, hex) in parsed) {
            if (file.isEmpty()) continue
            sumsMap[file] = hex
            val lower = file.lowercase()
            if (lower !in sumsMap) sumsMap[lower] = hex
        }
    }

    private suspend fun resolveZipChecksum(
        zip: RepoReleaseAsset,
        release: RepoRelease,
        sumsMap: Map<String, String>,
        fetchJson: suspend (url: String, accept: String) -> String,
    ): String? {
        val fromSums = sumsMap[zip.name] ?: sumsMap[zip.name.lowercase()]
        if (fromSums != null) return fromSums
        val sidecar = release.assets.firstOrNull {
            it.name.equals("${zip.name}.sha256", ignoreCase = true)
        } ?: return null
        val parsed = parseSha256Sums(fetchJson(sidecar.downloadUrl, "text/plain"))
        return parsed[zip.name] ?: parsed[zip.name.lowercase()] ?: parsed[""]
    }

    private fun buildFallbackEntry(
        target: RepoSubscriptionTarget,
        release: RepoRelease,
        artifacts: List<MarketArtifact>,
    ): MarketEntry {
        val version = release.tag.trim().let { if (it.startsWith("v", ignoreCase = true)) it.substring(1) else it }
        val commentVersionCode = VERSION_CODE_COMMENT_REGEX.find(release.body)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val versionCode = commentVersionCode?.takeIf { it > 0 } ?: 0
        val entryType = artifacts.first().runtime
        val syntheticId = syntheticPluginId(target)
        val isBeta = release.prerelease || PluginSemVer.isPrereleaseTag(release.tag)
        return MarketEntry(
            id = syntheticId,
            name = target.projectPath.substringAfterLast('/'),
            summary = release.name.takeIf { it.isNotBlank() && it != release.tag }.orEmpty(),
            isWeb = entryType == "web",
            isWebUi = entryType == "web-ui",
            version = version,
            author = target.projectPath.substringBefore('/'),
            versionCode = versionCode,
            projectUrl = target.canonicalUrl,
            notes = release.body.take(2000),
            notesUrl = release.htmlUrl,
            rawType = entryType,
            channel = if (isBeta) "beta" else "stable",
            artifacts = artifacts,
        )
    }

    internal fun syntheticPluginId(target: RepoSubscriptionTarget): String {
        val hostKey = target.host.lowercase().replace('.', '_')
        return "repo.$hostKey.${target.projectPath.lowercase().replace('/', '.')}"
    }

    /** Returns true for provisional `repo.<host>.<owner>.<repo>` IDs synthesized from checksum-only ZIP repos. */
    fun isProvisionalRepoPlaceholderId(id: String): Boolean =
        PROVISIONAL_PLACEHOLDER_ID_REGEX.matches(id)

    private val PROVISIONAL_PLACEHOLDER_ID_REGEX =
        Regex("^repo\\.[a-z0-9_-]+\\.[a-z0-9_-]+(\\.[a-z0-9_-]+)+$")

    private fun inferPlatformAndRuntime(fileName: String): Pair<String, String> {
        val base = fileName.removeSuffix(".zip").removeSuffix(".ZIP").lowercase()
        val tokens = base.split('-', '_', '.').filter { it.isNotEmpty() }
        return when {
            "js" in tokens && "v1" in tokens -> "all" to "js-v1"
            "js-v1" in base || "jsv1" in tokens || "js" in tokens -> "all" to "js-v1"
            "web-ui" in base || "webui" in tokens -> "all" to "web-ui"
            "web" in tokens -> "all" to "web"
            "declarative" in tokens -> "all" to "declarative"
            else -> "android" to "dex"
        }
    }

    private fun parseReleaseElement(protocol: RepoApiProtocol, element: JsonElement): RepoRelease? {
        val obj = element as? JsonObject ?: return null
        return when {
            protocol == RepoApiProtocol.GITLAB_V4 -> parseGitLabRelease(obj)
            obj["_links"] is JsonObject && (obj["assets"] as? JsonObject)?.get("links") is JsonArray -> parseGitLabRelease(obj)
            else -> parseStandardRelease(obj)
        }
    }

    private fun parseStandardRelease(obj: JsonObject): RepoRelease? {
        val tag = obj.str("tag_name")
        if (tag.isBlank()) return null
        val assets = (obj["assets"] as? JsonArray)?.mapNotNull(::parseStandardAsset).orEmpty()
        return RepoRelease(
            tag = tag,
            name = obj.str("name").ifBlank { tag },
            body = obj.str("body"),
            htmlUrl = obj.str("html_url").takeIf { isSafeAssetUrl(it) }.orEmpty(),
            prerelease = obj.bool("prerelease"),
            draft = obj.bool("draft"),
            publishedAt = obj.str("published_at").ifBlank { obj.str("created_at") },
            assets = assets,
        )
    }

    private fun parseStandardAsset(item: JsonElement): RepoReleaseAsset? {
        val assetObj = item as? JsonObject ?: return null
        val name = assetObj.str("name")
        val url = assetObj.str("browser_download_url")
        if (name.isBlank() || !isSafeAssetUrl(url)) return null
        val size = (assetObj["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L } ?: 0L
        return RepoReleaseAsset(name = name, downloadUrl = url, size = size)
    }

    private fun parseGitLabRelease(obj: JsonObject): RepoRelease? {
        val tag = obj.str("tag_name")
        if (tag.isBlank()) return null
        val links = ((obj["assets"] as? JsonObject)?.get("links") as? JsonArray)
            ?.mapNotNull(::parseGitLabLink).orEmpty()
        val selfLink = (obj["_links"] as? JsonObject)?.str("self").orEmpty()
            .takeIf { isSafeAssetUrl(it) }.orEmpty()
        return RepoRelease(
            tag = tag,
            name = obj.str("name").ifBlank { tag },
            body = obj.str("description"),
            htmlUrl = selfLink,
            prerelease = obj.bool("upcoming_release"),
            draft = false,
            publishedAt = obj.str("released_at").ifBlank { obj.str("created_at") },
            assets = links,
        )
    }

    private fun parseGitLabLink(item: JsonElement): RepoReleaseAsset? {
        val linkObj = item as? JsonObject ?: return null
        val url = linkObj.str("direct_asset_url").ifBlank { linkObj.str("url") }
        if (!isSafeAssetUrl(url)) return null
        val name = linkObj.str("name").ifBlank {
            url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        }
        if (name.isBlank()) return null
        val size = (linkObj["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L } ?: 0L
        return RepoReleaseAsset(name = name, downloadUrl = url, size = size)
    }

    private fun isSafeAssetUrl(url: String): Boolean =
        runCatching { PluginRepoUrlParser.requireSafePublicHttpsUrl(url) }.isSuccess

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
}
