# 界面约定

[首页大卡](#首页大卡放什么) · [视觉刻度](#视觉刻度) · [MIUIX 组件](#页面与-miuix-组件) · [动效](#动效) · [空状态](#没有内容时) · [触屏与键鼠](#触屏与键鼠) · [COUI 玻璃件](#coui-玻璃件)

页面注册与导航见[手机外壳](mobile-shell.md)，卡片展开见[转场说明](one-take-sharedview-kit.md)，制作主题见[主题技能](skills/dzhz-theme/SKILL.md)。更多内容见[开发文档目录](README.md)。

## 主线组合

**卡片组首页 + 悬浮底栏 + 默认五格底栏** 是主线：新功能、视觉调整、截图验收都先按这一套做。

其余组合（经典首页、经典底栏、自定义底栏格数）只保证能用：功能不缺、不崩、不错位，但不为它们单独做新设计。
两种首页共用的部分（头部 `HomeHead.kt`：头图、问好、大卡和小行；外观弹窗）只写一份，改一处两边一起变。

## 首页大卡放什么

大卡（`HomeHead.kt`）只讲「接下来最先到的一件事」。取舍都在 `HomeHeadlines.of`（`feature/home/.../HomeHeadline.kt`），各端共用，页面和宿主里不另外判断。

| 能上大卡的 | 时间取 |
|---|---|
| 课、自建日程 | 开始时间 |
| 待办 | 截止时间 |
| 考试 | 开考时间，只有日期的不上 |
| 自习的教室（「我坐这儿」） | 这间下一节有课的上课时间 |

- 谁早显示谁；同一时刻先显示自己的课。登录、同步课表这类提示不让位。
- 没有确切时间的不上大卡：没截止的待办、后面都没课或没拿到课表的教室。不用「不知道」占位。
- 被挤下去的待办、考试进大卡下面那一行和展开列表；教室不进，它在空闲教室页里有自己的卡。

新功能要上首页时，先分清是哪一种：

| 是什么 | 放哪儿 |
|---|---|
| 要用户去办、办完能划掉 | 待办（`InboxStore`），大卡和小行会自己读到 |
| 此刻的状态，到点就作废，没有「办完」 | 不进待办。有确切时间的在 `HomeHeadlines.of` 里加一种，和别的一起比时间 |
| 顺带一提的建议 | `hint`，只进小行 |

新加一种要补 `HomeHeadlineTest`：比别的早、比别的晚、同时、过期、没有时间。读账号数据的，演示账号不能读到真账号的。

## 视觉刻度

代码里的命名刻度在 `shared/designsystem/.../ui/theme/AppScale.kt`。

### 圆角（五档）

| 名字 | 值 | 用在 |
|---|---|---|
| `AppCorner.Tag` | 4dp | 标签、徽标、小色块 |
| `AppCorner.Chip` | 8dp | 小按钮、输入框、列表里的小图 |
| `AppCorner.Inset` | 12dp | 卡片里再套的一块 |
| `AppCorner.Card` | 16dp | 普通卡片 |
| `AppCorner.Sheet` | 24dp | 底部弹窗、头卡、大面板 |

首页卡片组的圆角由用户在设置里调，不在此列。

### 字号（六档，最小 11sp）

| 名字 | 值 | 用在 |
|---|---|---|
| `AppFontSize.Caption` | 11sp | 角标、图注（最小字号） |
| `AppFontSize.Footnote` | 12sp | 次要说明、时间、计数 |
| `AppFontSize.Body` | 14sp | 正文、列表主文字 |
| `AppFontSize.Subtitle` | 16sp | 卡片标题、强调的一行 |
| `AppFontSize.Title` | 20sp | 区块标题、头卡主角 |
| `AppFontSize.Display` | 34sp | 大数字（时间、余额、GPA） |

能用 miuix 的 `MiuixTheme.textStyles.*` 时优先用它；手写字号只在这六档里选。

已知例外：课表格子里的紧凑标签（`CompactTypography`，10sp）。格子宽度按 10sp 排过，改成 11sp 要在真机上对过不截断再动。

### 颜色

- **状态**（成功、提醒、危险、信息）一律用 `SemanticColors.current`，不手写色值：深色模式下才配得上对比度。
- **功能入口的分组色** 用 `serviceColor(key)`。
- **装饰性调色板**（头像底色、书封渐变、奖牌、小游戏皮肤、海报）可以手写色值，但要集中定义在一个列表里，不散在各处。

### 迁移

按页面逐步迁：改到哪一页，顺手把那一页的手写圆角、字号换成命名刻度。先迁业务页里表示状态的硬编码颜色（已迁：空闲教室「其它使用」、小岱的考勤 / 成绩 / 空闲教室卡、账号页「演示」标签）。

## 页面与 MIUIX 组件

组件库是 MIUIX，版本见 `gradle/libs.versions.toml` 的 `miuix`，API 以 [原仓库](https://github.com/compose-miuix-ui/miuix) 为准。写新页面先照下面的样板页，再查库。

| 样板页 | 看什么 |
|---|---|
| `feature/attendance/.../AttendanceScreen.kt` | 列表、下拉刷新、顶栏下的分段胶囊、对话框 |
| `feature/settings/.../SettingsScreen.kt` | 设置行、底部浮层 |
| `feature/campus/.../card/CampusCardScreen.kt` | 顶栏菜单（`actions`）、多列表页 |

- 页面一律用 `PageScaffold`（`shared/designsystem/.../ui/glass/PageScaffold.kt`），不直接用 MIUIX 的 `Scaffold`、`TopAppBar`。大标题要随滚动折叠就传 `scrollBehavior`，不传则钉住。
- 浮层（`OverlayDialog`、`OverlayBottomSheet`、`OverlayDropdownPreference` 等）写在 `PageScaffold` 的内容作用域里，写在外面可能弹不出来；只想限制在当前页面范围内时传 `renderInRootScaffold = false`。
- 短确认用 `OverlayDialog`；操作单、改名、编辑表单用 `OverlayBottomSheet`。
- 设置行用 `SwitchPreference`、`ArrowPreference`、`OverlayDropdownPreference`。主滚动容器加 `overScrollVertical()`，用 `ui/components` 里那个，到边会轻震；MIUIX 的同名函数不震，`OverscrollGuardTest` 会拦。MIUIX 有对应组件时不用 Material 组件。
- 卡片底色用 `AppCardColor`，卡内嵌块用 `AppInsetColor`，其余取 `MiuixTheme.colorScheme`；状态色、分组色见上文「颜色」。
- 选色用 `AppColorPicker`。MIUIX 的 `ColorPalette`、`ColorPicker` 内置透明度滑条且无法关闭，而颜色只存 `#RRGGBB`，拖出半透明色后色块与 Hex 对不上（#311）。

### 按钮

| 场景 | 用什么 |
|---|---|
| 整页唯一的主操作 | `Button` + `buttonColorsPrimary()` |
| 和主按钮并排、同样要占一块的次要按钮 | `TextButton` + `appTonalTextButtonColors()` |
| 标题行、列表底、卡片里的次要动作（全部、重试、显示更多、翻页） | `TextLink`，只有文字、不画底 |
| 弹窗的确认键 | `TextButton` + `textButtonColorsPrimary()`；旁边的「取消」用默认灰 |
| 删除、清除、放弃编辑这类做了回不去的确认键 | `TextButton` + `appDangerTextButtonColors()` |

- 不单独放默认的灰 `TextButton`：没给颜色、又没撑满宽度时，它是一块孤零零的灰胶囊。`PlainTextButtonGuardTest`（`app` 的单测）会拦；整行灰按钮和弹窗配色看场景，检查不管，写的时候照上表。
- `TextLink` 自己占一块地方时传 `contentPadding = TextLinkDefaults.TouchPadding`，点按范围才不比 `TextButton` 小；超过四个字的再加 `fillMaxWidth()`。紧挨标题的用默认值。
- 有底色的提示条里，`TextLink` 的 `color` 跟着提示条的文字色走，不用主色。

### 选择与批量操作

- 开关一律用 `SwitchPreference`（设置行）或 `SkinnedControls` 的 `Switch`，两者都是 COUI 开关、可以按住拖。要等结果回来才算生效的传 `loading = true`，期间不能再点。
- 滚轮（时间、节次）用 `AppWheelPicker`，不自己拿列表拼。
- 列表进入多选后，页面用 `AppSelectionBarHost` 包住：操作条由它画在底部，写法见函数说明。
- 浮在内容上的按钮出现、消失用 `Modifier.couiScaleVisibility`；`AppSelectionBarHost` 的操作条已经带了。

## 动效

都在公共层，各端同一份；系统关了动画时直接到位，跑不动着色器时退成淡入淡出，页面不用判断。

| 场景 | 用什么 | 注意 |
|---|---|---|
| 换主题、切深浅色 | `ThemeReveal.change(…) { … }` | 改主题的那几行都放进同一个 `change`，新画面画好才开始铺 |
| 一两句话出场 | `BlurRevealText` | 切页签回来不重演 |
| 边生成边显示的长文 | `MarkdownText(reveal = 正在生成)` | 只动新来的字；代码块、公式、表格不加 |
| 单行状态（「正在查课表…」） | `StreamingText` | 传目前的全部文字，不是新增部分；只有一行 |
| 震动 | `rememberHaptics()`、`LocalHapticFeedback` | 都受「触感反馈」开关和静音控制，不直接调系统的；长按自带一次，回调里不再震 |
| 长按出菜单 | `PreviewMenu` + `Modifier.previewMenuAnchor` | `previewMenuAnchor` 排在点击修饰符前面；长按已经用来多选、排序的页面不挂 |
| 余额、成绩、证件号 | `PrivateContent`，一页很多个时外面包 `PrivacyGroup` | 余额和成绩用 `PrivacyKind.AMOUNTS`，手机号和证件号用 `IDENTITY`，设置里各有一个开关，默认都关；`color` 传中性色，别把分数档位的颜色漏出来 |

## 没有内容时

一块地方没有内容可看，只有四种原因，对应 `shared/designsystem/.../ui/components/StateComponents.kt` 里的四个组件。页面不自己拼图标和文字，主题的图、颜色、字号都在这几个组件里接。

| 情况 | 用什么 | 说明 |
| --- | --- | --- |
| 在加载 | `LoadingState`；列表首次加载用 `SkeletonList`，过 1.5 秒自动换成加载动画，`slowMessage` 写在做什么 | 按钮里、列表底部的小圈仍用 `CircularProgressIndicator`，写明 `size` |
| 打开过的页 | `savedPages(source)` 先读上次的、再取新的，副标题用 `savedSubtitle` | 只存旧了也不误事的；座位、余量、付款码不存，能操作的按钮等取到新的再给；演示数据源实现 `DemoData` |
| 是空的 | `EmptyState` | 是筛选把结果筛没了，就在 `action` 里给「查看全部」 |
| 出错了 | `ErrorState` | `title` 说哪一步失败，`message` 说原因；第二个操作放 `secondaryAction`，用 `TextLink` |
| 还没开放 | `ClosedState` | 不用红色、不催重试。学校回的话像「未开放」「未到预约时间」时，`ErrorState` 会自动换成它（见 `isClosedNotice`） |

- 弹层、卡片里传 `compact = true`。单独一行的「暂无××」（卡片里某个字段没有值）照常写一行小字。
- 排版特别、放不进 `LoadingState` 的（如扫码登录）用 `ThemedLoader`，只要那段动画。
- 短提示一律 `showBriefMessage`，各端都画成底部的小胶囊，不直接弹系统 Toast。要带「撤销」这类按钮时才用 `AppSnackbarHost` 配 `showReplacing`。
- `PageStateGuardTest` 会拦住自己再写一套的；确有理由的例外加进它的名单，写清原因。

主题的四张图是 `AppSkin` 的 `loader`、`empty`、`error`、`closed`，都可以不画：`error` 没有就用红色感叹号，`closed` 没有就用 `empty` 那张。

## 触屏与键鼠

手感分两档，由主题按平台放进 `LocalInputProfile`：安卓 `Touch`，桌面和 Web `Pointer`。差别都在 `:shared:designsystem` 的组件里，页面不判断平台。指针档只是多出键鼠操作，触屏手势照样能用。

| 手势 | 键鼠操作 | 页面用什么 |
| --- | --- | --- |
| 下拉刷新 | F5、Ctrl+R、顶栏刷新按钮 | `AppPullToRefresh`，外面是 `PageScaffold` |
| 左右滑切栏 | ← / → | `AppTabPager`；自己放翻页器的调 `HorizontalArrowKeys` |
| 侧滑行 | 悬停出现的按钮、右键 | `SwipeActionRow`，行内用 `appCombinedClickable` |
| 双指缩放 | Ctrl+滚轮，拖动平移 | `ZoomableBox`；自己写缩放的加 `Modifier.onWheelZoom` |
| 长按菜单 | 右键 | `Modifier.appCombinedClickable`；自己写手势的加 `Modifier.onSecondaryClick` |
| 长按拖动排序 | 按住直接拖 | `detectReorderDragGestures` |
| 下滑关闭浮层 | Esc、点浮层外 | `MorphSheet` 等现有浮层 |

- 不直接用 `combinedClickable`、`PressFeedbackType.Sink`、`SinkFeedback()`，换成 `appCombinedClickable`、`appPressFeedbackType()`（配 `showIndication = cardShowsIndication()`）、`appSinkFeedback()`。指针档靠底色变化做反馈，圆角元素要先 `clip`。
- 快捷键由组件层用 `AppShortcut` 登记，页面不自己加：按键从焦点处往上冒泡，文本框先用，不会被抢走。
- 转场时长写触屏的值，再过一遍 `LocalInputProfile.current.motionMs(...)`，指针档取一半。
- 桌面字体由主题带上（`AppFontFamily`，只用系统自带的）；自己写 `TextStyle(...)` 时传 `fontFamily = AppFontFamily`。

## COUI 玻璃件

顶栏、底栏、分段条、分类胶囊、菜单、浮层这些玻璃件，安卓、桌面、网页用同一份 COUI 实现（`shared/designsystem` 的 `commonMain/.../ui/glass/coui/`），由 COUI 浮层渲染器画。
设备跑不动着色器时（安卓 14 及以下、桌面软件渲染、浏览器没有硬件加速，见 `couiEffectsSupported`）自动退成简化版，页面不用判断。

桌面、网页的入口要在主题里面包一层 `GlassWindow`：菜单、抽屉画在它的覆盖层里，菜单的毛玻璃也从它取背景。它们的投影画在自身边界外 20–30dp，内部是几层分开合成的（投影、按外扩矩形裁出的 `Src` 材质贴片、焦散），背景从页面采样层取。

### 外层不做整体效果

**玻璃件的祖先上，比它投影范围小的容器不做透明度、缩放、模糊、裁切。** 外层做了只有两种结局：

- 整层离屏（透明度 < 1 的默认合成、`RenderEffect`、混合模式、`clip`）：离屏图只有容器那么大，投影被裁成矩形；
- 改用 `ModulateAlpha` 逐层乘透明度：不裁了，但投影和贴片分别变淡再叠，贴片边界露出矩形断层（#983）。

常见的踩法：`AnimatedContent` / `AnimatedVisibility` / `Crossfade` 的默认淡入淡出、`Modifier.alpha`、`graphicsLayer { alpha }`。

要整体淡入淡出或缩放，用 `ProvideGlassHostTransform(scale, alpha) { … }` 交给玻璃件，渲染器把它乘进每个主体，在着色器里按同一份透明度画投影、材质和内容；嵌套的几层相乘。`AnimatedContent` 切换玻璃件时，容器用 `EnterTransition.None` + `ExitTransition.None`，透明度和缩放用 `transition.animateFloat` 算出来交给宿主变换，退场那组会留到这些子动画走完才移除（例子：`HomeTopBar` 的 `GlassBarSwap`）。

整页大小的离屏不受限制：导航转场让底下整页变淡时投影本来就在屏幕内，裁不到。

没有渲染器的兜底件（`…Fallback`）没有画在边界外的投影，用 `Modifier.glassHostLayer(...)` 读同一份宿主变换、整体套图层即可。

自己画投影的普通控件同理：透明度、缩放和投影放在同一个 `graphicsLayer` 里（`shadowElevation` + `alpha`），阴影由父层画在这层外面、跟着一起淡；拆成「外层设透明度 + 里层出投影」两层就会被裁。

`GlassHostGuardTest`（`shared/designsystem` 的 jvmTest）扫全仓源码，近似地拦这一条：同一个函数里套在玻璃件外面的淡入淡出、缩放、`graphicsLayer` 效果、模糊、裁切看得到；玻璃件自己的 `modifier` 实参也查。看不到的：跨函数传进来的内容、先存进局部变量再用的修饰（`val fade = Modifier.alpha(a)` 后 `Box(fade)`）、别处定义的具名转场（`Glass…Swap` 之外）。检查没报不等于没套，写的时候照规矩来。

### 采样补底色

页面底色常画在采样层外面、正文自己又不透底时，玻璃件采到透明像素：圆钮发灰、模糊散不开、材质补丁把采样区刷黑（#878、#980）。补法统一是采样源的 `setBase(color)`：只进采样、不上屏。页面采样层（`CouiPageBackdrop`）和底栏采样源（`CouiGlassBarBackdrop`）各自写自己那层采样的底色。页面和底栏默认是两个采样层（各自 `rememberCouiBackdrop()`），要分别调 `setBase`；只有底栏 `asPageBackdrop()` 给出的页面视图和底栏共用一层。
