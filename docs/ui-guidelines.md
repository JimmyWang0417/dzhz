# 界面约定

审查一页界面时看什么、怎么查，见 [`skills/dzhz-ui-review`](../skills/dzhz-ui-review/SKILL.md)。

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
- 待办的截止时间：学校给了就显示学校的，没给就不写；「没设截止时间」只对用户自己建的说，也只有它能改截止。
- 被挤下去的待办、考试进大卡下面那一行和展开列表；教室不进，它在空闲教室页里有自己的卡。

新功能要上首页时，先分清是哪一种：

| 是什么 | 放哪儿 |
|---|---|
| 要用户去办、办完能划掉 | 待办（`InboxStore`），大卡和小行会自己读到 |
| 此刻的状态，到点就作废，没有「办完」 | 不进待办。有确切时间的在 `HomeHeadlines.of` 里加一种，和别的一起比时间 |
| 顺带一提的建议 | `hint`，只进小行 |

新加一种要补 `HomeHeadlineTest`：比别的早、比别的晚、同时、过期、没有时间。读账号数据的，演示账号不能读到真账号的。

## 视觉刻度

控件来自独立的组件库 [compose-dzhz-ui](https://github.com/xjtu-dzhz/compose-dzhz-ui)，用法和参数以[官网](https://xjtu-dzhz.github.io/compose-dzhz-ui/)和源码为准，本文只写盒子里怎么选。刻度在 `io.github.dzhz.ui.theme`，页面里不写死数字。

### 圆角（五档）

| 名字 | 值 | 用在 |
|---|---|---|
| `Corners.Block` | 12dp | 卡片里再套的一块、小图、行的按压底 |
| `Corners.Menu` | 18dp | 菜单、输入框、可以点选的一格 |
| `Corners.Card` | 26dp | 卡片 |
| `Corners.Dialog` | 36dp | 对话框 |
| `Corners.Sheet` | 38dp | 底部面板的上沿 |

形状用 `ContinuousRoundedShape`，两头全圆的用 `ContinuousCapsule`。套在里面的圆角用 `Corners.inside(外圆角, 间距)`，里外两条弧才平行。首页卡片组的圆角由用户在设置里调，不在此列。

### 字号（六档）

| 名字 | 值 | 用在 |
|---|---|---|
| `TextSizes.Note` | 12sp | 次要说明、时间、计数 |
| `TextSizes.Small` | 14sp | 正文里的小字、按钮边上的字 |
| `TextSizes.Body` | 16sp | 正文、列表主文字、按钮 |
| `TextSizes.Title` | 20sp | 区块标题 |
| `TextSizes.Large` | 28sp | 页面大标题 |
| `TextSizes.Display` | 40sp | 一屏里最大的那个数字 |

写文字样式优先用 `DzhzTheme.type.note`、`small`、`body` 等，与上表一一对应。

已知例外：课表格子里的紧凑标签（`CompactTypography`，10sp）。格子宽度按 10sp 排过，改大要在真机上对过不截断再动。

### 颜色

- 文字、底色、主题色取 `DzhzTheme.colors`：正文 `ink`、次要文字 `muted`、主题色 `accent`、删除和出错 `danger`。
- 卡片底色用 `AppCardColor`，卡片里再套的一块用 `AppInsetColor`。
- **状态**（成功、提醒、危险、信息）一律用 `SemanticColors.current`，不手写色值：深色模式下才配得上对比度。
- **功能入口的分组色** 用 `serviceColor(key)`。
- **主题色** 只给关键数字、选中状态和能点的字。并排的数字用 `StatTiles`，最要紧的一两个传 `emphasized = true`。
- **装饰性调色板**（头像底色、书封渐变、奖牌、小游戏皮肤、海报）可以手写色值，但要集中定义在一个列表里，不散在各处。

## 页面与控件

先在库里找现成的控件，不自己拼一个相近的。不引入 MIUIX、Material 的控件；图标可以用 `androidx.compose.material.icons`，`SoftIcons` 里有的优先用它。

控件本身的毛病在组件库里修，合入后更新子模块，不在页面里盖一层、改尺寸或写特判绕过去。盒子传错数据、排法不对的，改盒子。

写新页面先照样板页：

| 样板页 | 看什么 |
|---|---|
| `feature/attendance/.../AttendanceScreen.kt` | 列表、下拉刷新、顶栏下的分段条、对话框 |
| `feature/settings/.../SettingsScreen.kt` | 设置行、底部面板 |
| `feature/campus/.../card/CampusCardScreen.kt` | 顶栏菜单（`actions`）、多列表页 |

- 页面一律用 `PageScaffold`，返回键、顶栏、玻璃采样和正文留白都由它管。大标题要随滚动折叠就传 `scrollBehavior`，不传则钉住。贴在底部的常驻操作区放进 `bottomBar`，正文不用自己避让。打开下一页时只有正文往后退，顶栏和 `bottomBar` 留在原处，也由它管；用 `AppPageScaffold` 自己接 `glassSource` 的，传 `recedeBody = false` 并用 `RecedingBody` 包住正文。
- 固定在顶栏下方的搜索框、分类条、切换条放进 `bottomContent`，和顶栏是一整块；留在正文里，滚动时会被顶栏的模糊盖住。整块正文都排在顶栏下面、到不了顶栏后面的（分栏页里只有某一栏有固定搜索框），用 `BelowTopBar` 包住，顶栏不起雾。
- 边输入边出结果、搜索框不随列表滚动的，在列表前面写一句 `SearchFromTop`：换了搜索词从顶部开始，同一个词的结果晚到时，没滑动过的留在顶部，滑动过的不动。
- 列表用 `PageList`；自己放 `LazyColumn`、`LazyVerticalGrid` 的，在旁边调一次 `ReportScrollPosition`，顶栏才知道滚到哪了，`ScrollReportGuardTest` 会查。
- 设置行放在 `SettingsCard` 里，用 `SwitchPreference`、`ArrowPreference`、`AppDropdownPreference`；一般的列表行用 `ListRow`。
- 选色用 `ColorField`，色值可以直接填，页面不要另写色值输入框。颜色只存 `#RRGGBB`，不提供透明度。

### 弹层

| 场景 | 用什么 |
|---|---|
| 回答是或否、填一两项 | `RoundDialog`，按钮用 `DialogButtons` |
| 看内容、挑选项、填表单 | `RoundSheet` |
| 从某张卡片、某一行长出来的面板 | `ElementSheet` |
| 整屏盖住当前页 | `OverlayLayer` |

- 弹层一直留在组合里，用 `show` 控制开关。写成 `if (open) RoundSheet(show = true, …)`，关闭时整个被移走，看不到收起的过程。关闭后要清数据的放进 `onClosed`。`ElementSheet` 的这两个参数叫 `visible`、`onDismissed`。
- `RoundDialog`、`RoundSheet` 的说明文字传给 `summary`，不写在内容区里。
- 要搜索、要滚动的列表用 `RoundSheet`，不放进居中的 `RoundDialog`。
- `RoundSheet` 底部有固定按钮，或一打开就要打字的，传 `halfFirst = false`，否则按钮在屏幕外面。
- 面板自己会避开键盘和导航条，里面不再加 `navigationBarsPadding`、`imePadding`。
- 不直接用系统的 `Dialog`、`Popup`。扫码、播放器这类要单独窗口的除外。

### 按钮

| 场景 | 用什么 |
|---|---|
| 整页唯一的主操作 | `PillButton(primary = true)` |
| 和主按钮并排的次要按钮 | `PillButton()`，默认浅灰底 |
| 次一级的主操作 | `PillButton(tonal = true)` |
| 重试、上一页、下一页这类要动手的小操作 | `PillButton(small = true)` |
| 跟在标题或一句话旁边的次要动作（全部、撤回） | `TextLink`，只有文字、不画底 |
| 弹窗的确认和取消 | `DialogButtons` |
| 删除、清除、放弃编辑这类做了回不去的 | `DialogButtons(danger = true)` 或 `PillButton(danger = true)`；后果重的用 `PillButton(danger = true, holdToConfirm = true)`，文字写明「按住删除」，`DialogButtons` 没有这个参数 |

- 列表里一项一个操作的（坐这班车、我坐这儿）：马上能用的那一项直接露出按钮，其余的点开才有，放在展开内容的最上面。选好以后原处只留标记，修改和取消集中在列表最前面的那张卡里。
- 按钮在等结果时传 `phase = ButtonPhase.Busy`，进行中的字写在 `busyText`，不改按钮文字再禁用。一排有几个按钮时，只有点的那一个显示进行中，其余只禁用。
- `TextLink` 自己占一块地方时传 `contentPadding = TextLinkDefaults.TouchPadding`，点按范围才够大；紧挨标题的用默认值。
- 有底色的提示条里，`TextLink` 的 `color` 跟着提示条的文字色走，不用主色。

### 标签

`Tag` 只标状态、数量和分类，不能点；能点的用 `AppFilterChip`。

- 数量和一般的分类不给颜色，是灰底小胶囊。
- 状态（进行中、已完成）给颜色，默认画成一颗圆点加灰字。
- 身份，或一列里要靠颜色区分的几个类别，用 `TagStyle.Tint`。同一行里身份和分类都有时（社区帖子），身份用淡底，分类用圆点加灰字，两种意思不画成一样。
- `TagStyle.Solid` 留给一屏里最要紧的那一个。

### 选择与批量操作

- 从几项里选，扫一眼就能定的，用 `AppOptionGroup` 加 `AppCheckRow` 合成一张卡，只能选一项时传 `multiple = false`，并给 `AppOptionGroup` 加 `Modifier.selectableGroup()`。每项都要读一段话、或者能自己填的（投票、检测方式），才用 `ChoiceList`、`ChoiceTile` 一项一张。单独一句要勾选的用带 `label` 的 `AppCheckbox`。
- 开关一律用 `SwitchPreference`（设置行）或 `Switch`，两者都可以按住拖。要等结果回来才算生效的传 `loading = true`，期间不能再点。
- 滚轮（时间、节次）用 `AppWheelPicker`，不自己拿列表拼。
- 列表进入多选后，页面用 `AppSelectionBarHost` 包住：操作条由它画在底部，写法见函数说明。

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
| 余额、成绩、证件号 | `PrivateContent`，一页很多个时外面包 `PrivacyGroup` | 余额和成绩用 `PrivateThings.Amounts`，手机号和证件号用 `PrivateThings.Identity`，设置里各有一个开关，默认都关；`color` 传中性色，别把分数档位的颜色漏出来。余额和成绩的开关只经 `PrivateThings.hidesAmounts` 改，桌面小组件才会刷新；小组件里的金额用 `BalanceCard.money` / `meal` 并传 `hidden` |

## 没有内容时

一块地方没有内容可看，只有四种原因，对应组件库 `io.github.dzhz.ui.feedback` 里的四个组件。页面不自己拼图标和文字，主题的图、颜色、字号都在这几个组件里接。

| 情况 | 用什么 | 说明 |
| --- | --- | --- |
| 在加载 | `LoadingState`；列表首次加载用 `SkeletonList`，过 1.5 秒自动换成加载动画，`slowMessage` 写在做什么 | 按钮里、列表底部的小圈用 `LoadingArc`，写明 `size` |
| 打开过的页 | `savedPages(source)` 先读上次的、再取新的，副标题用 `savedSubtitle` | 正在更新时副标题不变，没更新成才写是什么时候的数据；只存旧了也不误事的；座位、余量、付款码不存，能操作的按钮等取到新的再给；演示数据源实现 `DemoData` |
| 是空的 | `EmptyState` | 是筛选把结果筛没了，就在 `action` 里给「查看全部」 |
| 出错了 | `ErrorState` | `title` 说哪一步失败，`message` 说原因；第二个操作放 `secondaryAction`，用 `TextLink` |
| 还没开放 | `ClosedState` | 不用红色、不催重试。学校回的话像「未开放」「未到预约时间」时，`ErrorState` 会自动换成它（见 `isClosedNotice`） |

- 整页没有内容时放在页面正中：外面包 `FullPageState`，列表里的一项用 `fillParentMaxSize()`；上面还有筛选、占不满一屏的给 `heightIn(min = 320.dp)`。
- 弹层、卡片里传 `compact = true`。单独一行的「暂无××」（卡片里某个字段没有值）照常写一行小字。
- 排版特别、放不进 `LoadingState` 的（如扫码登录）用 `ThemedLoader`，只要那段动画。
- 要相机、蓝牙、日历这类系统权限的，用 `rememberPermissionGate`，各端只实现 `SystemPermission`。被拒绝后按钮的字和动作取 `resolveText`、`resolve`：系统还肯弹窗就再问一次，不肯了就去系统设置。
- 短提示一律 `showBriefMessage`，没办成的用 `showFailure`，从顶上出来；能反悔的先把事情做完，再用 `showUndo`，在底部带「撤销」。各端由外壳统一画，页面不自己挂宿主，也不直接弹系统 Toast。
- `PageStateGuardTest` 会拦住自己再写一套的；确有理由的例外加进它的名单，写清原因。

主题的四张图是 `AppSkin` 的 `loader`、`empty`、`error`、`closed`，都可以不画：`error` 没有就用红色感叹号，`closed` 没有就用 `empty` 那张。

## 触屏与键鼠

手感分两档，由主题按平台放进 `LocalInputProfile`：安卓 `Touch`，桌面和 Web `Pointer`。差别都在组件库的组件里，页面不判断平台。指针档只是多出键鼠操作，触屏手势照样能用。

| 手势 | 键鼠操作 | 页面用什么 |
| --- | --- | --- |
| 下拉刷新 | F5、Ctrl+R、顶栏刷新按钮 | `DropRefresh`，外面是 `PageScaffold` |
| 左右滑切栏 | ← / → | `AppTabPager`；自己放翻页器的调 `HorizontalArrowKeys` |
| 侧滑行 | 悬停出现的按钮、右键 | `SwipeActionRow`，行内用 `appCombinedClickable` |
| 双指缩放 | Ctrl+滚轮，拖动平移 | `ZoomableBox`；自己写缩放的加 `Modifier.onWheelZoom` |
| 长按菜单 | 右键 | `Modifier.appCombinedClickable`；自己写手势的加 `Modifier.onSecondaryClick` |
| 长按拖动排序 | 按住直接拖 | `detectReorderDragGestures` |
| 下滑关闭浮层 | Esc、点浮层外 | `RoundSheet`、`ElementSheet` 等现有浮层 |

- 不直接用 `combinedClickable`，换成 `appCombinedClickable`；要单独给按压反馈时用 `appSinkFeedback()`。指针档靠底色变化做反馈，圆角元素要先 `clip`。
- 快捷键由组件库登记，页面不自己加：按键从焦点处往上冒泡，文本框先用，不会被抢走。
- 转场时长写触屏的值，再过一遍 `LocalInputProfile.current.motionMs(...)`，指针档取一半。
- 桌面字体由主题带上（`AppFontFamily`，只用系统自带的）；自己写 `TextStyle(...)` 时传 `fontFamily = AppFontFamily`。

## 玻璃件

顶栏、底栏、分段条、分类胶囊、菜单、浮层这些玻璃件，安卓、桌面、网页用同一份实现（组件库的 `io.github.dzhz.ui.glass`），由它的浮层渲染器画。
设备跑不动着色器时（安卓 14 及以下、桌面软件渲染、浏览器没有硬件加速，见 `glassBarSupported`）自动退成简化版，页面不用判断。

桌面、网页的入口要在主题里面包一层 `GlassWindow`：菜单、抽屉画在它的覆盖层里，菜单的毛玻璃也从它取背景。玻璃件的投影画在自身边界外 20–30dp，背景从页面采样层取，下面两条都由此而来。

### 外层不做整体效果

**玻璃件的祖先上，比它投影范围小的容器不做透明度、缩放、模糊、裁切。** 外层做了只有两种结局：

- 整层离屏（透明度 < 1 的默认合成、`RenderEffect`、混合模式、`clip`）：离屏图只有容器那么大，投影被裁成矩形；
- 改用 `ModulateAlpha` 逐层乘透明度：不裁了，但投影和贴片分别变淡再叠，贴片边界露出矩形断层（#983）。

常见的踩法：`AnimatedContent` / `AnimatedVisibility` / `Crossfade` 的默认淡入淡出、`Modifier.alpha`、`graphicsLayer { alpha }`。

要整体淡入淡出或缩放，用 `ProvideGlassHostTransform(scale, alpha) { … }` 交给玻璃件，渲染器把它乘进每个主体，在着色器里按同一份透明度画投影、材质和内容；嵌套的几层相乘。`AnimatedContent` 切换玻璃件时，容器用 `EnterTransition.None` + `ExitTransition.None`，透明度和缩放用 `transition.animateFloat` 算出来交给宿主变换，退场那组会留到这些子动画走完才移除。

整页大小的离屏不受限制：导航转场让底下整页变淡时投影本来就在屏幕内，裁不到。

自己画投影的普通控件同理：透明度、缩放和投影放在同一个 `graphicsLayer` 里（`shadowElevation` + `alpha`），阴影由父层画在这层外面、跟着一起淡；拆成「外层设透明度 + 里层出投影」两层就会被裁。

`GlassHostGuardTest`（在 `guard/`）扫全仓源码，近似地拦这一条：同一个函数里套在玻璃件外面的淡入淡出、缩放、`graphicsLayer` 效果、模糊、裁切看得到；玻璃件自己的 `modifier` 实参也查。看不到的：跨函数传进来的内容、先存进局部变量再用的修饰（`val fade = Modifier.alpha(a)` 后 `Box(fade)`）、别处定义的具名转场（`Glass…Swap` 之外）。检查没报不等于没套，写的时候照规矩来。

### 采样补底色

页面底色常画在采样层外面、正文自己又不透底时，玻璃件采到透明像素：圆钮发灰、模糊散不开、材质补丁把采样区刷黑（#878、#980）。补法统一是采样源的 `setBase(color)`：只进采样、不上屏。页面采样层（`GlassPageBackdrop`）和底栏采样源（`GlassBarBackdrop`）各写各的底色：两者默认是两层（`rememberGlassPageBackdrop()`、`rememberGlassBarBackdrop()`），要分别调 `setBase`；只有底栏 `asPageBackdrop()` 给出的页面视图和底栏共用一层。
