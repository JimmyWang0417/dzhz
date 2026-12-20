package com.xjtu.toolbox.desktop.web

import com.xjtu.toolbox.game.merge.MergeAssets
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.game.merge.clearMergeGameBestScore
import java.util.concurrent.atomic.AtomicReference

/**
 * 「合成西交大」的桌面载体：游戏页面由 [LoopbackPage] 提供，页面里的 `window.AndroidGameBridge`
 * 由注入的 `bridge.js` 用 fetch 接到 [MergeGameSession]（与 Android 的 WebView 桥同一套记分逻辑）。
 * 主窗口要暂停 / 重开页面里的游戏时，下发命令，页面每隔一会儿来取（[poll]）。
 */
internal class MergeGamePage(private val session: MergeGameSession) : AutoCloseable {

    /** 重开是一次性命令：要留到页面来取，不能被同一次界面更新里的 resume 顶掉。 */
    private val restart = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 暂停/继续只反映最新状态，页面取走后就清掉。 */
    private val paused = AtomicReference<Boolean?>(null)
    private var deliveredPause: Boolean? = null

    private val loopback = LoopbackPage(
        resources = buildMap<String, (String, String) -> LoopbackBody?> {
            put("") { nonce: String, _: String -> indexPage(nonce) }
            put("bridge.js") { _: String, _: String -> LoopbackBody(bridgeScript(session.bestScore()), "text/javascript; charset=utf-8") }
            MergeAssets.names.filter { it != "index.html" }.forEach { name ->
                put(name) { _: String, _: String -> MergeAssets.read(name)?.let { LoopbackBody(it, mimeOf(name)) } }
            }
        },
        bridge = mapOf(
            "score" to { body: String ->
                synchronized(session) {
                    body.trim().toIntOrNull()?.let(session::submitScore)
                    session.bestScore().toString()
                }
            },
            "clear-score" to { _: String ->
                synchronized(session) { clearMergeGameBestScore() }
                ""
            },
            "finish" to { body: String -> body.trim().toIntOrNull()?.let(session::finishRun); "" },
            "progress" to { body: String ->
                val (score, over) = body.split(',').let { (it.getOrNull(0)?.trim()?.toIntOrNull() ?: 0) to (it.getOrNull(1)?.trim() == "true") }
                session.progress(score, over)
                ""
            },
            "sound" to { body: String ->
                val name = body.substringBefore('\n')
                val rate = body.substringAfter('\n', "1").trim().toFloatOrNull() ?: 1f
                session.playSound(name, rate)
                ""
            },
            "poll" to { _: String -> nextCommand() },
        ),
        csp = { nonce ->
            "default-src 'none'; script-src 'self' 'nonce-$nonce'; style-src 'self' 'unsafe-inline'; " +
                "img-src 'self' data: blob:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
        },
    ).start()

    fun url(dark: Boolean): String = loopback.url(if (dark) "dark=1" else "")

    /**
     * 给页面里的游戏发一条命令：`pause` / `resume` / `restart`。
     * 重开单独存一次，暂停/继续只保留最新状态 —— 两者不再互相覆盖。
     */
    fun send(cmd: String) {
        when (cmd) {
            "restart" -> restart.set(true)
            "pause" -> paused.set(true)
            "resume" -> paused.set(false)
        }
    }

    /** 页面每轮来取一条：重开优先；否则只在暂停状态真的变了时才下发。 */
    private fun nextCommand(): String {
        if (restart.getAndSet(false)) {
            // 重开后页面从运行态开始，暂停状态要按当前值重新下发一次
            deliveredPause = null
            return "restart"
        }
        val want = paused.get() ?: return ""
        if (want == deliveredPause) return ""
        deliveredPause = want
        return if (want) "pause" else "resume"
    }

    override fun close() = loopback.close()

    private fun indexPage(nonce: String): LoopbackBody? {
        val html = MergeAssets.read("index.html")?.toString(Charsets.UTF_8) ?: return null
        // 页面里那段内联脚本（读 ?dark=1）带上 nonce；桥脚本在物理引擎与游戏脚本之前加载
        val patched = html
            .replaceFirst("<script>", "<script nonce=\"$nonce\">")
            .replace("<script src=\"./matter.min.js\">", "<script src=\"./bridge.js\"></script>\n  <script src=\"./matter.min.js\">")
        return LoopbackBody(patched, "text/html; charset=utf-8")
    }

    private fun mimeOf(name: String) = when (name.substringAfterLast('.')) {
        "js" -> "text/javascript; charset=utf-8"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    companion object {
        /** 页面里 `window.AndroidGameBridge` 的实现；`bestScore` 是同步返回，初值直接写进脚本。 */
        internal fun bridgeScript(best: Int): String = """
            (function () {
              var best = $best;
              var scoreWrites = new Set();
              function post(name, body) {
                try { fetch('_bridge/' + name, { method: 'POST', body: String(body), keepalive: true }).catch(function () {}); } catch (e) {}
              }
              function writeScore(name, body) {
                return fetch('_bridge/' + name, { method: 'POST', body: String(body), keepalive: true })
                  .then(function (response) {
                    if (!response.ok) throw new Error('Score write failed');
                    return response;
                  });
              }
              window.AndroidGameBridge = {
                playSound: function (name, rate) { post('sound', name + '\n' + (rate || 1)); },
                submitScore: function (score) {
                  if (score > best) best = score;
                  var request = writeScore('score', score).catch(function () {});
                  scoreWrites.add(request);
                  request.then(function () { scoreWrites.delete(request); });
                },
                clearBestScore: function () {
                  return Promise.all(scoreWrites).then(function () { return writeScore('clear-score', ''); })
                    .then(function () { best = 0; });
                },
                restoreBestScore: function (score) {
                  return writeScore('score', score).then(function (response) { return response.text(); })
                    .then(function (saved) {
                      var persisted = Number(saved);
                      if (!Number.isSafeInteger(persisted) || persisted < score) throw new Error('Score restore failed');
                      best = Math.max(best, persisted);
                      return persisted;
                    });
                },
                finishRun: function (score) { post('finish', score); },
                progress: function (score, over) { post('progress', score + ',' + over); },
                bestScore: function () { return best; }
              };
              var polling = false;
              setInterval(function () {
                // 同一时刻只留一个在途请求：并发轮询的响应可能乱序，后到的 pause 会盖掉先到的 resume
                if (polling) return;
                polling = true;
                fetch('_bridge/poll', { method: 'POST', body: '' })
                  .then(function (r) { return r.text(); })
                  .then(function (c) {
                    if (c === 'pause' && window.pauseGame) window.pauseGame();
                    else if (c === 'resume' && window.resumeGame) window.resumeGame();
                    else if (c === 'restart' && window.restartGame) window.restartGame();
                  }).catch(function () {}).then(function () { polling = false; });
              }, 400);
            })();
        """.trimIndent()
    }
}
