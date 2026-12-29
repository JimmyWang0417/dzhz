package com.xjtu.toolbox.widget

import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.controls.Glyphs
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.ReorderRows
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.glass.GlassToolbarTextButton
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.size
import io.github.dzhz.ui.controls.AppIconButton
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.R
import com.xjtu.toolbox.main.AppWindowActivity
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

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
            BackHandler(enabled = saving) {}
            fun save() {
                saving = true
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
                                showFailure(CommonStrings.current.saveFailed)
                                saving = false
                            }
                        }
                    }
                }
            }
            val scroll = rememberGlassTopAppBarScrollBehavior()
            PageScaffold(
                stringResource(R.string.stack_widget_name), onBack = { if (!saving) finish() }, scrollBehavior = scroll,
                actions = { GlassToolbarTextButton(CommonStrings.current.save, { save() }, enabled = !saving) },
            ) { page ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberReportedScrollState(scroll)).padding(top = page.top, bottom = 24.dp)) {
                    SmallTitle(AppStrings.current.widgetStackSelectedHint)
                    SettingsCard {
                        ReorderRows(
                            cards, key = { it },
                            onMove = { from, to -> selection = StackWidgetCard.encode(cards.toMutableList().apply { add(to, removeAt(from)) }) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) { card ->
                            Text(stringResource(card.label), Modifier.weight(1f))
                            AppIconButton({ selection = StackWidgetCard.encode(cards - card) }, enabled = !saving && cards.size > 1) { Icon(Glyphs.Close, AppStrings.current.widgetStackRemove) }
                        }
                    }
                    val rest = StackWidgetCard.entries - cards.toSet()
                    if (rest.isNotEmpty()) {
                        SmallTitle(AppStrings.current.widgetStackAvailable)
                        SettingsCard { Column {
                            rest.forEach { card ->
                                PreferenceItem(
                                    stringResource(card.label), enabled = !saving, onClick = { selection = StackWidgetCard.encode(cards + card) },
                                    trailing = { Icon(Glyphs.Add, null, tint = DzhzTheme.colors.accent) },
                                )
                            }
                        } }
                    }
                }
            }
        }
    }
}
