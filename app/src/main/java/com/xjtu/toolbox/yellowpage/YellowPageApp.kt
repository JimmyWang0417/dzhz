package com.xjtu.toolbox.yellowpage

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.data.DataCache
import io.ktor.client.HttpClient

/** :app 侧的黄页装配：把 :core 里那两个 Android 专属依赖（传输层与按账号隔离的缓存）注入到 [YellowPageApi]。 */

/** 进程级一份：与 :app 里 `HttpClients.base` 的用法对齐，别每次新建连接池。 */
private val yellowPageClient: HttpClient by lazy { createToolboxClient() }

fun appYellowPageApi(context: Context, accountId: String? = AccountContext.activeAccountId): YellowPageApi =
    mobileYellowPageApi(yellowPageClient, DataCache(context.applicationContext, accountId))
