package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.TextbookOrigins
import com.xjtu.toolbox.auth.VenueOrigins
import com.xjtu.toolbox.auth.aesCfb128
import com.xjtu.toolbox.auth.publicText
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.platform.clearSessionStores

// Window recreation must not sign out the user or discard their saved tasks.
internal val mobileAccounts by lazy {
    KtorAccounts(
        clearBrowser = { Host.post("reset", "") },
        clearMemory = ::clearSessionStores,
        venueClientFactory = { CasClient.create(isolatedOrigins = VenueOrigins(CampusWebVpnCodec(::aesCfb128))) },
        textbookClientFactory = { viaVpn ->
            val codec = if (viaVpn) CampusWebVpnCodec(::aesCfb128) else null
            CasClient.create(isolatedOrigins = TextbookOrigins(codec))
        },
        deleteData = { account ->
            com.xjtu.toolbox.profile.StudentInfoCache.publicStore(account).clear()
            com.xjtu.toolbox.widget.BalanceCardStore(account).clear()
            clearPhoneInbox(account)
            com.xjtu.toolbox.social.FriendTimetables.clearAccount(account)
            com.xjtu.toolbox.schedule.PrivateScheduleStorage.clearAccount(account)
            clearScheduleBrowse(account)
            clearSmartCard(account)
            com.xjtu.toolbox.schedule.CalendarSyncIds.clearAccount(account)
            clearProfileAvatarFiles(account)
            deleteAgentAccountFiles(account)
            clearReportArchives(account)
            com.xjtu.toolbox.zyxf.clearDownloadHistory(account)
            clearReplayDownloads(account)
            textbookDisk(account).clearPartition()
        },
    )
}

internal suspend fun publicRequest(url: String, form: String? = null) =
    campusPublicClient.publicText(url, form)

internal fun campusTransport(epoch: Long, interactive: Boolean) = Transport { url, body ->
    mobileAccounts.request(epoch, url, body, interactive)
}
