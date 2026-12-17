package com.xjtu.toolbox.bulletin

import kotlin.coroutines.cancellation.CancellationException

/** A successful body may have no JSON. Callers distinguish that from a failed fetch. */
internal class BulletinFileBody(val json: String?)

internal class BulletinFileRequest(
    name: String,
    uaVersion: String,
    private val warn: (String, Exception?) -> Unit,
) {
    val url = GITHUB_BASE + name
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
        private const val GITHUB_BASE = "https://raw.githubusercontent.com/xjtu-dzhz/dzhz/announce/"
    }
}
