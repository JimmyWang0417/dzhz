package com.xjtu.toolbox.judge

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 页面和首页都写回发起读取的账号。离页后仍完成已取得结果的落盘。 */
@Composable
fun <Q> MobileJudgeScreen(
    source: JudgeSource<Q>,
    account: String?,
    cache: ScheduleCacheStore,
    onBack: () -> Unit,
    publishIfCurrent: (() -> Unit) -> Unit,
) {
    val vm: JudgeViewModel<Q> = viewModel {
        JudgeViewModel(source) { todo, done ->
            CoroutineScope(Dispatchers.Default).launch {
                runCatching { publishIfCurrent { JudgeStatus.publish(cache, todo, done, account) } }
            }
        }
    }
    JudgeListScreen(CoreStrings.current.judgeTitle, vm, onBack)
}
