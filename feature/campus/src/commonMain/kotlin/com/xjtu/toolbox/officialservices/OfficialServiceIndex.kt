package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.schedule.OFFICIAL_DIRECTORY_INDEX
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/** A directory for offline browsing. Only freshly fetched entries may supply navigation targets. */
class OfficialServiceIndex(
    private val cache: ScheduleCacheStore,
    private val digest: (String) -> String,
) {
    // A screen may be recreated while this account is still active. Keep the original display
    // text in memory only, never a launch URL or icon, and require the disk index to still exist.
    internal class Preview(
        val owner: OfficialServicesAccountSnapshot,
        val encoded: String,
        val groups: List<OfficialServiceGroup>,
    )
    @Volatile private var session: Preview? = null

    @Serializable
    private data class Group(val name: String, val entries: List<Row>)

    // Only project display fields. URLs, server IDs, icons and unfiltered free text stay in memory.
    @Serializable
    private data class Row(
        val key: String,
        val name: String,
        val department: String,
        val clicks: Int,
        val campusOnly: Boolean,
        val children: List<Row>,
        val description: String = "",
        val contact: String = "",
        val hint: String? = null,
    ) {
        fun entry(): OfficialServiceEntry {
            require(key.matches(KEY) && name.isNotBlank() && children.all { it.children.isEmpty() })
            return OfficialServiceEntry(
                id = key, name = name, url = "", department = department,
                description = description.offlineDescription(), contact = contact.offlineContact(),
                clicks = clicks, campusOnly = campusOnly, children = children.map { it.entry() },
                offlineHint = OfficialServiceHint.entries.firstOrNull { it.name == hint },
            )
        }
    }

    internal fun migrateKey(key: String): String =
        if (key.matches(KEY)) key else ("v1:" + digest(key)).also { require(it.matches(KEY)) }

    internal fun key(entry: OfficialServiceEntry): String =
        if (entry.url.isEmpty() && entry.id.matches(KEY)) entry.id else migrateKey(entry.originalFavoriteKey())

    private fun row(entry: OfficialServiceEntry): Row = Row(
        migrateKey(entry.originalFavoriteKey()), entry.name, entry.department,
        entry.clicks, entry.campusOnly, entry.children.map(::row),
        description = entry.description.offlineDescription(), contact = entry.contact.offlineContact(),
        hint = if (entry.isZone) null else officialServiceHint(entry.url, { false }, ::parseOfficialServiceUrl)?.name,
    )

    // Keep a malformed display label from invalidating every other service. Filter before
    // projecting both views so that a removed row never shifts a neighbour's private details.
    private fun forIndex(groups: List<OfficialServiceGroup>) = groups.mapNotNull { group ->
        if (!group.name.isDisplayLabel()) return@mapNotNull null
        val services = group.services.mapNotNull service@{ entry ->
            if (!entry.hasDisplayLabels()) return@service null
            if (!entry.isZone) return@service entry
            val children = entry.children.filter { it.hasDisplayLabels() }
            // A zone without children must never turn into an actionable leaf.
            if (children.isEmpty()) null else entry.copy(children = children)
        }
        if (services.isEmpty()) null else OfficialServiceGroup(group.name, services)
    }

    private fun String.isDisplayLabel() = length <= 256 && isNotBlank() && "//" !in this && matches(DISPLAY_LABEL)
    private fun OfficialServiceEntry.hasDisplayLabels() =
        name.isDisplayLabel() && (department.isEmpty() || department.isDisplayLabel())

    private fun project(groups: List<OfficialServiceGroup>) =
        groups.map { group -> Group(group.name, group.services.map(::row)) }

    internal fun encode(groups: List<OfficialServiceGroup>): String = serialize(project(forIndex(groups)))

    private fun serialize(groups: List<Group>) =
        AppJson.encodeToString(groups)
            .also { require("://" !in it) } // Do not cache URLs embedded in display labels either.

    /** Resolve a preview against live data. Navigation separately requires an explicit user action. */
    internal fun resolveDetail(
        preview: OfficialServiceEntry,
        live: List<OfficialServiceGroup>,
    ): OfficialServiceEntry? {
        if (!preview.isOfflineEntry || !preview.id.matches(KEY)) return null
        val matches = live.asSequence().flatMap { it.services.asSequence() }
            .flatMap { sequenceOf(it) + it.children.asSequence() }
            .filter { it.isZone == preview.isZone && !it.isOfflineEntry && it.name == preview.name &&
                it.department == preview.department && it.campusOnly == preview.campusOnly &&
                key(it) == preview.id }
        return matches.distinct().take(2).singleOrNull()
    }

    internal fun prepare(owner: OfficialServicesAccountSnapshot, groups: List<OfficialServiceGroup>): Preview {
        require(owner.settled && owner.accountId != null)
        val filtered = forIndex(groups)
        val projected = project(filtered)
        fun withSessionDetails(cached: OfficialServiceEntry, live: OfficialServiceEntry): OfficialServiceEntry =
            cached.copy(
                description = live.description,
                contact = live.contact,
                children = cached.children.zip(live.children, ::withSessionDetails),
            )
        val display = projected.zip(filtered) { group, live ->
            OfficialServiceGroup(group.name, group.entries.zip(live.services) { row, original ->
                withSessionDetails(row.entry(), original)
            })
        }
        return Preview(owner, serialize(projected), display)
    }

    internal fun publish(preview: Preview?) {
        session = null
        if (preview == null) return
        save(preview.encoded)
        session = preview
    }

    internal fun save(encoded: String) {
        cache.writeJson(OFFICIAL_DIRECTORY_INDEX, encoded)
    }

    internal fun read(owner: OfficialServicesAccountSnapshot? = null): List<OfficialServiceGroup>? = try {
        cache.readJsonStale(OFFICIAL_DIRECTORY_INDEX)?.let { text ->
            val remembered = session
            if (remembered != null && remembered.owner == owner && remembered.encoded == text) {
                return@let remembered.groups
            }
            forIndex(AppJson.decodeFromString<List<Group>>(text).map { group ->
                OfficialServiceGroup(group.name, group.entries.map { it.entry() })
            })
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        // Display text only, excluding query delimiters, escapes, domain separators and controls.
        val DISPLAY_LABEL = Regex("""[一-鿿A-Za-z0-9，。！？、；：（）《》“”‘’·【】()+ /&_-]+""") // l10n-ignore
        val KEY = Regex("v1:[0-9a-f]{64}")
    }
}

// serviceDesc 和 contactInformation 都是自由文本。整段匹配，不能从链接或票据中截取号码。
private val DESCRIPTION = Regex("""[一-鿿，。！？、；：（）《》“”‘’· \r\n]+""") // l10n-ignore
private fun String.offlineDescription() =
    if (length <= 512 && matches(DESCRIPTION)) this else ""

private fun String.offlineContact() =
    if (directoryLandlines() != null) this else ""

internal fun OfficialServiceEntry.originalFavoriteKey() = name + "|" + url.ifEmpty { id }
internal val OfficialServiceEntry.needsRefresh get() = !isZone && url.isBlank()
internal val OfficialServiceEntry.isOfflineEntry get() =
    needsRefresh || (isZone && children.all { it.needsRefresh })
