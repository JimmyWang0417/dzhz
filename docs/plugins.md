# 插件

插件是**一个 zip 包**，里面放清单和（可选的）代码或网页。盒子打开它的时候：

- **dex 插件**：用一个独立的 `DexClassLoader` 把包里 APK 的入口类加载进 App 进程，插件只返回界面描述（`UiNode` 树），宿主用 miuix 自己画；
- **web 插件**：不跑代码，只是"用盒子内置浏览器打开这个网页"；
- **web-ui 插件**：用户单独启用后，在宿主开放的指定学校页面运行包内签名脚本；不提供独立页面或小岱工具；
- **declarative 插件**：暂不支持（解析到就报错）。

插件源码与模板在单独仓库：<https://github.com/xjtu-dzhz/dzhz-plugin-template>（dex）、<https://github.com/xjtu-dzhz/dzhz-plugin-web-template>（web）。两个都是 GitHub 模板仓库，带 Actions 自动构建。

---

## 包格式

```
plugin.zip
├── dzhz.plugin.json     清单
├── dzhz.plugin.sig      对清单『原始字节』的 SHA256withECDSA 签名（Base64）
├── plugin.apk           dex 插件的代码（路径由 dex.apk 指定）
└── ...                  files[] 里声明过的其他文件
```

清单示例（dex）：

```json
{
  "manifestVersion": 1,
  "id": "top.dzhz.plugin.sample",
  "name": "示例插件",
  "summary": "一句话简介，列表里最多三行",
  "version": "1.0.0",
  "versionCode": 12,
  "minAppVersionCode": 101,
  "author": { "name": "Hz6826", "url": "https://github.com/Hz6826" },
  "authorAvatar": "",
  "projectUrl": "",
  "icon": "",
  "type": "dex",
  "apiVersion": 2,
  "dex": {
    "apk": "plugin.apk",
    "entryClass": "top.dzhz.plugin.sample.TemplatePlugin",
    "pages": [
      { "id": "home", "title": "组件一览", "group": "基础", "icon": "calendar", "iconColor": "#315FD4" },
      { "id": "about", "title": "关于", "shortcut": false }
    ],
    "tools": [
      { "name": "echo", "definition": { "type": "function", "function": { "name": "echo", "description": "原样返回" } } }
    ]
  },
  "files": [
    { "path": "plugin.apk", "sha256": "…64 位小写十六进制…", "size": 2538474 }
  ],
  "pubkey": "…ECDSA P-256 公钥，SPKI DER 的 Base64…"
}
```

| 字段 | 说明 |
|---|---|
| `id` | 小写字母开头，2–32 位，可含 `.` `_`。装过之后就是这插件的身份 |
| `name` | 1–14 个字（详情页顶栏放得下） |
| `versionCode` | 每次更新必须变大 |
| `minAppVersionCode` | 需要的最低 App 版本；插件用新组件时要跟着提 |
| `type` | `dex` / `web` / `web-ui` / `declarative` |
| `apiVersion` | dex 插件必填，必须等于宿主的 `PluginApi.VERSION`（现在是 2） |
| `files[]` | 包里**所有**可被宿主读取的文件，逐条带 sha256 与大小 |
| `pubkey` | 签名公钥；第一次安装时它的 sha256 被记下来 |
| `casSites[]` | 要借宿主身份访问的统一认证站点，最多 4 个（见下文「统一认证站点」） |

### 统一认证站点（`casSites`，宿主 107+）

学校大多数业务站点登录形态相同：访问入口地址 → 跳到统一认证 → 验证完落回本站。
插件声明了这类站点后，宿主替它维护登录会话，插件经 `siteRequest` 借用发请求，不用自己管 cookie：

```json
"casSites": [
  { "id": "my_system", "entryUrl": "https://yjs.xjtu.edu.cn/", "domains": ["yjs.xjtu.edu.cn"], "mustUseWebVpn": false }
]
```

| 字段 | 说明 |
|---|---|
| `id` | 站点标识（1–32 位字母数字 `_` `-`），插件内唯一；`siteRequest` 的 `siteId` |
| `entryUrl` | 入口地址，必须是 https 且不带路径；宿主从这里跟完 CAS 跳转，落到本站即算登录成功 |
| `domains` | 请求允许落上的域名白名单（小写主机名，含其子域），最多 8 个；空 = 只允许入口主机 |
| `mustUseWebVpn` | 域名是否校外直连不通（`true` 时跟随 App 的校内外判定走 WebVPN） |

规则：

- 插件启用时宿主为每个声明注册一个会话（siteKey 带插件前缀），停用或卸载时注销并清除会话快照；
- 登录排队、密码限速、MFA、失效重登、账号切换、WebVPN 地址改写都与内置站点同一套，插件无需关心；
- 站点不参与后台预热；更新清单后换了入口地址或 WebVPN 策略，会话会作废重建；
- 首次请求自动登录，之后复用会话；会话失效自动重登并重试。重试发生在**同一请求内**、且整个请求（登录 → 发送 → 失效重认证 → 重放）绑定在发起时的账号上，中途切换账号会直接报错；
- 写类请求（POST/PUT/PATCH/DELETE）的自动重放依赖「CAS 失效响应产生于鉴权层、先于业务处理」这一前提：如果某个站点在已提交业务变更之后才返回登录页形态的响应，宿主的重登重试可能重复执行一次变更。宿主在返回前自动重放一次，插件无法在重放前拦截。对不可重复的写操作，除非站点保证认证失效先于业务处理，插件不应使用 `siteRequest` 发送；
- cookie 不对插件开放，`Cookie` 请求头不许自己带；
- 由小岱工具发起的请求按后台静默处理，需要 MFA/验证码时直接返回错误；由插件页面发起时可以弹 MFA。

## 校验

安装时按这个顺序过一遍，任何一条不过就整包拒装：

1. 条目 ≤ 64；路径不许绝对路径、`..`、反斜杠、反斜杠；
2. `dzhz.plugin.json` `dzhz.plugin.sig` 必须在根目录；
3. 清单字段校验（id / 名字长度 / versionCode / 页面数 ≤8 / 工具数 ≤16 …）；
4. **验签**：`SHA256withECDSA` 校验清单原始字节；
5. **逐条核对 `files[]`**：存在、大小对、sha256 对；
6. dex 插件还要把包里的 APK 解出来，反射检查入口类实现了 `PluginEntry`。

解压时**再核一次** sha256 和大小（防"校验完再替换"），解压总量上限 32 MB。文件落到 `files/plugins/<id>/<versionCode>/`，先写 `.staging` 再改名，写完 `setReadOnly()`（Android 14+ 要求 dex 所在文件不可写）。

## 信任：TOFU

第一包装进来时记住**公钥 SPKI 的 sha256**。之后：

- 同一个 `id` 的更新，必须用**同一把私钥**签；
- `versionCode` 必须比已装的大；
- 换钥匙只能让用户先卸载再重装。

模板仓库的 `package.py` 首次运行会在 `signing/plugin-ec.pem` 生成一把 P-256 私钥——**那是发布者的身份，丢了就没法发更新**。

---

## dex 插件

插件只需要实现三个接口（`:plugin:api`，编译期依赖宿主提供的那份副本）：

```kotlin
class TemplatePlugin : PluginEntry {
    override fun create(context: PluginContext): Plugin = …
}

class TemplatePage(private val ctx: PluginContext) : PluginPage() {
    override fun id() = "home"
    override fun render(): UiNode = UiColumnNode(children = listOf(…))
    override fun onAction(actionId: String, value: String?) { … }
}
```

要点：

- `render()` 在**主线程**调用，必须快——数据提前取好放字段里；
- 改完状态调 `invalidate()`，宿主会重新要一次树（任意线程都能调）；
- 用户操作只从 `onAction(actionId, value)` 回来：按钮给 `null`，输入框给整段文本，开关给 `"true"` / `"false"`，下拉给选中项的 `key`。

### 界面组件

插件交回的是**界面描述**，不是 Compose。所以深色模式、主题色、字阶、圆角、毛玻璃全都自动跟盒子一致。

| 节点 | 用途 |
|---|---|
| `UiColumnNode(children, spacingDp, alignment)` | 竖排，可设水平对齐 |
| `UiRowNode(children, spacingDp, horizontal, vertical)` | 横排，两端对齐 / 居中 / 靠右 |
| `UiGridNode(columns, children)` | 网格，1–4 列等宽 |
| `UiScrollRowNode(children, spacingDp)` | 横滑一行（子节点按内容宽度，上限 280dp） |
| `UiFlowRowNode(children, spacingDp)` | 流式换行 |
| `UiWeightNode(weight, child)` | Row 里按权重分宽度 |
| `UiFillWidthNode(child)` | 让子节点撑满可用宽度（`End` 对齐要靠它）；别拿它包 `UiWeightNode`，权重要套在外面 |
| `UiCardNode(child, actionId, paddingDp)` | 卡片，可整张点 |
| `UiTextNode(text, style, secondary, maxLines, color, argb, bold, italic, underline, strikeThrough, actionId)` | 文字；给了 `actionId` 默认用主色 |
| `UiRichTextNode(spans, style)` | 混排：一段话里不同样式和链接 |
| `UiButtonNode(label, actionId, style, enabled, fillWidth)` | 按钮（Filled / Tonal / Plain）；`fillWidth = true` 撑满一行 |
| `UiListItemNode(title, subtitle, trailing, actionId)` | 设置页那种行 |
| `UiFieldNode(label, value, actionId, hint)` | 输入框 |
| `UiSelectNode(label, value, options, actionId)` | 下拉单选（≤8 项），回传 `key` |
| `UiSwitchNode(label, checked, actionId, summary, enabled)` | 开关行 |
| `UiKeyValueNode(label, value, secondary)` | 左标签右值 |
| `UiProgressNode(value, label)` | 进度条（数值带动画） |
| `UiBadgeNode(text, tone)` | 徽章（Neutral / Accent / Warning） |
| `UiIconNode(name, sizeDp)` | 图标，名字取自白名单（纯展示，点不了） |
| `UiIconButtonNode(name, actionId, enabled, sizeDp, description)` | 图标按钮（圆形，带按压反馈），点了回传 `actionId`；`description` 是读屏说明 |
| `UiImageNode(url, heightDp)` | 网络图片（Coil） |
| `UiDividerNode()` / `UiSpacerNode(heightDp)` | 分隔线 / 留白 |
| `UiLoadingNode(text)` / `UiEmptyNode(title, subtitle)` | 加载中 / 空状态 |

> 文字对齐跟着所在 `Column` / `Row` 的水平对齐走；容器要套一层 `UiFillWidthNode`，`alignment = End` 才是相对整行 / 整卡靠右，否则只对齐到自己那一小块。卡片、网格、横滑行、流式换行内部按左起排。

**字阶**：`Display`（页面大标题）、`Title`（分区）、`Section`（卡片标题）、`Body`（正文）、`Caption`（脚注）。

**颜色**：`UiTextColor.{Default, Secondary, Primary, Success, Warning, Error}`，或者直接给 `argb`（自己适配深浅色）。

**图标白名单**（语义名，不是图标库类名；不在名单里的画灰色占位）：

```
# 校园 / 学习
calendar  grade  book    card      bell      school    exam     task
classroom seat   canteen bus       doc       time      star     warning
check

# 通用操作
refresh   sync   search  filter    settings  info      help     add
edit      delete close   more      share     copy      link     open
download  upload

# 网络 / 账号
wifi      signal cloud   lock      key       login     logout   user

# 文件 / 媒体
file      folder save    image     camera    video     music

# 时间 / 记录
timer     history

# 交流 / 位置
mail      chat   call    group     location  map

# 数据 / 钱
money     pay    chart   trend

# 杂项
error     success bug    tool      code      lightbulb
```

### 页面与侧栏目录

清单里一个插件可以有多个页面（≤8），每个页面在插件里是一个 `PluginPage` 实例。宿主按 `pages[]` 生成**右侧目录**：

- 有 `group` 的归到同名的一级分组（可折叠）；
- 没有 `group` 的是顶级条目；
- 点一条 → 宿主打开对应页面（**不进返回栈**），目录自动收起；
- 只有 1 个页面时不显示目录按钮；
- 目录底部是插件信息（版本 + 包名、作者、项目地址 / 插件设置）。

深链：`plugin/<id>` 打开第一页，`plugin/<id>/<pageId>` 直接打开指定页。

### 上首页与搜索（`pages[]` 的三项）

`pages[]` 里每一项还能带三个字段，决定这一页在首页长什么样、能不能放上去：

| 字段 | 默认 | 说明 |
|---|---|---|
| `icon` | 按类型 | 图标名，从宿主白名单里挑（清单见上面「图标白名单」，常用的有 `calendar` `grade` `book` `bell` `school` `doc` `user` `refresh` `error`）。dex 默认拼图、web 默认地球 |
| `iconColor` | 按类型 | `#RRGGBB`。dex 默认 `#F97316`（橙）、web 默认 `#3B82F6`（蓝），和列表里的类型徽章同一色 |
| `shortcut` | `true` | 允不允许放到首页当快捷方式。`false` 时这一页不出现在添加面板、也没有「加到主页」按钮，只能从侧栏进——适合「关于」「设置」 |

**每个页面默认都能上首页**。已安装且启用的插件，页面会进盒子的服务目录：

- 首页最后一组「插件」（2×1 卡片，**大字是页面标题、小字是插件名**）；
- 首页编辑态的「添加卡片」面板——**一个插件一段，段名就是插件名**，内置功能那段不加标题；
- 全局搜索、经典版首页的服务列表（那里插件页单独起一段「插件」）；
- 停用或卸载的插件不进目录；装回去又会回来。

两种加法：

- 插件页右上角，菜单按钮左边有个 **加号**：点一下确认，首页就多一格；已经有了就变成 **对号**，点一下确认移除。只是去掉首页那一格，插件本身和数据都不动。
- 首页编辑态里自己拖 / 从添加面板挑。

**自动只补一次**：第一次遇到能上首页的插件页时，宿主给改过布局的人补一组「插件」（补过记一个标记，用户删掉或搬空都不会再长回来）；之后再装插件就得自己加。

底栏候选暂时不含插件页（设置页那份候选还是静态目录）。

### 后端能力（`PluginContext`）

| API | 说明 |
|---|---|
| `schoolTool(name, argsJson)` | 只读取学校数据，19 个白名单工具（课表、成绩、考试、空教室、图书馆……）。返回 `{"ok":true,"tool":"…","text":"…","widgets":[…]}` |
| `siteRequest(siteId, method, url, headersJson, body)` | 宿主 107+。用清单 `casSites` 里声明的站点会话发 HTTP 请求。返回 `{"ok":true,"status":200,"body":"…"}`（body 超过 2MB 截断；**不跟随重定向**，3xx 原样返回）；失败 `{"ok":false,"error":"…"}`。url 必须落在该站点声明的域名里且是 https；`Cookie` 头不许自己带，响应不回任何 `Set-Cookie`；登录 / MFA / WebVPN / 重登由宿主代管；小岱工具发起时静默（需要验证直接报错），插件页面发起时可弹 MFA。必须在非主线程调用 |
| `currentUserProfile()` | 需要宿主 `minAppVersionCode: 104` 或更高。若要兼容已安装插件遇到宿主回滚，调用前检查 `appVersionCode >= 104`，否则回退到手动输入。只读当前账号已有缓存中的结构化公开资料，不联网、不触发登录或 MFA；不返回凭据、令牌、出生日期、校园卡号、头像地址或教师信息 |
| `openAsset(name)` | 读插件 APK 里的 `assets/` |
| `openPackageFile(path)` | 读插件包里的文件（相对包根目录） |
| `dataDir()` | 插件自己的可写目录 |
| `notify(title, text)` | 普通通知（不弹窗） |
| `notify(title, text, headsUp = true)` | 悬浮通知（独立的高重要级别渠道） |
| `toast` / `log` | 提示 / 打日志 |
| `isDarkTheme` / `primaryColor` / `appVersionCode` | 宿主状态 |

`schoolTool` 必须在**非主线程**调用。`widgets` 是结构化的卡片（`type` 为 `schedule` / `grades` / `rooms` / `notices` …），画表格用这个，别解析 `text`（那是给小岱看的自然语言）。个别工具不产卡片，那时 `widgets` 是空数组。

写类工具（加日程、设闹钟、改设置、存文件）**不在白名单里**，硬调返回 `not_allowed`。

`currentUserProfile()` 只使用经过账号激活校验后写入的 Hello 档案缓存。`name` 取档案姓名，缺失时为空字符串。Hello 档案没有身份类型，目前 `identityType` 返回空字符串。没有可用资料时返回 `profile_unavailable`。提供姓名自动填入的插件遇到上述错误或空白姓名时，应允许手动输入。

---

### 后台计时（宿主 108+）

DEX 插件如果需要计时到点后在后台运行，可以让返回的 `Plugin` 实例实现 `PluginTimerListener`，并将 `PluginEntry.create` 收到的 `PluginContext` 安全转换为可选的 `PluginTimerHost`。旧宿主上没有这个 API，使用该接口的插件要把 `minAppVersionCode` 设为至少 108。

- 在用户启动计时后，从 IO 线程调用 `scheduleTimer(endsAtMs, focusDnd)`。传入 Unix 毫秒时间戳，每个插件保留一项，重复调用覆盖原排程。用 `cancelTimer()` 取消。
- 到点时宿主在后台线程调用 `onTimerElapsed(endsAtMs)`，无需打开页面，可以通过已有的 `notify` 提醒并按需安排下一段。回调应尽快完成，只做短小的本地工作。插件自身的阶段和暂停状态应独立落盘，页面恢复时根据时间戳补算错过的回调。
- 勿扰需要用户的系统授权，可用 `hasTimerDndAccess()` 查询。到期、取消、插件被停用、更新或卸载时，宿主会释放该请求。课程、图书馆或其他插件仍需要勿扰时会继续保持。
- 系统未允许精确闹钟时，后台唤醒可能延迟。设备重启、宿主更新或下次回到盒子时重查本机排程。安装、启用和启动盒子不会自动为插件新建计时。

### 教材阅读器与小岱

DEX 插件可以在签名清单的 `dex` 段加可选的 `readerAssistant`，在教材阅读器的顶栏提供一个小岱入口。

```json
"readerAssistant": {
  "actionLabel": "问小岱",
  "presentation": "sidebar_on_wide",
  "prompt": "请讲解教材的{page}，总结主要概念。"
}
```

- `actionLabel` 是入口的无障碍名称，限 1–24 个单行字符，默认「问小岱」。
- `presentation` 取 `sidebar_on_wide`（默认）或 `agent_panel`。前者在可用宽度达到 840 dp 的平板布局中并排展示阅读器和小岱，其余情况使用普通小岱面板。
- `prompt` 是填写进输入框的默认问题，限 1–1000 个字符，`{page}` 会被当前页的页标替换。
- 同时启用多个声明时，宿主使用已安装列表中第一个可用的声明。用户点击入口后，宿主把当前页图加到可编辑的本地草稿，用户点发送时才会把页图交给当前视觉模型。此声明无需更改 DEX API 版本。

教材助手可在 `dex.readerAnnotations` 声明手写笔和荧光笔的色板。每套提供 1–16 种颜色，每种颜色包含名称 `label` 和 `#RRGGBB` 格式的 `rgb`。第一种为默认颜色。宿主仅在启用兼容的教材助手时把色板接入阅读器，绘制和手势由宿主处理。每套 1–6 色兼容宿主 106。任一套使用 7–16 色时，插件的 `minAppVersionCode` 须至少为 107。

手写笔和荧光笔可分别声明 `dex.readerAnnotations.inkWidths` 和 `dex.readerAnnotations.highlighterWidths`。每组包含 `minPercent`、`maxPercent` 和 `defaultPercent`，宿主据此渲染连续滑杆。上下限须在 20–300% 内且下限小于上限，默认值须在范围内。带笔宽配置的包须声明 `minAppVersionCode` 至少为 107。

新版宿主写入批注时会另存页面的新版数据。降级后，旧宿主读取和编辑旧版批注副本。重新升级后，已迁移的页面继续使用新版副本，保留颜色、压力、粗细和荧光笔笔迹。

## web 插件

```json
"type": "web",
"web": {
  "startUrl": "https://ehall.xjtu.edu.cn/",
  "origins": ["https://ehall.xjtu.edu.cn"],
  "allowSubdomains": true,
  "capabilities": ["theme"],
  "casSites": ["my_system"],
  "vpn": "optional_on"
}
```

- 打开时走盒子自己的内置浏览器（缓存、Cookie、夜间模式、下载都和盒子其它网页一致）；
- `origins` 是**主框架导航**白名单，跳到别的主机会被拦下并提示；子资源不受限；
- 白名单空 = 不限制；
- `casSites` 引用顶层 `casSites[].id`（宿主 107+）：打开页面前宿主先替用户完成登录，会话 cookie 由内置浏览器的统一同步在网页存储清理之后、首载之前注入（保留 Domain / Path / Expires / Secure 属性，子域共享行为与浏览器一致）。

**`vpn` 四档**（校内 WebVPN，开了校外也能访问校内站点）：

| 值 | 含义 |
|---|---|
| `required` | 必须走，用户不能关（详情页那行灰掉） |
| `optional_on` | 可选，默认开 |
| `optional_off` | 可选，默认关 |
| `off` | 必须直连，用户不能开 |

走 VPN 时先探测登录态（失效会在 App 内重登），再把地址改写成网关地址。**这时页面全在 `webvpn.xjtu.edu.cn` 下，原始域名被加密在路径里，白名单只能按网关放行**——想严格限制站点就别开 VPN。

---

## 网页界面扩展（web-ui）

此类型与仅打开网址的 `web` 插件分开，不改变现有 web 插件的行为，也不改变 DEX API v2。
目前仅开放 `sports-run`，作用于 `https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/`。
宿主在加载当前账号学校页面时，把主题数据传给包内函数：

```json
"type": "web-ui",
"webUi": {
  "target": "sports-run",
  "script": "sports-run-ui.js"
},
"files": [
  { "path": "sports-run-ui.js", "sha256": "…64 位小写十六进制…", "size": 1234 }
]
```

脚本是一个函数表达式，接收 `{background, foreground, primary, dark}`，前三项为 `#RRGGBB`，
最后一项为布尔值，成功时返回 `true`。须能重复调用以更新主题，避免重复注册监听器。
只允许包内声明过的 `.js` 文件，上限 512 KB；使用现有清单签名、文件摘要、同作者更新校验，
每次进入页面还会核对脚本摘要。缺失、篡改、停用或多个同目标启用记录时不注入。
不支持远程脚本入口或原生 JavaScript bridge；宿主仅在指定 HTTPS 主机和 H5 路径下调用它。

安装弹窗及首次启用确认说明脚本与学校网页拥有相同权限，可读取登录数据、
站点存储和请求，并以当前账号执行网页操作；此能力不局限于样式。**新安装默认停用**，
在插件详情中开启或关闭后，必须重启 App；重启后进入对应页面生效。同一目标只启用一个扩展。
开关保存期间不可重复操作，只有清单写入成功后才显示重启提示；写入失败会显示错误，
不会把尚未保存的变更提示为已生效。
更新仅在同一 `id` 仍为 `web-ui` 且目标相同时保留已有的启用选择；类型或目标变化默认停用。
更新确认框会明确提示：如果原扩展已启用，同目标新脚本会在下次进入页面时继续以当前权限运行。
确认绑定检查时的已安装记录；安装、卸载和开关写入串行执行。如果确认前该插件的版本、
启用状态或其他设置发生变化，本次安装会拒绝并要求重新选择安装包确认，不沿用过期的启用选择。
运行页面固定使用进入时的脚本快照，插件开关、更新或卸载
不会重载正在跑步的网页；关闭或卸载后，必须重启 App，重启后显示学校原页面。
此类型不生成首页快捷入口，也不注册小岱工具。

现有乐跑界面优化的唯一源码仓库为
[`xjtu-dzhz/dzhz-plugin-sports-run-ui`](https://github.com/xjtu-dzhz/dzhz-plugin-sports-run-ui)；
App 仓库不保留插件源码副本。生成的包须由用户安装和启用，不随 App 自动安装。

## 安装与更新

- 装：插件页「在线市场」点一个插件下载；或者右上角「设置」→「从文件安装」，选 zip；
- 更新：同一个 `id`、同一把钥匙、`versionCode` 更大，直接覆盖安装，旧版本目录会被清掉；市场里会标「可更新」；
- 禁用：详情页「启用」关掉，页面与工具都不再加载，但包和设置都留着；
- 卸载：删掉包目录和 `files/plugins/data/<id>`。

工具可以单独控制：详情页「允许小岱调用」进二级页，上面一个总开关，下面每个工具一行（长按看 `definition`）。总开关关掉时单项设置会留着。

工具的 `definition.type` 填 `function`，`definition.function.name` 与清单工具名一致。宿主按插件 ID 和工具名生成模型侧标识，插件仍用清单里的原名实现 `PluginTool.name()`。安装、更新、卸载或修改开关后，小岱在下一轮请求时读取工具目录。

`definition.function.parameters` 可省略。声明时根节点必须是 `type: object`。宿主支持单一 `type`、`properties`、`required`、`additionalProperties`（布尔值或子 schema）、`items`（单一子 schema）、`enum` 和 `const`，可附 `title`、`description`、`default`、`examples` 和 `$comment`。安装时会拒绝其他关键字。调用时将空参数按空对象检查，其他参数必须是 JSON 对象，通过后才调用插件。

DEX 工具随 Android 插件发布。独立部署、需要跨客户端调用的工具可通过[小岱的 MCP 设置](pidai.md#mcp)接入。

---

## 在线市场

App 从**索引地址**拉一份目录（默认 `https://dzhz.top/plugin-market.json`，源文件在 `xjtu-dzhz/dzhz-server` 的 `services/web/public/plugin-market.json`；插件设置里可以换成别的地址）。

```json
{
  "schema": 1,
  "updatedAt": "2026-11-26T21:30:00+08:00",
  "tags": ["示例", "模板"],
  "plugins": [
    {
      "id": "top.dzhz.plugin.template",
      "name": "插件模板",
      "summary": "一句话简介",
      "type": "dex",
      "version": "1.0.1",
      "versionCode": 13,
      "minAppVersionCode": 101,
      "author": "Hz6826",
      "authorUrl": "https://github.com/Hz6826",
      "projectUrl": "https://github.com/xjtu-dzhz/dzhz-plugin-template",
      "download": "https://github.com/xjtu-dzhz/dzhz-plugin-template/releases/download/v1.0.1/plugin.zip",
      "mirrors": [],
      "sha256": "…整包 zip 的 64 位小写十六进制…",
      "size": 792344,
      "featured": true,
      "tags": ["示例"],
      "iconName": ""
    }
  ]
}
```

| 字段 | 说明 |
|---|---|
| `schema` | 目录格式版本，现在是 1；比 App 认识的新就整份拒绝，提示更新 App |
| `tags`（根） | 市场「标签」筛选的选项；不写就从各条目的 `tags` 汇总 |
| `id` `name` `type` `download` | 必填；`type` 只认 `dex` / `web` / `web-ui`，`download` 与 `mirrors[]` 必须是 https，缺一条就跳过这一条 |
| `versionCode` | 和包里清单一致；大于已装版本时市场标「可更新」，否则点进去直接到详情页 |
| `minAppVersionCode` | App 版本不够时不下载，提示先更新 App |
| `downloadCount` | 可选非负整数。GitHub 正式 Release 的插件 ZIP 附件累计下载次数，缺失时隐藏 |
| `downloadCountUpdatedAt` | 可选 ISO 8601 时间，上次成功统计的时间 |
| `downloadCountSource` | 可选统计来源。填写 `repository`（`owner/repo`）和 `assetNames`（ZIP 文件名列表）；文件名允许 `{id}` 和 `{version}`，后者使用去掉前导 `v` 的 Release 标签 |
| `downloadCountOrigin` | 同步任务记录的实际统计来源，使用相同的仓库和附件名结构 |
| `sha256` | **整包 zip** 的摘要（可带 `sha256:` 前缀，就是 GitHub Release 资产的 digest）；没有就不让装 |
| `mirrors` | 同一个包的备用地址，主地址失败按顺序试 |
| `featured` | 进顶部横滑「精选」 |
| `notes` `notesUrl` | 可省；这一版的更新说明（纯文本）和原文链接，安装弹窗里显示。`/update-market` 从更新跟帖自动填 |

安装流程：点插件弹窗（新旧版本、更新说明），同时下到缓存（`plugin_import_` 前缀，「清空插件缓存」会清）→ 核对整包 sha256 → 走和「从文件安装」相同的验签、`files[]` 核对与 TOFU → 在同一个弹窗里确认 → 落盘。目录只决定「去哪下、下的是不是这个包」，信任仍以包内签名为准。

目录先进内存，再在缓存目录留一份：开着「只在 Wi-Fi 下加载」且不在不计流量的网络上、或者拉取失败时，用上一份并提示「显示的是上次的目录」。

上架 / 更新插件：发 Release 后改 `plugin-market.json` 里那一条的 `version`、`versionCode`、`download`、`sha256`、`size`，推到 dzhz-server 的 main 即自动部署。

下载量由定时任务更新，统计来源须是公开仓库。未配置来源时，从 `download` 或 `mirrors` 里的 GitHub Release 附件链接识别仓库和文件名。历史版本采用其他命名时，通过 `downloadCountSource.assetNames` 配置。来源变化后会清除旧统计。统计包含重复下载、更新和站外直链下载，仅覆盖 GitHub 附件，镜像流量另计。

---

## 安全模型

- dex 插件和 App **同进程、同 uid**：权限等同 App，能读私有目录、登录会话、本机数据。`PluginContext` 那些接口是「方便」，不是「隔离」；
- 所以只装信任来源的插件，`dump` 类工具跑不出这个前提；
- web 插件不跑代码，只加载网页，风险小得多；但它仍带着登录态访问校内站点。
- web-ui 插件执行本地包内的 JavaScript，与目标网页同权限，可读取和修改 DOM、站点存储和网页请求。
  目标白名单限制宿主注入的位置，不构成 JavaScript 沙箱；签名只证明包和更新来源，仍须信任作者。
  脚本异常会停止本次调用，已执行的 DOM 修改不保证回滚；可关闭插件后重新进入原网页。

## 开发

```bash
# dex 插件
git clone https://github.com/xjtu-dzhz/dzhz-plugin-template
./gradlew :plugin:assembleDebug
python3 package.py plugin/build/outputs/apk/debug/plugin-debug.apk

# web 插件
git clone https://github.com/xjtu-dzhz/dzhz-plugin-web-template
python3 package.py
```

产物 zip 直接装进盒子。两个仓库都有 GitHub Actions：push 出 Artifact，手动 `Run workflow` 填版本号会发到 Release。
