# 插件

插件是**一个 zip 包**，里面放清单和（可选的）代码或网页。盒子打开它的时候：

- **dex 插件**：用一个独立的 `DexClassLoader` 把包里 APK 的入口类加载进 App 进程，插件只返回界面描述（`UiNode` 树），宿主用自己的控件画；
- **js 插件（`js-v1`，v3）**：在无 DOM、无网络的隔离 JS 沙箱中执行包内 `plugin.mjs` / `*.js`，通过 `__host_invoke` 受控调用 88 项跨端能力并输出 `UiNode` JSON 树（见下文「跨端 v3 架构」）；
- **web 插件**：不跑代码，只是"用盒子内置浏览器打开这个网页"（桌面端使用系统浏览器打开）；
- **web-ui 插件**：用户单独启用后，在宿主开放的指定学校页面运行包内签名脚本；不提供独立页面或小岱工具；
- **declarative 插件（L1 声明式扩展，v3）**：零代码清单包，仅声明 `readerAssistant` / `readerAnnotations` 等宿主扩展点。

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
| `type` | `dex` / `js` / `web` / `web-ui` / `declarative` |
| `apiVersion` | dex 插件必填，必须等于宿主的 `PluginApi.VERSION`（现在是 2） |
| `files[]` | 包里**所有**可被宿主读取的文件，逐条带 sha256 与大小（`web` / `declarative` 可为空） |
| `pubkey` | 签名公钥；第一次安装时它的 sha256 被记下来 |
| `casSites[]` | 要借宿主身份访问的统一认证站点，最多 4 个（见下文「统一认证站点」） |
| `js` / `declarative` | v3 专属段，与其他类型段互斥（见下文「跨端 v3 架构」） |
| `requiredCapabilities` / `optionalCapabilities` / `httpDomains` | v3 能力声明与外网 HTTPS 域名白名单（见下文「跨端 v3 架构」与「88 项跨端共享能力矩阵」） |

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
| `schoolTool(name, argsJson)` | 只读取学校数据（v2 记录为 19 个白名单工具；v3 跨端能力矩阵统一扩展为 29 个只读工具，见下文「29 个只读校园工具」）。返回 `{"ok":true,"tool":"…","text":"…","widgets":[…]}` |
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
| `id` `name` `type` `download` | 必填（v3 多产物条目可改用 `artifacts[]`）；`type` 支持 `dex` / `js` / `js-v1` / `web` / `web-ui` / `declarative`，`download` 与 `mirrors[]` 必须是 https，缺一条就跳过这一条 |
| `artifacts[]` | 可选多产物数组（保持 `schema = 1` 向后兼容，见下文「市场 `artifacts[]` 与四平台仓库链接订阅」） |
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

---

## 跨端 v3 插件架构（#1431）

在保留 Android v2（`dex` / `web` / `web-ui`、TOFU 验签与 `PluginApi.VERSION = 2` 二进制兼容）的基础上，#1431 引入了跨端 v3 插件体系，覆盖 Android、HarmonyOS、iOS、Desktop 与 Web 五端。

### 1. 跨端 v3 架构（`dex` + `js-v1` 双产物、`declarative` L1 声明式扩展）

#### 包结构与类型

仍沿用签名 ZIP32 单盘包（根目录下必须有 `dzhz.plugin.json` 与对清单原始字节的 `SHA256withECDSA` 签名 `dzhz.plugin.sig`，条目 ≤ 64，解压总量 ≤ 32 MB，沿用 TOFU 公钥指纹锁定）：

```
plugin.zip
├── dzhz.plugin.json     清单（manifestVersion = 1）
├── dzhz.plugin.sig      清单原始字节的 SHA256withECDSA 签名（Base64）
├── plugin.apk           dex 插件代码（由 dex.apk 指定）
├── plugin.mjs           js-v1 插件入口（由 js.entry 指定，.js 或 .mjs，≤ 4 MB）
└── ...                  files[] 中声明的其他文件（web / declarative 可为空）
```

五种插件类型（`dex` / `js` / `web` / `web-ui` / `declarative`）对应的专属配置段严格互斥，同一清单不能同时声明两个类型段。

#### `dzhz.plugin.json` v3 新增字段

| 字段 | 类型与约束 | 说明 |
|---|---|---|
| `js` | `{ entry, runtime, pages, tools, readerAssistant, readerAnnotations }` | `type = "js"` 必填；`runtime` 固定为 `"js-v1"`；`entry` 必须在 `files[]` 中声明且为包内 `.js` / `.mjs`（1 B – 4 MB）；`pages` ≤ 8、`tools` ≤ 16，至少包含 1 个页面或 1 个工具 |
| `declarative` | `{ readerAssistant, readerAnnotations }` | `type = "declarative"`（L1 零代码声明式扩展）必填；至少声明 `readerAssistant` 或 `readerAnnotations` 之一；`files[]` 可为空 |
| `requiredCapabilities` | `string[]`（≤ 96，去重） | 插件必需的能力 ID（匹配 `^[a-z][a-z0-9_.]*$`）；宿主不支持或用户拒绝时阻断安装/启用 |
| `optionalCapabilities` | `string[]`（≤ 96，去重） | 可选能力 ID；与 `requiredCapabilities` 不得重叠；宿主不支持时优雅降级并向用户提示 |
| `httpDomains` | `string[]`（≤ 16，去重） | `cap.http` / `cap.bg_download` / `cap.http_wifi_bind` 外网 HTTPS 白名单，仅允许小写主机名或 `*.example.com` 通配子域 |

`js` 清单示例：

```json
{
  "manifestVersion": 1,
  "id": "top.dzhz.plugin.samplejs",
  "name": "示例 JS 插件",
  "summary": "跨端 js-v1 演示",
  "version": "1.0.0",
  "versionCode": 1,
  "minAppVersionCode": 120,
  "author": { "name": "DZHZ" },
  "type": "js",
  "js": {
    "entry": "plugin.mjs",
    "runtime": "js-v1",
    "pages": [{ "id": "home", "title": "首页" }],
    "tools": []
  },
  "requiredCapabilities": ["core.ui", "cap.storage"],
  "optionalCapabilities": ["cap.campus_weather"],
  "httpDomains": [],
  "files": [
    { "path": "plugin.mjs", "sha256": "…64 位小写十六进制…", "size": 4096 }
  ],
  "pubkey": "…ECDSA P-256 公钥，SPKI DER 的 Base64…"
}
```

> 纯 Kotlin 插件作者 SDK 定义于 `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/plugin/sdk/PluginV3Sdk.kt`（`CrossPlatformPluginEntry`、`CrossPlatformPlugin`、`CrossPlatformPluginPage`、`CrossPlatformPluginTool`、`CrossPlatformPluginContext` 及适配器 `CrossPlatformJsHarness`），无平台 UI 或框架依赖。

#### `PluginJsRuntime` 安全调度与运行时保障

公共层调度宿主实现于 `core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginJsRuntime.kt` 与 `PluginJsSession.kt`，对 `js-v1` 实例施加统一的资源、时序与渠道控制：

| 机制 | 默认值 / 策略 | 行为说明 |
|---|---|---|
| UI 调用超时 | `uiTimeoutMs = 200L` | `openPage` + `render`、`render`、`onAction`、`onBack`、`onLifecycle` 单次超时 200 ms |
| 异步 / 工具超时 | `asyncTimeoutMs = 5_000L` | 模块加载、`executeTool`、`onReminderElapsed` 单次超时 5 s |
| 内存检查阈值 | `maxHeapBytes = 16 MiB` | 执行前后检查 `memoryUsageBytes()`，超限触发 `memory_limit_exceeded` 并销毁实例。iOS 的 JavaScriptCore 公开接口无法统计单个上下文的堆用量，因此只计入脚本、引导代码、元数据和活动载荷，动态分配的 JS 对象不计入此阈值。 |
| UI 树体积上限 | `maxTreeJsonBytes = 512 KiB` | 超过上限的 `UiNode` JSON 直接丢弃，防止主线程解析/渲染卡死 |
| 连续超时熔断 | `maxConsecutiveTimeouts = 3` | 连续 3 次超时触发 `consecutive_timeouts:<label>` 熔断并通知会话 `onFault` |
| 渲染合并窗口 | `invalidateCoalesceMs = 16L` | 异步 `__host_invalidate(sessionId, appliedSeq)` 在 16 ms 窗口内合并为一次 `render()` |
| `(sessionId, seq)` 防乱序 | 单调递增 `seq` + `generation` 代次隔离 | 每个 `onAction` 递增 `latestInputSeq`；仅当 `appliedSeq >= max(latestAppliedSeq, latestInputSeq)` 且代次匹配当前活跃实例时才接受渲染树。旧代次回调返回 `{"ok":false,"error":"plugin_retired"}` |
| 渠道开关 | `DistributionChannel` / `PluginJsChannelPolicy` | 区分 `OPEN_SOURCE_SIDELOAD`、`BETA_PREVIEW`、`APP_STORE_STRICT`；`APP_STORE_STRICT` 默认 `allowJsPlugins = false`，加载及多产物选包均会拦下 `js-v1`（`js_plugins_disabled_by_channel_policy` / `js_disabled_by_channel`） |
| 字节码缓存 | `PluginJsCodeCache` | 缓存键为 `PluginJsCodeCacheKey(pluginId, versionCode, engineVersion, scriptSha256)`；插件卸载时调用 `evictPlugin(pluginId)` 清理 |

iOS 的 JavaScriptCore 宿主在循环和函数入口插入检查点。每次调用最多经过 500,000 个检查点，每 1,024 次核对截止时间。已取消或超时的排队任务不会开始执行。脚本执行期间如果进入不经过检查点的原生运算，等待方超时后该运算仍可能继续。

调用仍在等待宿主响应时，回调沿用原调用的截止时间和检查次数。若操作已成功返回，例如 `onAction` 返回 `null` 等待后台加载，响应到达时会为回调分配新的执行限额（默认 5 秒和 500,000 个检查点）。回调可以调用 `__host_invalidate` 刷新页面，但不会继承用户手势。已取消、失败或超时的操作会丢弃迟到的响应。

#### 插件目录、订阅和下载的网络限制

桌面端和 iOS 对目录、订阅与插件包的下载地址逐跳检查，只接受符合仓库地址规则的公网 HTTPS 地址。桌面端还通过 OkHttp 的 DNS 接口检查直连时使用的解析结果。任何一个结果属于内网、回环、链路本地或其他保留地址时，宿主拒绝该请求。

iOS 在上述请求及插件 HTTP 请求开始前检查主机的地址解析结果。发现非公网地址、解析失败或检查超时都会拒绝请求。

当前 Darwin 传输仍把原始 HTTPS 主机名交给 `NSURLSession`。预检无法把实际连接固定到已检查的 IP，遇到 DNS 重绑定或代理改写时，最终地址仍可能不同。部署时需要在网络出口单独限制对内网服务的访问。

#### 跨端 JS 引擎选型

- **iOS** 使用系统自带的 `JavaScriptCore` 执行 `js-v1`，实际可用性取决于分发渠道和宿主声明。
- **HarmonyOS** 在 `feat/harmony` 分支接入系统 `libjsvm.so`。发布插件前请核对该分支宿主实际开放的运行时。
- **Android** 的市场与订阅目前只接受 `dex`、`web-ui`、`web` 和 `declarative`。若同时发布面向其他平台的 `js-v1` 产物，请为 Android 单独提供兼容产物。
- **Desktop**：JVM 桌面端当前支持浏览、预览、订阅、校验 `web` / `web-ui` / `declarative` 包（`web` 插件在系统浏览器中打开，`jsEnabledByChannel = false`），`dex` 与 `js-v1` 运行时需在移动端执行。

#### TypeScript 契约

完整的 JS 宿主注入全局（`__host_meta`、`__host_has_capability`、`__host_invoke`、`__host_invalidate`）、导出生命周期钩子（`openPage`、`render`、`onAction`、`onBack`、`onLifecycle`、`executeTool`、`onReminderElapsed`）以及 `PluginCapabilityId` 联合类型见 [plugin-v3.d.ts](plugin-v3.d.ts)。

开发者可直接使用 TypeScript 编写多文件插件，在构建期通过 `tsc` 校验类型并打包为单个 `plugin.mjs`（运行时只执行标准 ECMAScript，不内置 TS 编译器，确保启动速度与签名字节流确定性）：

```json
// tsconfig.json
{
  "compilerOptions": {
    "target": "ES2020",
    "module": "ESNext",
    "moduleResolution": "bundler",
    "strict": true,
    "noEmit": true
  },
  "include": ["src/**/*.ts", "plugin-v3.d.ts"]
}
```

```bash
# 类型检查 + 打包产出可签名执行的单文件 plugin.mjs
npx tsc --noEmit
npx esbuild src/plugin.ts --bundle --format=esm --target=es2020 --outfile=dist/plugin.mjs
```

> 说明：`UiNode` JSON 线上编解码以 `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/plugin/UiNodeWireCodec.kt` 与 `core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginUiRenderer.kt` 为准；下文 6 种新增节点的字段清单与当前运行时实现完全一致。

---

### 2. 31 种 `UiNode` 节点清单

`UiNodeWireCodec` 对全部 31 种节点做无损 JSON 编解码，并在编解码两端强制校验深度上限 `MAX_UI_TREE_DEPTH = 24` 与节点总数上限 `MAX_UI_TREE_NODES = 2000`（非严格模式下未知节点降级为空白 `UiSpacerNode(0)`）。

#### 保留的 25 种 v2 二进制兼容节点

| # | Kotlin 类名 | JSON `type` | 线上字段（`UiNodeWireCodec.kt`） |
|---|---|---|---|
| 1 | `UiColumnNode` | `"column"` | `children`, `spacingDp`（默认 `12`）, `alignment`（默认 `Start`） |
| 2 | `UiRowNode` | `"row"` | `children`, `spacingDp`（默认 `8`）, `horizontal`（默认 `Start`）, `vertical`（默认 `Center`） |
| 3 | `UiFillWidthNode` | `"fill_width"` | `child` |
| 4 | `UiTextNode` | `"text"` | `text`, `style`（默认 `Body`）, `secondary`, `maxLines`, `color`, `argb`, `bold`, `italic`, `underline`, `strikeThrough`, `actionId` |
| 5 | `UiRichTextNode` | `"rich_text"` | `spans[]`（`text`, `color`, `argb`, `bold`, `italic`, `underline`, `strikeThrough`, `actionId`）, `style`（默认 `Body`） |
| 6 | `UiCardNode` | `"card"` | `child`, `actionId`, `paddingDp`（默认 `16`） |
| 7 | `UiButtonNode` | `"button"` | `label`, `actionId`, `style`（默认 `Filled`）, `enabled`（默认 `true`）, `fillWidth` |
| 8 | `UiSwitchNode` | `"switch"` | `label`, `checked`, `actionId`, `summary`, `enabled`（默认 `true`） |
| 9 | `UiKeyValueNode` | `"key_value"` | `label`, `value`, `secondary` |
| 10 | `UiProgressNode` | `"progress"` | `value`, `label` |
| 11 | `UiGridNode` | `"grid"` | `columns`（默认 `2`）, `children` |
| 12 | `UiWeightNode` | `"weight"` | `weight`（默认 `1f`）, `child` |
| 13 | `UiScrollRowNode` | `"scroll_row"` | `children`, `spacingDp`（默认 `8`） |
| 14 | `UiFlowRowNode` | `"flow_row"` | `children`, `spacingDp`（默认 `8`） |
| 15 | `UiBadgeNode` | `"badge"` | `text`, `tone`（默认 `Neutral`） |
| 16 | `UiListItemNode` | `"list_item"` | `title`, `subtitle`, `trailing`, `actionId` |
| 17 | `UiFieldNode` | `"field"` | `label`, `value`, `actionId`, `hint` |
| 18 | `UiImageNode` | `"image"` | `url`, `heightDp`（默认 `160`） |
| 19 | `UiIconNode` | `"icon"` | `name`, `sizeDp`（默认 `24`） |
| 20 | `UiIconButtonNode` | `"icon_button"` | `name`, `actionId`, `enabled`（默认 `true`）, `sizeDp`（默认 `22`）, `description` |
| 21 | `UiSelectNode` | `"select"` | `label`, `value`, `options[]`（`key`, `label`）, `actionId`, `summary` |
| 22 | `UiDividerNode` | `"divider"` | 无额外字段 |
| 23 | `UiSpacerNode` | `"spacer"` | `heightDp`（默认 `8`） |
| 24 | `UiLoadingNode` | `"loading"` | `text`（默认宿主加载文案） |
| 25 | `UiEmptyNode` | `"empty"` | `title`, `subtitle` |

#### 新增的 6 种 v3 高频交互原语

| # | Kotlin 类名 | JSON `type` | 线上字段与默认值（`UiNodeWireCodec.kt` / `PluginUiRenderer.kt`） | 语义说明 |
|---|---|---|---|---|
| 26 | `UiCountdownNode` | `"countdown"` | `endsAtMs`（`0L`）, `durationMs`（`0L`）, `pausedRemainingMs`（可空 `Long`）, `label`, `countUp`（`false`）, `showProgress`（`true`）, `dueActionId` | 本地 250 ms 节拍倒/正计时（等宽数字 `tnum`），避免插件频繁 `invalidate()`；到期触发一次 `dueActionId` |
| 27 | `UiDebouncedFieldNode` | `"debounced_field"` | `label`, `value`, `actionId`, `hint`, `debounceMs`（`250`，渲染限制 `0..5000`）, `submitActionId`, `secret`（`false`）, `multiline`（`false`） | 防抖输入框，支持密码遮罩、多行编辑与键盘提交 `submitActionId` |
| 28 | `UiCollapsibleNode` | `"collapsible"` | `title`, `child`, `summary`, `expandedByDefault`（`false`） | 本地保持展开状态（`rememberSaveable`）的可折叠容器 |
| 29 | `UiConfirmActionNode` | `"confirm_action"` | `child`, `actionId`, `title`, `message`, `confirmLabel`, `destructive`（`false`） | 拦截目标 `actionId`（或包裹不可交互子节点），弹出宿主统一确认框，确认后才回传 `actionId` |
| 30 | `UiKeyedNode` | `"keyed"` | `key`, `child` | 对应 Compose `key(node.key)`，在列表增删重排时保持子节点本地状态稳定 |
| 31 | `UiSliderNode` | `"slider"` | `label`, `value`, `min`（`0f`）, `max`（`1f`）, `step`（`0f`）, `actionId`, `unit`, `enabled`（`true`） | 连续或步进滑杆；拖动中本地预览数值，松手时对齐步长后通过 `actionId` 回传字符串数值 |

---

### 3. 88 项跨端共享能力矩阵（14 大分组）

权威定义位于 `shared/model/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginCapabilityMatrix.kt`，运行时网关位于 `shared/data/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginSharedCapabilityHost.kt`。

市场和订阅按每个产物的运行时筛选，安装时再检查签名包内的清单。缺少必需能力时，该产物不可安装。插件能在缺少某项能力时运行，就将它列入 `optionalCapabilities` 并提供降级处理。

- [Android DEX](../app/src/main/java/com/xjtu/toolbox/plugin/PluginMarket.kt) 沿用 v2 的 `PluginPage` 和 `PluginContext`。宿主渲染页面、提供主题与返回导航，还允许读取包内文件，对应 `core.ui`（含别名 `cap.back_handler`）和 `core.pkg_file`。DEX 没有通用的 v3 能力调用接口。旧版通知、只读工具和站点接口仍按原有规则使用。
- [iOS 的 `js-v1` 宿主](../ios/src/iosMain/kotlin/com/xjtu/toolbox/ios/IosPlugins.kt) 可用 69 项能力，其中 2 项有降级限制。共享矩阵排除了 `cap.http_wifi_bind`，宿主通过 `IOS_UNIMPLEMENTED_CAPABILITIES` 另排除 18 项尚未接入的能力。
- Android、iOS 和[桌面端](../desktop/src/main/kotlin/com/xjtu/toolbox/desktop/DesktopPlugins.kt) 的 `web`、`web-ui`、`declarative` 产物保留各自功能，但不提供 v3 能力调用接口。桌面端目前仅支持这三种运行时。
- HarmonyOS 和 Web 列列出共享层的平台定义。发布前还需核对目标分支及发行渠道实际开放的能力。

授权策略说明：
- `IMPLICIT_CORE`：核心基础能力，默认隐式可用。
- `DECLARED`：必须在清单 `requiredCapabilities` 或 `optionalCapabilities` 中声明。
- `USER_CONSENT`：除声明外，还需用户在安装/升级审阅弹窗中明确授权（敏感能力新增时必须重新确认）。
- `USER_GESTURE`：必须由真实用户手势触发（`inUserGesture = true`），后台异步调用一律拒绝。
- `RESERVED`：预留占位，v1 全平台不支持。

#### 全部 88 项能力清单

| 能力 ID | 分组 | 授权策略 | 敏感 | Android DEX | HarmonyOS | iOS JS | Desktop | Web | 说明与降级策略 |
|---|---|---|---|---|---|---|---|---|---|
| `core.ui` | `core` | `IMPLICIT_CORE` | 否 | 支持 | 支持 | 支持 | 不支持 | 支持 | 主题令牌与返回导航（兼容别名：`cap.back_handler`） |
| `core.meta` | `core` | `IMPLICIT_CORE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 插件身份、版本、平台与当前活跃能力快照 |
| `core.pkg_file` | `core` | `IMPLICIT_CORE` | 否 | 支持 | 支持 | 支持 | 不支持 | 支持 | 只读访问已签名包内文件 |
| `core.i18n` | `core` | `IMPLICIT_CORE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 当前语言代码、字节大小格式化与跨端数字格式化 |
| `core.campus_time` | `core` | `IMPLICIT_CORE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 北京校园时间、作息节次、节气与学期码 |
| `core.theme_skin` | `core` | `IMPLICIT_CORE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 扩展主题与皮肤表面色/强调色令牌 |
| `cap.nav_page` | `navigation` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 列出并打开 `SAFE_OPENABLE_ROUTE_IDS` 内的安全宿主页面 |
| `cap.nav_plugin` | `navigation` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 用户手势后跳转到已安装插件页面 |
| `cap.campus_browser` | `navigation` | `USER_GESTURE` | 是 | 不支持 | 支持 | 支持 | 不支持 | 不支持 | 在宿主校园浏览器打开 `*.xjtu.edu.cn` 或已声明 HTTPS URL；Web 沙箱无内置校园浏览器 |
| `cap.webvpn_url` | `navigation` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 基于共享 AES-128-CFB 编解码器双向转换 XJTU WebVPN URL |
| `cap.bundled_guide` | `navigation` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 读取和搜索随包校园指南 Markdown 与内置小贴士 |
| `cap.home_shortcut` | `navigation` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 查询或固定安全页面/插件到首页；Desktop 仅支持应用内首页固定，Web 依赖 PWA 支持 |
| `cap.feedback` | `ui` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | Toast、错误提示条、调试日志及尽力触感；Web 无触感仅保留 Toast 与日志 |
| `cap.haptic` | `ui` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 手势触发短触感反馈；Desktop 不支持，Web 仅尽力调用振动 API |
| `cap.screen_ux` | `ui` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 前台常亮、亮度与敏感内容标记租约；Desktop 缺系统 API 时空操作，Web 仅支持 Wake Lock |
| `cap.dialog_sheet` | `ui` | `USER_GESTURE` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 支持 | 手势后弹出宿主风格确认弹窗或操作表单 |
| `cap.storage` | `storage` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 按插件隔离的键值存储（UTF-8 配额 1 MiB） |
| `cap.secure_storage` | `storage` | `DECLARED` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 按插件隔离的加密键值存储命名空间；Web 无硬件密钥库，降级为禁用或会话级存储 |
| `cap.blob_cache` | `storage` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 按插件隔离的 Blob 缓存（配额 32 MiB，单次区间读 8 MiB） |
| `cap.state_backup` | `storage` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 通过有界 JSON 或 Blob 导出/导入本插件 `cap.storage` 快照 |
| `cap.codec` | `compute` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | Base64、Base64URL、zlib deflate/inflate、二维码编解码及 Code128 编码；Web 若无解码器则扫码解码不可用 |
| `cap.barcode` | `compute` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 专用二维码编解码与 Code128 条码编码；Web 若无解码器则解码不可用 |
| `cap.crypto` | `compute` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 标准哈希、HMAC、AES-CBC-128、AES-GCM-128/256 与 CSPRNG（不暴露宿主密钥） |
| `cap.pinyin_search` | `compute` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 中文拼音匹配、首字母匹配、排序检索与单字读音 |
| `cap.html_parse` | `compute` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 纯 Kotlin 容错 HTML DOM 文本提取、链接枚举与元素查询 |
| `cap.markdown` | `compute` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 纯 Kotlin Markdown 纯文本摘要、标题与行内链接提取 |
| `cap.http` | `network` | `DECLARED` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 白名单域名 HTTPS 请求（无 Cookie、不跟跨域重定向）；Web 受浏览器 CORS 限制 |
| `cap.bg_download` | `network` | `DECLARED` | 是 | 不支持 | 支持 | 降级 | 不支持 | 不支持 | 白名单 HTTPS Range 下载直入插件 Blob 缓存（上限 16 MiB）；iOS 受后台时间限制，Web 不支持 |
| `cap.cas_site` | `network` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 不支持 | 宿主代理访问已声明 CAS 站点（不暴露会话 Cookie）。iOS 尚未接入代理，Web 沙箱无宿主 CAS 会话 |
| `cap.network_status` | `network` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 查询在线状态、传输类型与校内/WebVPN 模式；Web 仅提供粗粒度在线/连接类型 |
| `cap.http_wifi_bind` | `network` | `USER_CONSENT` | 是 | 不支持 | 降级 | 不支持 | 不支持 | 不支持 | 绑定当前 Wi-Fi 发起白名单 HTTPS 请求；HarmonyOS 视网络句柄绑定可用性而定 |
| `cap.wifi_info` | `network` | `USER_CONSENT` | 是 | 不支持 | 降级 | 不支持 | 不支持 | 不支持 | 读取最小化 Wi-Fi 连接信息。HarmonyOS 受系统权限与 SSID 脱敏约束 |
| `cap.file_pick` | `files` | `USER_GESTURE` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 支持 | 用户触发的文件选择，返回插件作用域 Blob 句柄 |
| `cap.file_export` | `files` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 用户触发的字节或自有 Blob 导出 |
| `cap.pdf_read` | `files` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 不支持 | 读取插件自有 PDF Blob 的文本或元数据；Web 无原生 PDF 解析管道 |
| `cap.image_ops` | `files` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 检查、缩放、转换或确认保存插件自有图片 Blob；Web 保存相册回退为浏览器下载 |
| `cap.archive_read` | `files` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 通过 `BoundedZip` 安全只读枚举与有界提取 ZIP32 条目 |
| `cap.clipboard` | `system` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | **只写**剪贴板（read/get/paste 一律拒绝）；Web 需安全上下文与活跃手势 |
| `cap.share` | `system` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 用户触发分享文本或自有 Blob；Desktop 回退复制或保存，Web 视 Web Share API 或回退复制 |
| `cap.external_link` | `system` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 手势后打开外部 `https://` 或 `tel:` 链接 |
| `cap.dialer` | `system` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 规范化并交由系统拨号器处理电话号码；Desktop/Web 委托给 `tel:` 处理器 |
| `cap.reminder` | `schedule` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 不支持 | 插件作用域的宿主通知/提醒槽位；Web 无持久化后台提醒 |
| `cap.focus_quiet` | `schedule` | `USER_CONSENT` | 是 | 不支持 | 支持 | 降级 | 不支持 | 降级 | 临时勿扰/专注请求，停用或卸载自动释放；iOS（无 Focus Filter 时）、Desktop、Web 仅应用内静默 |
| `cap.calendar_draft` | `schedule` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 生成 RFC 5545 `.ics` 草稿（`buildIcs`）或打开系统日历草稿；Desktop/Web 回退为导出/下载 `.ics` |
| `cap.self_todo` | `schedule` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 读写宿主待办中属于插件作用域的个人待办 |
| `cap.custom_schedule_draft` | `schedule` | `USER_GESTURE` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 提交需用户确认的自定义日程草稿（禁止静默改写课表） |
| `cap.school_tool` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 访问下文全部 29 个只读校园工具；Web 需宿主后端代理 |
| `cap.user_profile` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 读取脱敏用户公开资料（不含凭据或卡号）；Web 未登录时不可用 |
| `cap.academic_calendar` | `academic` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 细分只读：`get_calendar` |
| `cap.academic_schedule` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_schedule`；Web 需后端代理或缓存快照 |
| `cap.academic_exams` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_exam_schedule`；Web 需后端代理或缓存快照 |
| `cap.academic_courses` | `academic` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`search_school_courses`；Web 需后端代理 |
| `cap.academic_grades` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_grades`；Web 需后端代理或缓存快照 |
| `cap.academic_degree` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_degree_progress`；Web 需后端代理 |
| `cap.academic_attendance` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_attendance`；Web 需后端代理 |
| `cap.lms_read` | `learning` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_lms`、`get_lms_activity`；Web 需后端代理 |
| `cap.zyxf_read` | `learning` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`list_zyxf`、`read_zyxf_file`；Web 需后端代理 |
| `cap.textbook_catalog` | `learning` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_textbooks`；Web 需后端代理 |
| `cap.reader_extension` | `learning` | `DECLARED` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 不支持 | 教材阅读器小岱入口与批注色板/笔宽扩展；Web 无原生阅读器扩展 |
| `cap.reader_page_grant` | `learning` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 不支持 | 只读访问用户显式授权的当前打开教材单页；Web 不支持 |
| `cap.judge_read` | `learning` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读评教待办/完成状态；Web 需后端代理 |
| `cap.campus_card` | `campus_life` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_card_info`（永不暴露付款码）；Web 需后端代理 |
| `cap.campus_library` | `campus_life` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_library`；Web 需后端代理 |
| `cap.campus_empty_room` | `campus_life` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_empty_rooms`；Web 需后端代理 |
| `cap.campus_venue` | `campus_life` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_venue_slots`；Web 需后端代理 |
| `cap.campus_bus` | `campus_life` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_campus_bus`；Web 需后端代理 |
| `cap.campus_map` | `campus_life` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 离线校园地图查询、最近 POI 与步行路径规划 |
| `cap.campus_weather` | `campus_life` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 读取已缓存校园天气快照（不触发未授权联网请求） |
| `cap.campus_notices` | `campus_life` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_notifications`；Web 需后端代理 |
| `cap.campus_directory` | `campus_life` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`search_yellow_page`、`find_faculty`、`advisor_contact`；Web 需后端代理 |
| `cap.campus_sports` | `campus_life` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_fitness_score`；Web 需后端代理 |
| `cap.campus_activity` | `campus_life` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读智慧社区活动列表与报名状态；Web 需后端代理 |
| `cap.campus_coupons` | `campus_life` | `USER_CONSENT` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 细分只读：`get_coupons`；Web 需后端代理 |
| `cap.community_read` | `community` | `USER_CONSENT` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读社区帖子列表与详情；Web 需后端代理 |
| `cap.bulletin_read` | `community` | `DECLARED` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 支持 | 只读应用内公告与服务状态通知 |
| `cap.agent_tool` | `community` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 注册与调用清单声明的宿主代理小岱工具；Web 限于宿主支持的派发方式 |
| `cap.agent_handoff` | `community` | `USER_GESTURE` | 是 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 用户手势将草稿提示词或上下文移交给小岱页面；Web 在面板可用时打开 |
| `cap.qr_scan_pick` | `community` | `USER_GESTURE` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 不支持 | 一次性用户触发扫码取码结果（不开放原始相机流）；Desktop/Web 无相机扫码 |
| `cap.offline_ocr` | `ai_local` | `DECLARED` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 不支持 | 对插件自有图片 Blob 执行端侧离线 OCR；Desktop 视可选本地引擎，Web 不支持 |
| `cap.offline_speech` | `ai_local` | `DECLARED` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 不支持 | 对插件自有音频 Blob 或录音会话执行端侧离线语音转写；Desktop/Web 不支持 |
| `cap.dzpz_read` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读电子凭证申请状态与列表摘要（不未经授权导出盖章 PDF）；Web 需后端代理 |
| `cap.iclassface_read` | `academic` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读思源课堂签到/考勤课程汇总与明细；Web 需后端代理 |
| `cap.ebook_shelf` | `learning` | `USER_CONSENT` | 否 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读教材巡航线上电子书架检索与目录元数据；Web 需后端代理 |
| `cap.term_stats` | `learning` | `USER_CONSENT` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 只读脱敏学期与本地功能使用聚合统计摘要（默认回退至 `plugin_term_stats_cache`） |
| `cap.ywtb_portal` | `campus_life` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 只读一网通办服务目录与官方常用校内链接（内置精选目录兜底） |
| `cap.inbox_read` | `community` | `USER_CONSENT` | 是 | 不支持 | 支持 | 不支持 | 不支持 | 降级 | 只读校内站内信/师生消息信箱摘要；Web 需后端代理 |
| `cap.schedule_match` | `schedule` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 支持 | 纯 Kotlin 7×11 课表空闲节次反转与多人碰课交集计算（最多 32 人） |
| `cap.widget_slot` | `ui` | `DECLARED` | 否 | 不支持 | 支持 | 支持 | 不支持 | 降级 | 插件专属隔离桌面小组件摘要槽位（`plugin_widget_<id>`）写入/读取/清空；Desktop/Web 仅应用内存储 |

#### 14 大分组统计

`core`（6）、`navigation`（6）、`ui`（5）、`storage`（4）、`compute`（6）、`network`（6）、`files`（5）、`system`（4）、`schedule`（6）、`academic`（11）、`learning`（8）、`campus_life`（13）、`community`（6）、`ai_local`（2），合计 **88** 项（并把 `plugin_sec_*` 纳入桌面端加密保护、`ArchiveRedLines`/`ArchiveRegistry` 凭据红线及 `WrittenAtKeys` 排除名单）。

#### 29 个只读校园工具与 21 项细分领域映射

`READ_ONLY_SCHOOL_TOOLS`（29 项，写操作、改设置与改课表工具一律排除）：

`get_calendar`、`get_schedule`、`get_exam_schedule`、`search_school_courses`、`get_empty_rooms`、`get_attendance`、`get_grades`、`get_degree_progress`、`get_card_info`、`get_notifications`、`search_yellow_page`、`advisor_contact`、`find_faculty`、`get_library`、`list_zyxf`、`read_zyxf_file`、`get_textbooks`、`get_coupons`、`get_lms`、`get_lms_activity`、`get_fitness_score`、`get_campus_bus`、`get_venue_slots`、`campus_map`、`get_campus_weather`、`get_todos`、`app_guide`、`search_campus_guide`、`calculate`。

`GRANULAR_SCHOOL_TOOL_CAPABILITIES`（21 项最小权限映射）：

| 能力 ID | 授权的只读工具 |
|---|---|
| `cap.academic_calendar` | `get_calendar` |
| `cap.academic_schedule` | `get_schedule` |
| `cap.academic_exams` | `get_exam_schedule` |
| `cap.academic_courses` | `search_school_courses` |
| `cap.academic_grades` | `get_grades` |
| `cap.academic_degree` | `get_degree_progress` |
| `cap.academic_attendance` | `get_attendance` |
| `cap.lms_read` | `get_lms`, `get_lms_activity` |
| `cap.zyxf_read` | `list_zyxf`, `read_zyxf_file` |
| `cap.textbook_catalog` | `get_textbooks` |
| `cap.campus_card` | `get_card_info` |
| `cap.campus_library` | `get_library` |
| `cap.campus_empty_room` | `get_empty_rooms` |
| `cap.campus_venue` | `get_venue_slots` |
| `cap.campus_bus` | `get_campus_bus` |
| `cap.campus_map` | `campus_map` |
| `cap.campus_weather` | `get_campus_weather` |
| `cap.campus_notices` | `get_notifications` |
| `cap.campus_directory` | `search_yellow_page`, `find_faculty`, `advisor_contact` |
| `cap.campus_sports` | `get_fitness_score` |
| `cap.campus_coupons` | `get_coupons` |

#### 48 个安全可跳转 `AppRoute` 白名单（`SAFE_OPENABLE_ROUTE_IDS`）

`cap.nav_page` 仅允许打开以下 48 个内容路由基础 ID：

`schedule`、`agent`、`zyxf`、`empty_room`、`notification`、`new_attendance`、`judge`、`ss_activity`、`term_report`、`jwapp_score`、`library`、`campus_card`、`coupon`、`transcript`、`certificates`、`student_info`、`venue`、`download_manager`、`lms`、`jiaocai`、`jiaocai1`、`jiaocai1_reader`、`school_course`、`school_calendar`、`yellow_page`、`degree_progress`、`campus_map`、`campus_bus`、`fitness`、`iclassface`、`tips`、`inbox`、`community`、`feedback`、`faculty`、`webvpn_converter`、`official_services`、`school_links`、`notice_detail`、`schedule_match`、`games`、`game_2048`、`game_merge`、`game_blocks`、`game_hop`、`game_gomoku`、`game_go`、`game_xiangqi`。

明确排除：`payment_code`、`accounts`、`settings`、`plugins`、`plugin-detail`、`plugin-web`、`plugin-tools`、`plugin`、`browser`、`qr_scan`、`main`。

#### 别名、预留位与 12 项宿主保留黑名单

- **兼容别名**：`cap.back_handler` → `core.ui`（在权限校验与矩阵查询前归一化）。
- **预留占位**：`cap.screen_guard`（`group = "ui"`，`auth = RESERVED`，不计入 88 项规范能力，v1 全平台不支持，缺失时应优雅降级）。
- **12 项宿主保留黑名单（`HOST_RESERVED_CAPABILITIES`，永久拒绝插件申请或调用）**：
  `host.credentials`、`host.full_session`、`host.payment_code`、`host.device_id`、`host.biometrics`、`host.full_calendar`、`host.camera_stream`、`host.bg_location`、`host.ble`、`host.page_snapshot`、`host.app_update`、`host.academic_mutation`。

---

### 4. 市场 `artifacts[]`（保持 `schema = 1`）与四平台仓库链接订阅

#### 多产物 `artifacts[]`（向后兼容 `schema = 1`）

市场索引与发布清单继续保持 `schema = 1`。旧版 Android 客户端继续读条目顶层的 `download` / `mirrors` / `sha256` / `size`（由发布脚本严格只从 `dex` 产物回填，防止旧客户端误把非 DEX 包当作 DEX 安装）；新客户端通过 `MarketArtifactSelector` 从 `artifacts[]` 按平台（`ohos` 自动归一化为 `harmonyos`）、运行时优先级、`jsEnabledByChannel`、`minHostVersionCode`、`requiredCapabilities` 与可降级 `optionalCapabilities` 挑选最优包：

```json
{
  "artifacts": [
    {
      "platform": "android",
      "runtime": "dex",
      "minHostVersionCode": 110,
      "requiredCapabilities": ["core.ui"],
      "optionalCapabilities": ["cap.reminder"],
      "download": "https://github.com/alice/pomodoro/releases/download/v1.2.0/pomodoro-dex.zip",
      "mirrors": [],
      "sha256": "…64 位小写十六进制…",
      "size": 792344
    },
    {
      "platform": "all",
      "runtime": "js-v1",
      "minHostVersionCode": 120,
      "requiredCapabilities": ["core.ui"],
      "optionalCapabilities": ["cap.reminder"],
      "download": "https://github.com/alice/pomodoro/releases/download/v1.2.0/pomodoro-js.zip",
      "mirrors": [],
      "sha256": "…64 位小写十六进制…",
      "size": 52100
    }
  ]
}
```

#### 协议驱动的开源仓库与清单直链订阅（`PluginRepoUrlParser` / `PluginRepoAdapters` / `PluginSubscriptionStore`）

不设域名白名单：任意公网 HTTPS 开源代码托管仓库（含自建 GitLab 多级子组、Forgejo/Gitea/Codeberg、GHE 等）以及静态托管的 `*.json` 发布清单直链（如 `dzhz.plugin-release.json`）均可订阅（自动剥离 `/releases`、`/tree`、`/blob`、`/tags`、`.git` 等后缀）。内置纯 Kotlin SSRF 校验，拒绝明文 HTTP、userinfo、非 443 端口、路径穿越以及回环/私有/链路本地/CGNAT IP 与内网后缀（`.localhost` / `.local` / `.internal` / `.arpa`）。

| 协议族（`RepoApiProtocol`） | 说明与接口形态 |
|---|---|
| `GITHUB_REST` | GitHub / GHE Release REST v3（`api.github.com/repos/.../releases` 或 `<host>/api/v3/repos/.../releases`） |
| `GITEA_V1` | Forgejo / Gitea / Codeberg REST v1（`<host>/api/v1/repos/.../releases?limit=15`） |
| `GITEE_V5` | Gitee / GitCode REST v5（`gitee.com/api/v5/...` 或 `api.gitcode.com/api/v5/...`） |
| `GITLAB_V4` | GitLab 及自建实例 REST v4（`<host>/api/v4/projects/<percent-encoded>/releases`，支持多级子组） |
| `DIRECT_MANIFEST` | 任意公网 HTTPS 静态托管的 `dzhz.plugin-release.json` 清单直链 |
| `AUTO` | 未知公网自建域名自动按上述协议族顺序探测（主流公有域名仅作为免探测的单次请求预设，而非准入限制）；订阅主键为 `host:projectPath` 防跨站同名冲突 |

规则：
- **稳定版 / 测试版通道**：`trackBeta = false`（默认）排除 `prerelease` 与 SemVer 预发布标签（`PluginSemVer`），`trackBeta = true` 允许跟踪 `beta` / `alpha` / `rc` 等预发布版本。
- **来源锁定**：`PluginSubscriptionStore` 在 `keyValueStore("plugin_subscriptions")` 中持久化每个已装插件的 `PluginUpdateSource`（`Market` 或 `RepoSubscription`），避免不同源之间静默抢占更新；取消订阅仅移除订阅记录和绑定关系，不删除已装插件及其本地数据。
- **信任模型不变**：候选阶段仅检查版本、`sha256` 与能力兼容性；下载 ZIP 后仍须完整走 `dzhz.plugin.sig` 验签与 TOFU 公钥指纹核对。

#### `dzhz.plugin-release.json` 格式与兜底规则

Release 附件优先识别 `dzhz.plugin-release.json`（同时兼容 `plugin-release.json` 与 `dzhz-release.json`）：

```json
{
  "schema": 1,
  "id": "top.dzhz.plugin.pomodoro",
  "name": "Pomodoro",
  "summary": "Focus timer",
  "version": "1.2.0",
  "versionCode": 120,
  "channel": "stable",
  "type": "dex",
  "author": "Alice",
  "authorUrl": "https://github.com/alice",
  "projectUrl": "https://github.com/alice/pomodoro",
  "notes": "Bug fixes and JS support",
  "notesUrl": "https://github.com/alice/pomodoro/releases/tag/v1.2.0",
  "minAppVersionCode": 110,
  "requiredCapabilities": ["core.ui"],
  "optionalCapabilities": ["cap.reminder"],
  "tags": ["study"],
  "iconName": "",
  "download": "https://github.com/alice/pomodoro/releases/download/v1.2.0/pomodoro-dex.zip",
  "mirrors": [],
  "sha256": "…dex 产物 sha256…",
  "size": 792344,
  "artifacts": [ ... ]
}
```

若 Release 未附带清单文件，订阅发现会回退至扫描 `.zip` 附件、`SHA256SUMS`（或 `SHA256SUMS.txt` / `<zip>.sha256`）校验和文件，并尝试从 Release 正文 `<!-- versionCode: 120 -->` 提取版本号（缺失时由 SemVer 合成单调序号）。

#### 生成脚本 `tools/plugin_release_manifest.py`

```bash
python3 tools/plugin_release_manifest.py \
  --artifact dex=dist/pomodoro-dex.zip \
  --artifact all=js-v1=dist/pomodoro-js.zip \
  --base-url https://github.com/alice/pomodoro/releases/download/v1.2.0/ \
  --channel stable \
  --notes-file RELEASE_NOTES.md \
  --notes-url https://github.com/alice/pomodoro/releases/tag/v1.2.0 \
  --out dist/dzhz.plugin-release.json \
  --sha256sums dist/SHA256SUMS
```

参数说明：
- `--artifact`（可重复）：`<runtime>=<zip_path>`（`dex` 默认 `android`，其余默认 `all`）或 `<platform>=<runtime>=<zip_path>`；`js` 会自动规范化为 `js-v1`。脚本会校验所有产物的 `id`、`version`、`versionCode`、`pubkey` 一致，且必须包含根部 `dzhz.plugin.json` 与非空 `dzhz.plugin.sig`。
- `--base-url`：必须为 `https://`，用于拼接各产物的 `download` 地址。
- `--channel`：`stable`（默认）或 `beta`。
- `--notes` / `--notes-file` / `--notes-url`：更新说明与原文 HTTPS 链接。
- `--out`：输出路径，默认 `dzhz.plugin-release.json`。
- `--sha256sums`：可选，同步输出 `SHA256SUMS` 文件。

---

### 5. 三端验证说明

| 验证层级 | 载体 / 工作流 | 覆盖范围 |
|---|---|---|
| **Robolectric SDK 35 Compose 模拟测试** | `:app` 单元测试（`app/src/test/java/com/xjtu/toolbox/plugin/`）与 `:shared:data` / `:shared:network` / `:core` JVM 测试 | 校验包结构、验签与 TOFU、88 项能力授权与降级策略、`UiNodeWireCodec` 31 节点编解码、`PluginJsRuntime` 超时/内存/防乱序熔断、协议驱动的开源仓库/清单订阅与多产物选包，以及 Robolectric SDK 35 下的 Compose UI 渲染与授权交互 |
| **Android x86_64 KVM 模拟器** | `plugin-emulator-verify.yml` | `PluginEmulatorInstrumentedTest` 的三项测试验证中文交互、插件页三栏及截图、Android 市场对兼容和不兼容 DEX 的选包结果。另用独立的共享宿主测试 88 项规范能力的计数和其中 4 项调用。模拟器测试未加载第三方 DEX。 |
| **macOS iOS 真模拟器** | `.github/workflows/ios.yml`（Apple Silicon `macos-latest`） | 编译 `:ios:compileKotlinIosArm64` 与 `:ios:compileKotlinIosSimulatorArm64`，通过 XcodeGen + `xcodebuild` 生成 `dzhz-ios-simulator.zip`（arm64 模拟器包）与临时签名 `dzhz-ios.ipa` / `dzhz-ios-no-widget.ipa`，核对 `compose-resources`、`Info.plist` 与扩展签名，并在 iOS 模拟器中验证插件管理与跨端渲染链路 |
