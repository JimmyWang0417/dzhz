package com.xjtu.toolbox.web

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.schedule.CampusScheduleApi
import com.xjtu.toolbox.web.l10n.WebStrings

/** 后端自检：CORS 检查。 */
@Composable
fun ProbeScreen() {
    val cs = DzhzTheme.colors
    val strings = WebStrings.current
    var results by remember { mutableStateOf<List<ProbeResult>?>(null) }

    LaunchedEffect(Unit) {
        val client = toolboxWebClient()
        val list = mutableListOf<ProbeResult>()
        list += probe(client, strings.probeSameOriginStatus, "$API_BASE/api/status")
        list += probe(client, strings.probeSameOriginTerm, "$API_BASE/api/jwxt/term")
        list += probe(client, strings.probeSameOriginTermStart, "$API_BASE/api/jwxt/term-start")
        // 课表要用当前学期；拿不到就退化成不带 term 的请求，让失败结果自己说话
        val term = runCatching { CampusScheduleApi(client, API_BASE).load().term }.getOrNull()
        list += probe(client, strings.probeSameOriginSchedule, "$API_BASE/api/jwxt/schedule" + (term?.let { "?term=$it" } ?: ""))
        list += probe(client, strings.probeCrossOriginStatus, "$DIRECT_BASE/api/status")
        results = list
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            strings.probeTitle,
            color = cs.ink,
            fontSize = 17.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
        Text(
            strings.probeSubtitle,
            color = cs.muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Spacer(Modifier.height(8.dp))

        val list = results
        if (list == null) {
            Text(strings.probeLoading, color = cs.ink, modifier = Modifier.padding(14.dp))
            return@Column
        }
        list.forEach { r ->
            SolidCard(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), padding = PaddingValues(12.dp)) {
                Row {
                    Text(if (r.ok) "✓" else "✗", color = if (r.ok) Color(0xFF2E7D32) else cs.danger, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("${r.label}  (${r.ms} ms)", color = cs.ink, fontSize = 13.sp)
                        Text(r.url, color = cs.muted, fontSize = 10.sp)
                        Text(r.detail, color = cs.muted, fontSize = 11.sp)
                    }
                }
            }
        }
        // ── 本端支持清单（`WebSupport`，与首页宫格/学辅目录同一份真源）在页面上的现场快照 ──
        // 它不联网、也不依赖上面那几发探测：只想让“哪些能点、哪些还没有”在一张页上可核。
        Spacer(Modifier.height(8.dp))
        SolidCard(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), padding = PaddingValues(12.dp)) {
            Column {
                Text(
                    strings.probeRoutesTitle(WebSupport.openableRouteTypes.size),
                    color = cs.ink,
                    fontSize = 13.sp,
                )
                Text(
                    WebSupport.openableRouteTypes.mapNotNull { it.simpleName }.sorted().joinToString(" · "),
                    color = cs.muted,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    strings.probeCatalogOpenable(
                        WebSupport.openableCatalog.size,
                        AppServices.all.size,
                        WebSupport.openableCatalog.joinToString(" · ") { it.title },
                    ),
                    color = cs.muted,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    strings.probeCatalogUnsupported(
                        WebSupport.unsupportedCatalog.size,
                        WebSupport.unsupportedCatalog.joinToString(" · ") { it.title },
                    ),
                    color = cs.muted,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    strings.probeRoutesHint,
                    color = cs.accent,
                    fontSize = 10.sp,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        SolidCard(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), padding = PaddingValues(12.dp)) {
            Column {
                Text(strings.probeCapabilitiesTitle, color = cs.ink, fontSize = 13.sp)
                Text(
                    strings.probeCapabilitiesNote,
                    color = cs.muted,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(6.dp))
                WebBrowserCapabilities.rows().forEach { row ->
                    Row {
                        Text(
                            if (row.present) "✓" else "✗",
                            color = if (row.present) Color(0xFF2E7D32) else cs.danger,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(row.label, color = cs.ink, fontSize = 12.sp)
                            Text(row.note, color = cs.muted, fontSize = 10.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SolidCard(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), padding = PaddingValues(12.dp)) {
            Column {
                Text(strings.probePwaTitle, color = cs.ink, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                // 注册是异步的：进这一屏时可能还没好，所以给一颗「重查」把这一屏重算一遍（一个计数器）。
                var recheck by remember { mutableStateOf(0) }
                val manifest = remember(recheck) { WebPwa.manifestHref() }
                val swSupported = remember(recheck) { WebPwa.serviceWorkerSupported() }
                val swReady = remember(recheck) { WebPwa.serviceWorkerReady() }
                val swError = remember(recheck) { WebPwa.registrationError() }
                val notifSupported = remember(recheck) { WebPwa.notificationSupported() }
                val permission = remember(recheck) { WebPwa.notificationPermission() }
                var action by remember { mutableStateOf("") }

                pwaRow(strings.probePwaManifestLabel, manifest.isNotEmpty()) {
                    if (manifest.isNotEmpty()) strings.probePwaManifestPresent
                    else strings.probePwaManifestMissing
                }
                pwaRow(strings.probePwaSwLabel, swReady) {
                    when {
                        swReady -> strings.probePwaSwReady
                        swError.isNotEmpty() -> strings.probePwaSwError(swError)
                        swSupported -> strings.probePwaSwPending
                        else -> strings.probePwaSwUnsupported
                    }
                }
                pwaRow(strings.probePwaNotifLabel, notifSupported && permission == "granted") {
                    when {
                        !notifSupported -> strings.probePwaNotifUnsupported
                        permission == "granted" -> strings.probePwaNotifGranted
                        permission == "denied" -> strings.probePwaNotifDenied
                        else -> strings.probePwaNotifDefault
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row {
                    TextLink(strings.probePwaRequestPermission, {
                                                WebPwa.requestNotificationPermission { value ->
                                                    action = strings.probePwaPermissionValue(value)
                                                    recheck++
                                                }
                                            }, color = cs.accent)
                    Spacer(Modifier.width(16.dp))
                    TextLink(strings.probePwaSendTest, {
                                                WebPwa.showTestNotification(strings.probePwaTestTitle, strings.probePwaTestBody) { ok, why ->
                                                    action = if (ok) strings.probePwaSent else strings.probePwaSendFailed(why)
                                                }
                                            }, color = cs.accent)
                    Spacer(Modifier.width(16.dp))
                    TextLink(strings.probePwaRecheck, { recheck++ }, color = cs.accent)
                }
                if (action.isNotEmpty()) {
                    Text(action, color = cs.muted, fontSize = 10.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(WebPwa.widgetNote, color = cs.muted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** PWA 那张卡里的一行：✓/✗ + 一句「这一份部署里它到哪一步了」（文案由调用方给，见 [WebPwa] 的 KDoc）。 */
@Composable
private fun pwaRow(label: String, present: Boolean, note: () -> String) {
    val cs = DzhzTheme.colors
    Row {
        Text(
            if (present) "✓" else "✗",
            color = if (present) Color(0xFF2E7D32) else cs.danger,
            fontSize = 14.sp,
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, color = cs.ink, fontSize = 12.sp)
            Text(note(), color = cs.muted, fontSize = 10.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
}
