package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.keyValueStore
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

private const val PREFS = "feature_hints"

/** 说明内容变了（多读了一类数据）就换个键，让所有人重新确认一次。 */
private const val KEY = "term_report_consent_v1"

/**
 * 首次打开学期 / 年度手账时的隐私授权（写法同教材全文库的使用声明）。
 *
 * 只有点「同意并继续」才记下已同意；返回键和点弹窗外面都按「不同意」处理：退出手账，下次进来照旧弹。
 * onDismissRequest 不能传 null：[WindowDialog] 是独立窗口，没有回调的话透明窗口会一直盖着页面。
 *
 * @param onDecline 不同意或按返回时调用，应当把用户带离手账。
 */
@Composable
fun ReportPrivacyNotice(onDecline: () -> Unit) {
    val prefs = remember { keyValueStore(PREFS) }
    val show = remember { mutableStateOf(!prefs.getBoolean(KEY, false)) }
    if (!show.value) return

    fun accept() {
        show.value = false
        prefs.putBoolean(KEY, true)
    }

    fun decline() {
        show.value = false
        onDecline()
    }

    WindowDialog(
        show = show.value,
        title = "使用说明",
        summary = "手账用你本机已有的记录生成，不上传。",
        onDismissRequest = { decline() },
    ) {
        Column(Modifier.fillMaxWidth()) {
            TextButton(
                text = "同意并继续",
                onClick = { accept() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "不同意并返回",
                onClick = { decline() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
