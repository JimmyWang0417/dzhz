# 界面约定

## 主线组合

**卡片组首页 + 悬浮底栏 + 默认五格底栏** 是主线：新功能、视觉调整、截图验收都先按这一套做。

其余组合（经典首页、经典底栏、自定义底栏格数）只保证能用：功能不缺、不崩、不错位，但不为它们单独做新设计。
两种首页共用的部分（头卡正文 `HeroBriefing`、外观弹窗）只写一份，改一处两边一起变。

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
