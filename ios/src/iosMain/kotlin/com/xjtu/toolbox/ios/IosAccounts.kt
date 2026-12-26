package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.IosAccounts

/** 整个 App 一份，窗口重建也不重来。后台刷新也用它。 */
internal val iosAccounts: IosAccounts by lazy {
    IosAccounts(
        clearBrowser = ::clearIosBrowser,
        onOwnerChanged = IosSystem::clearOwner,
        beforeRemove = IosSync::forgetHistory,
        deleteData = ::deleteIosAccountData,
    )
}
