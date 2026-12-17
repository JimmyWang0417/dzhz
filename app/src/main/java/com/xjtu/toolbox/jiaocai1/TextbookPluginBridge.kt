package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.util.toHex
import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.dev.DemoOptions
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

/**
 * Single-page handoff from the Android textbook reader to the textbook plugin.
 * Only the reader can select a page. The plugin UI must authorize it before its
 * agent tool can consume the text. Selections and grants only live in memory.
 */
internal object TextbookPluginBridge {
    const val ID = "top.dzhz.plugin.textbook"
    const val PAGE = "page"
    private const val INFO = "textbook_page_info"
    private const val AUTHORIZE = "textbook_page_authorize"
    private const val READ = "textbook_page_read"
    private const val GRANT_MS = 3 * 60 * 1000L
    private const val SELECTION_MS = 30 * 60 * 1000L
    const val MAX_PAGE_TEXT = 10_000

    private val bookPattern = Regex("[a-f0-9]{16}")

    private data class Selection(
        val book: String,
        val title: String,
        val index: Int,
        val account: String?,
        val epoch: Long,
        val demoGeneration: Long,
        val token: String,
        val expiresAt: Long,
    ) {
        fun isCurrent() = epoch == AccountContext.switchEpoch &&
            account == AccountContext.activeAccountId &&
            demoGeneration == DemoOptions.generation &&
            !DemoOptions.isActive() && SystemClock.elapsedRealtime() < expiresAt

        fun response() = JSONObject().put("ok", true).put("title", title).put("page", index + 1)
    }

    private data class Grant(val selection: Selection, val text: String, val expiresAt: Long)

    private val lock = Any()
    private var selected: Selection? = null
    private var grant: Grant? = null

    fun select(book: String, title: String, index: Int): Boolean {
        if (DemoOptions.isActive() || index < 0 || !isLocalPdfSsno(book) ||
            !bookPattern.matches(book.removePrefix(LOCAL_PDF_PREFIX))) return false

        val selection = Selection(
            book, title.take(240), index, AccountContext.activeAccountId,
            AccountContext.switchEpoch, DemoOptions.generation,
            UUID.randomUUID().toString().replace("-", ""),
            SystemClock.elapsedRealtime() + SELECTION_MS,
        )
        return synchronized(lock) {
            if (!selection.isCurrent()) return@synchronized false
            selected = selection
            grant = null
            true
        }
    }

    fun handles(tool: String) = tool == INFO || tool == AUTHORIZE || tool == READ

    fun call(
        context: Context,
        tool: String,
        args: String,
        agentCall: Boolean,
        readPage: (Context, String, Int) -> String? = ::readLocalTextbookPage,
    ): String {
        val requestsRead = tool == READ
        if (requestsRead != agentCall) return failure("not_allowed")
        val selection = synchronized(lock) { currentSelection() } ?: return failure("no_selection")
        return when (tool) {
            INFO -> {
                val noteKey = MessageDigest.getInstance("SHA-256")
                    .digest(JSONObject().put("account", selection.account ?: JSONObject.NULL)
                        .put("book", selection.book).put("page", selection.index).toString().toByteArray())
                    .toHex()
                selection.response().put("selection", selection.token).put("noteKey", noteKey)
                    .put("supportsText", Build.VERSION.SDK_INT >= 35).toString()
            }
            AUTHORIZE -> {
                val token = runCatching { JSONObject(args).optString("selection") }.getOrNull()
                if (token != selection.token) return failure("selection_changed")
                synchronized(lock) {
                    if (currentSelection() != selection) return failure("selection_changed")
                    grant = null
                }
                val text = readPage(context, selection.book, selection.index)
                if (text.isNullOrBlank()) return failure("no_text")
                synchronized(lock) {
                    if (currentSelection() != selection) return@synchronized failure("selection_changed")
                    grant = Grant(selection, text, SystemClock.elapsedRealtime() + GRANT_MS)
                    selection.response().toString()
                }
            }
            READ -> synchronized(lock) {
                val approved = grant
                if (approved == null || approved.selection != currentSelection()) return@synchronized failure("not_authorized")
                grant = null
                if (SystemClock.elapsedRealtime() >= approved.expiresAt) return@synchronized failure("not_authorized")
                approved.selection.response().put("text", approved.text).toString()
            }
            else -> failure("not_allowed")
        }
    }

    private fun currentSelection(): Selection? {
        if (selected?.isCurrent() == true) return selected
        selected = null
        grant = null
        return null
    }

    private fun failure(reason: String) = JSONObject().put("ok", false).put("error", reason).toString()
}
