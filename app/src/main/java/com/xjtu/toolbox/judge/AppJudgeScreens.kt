package com.xjtu.toolbox.judge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.auth.SiteSession

/** 学生评教（QMS），本科研究生同一个入口。 */
@Composable
fun rememberAppJudge(site: SiteSession): com.xjtu.toolbox.nav.MobileJudge {
    val context = LocalContext.current.applicationContext
    val source = remember(site) { QmsJudgeSource(site) }
    // 记下进页时的账号：拉取途中切了号，结果也只写回发起它的那个账号
    val account = remember(site) { com.xjtu.toolbox.account.AccountContext.activeAccountId }
    val cache = remember(site, account) { DataCache(context, account) }
    return com.xjtu.toolbox.nav.MobileJudge(source, account, cache) { publish -> publish() }
}
