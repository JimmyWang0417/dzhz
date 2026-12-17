package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.publicText
import io.ktor.client.HttpClient

internal fun publicRoomSource(client: HttpClient): EmptyRoomSource = CdnRoomSource { url ->
    try {
        RoomResponse(200, client.publicText(url, null))
    } catch (e: CampusHttpError) {
        RoomResponse(e.status, "")
    }
}
