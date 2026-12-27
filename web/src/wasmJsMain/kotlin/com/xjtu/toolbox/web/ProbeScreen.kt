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

/** 后端自检：CORS 检查。 */
@Composable
fun ProbeScreen() {
    val cs = DzhzTheme.colors
    var results by remember { mutableStateOf<List<ProbeResult>?>(null) }

    LaunchedEffect(Unit) {
        val client = toolboxWebClient()
        val list = mutableListOf<ProbeResult>()
        list += probe(client, "同源 · CAS 登录态（裸对象）", "$API_BASE/api/status")
        list += probe(client, "同源 · 当前学期", "$API_BASE/api/jwxt/term")
        list += probe(client, "同源 · 开学日 / 总周数", "$API_BASE/api/jwxt/term-start")
        // 课表要用当前学期；拿不到就退化成不带 term 的请求，让失败结果自己说话
        val term = runCatching { CampusScheduleApi(client, API_BASE).load().term }.getOrNull()
        list += probe(client, "同源 · 本学期课表行", "$API_BASE/api/jwxt/schedule" + (term?.let { "?term=$it" } ?: ""))
        list += probe(client, "跨源直连 :3099（预期失败）", "$DIRECT_BASE/api/status")
        results = list
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "Web 数据源自检",
            color = cs.ink,
            fontSize = 17.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
        Text(
            "同一个 :core 客户端（Ktor JS 引擎）分别打同源反代与跨源直连；" +
                "下面最后一行的失败就是「浏览器必须同源」的证据。",
            color = cs.muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Spacer(Modifier.height(8.dp))

        val list = results
        if (list == null) {
            Text("探测中…", color = cs.ink, modifier = Modifier.padding(14.dp))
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
                    "本端支持的路由类型（${WebSupport.openableRouteTypes.size} 条）",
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
                    "服务目录里能点进去的（${WebSupport.openableCatalog.size}/${AppServices.all.size}）：" +
                        WebSupport.openableCatalog.joinToString(" · ") { it.title },
                    color = cs.muted,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "目录里有、本端还没有屏的（${WebSupport.unsupportedCatalog.size}）：" +
                        WebSupport.unsupportedCatalog.joinToString(" · ") { it.title },
                    color = cs.muted,
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "这张清单与 `AppPage` 的 `when` 分支必须同时改（加一屏要改哪两处，见 `WebSupport` 的 KDoc）：" +
                        "只加分支不加清单 = 那一屏没有入口；只加清单不加分支 = 点进去会看到「清单与分支对不上」。",
                    color = cs.accent,
                    fontSize = 10.sp,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        SolidCard(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), padding = PaddingValues(12.dp)) {
            Column {
                Text("浏览器能力（这一份部署的）", color = cs.ink, fontSize = 13.sp)
                Text(
                    "这几条不是代码能决定的，而是**当前这个地址**决定的（安全上下文）：HTTPS 或 localhost " +
                        "有，明文 HTTP + 非 localhost 没有（可用 --https）。",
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
                Text("装成 App / 系统通知（PWA）", color = cs.ink, fontSize = 13.sp)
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

                pwaRow("PWA 可安装（manifest）", manifest.isNotEmpty()) {
                    if (manifest.isNotEmpty()) "这一份页面里带了 manifest：图标 / 名称 / `display: standalone` ⇒ 浏览器地址栏那只可把它「装成 App」。"
                    else "这一份页面里没有 `<link rel=\"manifest\">` ⇒ 装不了（产物里没带 manifest.webmanifest，或服务端没把它发成 application/manifest+json）。"
                }
                pwaRow("Service Worker（离线壳 + 装到桌面）", swReady) {
                    when {
                        swReady -> "注册好了：在线时网络优先（永远拿新产物），断网时回落到最近一次抓成功的那一份；通知点击也由它负责把窗口拉到前台。"
                        swError.isNotEmpty() -> "没注册：$swError"
                        swSupported -> "还没注册好（注册是异步的）—— 点旁边的「重查」或刷新一下再看。"
                        else -> "这个浏览器没有 Service Worker（要 HTTPS 或 localhost）。"
                    }
                }
                pwaRow("系统通知（Notification）", notifSupported && permission == "granted") {
                    when {
                        !notifSupported -> "这个浏览器没有 Notification。"
                        permission == "granted" -> "已允许。下面那颗按钮会经 Service Worker 发一条真通知。"
                        permission == "denied" -> "被拒了（地址栏那把锁里能改），改完再点「要一下通知权限」。"
                        else -> "还没问过 —— 点下面那颗按钮（权限那一枪必须由用户手势发起）。"
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row {
                    TextLink("要一下通知权限", {
                                                WebPwa.requestNotificationPermission { value ->
                                                    action = "权限现在是：$value"
                                                    recheck++
                                                }
                                            }, color = cs.accent)
                    Spacer(Modifier.width(16.dp))
                    TextLink("发一条测试通知", {
                                                WebPwa.showTestNotification("岱宗盒子","这是一条测试通知（点它会把窗口拉到前台）。") { ok, why ->
                                                    action = if (ok) "发出去了（点通知试试）" else "发不出去：$why"
                                                }
                                            }, color = cs.accent)
                    Spacer(Modifier.width(16.dp))
                    TextLink("重查", { recheck++ }, color = cs.accent)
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
