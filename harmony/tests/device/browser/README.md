# 普通网页离线探针

使用独立空白 ArkTS 工程和模拟器，入口设为 `pages/Index`。建议 API 26。保持断网，工程不声明网络、文件、定位等权限，不使用账号。以下命令从仓库根目录运行，`test_project` 指向独立工程，目标目录须为空。不要复制到正式宿主。

```sh
# 对照组和复测组分别在独立临时工程中运行
python3 harmony/tests/device/browser/prepare.py "$test_project"
python3 harmony/tests/device/browser/prepare.py "$test_project_with_hook" --hook
```

按独立工程的常规方式打包启动。页面使用隐私模式、禁止联网与文件访问，所有请求由本地响应拦截，未知地址返回 403。仅接受固定测试来源 `https://campus.fixture.invalid/`。无新窗口处理器，无脚本返回桥，保留正式宿主的默认窗口行为。网页附件直接使用正式宿主的 `WebDownloads`。文件完成回调只比对固定文本、删除应用内临时文件，不打开系统另存、不导出文件。

## 操作和判读

1. 启动，等待 2 秒。首页依次压入锚点、模拟认证页、详情页，再由网页执行 `history.back()` 和 `history.go(-2)`。首行记录两个实际落点，`actions` 是已完成文档同源且无待加载请求时收到的历史事件尾部。若显示 `back=/cas/login go=/list`，说明脚本返回会经过认证中转页，与系统返回跳过认证的策略有差异。若只到第一步或仍为 WAIT，记录实际地址与历史索引。这里没有触发系统返回。
2. **手指点网页 A**，等待 2 秒，再点上方原生 Inspect。观察 `requests A/B/C` 的首项和当前地址。首项为 1 且地址显示 `/child` 说明普通 `target="_blank"` 在原窗口载入。首项为 0 且地址不变说明没有观察到请求。若进入子页，点 Return to list，等自动历史步骤结束再继续。
3. **点网页 B 一次**，等 2 秒，再点 Inspect。记录请求、accepted、saved、failed 的增量。B 为普通链接，C 为带 `target="_blank"` 的链接，两者都指向 `download.jsp?codeValue=...`，分别只允许第一次访问，重复请求返回 410。每个成功响应含附件头和固定字节。
4. **点网页 C 一次**，重复 B 的观察。若 B、C 均成功，二者请求计数各增加 1，accepted 与 saved 各累计增加 2，failed 保持 0。若页面被替换，强停重启后单独测试剩余按钮。每轮从全新进程开始，避免手动重复点击污染计数。

`accepted` 表示通过 ArkWeb 下载委托的前置校验并进入命名回调。只有临时文件内容一致且已删除才增加 `saved`。有请求却无 accepted 时，请区分 ArkWeb 未派发下载、前置校验拒绝和仅本地拦截响应不支持下载这几种可能。单看请求数无法证明另存成功。B 也失败时，不能仅凭 C 失败归因于新窗口策略。

该实验只观察 ArkWeb 本地响应、历史与下载委托。未接 Kotlin 导航、登录、真实附件服务或系统文件选择器，不能证明学校网站与整包下载正常。请记录系统与 ArkWeb 版本、每步页面文字和计数，避免将预期值写成实测结果。

## 2026-12-21 隔离模拟器实测

系统为 API 26.0.1 的 7.0.0.130，ArkWeb Core 7.0.0.117。使用空白模拟器，未申请任何权限，网络和文件访问均关闭。测试结束后卸载测试包并移除该临时模拟器。

| 项目 | 默认 ArkWeb | 接入共享返回脚本后 |
| --- | --- | --- |
| history.back() | /cas/login | /list#section |
| history.go(-2) | /list | /list |
| A 新窗口链接 | 同页打开 /child | 同页打开 /child |
| B 与 C 附件 | 各请求一次 | 各请求一次 |
| 文件结果 | 接收 2，核对后删除 2，失败 0 | 接收 2，核对后删除 2，失败 0 |

复测页从 /list#section 先加入 /second 再请求后退两步，确保回退距离有效。ArkTS 收到脚本请求步数 1、2。复测使用原 [WebHistory](../../../host/entry/src/main/ets/pages/WebHistory.ets)、[WebDownloads](../../../host/entry/src/main/ets/pages/WebDownloads.ets) 和 [共享脚本](../../../../feature/webvpn/src/commonMain/kotlin/com/xjtu/toolbox/browser/BrowserBack.kt)。独立页不链接 Kotlin，按固定夹具历史跳过 /cas/login，正式导航的步数算法另由 BrowserBackTest 验证。原生系统另存面板、真实站点和完整应用的联动尚未验收。

## 拨号链接手势

2026-12-21 在 HarmonyOS API 26 模拟器使用独立无权限工程，将 [DialGesture.ets](DialGesture.ets) 作为其 pages/Index.ets。启动后等至少 1 秒，再点击页面中的 Tap test number。测试页面使用本机合成 HTML 并关闭网络，拦截全部电话请求。

| 触发方式 | 主框架 | 用户手势 | 重定向 | 方法 |
| --- | --- | --- | --- | --- |
| 定时脚本跳转 | true | false | false | GET |
| 点击电话链接 | true | true | false | GET |

以上仅验证 ArkWeb 回调，未调用拨号盘或实际拨号。正式宿主的重放、切页及退后台拒绝路径由桥接模拟覆盖，完整页面和系统拨号盘仍需联调。测试包已卸载。

## API 26 单页路由与备用链接

2026-12-21 将 [IntentGesture.ets](IntentGesture.ets) 作为独立空白工程的 pages/Index.ets，未声明权限。网页请求全部由本地响应拦截，禁用联网、定位，在页面内通过 pushState 切换到 #/contact。所有 intent 请求在加载前拦下，不拉起其他应用。

启动后等到自动跳转的结果显示，点击 Tap web fallback。强停重启两次并重复，共三次，六条记录与下表一致。

| 动作 | 请求原文一致 | 主框架 | 用户手势 | 重定向 | 方法 | 当前地址匹配新路由 |
| --- | --- | --- | --- | --- | --- | --- |
| 脚本跳转 | 是 | 是 | 否 | 否 | GET | 是 |
| 用户点击 | 是 | 是 | 是 | 否 | GET | 是 |

这里只验证 ArkWeb 的请求事件和历史地址。备用地址解码、校内来源及目标校验由共享 JVM 测试覆盖。原文档变化、遮挡、切后台、回执重放和不允许的来源由桥接测试覆盖。未访问真实站点或在正式包内执行跳转。已卸载测试包并关闭模拟器。

## API 26 下载类型和关窗回调

2026-12-21 在独立访客模拟器 7.0.0.130 上安装无权限测试包，使用 `prepare.py --hook` 和正式 [WebDownloads](../../../host/entry/src/main/ets/pages/WebDownloads.ets)。B 的本地响应声明 PDF，C 声明纯文本，两者正文都是固定测试字符串。点击 B、C 后各等一秒，点 D，再点 Inspect。D 只调用 `window.close()`，探针记录 `onWindowExit`，保留页面供检查。

实测 `requests A/B/C=0/1/1`、`accepted=2 saved=2 failed=0`、`types=application/pdf text/plain`、`closeTapped=true exits=1`。两次临时文件均已核对并删除。另一次冷启动单独检查 B 后再检查 C，类型和次数相同。测试包已卸载，临时模拟器已删除。

仅验证 ArkWeb 对本地合成响应的类型回传、单次请求、文件内容与网页关窗事件。没有解析真实 PDF、使用校园账号或打开系统另存面板。生产宿主关闭策略使用 Node 替身覆盖，整包尚需检查下载中与另存中触发网页关闭时仍能完成保存，以及用户主动返回和切号取消。
