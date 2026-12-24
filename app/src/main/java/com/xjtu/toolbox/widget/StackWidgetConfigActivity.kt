package com.xjtu.toolbox.widget

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.Icons
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.TextLink
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.R
import com.xjtu.toolbox.main.AppWindowActivity
import com.xjtu.toolbox.platform.BackHandler
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

class StackWidgetConfigActivity : AppWindowActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = AppWidgetManager.getInstance(this)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result)
        if (manager.getAppWidgetInfo(id)?.provider != StackWidgetUpdater.provider(this)) {
            finish()
            return
        }
        val app = applicationContext
        val prefs = StackWidgetPreferences(app)
        setWindowContent {
            var selection by rememberSaveable { mutableStateOf(StackWidgetCard.encode(prefs.cards(id))) }
            val cards = StackWidgetCard.decode(selection)
            var saving by remember { mutableStateOf(false) }
            var saveFailed by remember { mutableStateOf(false) }
            BackHandler(enabled = saving) {}
            Column(
                Modifier.fillMaxSize()
                    .background(MiuixTheme.colorScheme.surface)
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.stack_widget_name), style = MiuixTheme.textStyles.title2)
                Text("选择至少一张卡片。桌面上的翻页顺序与下方一致。")
                cards.forEachIndexed { index, card ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${index + 1}. ${stringResource(card.label)}", modifier = Modifier.weight(1f))
                        CardAction(Icons.Default.KeyboardArrowUp, "上移", enabled = !saving && index > 0) {
                            selection = StackWidgetCard.encode(cards.toMutableList().apply {
                                add(index - 1, removeAt(index))
                            })
                        }
                        CardAction(Icons.Default.KeyboardArrowDown, "下移", enabled = !saving && index < cards.lastIndex) {
                            selection = StackWidgetCard.encode(cards.toMutableList().apply {
                                add(index + 1, removeAt(index))
                            })
                        }
                        CardAction(Icons.Default.Close, "移除", enabled = !saving && cards.size > 1) {
                            selection = StackWidgetCard.encode(cards - card)
                        }
                    }
                }
                (StackWidgetCard.entries - cards.toSet()).forEach { card ->
                    TextLink(
                        text = "添加 ${stringResource(card.label)}",
                        enabled = !saving,
                        onClick = { selection = StackWidgetCard.encode(cards + card) },
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = TextLinkDefaults.TouchPadding,
                    )
                }
                if (saveFailed) Text("保存失败，请重试", color = MiuixTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(
                        text = "取消", enabled = !saving, onClick = { finish() }, modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "保存", enabled = !saving, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            saving = true
                            saveFailed = false
                            launchWidgetUpdate {
                                val saved = runCatching {
                                    check(manager.getAppWidgetInfo(id)?.provider == StackWidgetUpdater.provider(app))
                                    val previous = prefs.cards(id)
                                    prefs.save(id, cards)
                                    try {
                                        check(id in StackWidgetUpdater.update(app, manager, intArrayOf(id)))
                                    } catch (error: Exception) {
                                        prefs.save(id, previous)
                                        throw error
                                    }
                                }.isSuccess
                                runOnUiThread {
                                    if (!isFinishing && !isDestroyed) {
                                        if (saved) {
                                            setResult(RESULT_OK, result)
                                            finish()
                                        } else {
                                            saveFailed = true
                                            saving = false
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/** 卡片行尾的图标按钮。点按范围和原来的文字胶囊一样大，三个挨着也不容易点错。 */
@Composable
private fun CardAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, minWidth = 66.dp, minHeight = 48.dp) {
        val tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
        Icon(icon, contentDescription = label, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}
