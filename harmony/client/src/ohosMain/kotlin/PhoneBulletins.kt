package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.bulletin.*
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PhoneBulletins {
    private val store = BulletinStore()
    private val lock = Mutex()
    private var entries by mutableStateOf(emptyList<Bulletin>())
    private var loaded = false

    val visible get() = BulletinFeed.visible(
        store, entries, currentVersion = PHONE_VERSION, currentVersionCode = PHONE_CODE,
    )

    suspend fun load() = lock.withLock {
        if (loaded) return@withLock
        val file = BulletinFileRequest(BulletinFileRequest.BULLETIN_FILE, PHONE_VERSION) { _, _ -> }
            .fetch { request ->
                val response = campusPublicClient.get(request.url) {
                    request.headers.forEach { (name, value) -> header(name, value) }
                }
                request.readResponse(response.status.value) {
                    response.bodyAsText().takeIf { it.length <= 2_000_000 }
                }
            } ?: return@withLock
        try {
            // Keep only applicable announcements in memory. NoticeDetailScreen can also
            // read BulletinStore.cachedJson directly, so never write the unfiltered feed.
            entries = file.json?.let(BulletinRules::parsePayload).orEmpty().filter {
                !it.isPoll && it.level != BulletinLevel.UPDATE && it.level != BulletinLevel.FORCE_UPDATE &&
                    BulletinRules.isActive(it, Clock.System.now(), PHONE_VERSION, PHONE_CODE)
            }
            loaded = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The optional announcement feed must not prevent home or a deep link from rendering.
        }
    }

    suspend fun resolve(id: String): Bulletin? {
        load()
        return entries.firstOrNull { it.id == id }
    }

    fun dismiss(item: Bulletin) {
        if (BulletinFeed.dismiss(store, item)) entries = entries.filterNot { it.id == item.id }
    }
}
