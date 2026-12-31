package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.network.HttpClients
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.brotli.BrotliInterceptor

/** 全进程一份，见 [HttpClients]。 */
private val sharedClient: OkHttpClient by lazy {
    HttpClients.base.newBuilder()
        .addInterceptor(BrotliInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

/**
 * 公开的空教室日课表，免登录、不需要校园网。解析和缓存规则在公共层的 [RoomCdn]。
 *
 * [store] 为空时，当天的表和座位数只留在这个实例里：要反复查的地方留着同一个实例，不要每次新建。
 */
fun publicRoomSource(store: EmptyRoomStore? = null): EmptyRoomSource = CdnRoomSource(store, Dispatchers.IO) { url ->
    sharedClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
        RoomResponse(response.code, if (response.isSuccessful) response.body.string() else "")
    }
}
