package com.xjtu.toolbox.ios

import com.xjtu.toolbox.cache.UpgradeCaches
import com.xjtu.toolbox.campus.IosAccounts

/** 整个 App 一份，窗口重建也不重来。后台刷新也用它。 */
private val accountsHolder = lazy {
    // 界面和后台刷新都从这里拿账号，在它之前没有代码读缓存
    UpgradeCaches.sweepStores("$IOS_VERSION@$IOS_BUILD")
    IosAccounts(
        clearBrowser = ::clearIosBrowser,
        onOwnerChanged = IosSystem::clearOwner,
        beforeRemove = IosSync::forgetHistory,
        deleteData = ::deleteIosAccountData,
    )
}

internal val iosAccounts: IosAccounts by accountsHolder

/** 系统可能在协议页之前回报网络状态，不为这次回调提前创建账号和客户端。 */
internal fun onIosNetworkChanged(online: Boolean) {
    if (!accountsHolder.isInitialized()) return
    // 演示模式仍保留真实会话，只让旧探测失效，不替真实账号发起新探测。
    val enabled = { !IosSystem.inDemo() }
    iosAccounts.onNetworkChanged(online && enabled(), enabled)
}
