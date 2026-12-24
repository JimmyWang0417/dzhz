# 小岱（AI 助手）

代码在 `feature/agent`（界面、对话循环、工具目录）、`shared/data/.../agent`（OCR、MCP）、`data/.../agent`（工具实现、读文档）；各端宿主是 `AndroidAgentHost`、`DesktopAgentHost`、`ServeAgent`。

## 中断与插话

依据 [DeepSeek Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/)：带 tools 的请求，已完成轮次的 `reasoning_content` 必须完整回传，不能裁短。

- 用户停止或网络中断：只把已收到的正文存成 assistant 消息，追加 `[用户打断]` / `[网络中断]`。半段思考只留在本地，不当作 `reasoning_content` 回传（官方未承诺续接半段思考）。
- 工具轮：已完成的结果保留；执行中的调用标 `execution: unknown`，未启动的标 `not_started`。每条已提交的 tool_call 都要配齐 tool 消息。远端已发生的操作撤不回，后续按真实结果或未知状态处理。
- 回答途中发新消息：先取消当前轮并清理落盘，再启动下一轮。

## 结果卡

查询工具只取数，返回本轮 `result_id` 和原始条目编号；模型看过结果后调 `present_result` 展示，`display` 在这时筛选字段、条目、排序。同一结果重复展示替换旧卡；旧历史里的 `show` 参数继续兼容。

- 编号和高亮只接受快照里真实存在的条目；配置随卡片保存，旧记录用默认布局。
- 成绩的 GPA 在本地按真实课程算，`limit` 只控制可见条数。
- 空教室区分课表空闲（标「无课」，不冒充「此刻无人」）和实时快照；没有实时数据时明确回退到课表。
- 通知卡与通知页「小岱精选」共用 `NoticePickItem`：标题、来源、原文来自查询，推荐理由经 `annotations` 按原始编号添加。

## 读文档

`get_lms_activity`（带 `file`）和 `read_zyxf_file` 共用 `AgentDocReader`。

- PDF 用系统 `PdfRenderer`（Android 15 起才能取文字和检索，更低版本走 OCR 或转图）。系统接口不提供书签，目录取每页首行。
- 页码越界、倒序或超量直接报错，不静默改页。附件按 ID 或完整文件名匹配，多项匹配时返回候选。
- `docx` / `pptx` / `xlsx` 本机解 zip 取正文；老式 `doc` / `ppt` 整份送 OCR。

### OCR

`DeepSeekOcr` 调 `POST /v1/tools/ocr`，Key 与联网搜索共用（`AgentConfig.webSearchKey`），搜索关闭时也不 OCR。

- 扫描页按单页 JPEG 送，不送整份 PDF：省钱，也绕开服务端整份解析随机丢页。
- 服务端偶发整页返回空串，空页最多重试两次。
- 结果按「文件内容 + 页码」缓存，翻页续读不重复计费。

## 形象与动作

小岱没有圆盘，直接站在页面上：主界面站在底栏上沿，子页扒在屏幕左右边，宽屏放在侧栏底下。

站位、手势、输入框都在 `:feature:agent` 的公共层（`PidaiStage.kt`、`PidaiOrb.kt`、`PidaiInputPanel.kt`），各端只给自己有的：

| | 安卓 | 桌面、网页 |
|---|---|---|
| 接线 | `main/AndroidPidaiStage.kt` | `core/.../shell/ShellPidai.kt`，两端共用 |
| 什么时候扒边 | 压栈页盖住主界面，跟着转场走 | 当前页不在底栏（侧栏）上，自己走 360 毫秒 |
| 扒哪边 | 左右都行 | 窄窗口左右都行；宽窗口左边是侧栏，只扒右边 |
| 读这一页 | 登记的快照、界面文字、截图 | 桌面只有登记的快照；网页没有，发给 serve 的只有用户那句话 |
| 语音 | 有 | 没有：按多久都是点，发送键一直是发送键 |
| 主动提醒气泡 | 课表、考试、校园卡、成绩、通知、图书馆、考勤、加餐券、收纳里的新消息 | 课表、考试、收纳里的新消息；别的没有本机数据，不提醒 |
| 闲话 | 课表、考试、假期，加上生日、年级 | 课表、考试、假期；不说介绍手机功能的句子 |

- 哪一页不要小岱，由那一页自己调 `PidaiHideOrb()`（全屏视频、实时乐跑），不在舞台里认路由。
- 新的一端实现 `PidaiStageEnv`（全部有默认值），再把 `PidaiStageHost` 盖在所有页面上面。
- 该不该冒气泡、冒哪句由公共的 `ProactiveRules` 定，冷却、划掉次数、说过的闲话都存在 `pidai_proactive`。各端给一份 `ProactiveSource`：手上有什么就填什么，没有的留空，那条提醒就不触发，不要拿默认值充数。安卓是 `AndroidProactiveSource`，桌面和网页共用 `ShellProactiveSource`。
- 后台简报、系统通知只有安卓有（`PidaiJobs`）。
- 网页要接着 serve 并登录后才放小岱，因为对话在服务端。整页对话和卡片用同一份会话（`WebAgent`），卡片收起不打断正在生成的回答。
- 网页的系统提示由服务端拼，角色口吻在那里不生效，所以不显示那一栏。
- 形象和停靠位置按设备存（`pidai_appearance`、`pidai_orb`），不跟账号走。
- 鼠标的系统拖动阈值不到 1dp，拎起单独按 4dp 算，不然点一下手一抖就成了拎。

- 身体（`PidaiMotion`，`:feature:agent`）管位移、歪倒、压扁和此刻的姿势，与角色无关；角色只画表情和手脚。别的页面要放一只小岱，拿一份 `PidaiMotion` 接到 `BloubBotIcon` 上即可，要它摆某个姿势时设 `cue`。
- 甩到边上的路线由 `PidaiFlight` 算：带着松手时的速度出发，到边上的余速交给扒边的弹簧，中间不停。
- 图层支点固定在脚底，抻长时靠位移让手抓着的那一点不动。不要按状态换支点：身子歪着时每换一次就跳一下。
- 踱步的位移由步数 `gait` 推出来，角色迈步也按 `gait` 算，不按时间算，脚才不打滑。
- 有真脚的骨骼角色（`RigCast.glides`）匀速走，不跟着步子一蹿一蹿；踱步走走停停，停下来会张望。
- 经典小岱走 `BotEngine` + `BotStates`，换形状、换颜色都由它支持；其他角色继承 `CastCharacter`，登记在 `Cast.kt`。新角色要画全 `Act` 里的每个动作，并给出脚底位置 `floor`。
- 探头（`PEEK`）会一直挂着，和待命一样降到约 30 帧，动作要慢、多数时候静止。
- 角色动作的联系表由 `CastPreviewTest` 写到 `app/build/pidai-preview/`。
- 骨骼角色（`RigCast`，目前有大肥鱼和橘猫）由 `PidaiRigHost` 里登记的渲染器画，见 [pidai-rive.md](pidai-rive.md)。

## 输入框

输入框是小岱踩出来的：主界面点它，它蹦起来踩在底栏上，底栏一沉、弹开成输入框；子页没有底栏，它从屏幕边掉到底下，在落脚处砸出一条，收起时跳回边上。两处是同一张卡片（`PidaiInputPanel`），里面是完整的对话页。

- 三档（`PidaiDetent`）：悬浮的输入栏；贴底、铺满宽、占八成高的弹窗；铺满。发出消息后自动展开成弹窗，其余靠上下拖；键盘弹出时高度重算、档位不变。
- 打开时页面压暗，点外面、按返回、往下拖都收回；成了弹窗就不再退回输入栏那一档。页面登记了面板（通知盘点等）时直接出弹窗。
- 子页上跳回边上的后半程就摆好扒着的姿势，和边上那只同一帧开始（`PidaiStage.clinging`），换手时两只一样。
- 拎起来放大一点，中心滑到指尖，身子一直正着不转，只有上下甩时抻长（`PidaiMotion.grab`）；「挣扎」只在刚拎起和使劲晃时摆，角色不用管。
- 点开这一下就是戳的反应，不另外播：路上摆「挣扎」，踩住的那一刻才演「被戳」。路线、压扁、底栏下沉都是公共的，角色不用为它加动作。
- 键盘在踩住的那一刻才叫出来，早了会盖住落脚的地方。
- 开着时戳它不收起：按戳的位置歪倒或压扁（`PidaiMotion.shove`），换一句话；连戳三下翻到输入框后面，再蹦上来。
- 它说的话从身上冒出气泡（`PidaiPanelState.whisper`），约 4 秒。
- 只剩输入栏时对话页不画顶栏和消息列表。卡片和对话页之间的约定在 `AgentPanelState`。
- 底栏和小岱用元素锚点（`ElementAnchor`）交接：卡片盖严底栏后底栏才藏起，收回到底再放出来，都在同一帧。
- 底栏上的「小岱」格仍是打开整页。演示模式没有这张卡片。

## 语音输入

`AgentVoiceInput`（`AgentHost.kt`）是各端接口，目前只有 Android 实现（`AndroidAgentVoice`）：`AudioRecord` 录 16 kHz 单声道 PCM，松手后套 WAV 头整段交给 `requestSpeechTranscript`（`POST /v1/tools/asr`）。

- Key 取 `AgentConfig.voiceKey`：语音开关打开时，主模型是 DeepSeek 用主 Key，否则用另填的 DeepSeek Key；为空就不给语音入口。
- 都是按住说、松手识别后直接发送，按住上滑进入「松手取消」：
  - 输入栏：没打字、没附图时发送键就是麦克风，一打字变回发送。有推荐问法时图标是发送，点一下发它，按住照样说话。录音时不收键盘，不然输入栏会从手指底下跑掉。
  - 长按小岱：开新对话发送，页面截图取按下那一刻。没有 Key 时长按按点按处理（打开小岱），不提示配 Key。
- 接口只收整段、不支持流式：单段不超过 120 秒、8 MiB，本地录满 115 秒自动停。
- 长按时还没有麦克风权限，只申请、不开录：手指早已松开，申请回来再录只会录进空白。
- 不到半秒当作误触丢掉；识别结果为空提示「没听清」。

## MCP

设置里填远程 MCP 的 `https://…/mcp` 地址和可选 Bearer 令牌，令牌按校园账号存安全存储。

- 每次调用都展示服务地址、工具和完整参数，用户允许后才发送；已发出的写入撤不回，断线不自动重试写入。
- 支持 Streamable HTTP（JSON / SSE）、协议 2025-06-18 / 2025-03-26 协商。只允许 HTTPS（回环可用 HTTP），不跟随重定向发送凭据。
- 不支持旧版独立 SSE 端点、stdio、OAuth、resources / prompts / sampling。

协议参考：<https://modelcontextprotocol.io/specification/2025-06-18/basic/transports>
