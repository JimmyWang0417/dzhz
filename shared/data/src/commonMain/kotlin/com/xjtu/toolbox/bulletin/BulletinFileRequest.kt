package com.xjtu.toolbox.bulletin

import kotlin.coroutines.cancellation.CancellationException

/** A successful body may have no JSON. Callers distinguish that from a failed fetch. */
internal class BulletinFileBody(val json: String?)

internal class BulletinFileRequest private constructor(
    val url: String,
    uaVersion: String,
    private val warn: (String, Exception?) -> Unit,
    @Suppress("UNUSED_PARAMETER") direct: Boolean,
) {
    constructor(
        name: String,
        uaVersion: String,
        warn: (String, Exception?) -> Unit,
    ) : this(GITHUB_BASE + name, uaVersion, warn, direct = true)
    val headers = mapOf(
        "Accept" to "application/json",
        "User-Agent" to "XJTUToolBox/$uaVersion",
    )

    inline fun fetch(send: (BulletinFileRequest) -> BulletinFileBody?): BulletinFileBody? = try {
        send(this)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        warn("bulletin fetch $url failed", error)
        null
    }

    inline fun readResponse(status: Int, readBody: () -> String?): BulletinFileBody? {
        if (status !in 200..299) {
            warn("bulletin fetch $url -> $status", null)
            return null
        }
        val body = readBody() ?: return null
        val json = body.trim().takeIf { it.startsWith('{') || it.startsWith('[') }
        if (json == null) warn("bulletin fetch $url returned non-JSON", null)
        return BulletinFileBody(json)
    }

    companion object {
        const val BULLETIN_FILE = "bulletin.json"
        const val PRIMARY_BULLETIN_URL = "https://api.dzhz.top/announcements/bulletin.json"
        private const val GITHUB_BASE = "https://raw.githubusercontent.com/xjtu-dzhz/dzhz/announce/"

        fun forUrl(
            url: String,
            uaVersion: String,
            warn: (String, Exception?) -> Unit,
        ): BulletinFileRequest = BulletinFileRequest(url, uaVersion, warn, direct = true)
    }
}
