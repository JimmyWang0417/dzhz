// l10n-ignore-file
package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** 没有本机存储的宿主共用一份代码表，免得每次查询都重取。 */
private val sharedCodes = RoomCodes()

/** 教务直查的 OkHttp 取数。[client] 要已登录教务。 */
internal fun directRooms(client: OkHttpClient, store: EmptyRoomStore? = null): DirectRooms =
    DirectRooms(store, if (store == null) sharedCodes else RoomCodes(store)) { request ->
        withContext(Dispatchers.IO) {
            client.newCall(request.toOkHttpRequest()).execute().use { response ->
                if (!response.isSuccessful) throw RuntimeException("教务查询失败: HTTP ${response.code}")
                response.body.string()
            }
        }
    }
