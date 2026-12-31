// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.publicText
import io.ktor.client.HttpClient

/** 使用无会话 Cookie 存储的匿名 Ktor 客户端读取公共空教室日课表 CDN。 */
internal fun publicRoomSource(client: HttpClient): EmptyRoomSource = CdnRoomSource { url ->
    try {
        RoomResponse(200, client.publicText(url, null))
    } catch (e: CampusHttpError) {
        RoomResponse(e.status, "")
    }
}
