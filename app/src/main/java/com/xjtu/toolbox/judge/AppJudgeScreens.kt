package com.xjtu.toolbox.judge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.home.HomeStats
import kotlinx.coroutines.launch
import com.xjtu.toolbox.app.l10n.AppStrings

/** 学生评教（QMS），本科研究生同一个入口。 */
@Composable
fun JudgeScreen(site: SiteSession, onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val source = remember(site) { QmsJudgeSource(site) }
    // 记下进页时的账号：拉取途中切了号，结果也只写回发起它的那个账号
    val account = remember(site) { com.xjtu.toolbox.account.AccountContext.activeAccountId }
    val vm: JudgeViewModel<QmsQuestionnaire> = viewModel {
        // 写收纳、写首页摘要都要落盘，别占着主线程；离页了也写完
        JudgeViewModel(source) { todo, done ->
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { JudgeStatus.publish(HomeStats.store(context, account), todo, done, account) }
            }
        }
    }
    JudgeListScreen(AppStrings.current.judgeTitle, vm, onBack)
}
