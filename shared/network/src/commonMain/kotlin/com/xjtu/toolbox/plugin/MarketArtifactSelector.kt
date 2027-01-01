package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings

data class PluginHostEnvironment(
    val platform: String,
    val supportedRuntimes: Set<String>,
    val hostVersionCode: Int,
    val supportedCapabilities: Set<String>,
    val jsEnabledByChannel: Boolean = true,
    /** Null means every supported runtime shares the same capability surface. */
    val capabilityRuntimes: Set<String>? = null,
) {
    fun supportedCapabilitiesFor(runtime: String): Set<String> {
        val normalized = MarketIndexParser.normalizeRuntime(runtime)
        if (normalized == "js-v1" && !jsEnabledByChannel) return emptySet()
        if (supportedRuntimes.none { MarketIndexParser.normalizeRuntime(it) == normalized }) return emptySet()
        if (capabilityRuntimes?.none { MarketIndexParser.normalizeRuntime(it) == normalized } == true) return emptySet()
        return supportedCapabilities
    }

    /** Use the same runtime and alias rules for market metadata and the actual package manifest. */
    fun missingCapabilities(runtime: String, requested: List<String>): List<String> {
        if (requested.isEmpty()) return emptyList()
        val available = supportedCapabilitiesFor(runtime)
        return requested.filterNot { PluginCapabilityMatrix.canonicalId(it) in available }
    }
}

sealed interface ArtifactSelectionResult {
    data class Selected(
        val artifact: MarketArtifact,
        val entry: MarketEntry,
        val degradedOptionalCapabilities: List<String>,
    ) : ArtifactSelectionResult

    data class Incompatible(
        val reasonCode: String,
        val message: String,
    ) : ArtifactSelectionResult
}

/** 按宿主平台、运行时、版本与能力筛选最匹配的插件产物。 */
object MarketArtifactSelector {
    private data class Candidate(
        val artifact: MarketArtifact,
        val exactPlatform: Boolean,
        val runtimeRank: Int,
        val degraded: List<String>,
    )

    private data class Failure(
        val exactPlatform: Boolean,
        val specificity: Int,
        val reasonCode: String,
        val message: String,
    )

    private sealed interface Evaluation {
        data class Eligible(val candidate: Candidate) : Evaluation
        data class Rejected(val failure: Failure) : Evaluation
        data object Ignored : Evaluation
    }

    fun select(entry: MarketEntry, env: PluginHostEnvironment): ArtifactSelectionResult {
        val envPlatform = normalizePlatform(env.platform)
        val supportedRuntimes = env.supportedRuntimes.map(MarketIndexParser::normalizeRuntime).toSet()
        val eligible = mutableListOf<Candidate>()
        var bestFailure: Failure? = null

        for (artifact in entry.effectiveArtifacts()) {
            when (val result = evaluateArtifact(artifact, env, envPlatform, supportedRuntimes)) {
                is Evaluation.Eligible -> eligible += result.candidate
                is Evaluation.Rejected -> bestFailure = pickBetterFailure(bestFailure, result.failure)
                Evaluation.Ignored -> Unit
            }
        }

        val chosen = eligible.minWithOrNull(
            compareBy<Candidate>(
                { if (it.exactPlatform) 0 else 1 },
                { it.runtimeRank },
                { it.degraded.size },
            ),
        )
        if (chosen != null) {
            return ArtifactSelectionResult.Selected(
                artifact = chosen.artifact,
                entry = entry,
                degradedOptionalCapabilities = chosen.degraded,
            )
        }

        val failure = bestFailure
        return if (failure != null) {
            ArtifactSelectionResult.Incompatible(failure.reasonCode, failure.message)
        } else {
            ArtifactSelectionResult.Incompatible(
                reasonCode = "no_compatible_artifact",
                message = NetworkStrings.current.artifactSelectNoCompatible(env.platform),
            )
        }
    }

    private fun evaluateArtifact(
        artifact: MarketArtifact,
        env: PluginHostEnvironment,
        envPlatform: String,
        supportedRuntimes: Set<String>,
    ): Evaluation {
        if (!PluginRepoUrlParser.isSafePublicHttpsUrl(artifact.download)) return Evaluation.Ignored
        val artifactPlatform = normalizePlatform(artifact.platform)
        val isWildcard = artifactPlatform == "all" || artifactPlatform == "any"
        val exactPlatform = artifactPlatform == envPlatform
        if (!isWildcard && !exactPlatform) return Evaluation.Ignored

        val runtime = MarketIndexParser.normalizeRuntime(artifact.runtime)
        if (runtime !in supportedRuntimes) return Evaluation.Ignored

        val sha256 = MarketIndexParser.normalizeSha256(artifact.sha256)
        val rejection = validateArtifact(artifact, runtime, sha256, exactPlatform, env)
        if (rejection != null) return Evaluation.Rejected(rejection)

        val degraded = env.missingCapabilities(runtime, artifact.optionalCapabilities)
        return Evaluation.Eligible(
            Candidate(
                artifact = artifact.copy(runtime = runtime, sha256 = sha256),
                exactPlatform = exactPlatform,
                runtimeRank = runtimePriority(envPlatform, runtime),
                degraded = degraded,
            ),
        )
    }

    private fun validateArtifact(
        artifact: MarketArtifact,
        runtime: String,
        sha256: String,
        exactPlatform: Boolean,
        env: PluginHostEnvironment,
    ): Failure? {
        if (runtime == "js-v1" && !env.jsEnabledByChannel) {
            return Failure(
                exactPlatform = exactPlatform,
                specificity = 4,
                reasonCode = "js_disabled_by_channel",
                message = NetworkStrings.current.artifactSelectJsDisabledByChannel,
            )
        }
        if (!MarketIndexParser.isValidSha256(sha256)) {
            return Failure(
                exactPlatform = exactPlatform,
                specificity = 1,
                reasonCode = "missing_sha256",
                message = NetworkStrings.current.artifactSelectMissingSha256,
            )
        }
        if (artifact.minHostVersionCode > env.hostVersionCode) {
            return Failure(
                exactPlatform = exactPlatform,
                specificity = 2,
                reasonCode = "host_too_old",
                message = NetworkStrings.current.artifactSelectHostTooOld(artifact.minHostVersionCode),
            )
        }
        val missingCaps = env.missingCapabilities(runtime, artifact.requiredCapabilities)
        if (missingCaps.isNotEmpty()) {
            return Failure(
                exactPlatform = exactPlatform,
                specificity = 3,
                reasonCode = "missing_capability",
                message = NetworkStrings.current.artifactSelectMissingCapability(missingCaps.joinToString(", ")),
            )
        }
        return null
    }

    private fun pickBetterFailure(current: Failure?, next: Failure): Failure {
        if (current == null) return next
        if (next.exactPlatform && !current.exactPlatform) return next
        if (next.exactPlatform == current.exactPlatform && next.specificity > current.specificity) return next
        return current
    }

    private fun normalizePlatform(raw: String): String = when (val value = raw.trim().lowercase()) {
        "ohos" -> "harmonyos"
        else -> value
    }

    private fun runtimePriority(envPlatform: String, runtime: String): Int =
        if (envPlatform == "android") {
            when (runtime) {
                "dex" -> 0
                "js-v1" -> 1
                "web-ui" -> 2
                "web" -> 3
                "declarative" -> 4
                else -> 5
            }
        } else {
            when (runtime) {
                "js-v1" -> 0
                "web-ui" -> 1
                "web" -> 2
                "declarative" -> 3
                "dex" -> 4
                else -> 5
            }
        }
}
