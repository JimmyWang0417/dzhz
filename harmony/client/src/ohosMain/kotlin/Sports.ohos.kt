package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.reconciliationStore
import com.xjtu.toolbox.sports.SportsWriteJournal
import com.xjtu.toolbox.sports.SportsWriteStore
import com.xjtu.toolbox.util.toHex

/** Only the current browser instance may supply observations to the shared detector. */
internal class RunWindow(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val accountId: String,
    private val close: (Boolean) -> Unit,
) {
    fun current() = accounts.ownsSession(epoch, accountId)

    fun enqueue(start: () -> Unit) {
        accounts.withIdentityLock { if (current()) start() }
    }

    private val notice = com.xjtu.toolbox.sports.RunInterruptionNotice()
    fun locationChanged(status: String) {
        if (!current()) return
        when (status) {
            "precisionDenied" -> Host.notify(com.xjtu.toolbox.browser.BrowserPreferences.PRECISE_LOCATION_REQUIRED)
            "active" -> Host.notify(com.xjtu.toolbox.sports.RUN_BACKGROUND_ACTIVE)
            "unavailable" -> Host.notify(com.xjtu.toolbox.sports.RUN_BACKGROUND_UNAVAILABLE)
            "interrupted" -> notice.stopped()
            "visible" -> if (notice.poll(running, true)) Host.notify(com.xjtu.toolbox.sports.RUN_INTERRUPTED)
        }
    }

    private val detector = com.xjtu.toolbox.sports.RunStartDetector()
    private val clock = kotlin.time.TimeSource.Monotonic.markNow()

    fun observe(url: String, raw: String, foreground: Boolean): Boolean {
        val sample = if (com.xjtu.toolbox.sports.isRunPage(url))
            com.xjtu.toolbox.sports.parseRunObservation(raw) else null
        if (sample == null) {
            detector.reset()
            return false
        }
        return detector.observe(clock.elapsedNow().inWholeMilliseconds, foreground, sample.first, sample.second)
    }

    private var visited = false
    var running by mutableStateOf(false)
        private set

    fun navigated(url: String) {
        running = com.xjtu.toolbox.sports.isRunPage(url)
        if (!running) {
            detector.reset()
            notice.poll(false, false)
        }
        if (running) visited = true
    }

    fun leave() { if (current()) close(visited) }
}

internal class HarmonySports(accounts: KtorAccounts, epoch: Long) {
    private val delegate = com.xjtu.toolbox.account.KtorSports(accounts, epoch)
    suspend fun runEntry(accountId: String): Result<String> = delegate.runEntry(accountId)
    val sports: CampusSportsSource get() = delegate.sports
    val fitness: FitnessSource get() = delegate.fitness
}

internal fun phoneFitnessSource(accounts: KtorAccounts, epoch: Long, interactive: Boolean = true): FitnessSource =
    com.xjtu.toolbox.account.ktorFitnessSource(accounts, epoch, interactive)

private fun journalName(accountId: String): String {
    require(accountId.isNotBlank())
    return "sports_pending_write_${base64UrlEncode(accountId.encodeToByteArray())}"
}

internal fun sportsWriteStore(accountId: String): SportsWriteStore {
    val name = journalName(accountId)
    val store = reconciliationStore(name)
    val journal = object : SportsWriteJournal() {
        override val coordinationKey: Any = name
        override fun read(): String? = store.getString("pending")
        override fun write(text: String) = store.putString("pending", text)
    }
    return SportsWriteStore(journal) { casSha256(it).toHex() }
}
