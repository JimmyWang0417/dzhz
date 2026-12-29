package com.xjtu.toolbox.library

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppLibrarySource(site: SiteSession, context: Context) : LibrarySource by mobileLibrary(site, context) {
    override val keepsLog: Boolean get() = true
}

private fun mobileLibrary(site: SiteSession, context: Context): MobileLibrarySource {
    val epoch = AccountContext.switchEpoch
    val account = AccountContext.activeAccountId
    return MobileLibrarySource(
        LibraryApi(AppLibrarySession(site)).service,
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
        Dispatchers.IO,
        PlanImageDiskCache.storage(context),
    ) { epoch == AccountContext.switchEpoch && account == AccountContext.activeAccountId }
}
