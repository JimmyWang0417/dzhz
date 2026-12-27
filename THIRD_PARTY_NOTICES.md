# 第三方代码与素材声明

本文件记录 XJTUApp 中并入或参考的第三方代码、素材及其许可证。
按来源分节，每节写清「用了什么、改了什么、许可证是什么」。

## 校园天气

天气数据由 [Open-Meteo](https://open-meteo.com/) 提供，采用 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。
客户端直接查询兴庆校区附近单点，将天气代码转换为中文并格式化气温。

## 美术素材

### 应用图标中的「交小西」形象

- **版权**：图标形象版权归交小西制作组所有（[B 站主页](https://space.bilibili.com/3494379805215567)）。
- **授权**：已获得交小西制作组授权使用该形象。
- **出品关系**：本应用为开源项目，不由交小西制作组出品。
- **授权条件**：项目保持开源、免费、无广告、无内购；项目性质发生变更时授权不再适用，须与制作组重新协商。
- **许可边界**：该形象**不属于**本仓库 GPL-3.0 的授权范围。下游 fork 或再分发不得沿用该图标，需自行取得授权或替换图标。

代码类第三方内容集中在小游戏模块：

| 小游戏 | 第三方来源 | 许可证 |
| --- | --- | --- |
| 合成西交大 | moonfloof/suika-game、Matter.js | Unlicense、MIT |
| 象棋 | zfdang/chinese-chess-fish-android | MIT |
| 五子棋 | haslam/blackstone（仅参考思路，未并入代码） | MIT |
| 围棋 | 无 | — |
| GPA 2048 | 无 | — |

界面上的液态玻璃效果：

| 用在哪 | 第三方来源 | 许可证 |
| --- | --- | --- |
| 玻璃底栏及各处玻璃 | Kyant0/AndroidLiquidGlass（backdrop 库 + 示例 App） | Apache-2.0 |
| COUI 底栏材质、浮层材质与跟手形变，开关、滚轮、视频进度条、多选操作条、列表到边轻震 | ItosEO/COUI-Kit 0.0.1-alpha10、17.0.2（源码并入 `shared/designsystem` 的 `commonMain/.../ui/glass/coui/`，投影网格在 `androidMain` 的同名包） | MPL-2.0 |
| 切主题铺开、文字由糊变清、单行流式文字、长按预览、隐私遮罩 | feice11/mochi-compose（`c3a44e2`，改写进 `shared/designsystem` 的 `ui/effect/`、`ui/theme/ThemeReveal*.kt`、`ui/overlay/PreviewMenu.kt`） | Apache-2.0 |

社区（GitHub Discussions）：

| 用在哪 | 第三方来源 | 许可证 |
| --- | --- | --- |
| 社区页的讨论列表、详情、楼中楼、发帖、GitHub 设备码登录 | JoyinJoester/Etoile | GPL-3.0 |
| 社区页的 Markdown 渲染 | mikepenz/multiplatform-markdown-renderer（核心模块 + coil3 模块） | Apache-2.0 |
| 社区页的头像与帖子图片 | coil-kt/coil（coil-compose、coil-network-okhttp） | Apache-2.0 |

屁岱（AI 助手）：

| 用在哪 | 第三方来源 | 许可证 |
| --- | --- | --- |
| 屁岱回答的公式排版 | huarangmeng/latex 1.6.3（latex-renderer、latex-fonts-katex） | MIT |
| 公式字体 | KaTeX 0.16.11 字体（Khan Academy，经 latex-fonts-katex 打包） | MIT |

玻璃底栏和 C9 校徽素材的说明见文末。鸿蒙端独有原生与构建依赖的声明与许可全文见 [harmony/NOTICE/README.txt](harmony/NOTICE/README.txt) 与 [harmony/DEPENDENCIES.md](harmony/DEPENDENCIES.md)，构建时一并打入 HAP 的 `resources/rawfile/NOTICE/`。

---

### 小岱角色「Clawd」

- **版权**：Clawd 形象归 Anthropic 所有。本应用与 Anthropic 无关联，不由其出品或背书。
- **来源**：图形由本项目用代码自绘（`feature/agent/.../bot/cast/Clawd.kt`），没有取用现成素材文件；比例与动作习惯参考了 [clawd-on-desk](https://github.com/rullerzhou-afk/clawd-on-desk)。
- **范围**：该形象不属于本仓库 GPL-3.0 的授权范围，仅供本项目非商业使用。

### 小岱角色「大肥鱼」

- **素材**：`feature/agent-rive/res/raw/pidai_whale.riv`、`feature/agent-rive/res/drawable-nodpi/pidai_whale.webp`。
- **版权**：
  - 上善无形：角色原作，原创 OC「溟月」（[Pixiv](https://www.pixiv.net/users/62155430)）
  - ZipZipPipe：女仆鲸鱼娘二次设计（[Pixiv](https://www.pixiv.net/users/18604994)）
  - 氵六青：Live2D 模型的绑定、动作与表情（[Bilibili](https://space.bilibili.com/11272072)）
- **来源**：[A8Chann/dsh-pet-live2d](https://github.com/A8Chann/dsh-pet-live2d) 的 `ds-whale-girl` 贴图。
- **许可**：[CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh)。
- **改动**：从贴图切出零件，重新构图成趴着的半身，用 Rive 重新绑骨骼、做动作（`tools/pidai-rive/make_whale.py`）。没有使用原来的 Live2D 模型文件和 Cubism SDK。
- **范围**：改编后的素材同样按 CC BY-NC-SA 4.0 提供，不属于本仓库 GPL-3.0 的授权范围。用于商业用途的分发要移除这两个文件。

### 「小猫」主题的猫 —— MIT

小岱角色「橘猫」和小猫主题里所有的猫，长相改自 [viztopia/meltycat](https://github.com/viztopia/meltycat)。

- **用在**：`feature/agent-rive/res/raw/pidai_cat.riv`、`feature/agent-rive/res/drawable-nodpi/pidai_cat.webp`、`tools/pidai-rive/make_cat.py`、`shared/designsystem/.../ui/skin/CatArt.kt`。
- **取用**：橘色虎斑皮肤的配色，以及脸型、耳朵、眼睛和花纹的画法。
- **改动**：路径重新画过；身子和姿势、骨架、全部动作、灰猫和白猫的配色是本项目做的。没有并入 MeltyCat 的程序代码。

```
MIT License

Copyright (c) 2026 viztopia

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### Rive 运行时

绘制「大肥鱼」和「橘猫」用的运行时，四端各一个：

- **安卓**：[rive-app/rive-android](https://github.com/rive-app/rive-android)，MIT，Copyright (c) 2020-2024 Rive。
- **网页**：[rive-app/rive-wasm](https://github.com/rive-app/rive-wasm)（npm 包 `@rive-app/canvas-advanced`），MIT，Copyright (c) 2020-2021 Rive。
- **桌面**：[muazkadan/Rive-CMP](https://github.com/muazkadan/Rive-CMP)（`rive-cmp-jvm` 与 `rive-cmp-runtime-*`），[Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0)，作者 Muaz KADAN。其中打包的官方 C++ 运行时 [rive-app/rive-runtime](https://github.com/rive-app/rive-runtime) 为 MIT，Copyright (c) 2020 Rive。
- **鸿蒙**：[@ohos/rive](https://ohpm.openharmony.cn/#/cn/detail/@ohos%2Frive) 1.0.4（[openharmony-tpc/openharmony_tpc_samples](https://gitcode.com/openharmony-tpc/openharmony_tpc_samples/tree/master/ohos_rive) `ohos_rive`，基于 `rive-android` 移植），MIT，Copyright (c) 2020-2024 Rive。

## 合成西交大

本游戏（`app/src/main/assets/games/merge/`）在
[moonfloof/suika-game](https://github.com/moonfloof/suika-game) 的基础上改写而成，
玩法沿用自「合成大西瓜 / Suika Game」。

### moonfloof/suika-game —— Unlicense

`index.html`、`index.js` 的游戏逻辑与结构参考自该仓库（本项目对其做了较大改写：
11 级水果改为 9 级 C9 高校校徽、投放与失败判定逻辑重写、加入分数回传等），
其原始许可证为 **Unlicense**（公共领域）。GitHub 把该仓库的许可证标记成
NOASSERTION，是因为仓库根目录的 LICENSE 文件在标准 Unlicense 正文前加了一句
「本许可证适用于 index.js / index.html / assets 目录，Matter.js 单独使用 MIT
许可证」的说明，导致自动识别失败；LICENSE 文件本体就是标准 Unlicense 全文，
原文如下：

```
This license applies to index.js, index.html, and all files in the
assets folder. Matter.js, also included in this project, uses the MIT
license, with a license notice at the top of its file.

This is free and unencumbered software released into the public domain.

Anyone is free to copy, modify, publish, use, compile, sell, or
distribute this software, either in source code form or as a compiled
binary, for any purpose, commercial or non-commercial, and by any
means.

In jurisdictions that recognize copyright laws, the author or authors
of this software dedicate any and all copyright interest in the
software to the public domain. We make this dedication for the benefit
of the public at large and to the detriment of our heirs and
successors. We intend this dedication to be an overt act of
relinquishment in perpetuity of all present and future rights to this
software under copyright law.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
IN NO EVENT SHALL THE AUTHORS BE LIABLE FOR ANY CLAIM, DAMAGES OR
OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE,
ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR
OTHER DEALINGS IN THE SOFTWARE.

For more information, please refer to <https://unlicense.org>
```

### Matter.js —— MIT License

`app/src/main/assets/games/merge/matter.min.js` 是 Matter.js 物理引擎的压缩版
（v0.19.0），单独使用 **MIT License**：

```
The MIT License (MIT)

Copyright (c) Liam Brummitt and contributors.

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

项目主页：<https://brm.io/matter-js/>，仓库：<https://github.com/liabru/matter-js>。

---

## 象棋

象棋是本项目中唯一大段并入上游源码的小游戏——规则引擎直接取自上游，只做了包名与去 Android 依赖的改动。

### 来源

- 项目：zfdang/chinese-chess-fish-android
- 地址：https://github.com/zfdang/chinese-chess-fish-android
- 许可证：MIT

### 并入的文件

从上游 `app/src/main/java/com/zfdang/chess/gamelogic/` 取了 6 个规则引擎源文件，
放到 `feature/game/src/commonMain/kotlin/com/xjtu/toolbox/game/xiangqi/rules/`：

| 文件 | 作用 |
| --- | --- |
| `Board.java` | 棋盘状态、FEN 读写、Zobrist 入口 |
| `Move.java` | 一步走子、UCCI / 中文记谱 |
| `Piece.java` | 棋子 id 编码与红黑判定 |
| `Position.java` | 坐标 |
| `Rule.java` | 走法生成、将军 / 将死判定 |
| `Zobrist.java` | 局面哈希表 |

上游同目录下的 `Game.java`、`GameStatus.java`、`PvInfo.java` **没有并入**：
`Game.java` 依赖 `android.content.Context` 做文件存档，另两个是给 AI 引擎用的，
本项目只做同屏双人、不接 AI，都用不上。`Game.java` 的职责（走子、悔棋历史、终局判定）
由纯 Kotlin 的 `game/xiangqi/engine/XiangqiGame.kt` 重写，与上游代码无关。

### 所做的改动

1. **包名**：6 个文件的 `package` 从 `com.zfdang.chess.gamelogic` 改为
   `com.xjtu.toolbox.game.xiangqi.rules`。
2. **去掉 `android.util.Log` 依赖**（规则引擎因此可以在纯 JVM 单测里跑）：
   - `Board.java`：删除文件顶部 `import android.util.Log;`；
     删除 `restoreFromFEN()` 中三处 `Log.e` 调用 —— 分别在「FEN 段数不对」
     「走子方标记无法识别」「回合数不是数字」三个分支里，原来的 `return false`
     保留不动，只是不再打日志。改动处均有中文注释。
   - `Rule.java`：删除文件顶部 `import android.util.Log;`。该文件里 3 处 `Log`
     调用在上游就已经被注释掉了，删 import 不影响任何行为。
3. **`Rule.java` 末尾新增一组静态方法**，上游没有实现困毙规则，按中国象棋规则补：
   `isKingFaceToFace`、`isInCheck`、`isLegalMove`、`hasAnyLegalMove`、
   `isStalemate`、`isCheckmate`。其中 `isLegalMove` 顺带补上了上游漏掉的
   「挪开挡子导致将帅照面」这一类送将走法。新增方法均有中文注释。
4. **`Zobrist.kt` 替换哈希表**：去掉上游从开局库搬来的大表以及未用到的坐标映射和
   `getMoveFromVmove` 辅助方法，改为按固定种子 `Random(0x584A5455_5A4F4252L)`
   生成的 PRNG 表（与仓库里五子棋、围棋的做法一致）。
5. 其余逻辑一律未改动。

### 许可证全文

```
MIT License

Copyright (c) 2024 Zhengfa Dang

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### 待确认

`Piece.java` 文件头保留着上游从 DroidFish 抄来的 GPLv3 版权声明
（Copyright (C) 2011 Peter Österlund / 2012 Leo Mayer）。上游仓库整体挂 MIT，
但这个文件头与之冲突。该文件实际内容只是棋子常量表和红黑判定，
与 DroidFish 的国际象棋代码没有可辨识的关联，不过保险起见此处记录一笔，
后续可考虑改写这个文件以彻底切断关系。

---

## 五子棋

### 未并入源码，仅参考设计思路

调研阶段选定的目标是并入 [haslam/blackstone](https://github.com/haslam22/blackstone)
（MIT 许可证，见下）的 negamax AI，该 AI 位于其仓库的
`src/main/java/haslam/blackstone/players/negamax/` 目录下，共五个文件：
`Evaluator.java`、`Field.java`、`NegamaxPlayer.java`、`State.java`、`ThreatPattern.java`。

实际取源码核对后发现：`Evaluator.java` / `Field.java` / `State.java` /
`ThreatPattern.java` 确实自成一体，可以独立编译；但真正做搜索决策的
`NegamaxPlayer.java` 依赖同仓库另一个类 `ThreatUtils`（威胁棋型识别，用于
「先手应对棋盘上的冲四/活三」这类剪枝）以及 `haslam.blackstone.core.Move`，
blackstone 仓库里也没有这两者独立、零耦合的版本。把 `NegamaxPlayer` 剥出来意味着要
连带搬运/重写它依赖的威胁识别逻辑，成本不低于照着思路重写一份，因此
**没有并入 blackstone 的任何源码**，`feature/game/src/commonMain/kotlin/com/xjtu/toolbox/game/gomoku/`
下的 `GomokuBoard.kt`、`GomokuAi.kt` 是重新实现的。

`GomokuAi.kt` 里的静态评估函数（按「一条线上还差几步能连成五」给活四/冲四/
活三/眠三/活二打分）在设计思路上参考了 blackstone `Evaluator.java` 的窗口扫描
方式，但代码是独立实现，不是逐行翻译或复制。

### blackstone 许可证（附录，供设计思路引用溯源，非代码引入声明）

blackstone 项目地址：<https://github.com/haslam22/blackstone>

```
MIT License

Copyright (c) 2017 Hasan Aslam

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 玻璃底栏

> 控件、玻璃和转场现在在组件库 [compose-dzhz-ui](https://github.com/xjtu-dzhz/compose-dzhz-ui)（子模块 `thirdparty/compose-dzhz-ui`），
> 下面几节说的源码都随它搬了过去、文件名也改过；逐个文件的来源和改动以那边的 `THIRD_PARTY_NOTICES.md` 为准。这里留着许可证与版权声明，因为安装包里仍然带着它们。

手机竖屏的玻璃底栏（`shared/designsystem/src/*/kotlin/com/xjtu/toolbox/ui/glass/`）和其他几处玻璃效果，用到
[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（`kmp` 分支）的两部分内容，
许可证均为 **Apache License 2.0**（Copyright 2025 Kyant）：

1. **`io.github.kyant0:backdrop:2.0.1`**（及其传递依赖 `io.github.kyant0:shapes-android`）：源码改写后并入
   组件库的 `ui/glass/base/`。
2. **示例 App 里的 5 个源文件**，改写后搬进了本项目：

   | Kyant 原路径（`app/src/commonMain/kotlin/com/kyant/backdrop/catalog/...`） | 本项目路径 |
   | --- | --- |
   | `components/LiquidBottomTabs.kt` | `ui/glass/GlassBottomTabs.kt` |
   | `components/LiquidBottomTab.kt` | `ui/glass/GlassNavTabSlot.kt` |
   | `utils/DampedDragAnimation.kt` | `ui/glass/GlassDampedDragAnimation.kt` |
   | `utils/InteractiveHighlight.kt` | `ui/glass/GlassInteractiveHighlight.kt` |
   | `utils/DragGestureInspector.kt` | `ui/glass/GlassDragGestureInspector.kt` |

   改动：强调色从写死的 iOS 蓝改成跟随本应用主题；深色模式跟随本应用的深色模式设置而不是系统设置；
   胶囊形状从 `com.kyant.shapes.Capsule` 换成 `RoundedCornerShape(50)`（不额外引入依赖，视觉相同）；
   「滑块经过时染色」改成按格可选（屁岱头像不能被复制出第二份）；选中回调改成显式参数；
   `awaitFrame()` 换成 `withFrameNanos {}`。每个文件头都保留了出处链接和改动说明。

### COUI-Kit 0.0.1-alpha10 —— MPL 2.0

玻璃控件（顶栏、底栏、菜单、分段条、分类胶囊、搜索框、浮层面板）并入了 [ItosEO/COUI-Kit](https://github.com/ItosEO/COUI-Kit)
0.0.1-alpha10 的源码，许可证为 **Mozilla Public License 2.0**（仓库自有源码，第三方内容另见其
`NOTICE`）。这些文件位于
`shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/`，安卓、桌面、网页共用：浮层材质、
RuntimeShader（AGSL）、边缘光/内发光/轮廓光、焦散、融球、`CouiBackdrop` 采样层、
`CouiSpring` / `CouiTouchMotion` / `CouiPressMotion` / 跟手光、胶囊形状、主题与 FAB 预设，
以及 `navigation/NavigationBar.kt` 的移植版 `CouiNavigationBar.kt`，其中布局和手势拆到了
`MobileGlassNavigation.kt` 和 `NavigationItems.kt`。网格投影（`CouiShadowRenderer.android.kt`、`CouiShadowGeometry.kt`、
`CouiShadowFastGeometry.kt`、`CouiShadowTessellator.kt`、`CouiShadowShader.kt`）只有安卓用，留在 `androidMain` 的同名包。
以上文件都按 MPL 2.0 提供。
MPL 2.0 全文附在本文末尾。

改动：

- 包名从 `com.itos.coui.*` 扁平化为同一模块内的 `com.xjtu.toolbox.ui.glass.coui`。
- 为了多端共用，把只有安卓才有的接口换掉，算法、参数和 AGSL 源码不变：`androidx.dynamicanimation` 的弹簧换成
  `CouiSpringAnimation.kt`（公式用 Compose 的 `FloatSpringSpec`，由 Compose 的帧时钟推进）；`RenderEffect`、`RuntimeShader`、
  `BlendMode`、`Paint`、`VelocityTracker`、`ArgbEvaluator`、`PathInterpolator` 等换成 Compose 或 `thirdparty/backdrop` 的
  跨端写法；只有系统答得上来的（字体度量、刷新率、窗口可见区域等）收在 `CouiPlatform.kt`、`menu/CouiMenuPlatform.kt`，
  各端各写一份。桌面和网页的投影（`CouiShadowRenderer.skiko.kt`）按同一组公式算位置和模糊，用高斯模糊画，不走网格。
- 删掉了没有用到的 `CouiRenderDiagnostics`、`CouiFabExpansion`、`rememberCouiMaterialEffect` 和 `Modifier.couiShadow`。
- 学辅页的搜索与排序另外并入了 alpha10 的 `search/SearchBar.kt`、`CouiSearchBarDefaults.kt`、
  `CouiSearchBarState.kt`、`CouiSearchIcon.kt`、`chip/ChipTab.kt`、`ChipTabRow.kt`、
  `CouiChipTabDefaults.kt`，以及它们依赖的 `input/CouiMovingActionClick.kt`、
  `input/CouiSearchRelocationBoundary.kt`、`scroll/CouiScrollPhysics.kt`、`topappbar/CollapsingTopAppBar.kt`。
  首页右上角可展开搜索另外并入了 `topappbar/TopAppBarSearch.kt`、`TopAppBarSearchPair.kt`、
  `CouiTopAppBarSearchState.kt`、`CouiTopAppBarSearchPairGeometry.kt` 和 `motion/CouiSearchMotion.kt`。
  同版本 `topappbar/TopAppBarButtonGroup.kt` 只并入分类栏用到的 `TopAppBarActionVisibility`
  （本工程没有移植顶栏共享转场作用域，原文件的 `TopAppBarButtonGroup` 未被使用）。
  这些文件的组件行为与 alpha10 原版一致（`SearchBar.kt` 的宿主接缝见下一条）。
- `SearchBar.kt` 另加两个宿主接缝参数 `showCancel` / `requestFocusOnExpand`（默认值都保持
  原版行为）：学辅页需要一直展开的输入态，不要右侧分裂取消，也不要在进页面时自动弹键盘。
- `CouiFloatingSurfaces.kt` 的就绪判断允许不可见主体尺寸为 0：搜索栏收起取消胶囊时那一面
  可以是 0 宽，输入胶囊仍要正常绘制。原版所有主体都可见时行为不变。
- `CouiNavigationBar.kt`（及拆出的 `MobileGlassNavigation.kt`、`NavigationItems.kt`）：允许 `selectedIndex = -1`（当前页不属于任何一格时不高亮）；
  新增 `itemContent` 槽，用于把本机每格内容（屁岱头像、徽标）整格替换原厂「图标 + 文字」；
  底栏只用得到单主体，接入 `CouiFloatingRenderer.standalone()` + `couiFloatingSurface()`；
  胶囊宽度铺满并保留本机左右各 20dp 侧距（原厂为 16dp 侧距 + 附件预留）。
  库里的三主体融球管线原样保留，供其它浮层使用。
- 深浅模式通过 `LocalCouiDarkTheme` 由宿主主题提供；页面采样源挂在外壳内容节点上，
  `ShellTabHost` 为不透明页面垫底色，满足 COUI 材质对不透明 SDR 采样源的要求。
- 安卓 14 及以下、桌面软件渲染、浏览器没有硬件加速时不跑着色器：安卓退成普通模糊和纯色，桌面和网页走经典底栏和实底顶栏。

#### 17.0.2 起并入的部分

同样来自 COUI-Kit（tag `v17.0.2`，MPL 2.0），在同一目录，各文件开头写明了原文件和改动：

| 本项目文件 | 用在哪 |
| --- | --- |
| `CouiSwitch.kt`、`CouiSwitchDrag.kt`、`CouiSwitchMotion.kt` | 全应用的开关，主题自带的图案照旧由主题画 |
| `CouiWheelPicker.kt`、`CouiWheelMotion.kt` | 待办时间、自定义课程的滚轮 |
| `CouiCalendarPicker.kt`、`CouiCalendarMotion.kt`（tag `v17.0.3-alpha2`） | 以前选日期的月历，现在只留在试验场（`lab`）里作对比 |
| `CouiProgressBar.kt`、`CouiSeekMotion.kt` | 视频进度条 |
| `CouiFloatingToolbar.kt`、`CouiToolbarGeometry.kt` | 多选操作条 |
| `CouiScaleVisibility.kt` | 缩放显隐 |
| `NavigationItems.kt` 的按住左右拖 | 底栏选中胶囊与轻震 |

列表到边轻震（`ui/components/EdgeOverscroll.kt`）只按上游的规则决定何时震，回弹仍是 MIUIX 的。
上游的 `switch_loading` 图和系统图标不在 MPL 范围内，没有取用：开关「等待中」的圆环是自己画的。

另外按上游的修复提交改了 alpha10 并入的文件：`b0e52f5`、`9356b74`、`1638415`、`411169a`、`5e87212`、`d8ccc1a`、
`2dd3357`、`5c72d6b`、`c89be80`（甩动后长时间挂起闪退、顶栏空白穿透点击、菜单亮线与色带、光晕与轮廓少算一遍、
搜索展开时旋转、底栏手势被打断等）。

COUI-Kit 自有源码采用 MPL 2.0；ColorOS 及相关名称归 OPPO 所有，本项目与 OPPO 没有隶属、
授权或背书关系。

---

## Glasmio —— Apache-2.0

[NEORUAA/Glasmio](https://github.com/NEORUAA/Glasmio)，Apache License 2.0，全文见下文 Mochi 一节所附。

| 本项目文件（`shared/designsystem` 的 `com/xjtu/toolbox/`） | 取自 | 主要改动 |
| --- | --- | --- |
| `ui/components/SwipeRow.kt` | `GlasmioListSwipeActions` | 去掉玻璃，换成实色按钮 |
| `ui/overlay/RoundSheetGeometry.kt` | `IosSheetLayout`、`IosSheetMotion` | 只取几何与手感参数，按同窗口覆盖层重写 |
| `ui/components/CardPager.kt` | `GlasmioPageControl` | 参考圆点的尺寸和拖动规则，代码重写 |

## suqi8/coui —— Apache-2.0

[suqi8/coui](https://github.com/suqi8/coui)，Copyright 2025, compose-coui-ui contributors，Apache License 2.0，全文见下文 Mochi 一节所附。

| 本项目文件（`shared/designsystem` 的 `com/xjtu/toolbox/`） | 取自 | 主要改动 |
| --- | --- | --- |
| `ui/components/AppRadio.kt` | `basic/RadioButton.kt` | 取尺寸和切换的动效；按下微缩、震动和颜色换成自己的 |
| `ui/components/FloatingTools.kt` | `basic/FloatingToolbar.kt` | 参考弹出、增减图标的弹簧和尺寸，代码重写 |
| `ui/components/InputCard.kt`、`LetterIndex.kt` | `InputView`、`AlphabetIndexBar` | 参考结构和规则，代码重写 |

## Mochi —— Apache-2.0

五个效果改写自 [feice11/mochi-compose](https://github.com/feice11/mochi-compose) 的 `c3a44e2`，
**Apache License 2.0**，Copyright 2026 mochi-compose contributors。没有引入它的依赖，也没有取用它的主题、图标和
液态玻璃（`effect/glass/engine/` 没有开源许可）。每个文件开头都写明了出处和改动。

| 本项目文件（`shared/designsystem` 的 `com/xjtu/toolbox/`） | Mochi 原文件（`ui/feice/mochi/`） | 主要改动 |
| --- | --- | --- |
| `ui/theme/ThemeReveal.kt` 及各端 `actual` | `effect/content/MochiThemeReveal.kt` | 画面由各端自己定格：安卓用 `PixelCopy`，其余端录自己的绘制；减少动态效果时直接换 |
| `ui/effect/BlurReveal.kt` | `effect/content/MochiBlurRevealText.kt` | 改成挂在普通文字上的 `Modifier`，只动新来的字 |
| `ui/effect/StreamingText.kt`、`Graphemes.kt` | `effect/content/MochiStreamingText.kt`、`MochiFlyInText.kt` | 断字不用 `java.text.BreakIterator` |
| `ui/overlay/PreviewMenu.kt` | `basic/menu/ContextMenuPreview.kt`、`basic/MochiContextMenu.kt` | 菜单和背景模糊换成本项目的 COUI 实现 |
| `ui/effect/PrivacyVeil.kt` | `effect/privacy/` | 只取颗粒一种；完全遮住时不绘制原内容 |
| `ui/components/TouchChart.kt` | `chartSelectionGesture` | 只取选点手势，图是自己画的 |
| `ui/components/TabPageHost.kt` | `MochiTabPageTransition` | 只取缩放、淡出曲线和松手判定，手势仲裁重写 |
| `ui/components/RollText.kt` | `effect/content/MochiDigitWheel.kt`、`MochiCounterText.kt` | 滚轮照搬；改成先按数字、文字切段再逐位对齐，话变了整句换 |
| `ui/components/StepSwap.kt` | `effect/content/MochiBlurPortal.kt` | 高度跟着过渡，退场的一层不接触摸 |
| `ui/components/SpeedBlur.kt` | `effect/scroll/MochiVelocityBlur.kt`、`effect/content/MochiAxisBlur.kt` | 只留顺着滚动的一轴，边上不外溢 |
| `ui/components/HoldLens.kt` | `basic/MochiFocusLens.kt` | 参考做法，代码重写：放大手指正下方，周围不糊 |
| `ui/components/SoftSwap.kt`、`StretchHeader.kt`、`FloatingTools.kt`，`ui/overlay/AppBanner.kt` | `MochiBlurTransition`、`MochiStretchyHeader`、`MochiBarGroup` 与 `MochiSelectionToolbar`、`MochiToast` | 参考做法，代码重写 |

```
                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes direct
      or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text from the Work, provided
          that such additional attribution notices cannot be construed
          as modifying the License.

      You may add Your own copyright statement to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the content of the NOTICE file.

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, Licensor provides the Work (and each
      Contributor provides its Contributions) on an "AS IS" BASIS,
      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
      implied, including, without limitation, any warranties or conditions
      of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
      PARTICULAR PURPOSE. You are solely responsible for determining the
      appropriateness of using or redistributing the Work and assume any
      risks associated with Your exercise of permissions under this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate and grossly
      negligent acts) or agreed to in writing, shall any Contributor be
      liable to You for damages, including any direct, indirect, special,
      incidental, or consequential damages of any character arising as a
      result of this License or out of the use or inability to use the
      Work (including but not limited to damages for loss of goodwill,
      work stoppage, computer failure or malfunction, or any and all
      other commercial damages or losses), even if such Contributor
      has been advised of the possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your sole responsibility, not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS

   APPENDIX: How to apply the Apache License to your work.

      To apply the Apache License to your work, attach the following
      boilerplate notice, with the fields enclosed by brackets "[]"
      replaced with your own identifying information. (Don't include
      the brackets!)  The text should be enclosed in the appropriate
      comment syntax for the file format. We also recommend that a
      file or class name and description of purpose be included on the
      same "printed page" as the copyright notice for easier
      identification within third-party archives.

   Copyright [yyyy] [name of copyright owner]

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
```

---

## C9 校徽素材

`app/src/main/assets/games/merge/img/game_c9_*.webp` 共九所 C9 高校的校徽，
由维基百科（zh.wikipedia.org）官方 thumb 服务渲染的 PNG 裁边、缩放到 256×256
后转为 WebP 得到，单张约 30KB。

这些校徽是各高校的注册商标，维基上多数标注为 non-free / fair use，并非自由许可。
本项目将其用于非商业的校园工具类应用中的小游戏，属于识别性使用。
如收到任何一所高校的异议，应立即从仓库与发行版本中移除对应素材——
游戏本身在素材缺失时会自动退回到 `drawPlaceholder()` 画的纯色圆加校名，仍可正常运行。

---

## 社区（GitHub Discussions）

`feature/community/`、`shared/data/`、`shared/model/` 的 `community` 包（以及 `ui/markdown` 下一处）的代码大部分改编自
[JoyinJoester/Etoile](https://github.com/JoyinJoester/Etoile)（GPL-3.0），每个文件开头注明了对应的原文件。
改动：数据层（GraphQL 查询、设备码登录、评论分页加载）基本沿用，补了头像、时间、点赞、分类筛选、
楼中楼预览；界面全部用 MIUIX 按论坛样式重写（帖子卡片、楼层、楼主标记、楼中楼、底部回帖栏、编辑 / 预览），
顶栏用本 App 的玻璃栏；登录只保留设备码方式，token 不过期、不做刷新。
本项目自 2026-09-24 起以 GPL-3.0 发布，与之兼容。

---

## 屁岱公式排版

### huarangmeng/latex 1.6.3 —— MIT License

`feature/agent` 依赖 `io.github.huarangmeng:latex-renderer` 与 `latex-fonts-katex`（1.6.3）排版回答中的公式：

```
MIT License

Copyright (c) 2026 huarangmeng

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

仓库：<https://github.com/huarangmeng/latex>。

### KaTeX 0.16.11 fonts —— MIT License

`latex-fonts-katex` 打包了 KaTeX 0.16.11 的字体：

```
The MIT License (MIT)

Copyright (c) 2013-2020 Khan Academy and other contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

项目主页：<https://katex.org/>，仓库：<https://github.com/KaTeX/KaTeX>。

## 拼音搜索

### xjtu-dzhz/kmp-pinyin 0.1.0 —— MIT License

`thirdparty/pinyin` 是 vendor 进来的 [xjtu-dzhz/kmp-pinyin](https://github.com/xjtu-dzhz/kmp-pinyin)（本项目维护者另开的库，MIT），
搜索框的拼音匹配（`String.matchesSearch`）来自它；还没发布到 Maven Central，根 `build.gradle.kts` 用 `dependencySubstitution`
把 `io.github.xjtu-dzhz:kmp-pinyin` 顶替成该模块。

```
MIT License

Copyright (c) 2026 xjtu-dzhz contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### mozillazg/pinyin-data 0.16.2 —— MIT License

kmp-pinyin 的读音表（`PinyinTable.kt`）由它的 `tools/gen-pinyin-table.py` 从 pinyin-data 的 `pinyin.txt` 生成：只取基本区 U+4E00–U+9FFF，
去掉声调、ü 记作 v、同音去重，重新编码；匹配算法为自写，思路参考 Towdium/PinIn（MIT，未并入代码）。

```
The MIT License (MIT)

Copyright (c) 2016 mozillazg

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

仓库：<https://github.com/mozillazg/pinyin-data>。

## 附录：COUI-Kit（MPL 2.0）许可证全文

以下为 COUI-Kit 仓库 `LICENSE` 文件的全文，适用于上文并入的 MPL-2.0 源码。

```text
Mozilla Public License Version 2.0
==================================

1. Definitions
--------------

1.1. "Contributor"
    means each individual or legal entity that creates, contributes to
    the creation of, or owns Covered Software.

1.2. "Contributor Version"
    means the combination of the Contributions of others (if any) used
    by a Contributor and that particular Contributor's Contribution.

1.3. "Contribution"
    means Covered Software of a particular Contributor.

1.4. "Covered Software"
    means Source Code Form to which the initial Contributor has attached
    the notice in Exhibit A, the Executable Form of such Source Code
    Form, and Modifications of such Source Code Form, in each case
    including portions thereof.

1.5. "Incompatible With Secondary Licenses"
    means

    (a) that the initial Contributor has attached the notice described
        in Exhibit B to the Covered Software; or

    (b) that the Covered Software was made available under the terms of
        version 1.1 or earlier of the License, but not also under the
        terms of a Secondary License.

1.6. "Executable Form"
    means any form of the work other than Source Code Form.

1.7. "Larger Work"
    means a work that combines Covered Software with other material, in
    a separate file or files, that is not Covered Software.

1.8. "License"
    means this document.

1.9. "Licensable"
    means having the right to grant, to the maximum extent possible,
    whether at the time of the initial grant or subsequently, any and
    all of the rights conveyed by this License.

1.10. "Modifications"
    means any of the following:

    (a) any file in Source Code Form that results from an addition to,
        deletion from, or modification of the contents of Covered
        Software; or

    (b) any new file in Source Code Form that contains any Covered
        Software.

1.11. "Patent Claims" of a Contributor
    means any patent claim(s), including without limitation, method,
    process, and apparatus claims, in any patent Licensable by such
    Contributor that would be infringed, but for the grant of the
    License, by the making, using, selling, offering for sale, having
    made, import, or transfer of either its Contributions or its
    Contributor Version.

1.12. "Secondary License"
    means either the GNU General Public License, Version 2.0, the GNU
    Lesser General Public License, Version 2.1, the GNU Affero General
    Public License, Version 3.0, or any later versions of those
    licenses.

1.13. "Source Code Form"
    means the form of the work preferred for making modifications.

1.14. "You" (or "Your")
    means an individual or a legal entity exercising rights under this
    License. For legal entities, "You" includes any entity that
    controls, is controlled by, or is under common control with You. For
    purposes of this definition, "control" means (a) the power, direct
    or indirect, to cause the direction or management of such entity,
    whether by contract or otherwise, or (b) ownership of more than
    fifty percent (50%) of the outstanding shares or beneficial
    ownership of such entity.

2. License Grants and Conditions
--------------------------------

2.1. Grants

Each Contributor hereby grants You a world-wide, royalty-free,
non-exclusive license:

(a) under intellectual property rights (other than patent or trademark)
    Licensable by such Contributor to use, reproduce, make available,
    modify, display, perform, distribute, and otherwise exploit its
    Contributions, either on an unmodified basis, with Modifications, or
    as part of a Larger Work; and

(b) under Patent Claims of such Contributor to make, use, sell, offer
    for sale, have made, import, and otherwise transfer either its
    Contributions or its Contributor Version.

2.2. Effective Date

The licenses granted in Section 2.1 with respect to any Contribution
become effective for each Contribution on the date the Contributor first
distributes such Contribution.

2.3. Limitations on Grant Scope

The licenses granted in this Section 2 are the only rights granted under
this License. No additional rights or licenses will be implied from the
distribution or licensing of Covered Software under this License.
Notwithstanding Section 2.1(b) above, no patent license is granted by a
Contributor:

(a) for any code that a Contributor has removed from Covered Software;
    or

(b) for infringements caused by: (i) Your and any other third party's
    modifications of Covered Software, or (ii) the combination of its
    Contributions with other software (except as part of its Contributor
    Version); or

(c) under Patent Claims infringed by Covered Software in the absence of
    its Contributions.

This License does not grant any rights in the trademarks, service marks,
or logos of any Contributor (except as may be necessary to comply with
the notice requirements in Section 3.4).

2.4. Subsequent Licenses

No Contributor makes additional grants as a result of Your choice to
distribute the Covered Software under a subsequent version of this
License (see Section 10.2) or under the terms of a Secondary License (if
permitted under the terms of Section 3.3).

2.5. Representation

Each Contributor represents that the Contributor believes its
Contributions are its original creation(s) or it has sufficient rights
to grant the rights to its Contributions conveyed by this License.

2.6. Fair Use

This License is not intended to limit any rights You have under
applicable copyright doctrines of fair use, fair dealing, or other
equivalents.

2.7. Conditions

Sections 3.1, 3.2, 3.3, and 3.4 are conditions of the licenses granted
in Section 2.1.

3. Responsibilities
-------------------

3.1. Distribution of Source Form

All distribution of Covered Software in Source Code Form, including any
Modifications that You create or to which You contribute, must be under
the terms of this License. You must inform recipients that the Source
Code Form of the Covered Software is governed by the terms of this
License, and how they can obtain a copy of this License. You may not
attempt to alter or restrict the recipients' rights in the Source Code
Form.

3.2. Distribution of Executable Form

If You distribute Covered Software in Executable Form then:

(a) such Covered Software must also be made available in Source Code
    Form, as described in Section 3.1, and You must inform recipients of
    the Executable Form how they can obtain a copy of such Source Code
    Form by reasonable means in a timely manner, at a charge no more
    than the cost of distribution to the recipient; and

(b) You may distribute such Executable Form under the terms of this
    License, or sublicense it under different terms, provided that the
    license for the Executable Form does not attempt to limit or alter
    the recipients' rights in the Source Code Form under this License.

3.3. Distribution of a Larger Work

You may create and distribute a Larger Work under terms of Your choice,
provided that You also comply with the requirements of this License for
the Covered Software. If the Larger Work is a combination of Covered
Software with a work governed by one or more Secondary Licenses, and the
Covered Software is not Incompatible With Secondary Licenses, this
License permits You to additionally distribute such Covered Software
under the terms of such Secondary License(s), so that the recipient of
the Larger Work may, at their option, further distribute the Covered
Software under the terms of either this License or such Secondary
License(s).

3.4. Notices

You may not remove or alter the substance of any license notices
(including copyright notices, patent notices, disclaimers of warranty,
or limitations of liability) contained within the Source Code Form of
the Covered Software, except that You may alter any license notices to
the extent required to remedy known factual inaccuracies.

3.5. Application of Additional Terms

You may choose to offer, and to charge a fee for, warranty, support,
indemnity or liability obligations to one or more recipients of Covered
Software. However, You may do so only on Your own behalf, and not on
behalf of any Contributor. You must make it absolutely clear that any
such warranty, support, indemnity, or liability obligation is offered by
You alone, and You hereby agree to indemnify every Contributor for any
liability incurred by such Contributor as a result of warranty, support,
indemnity or liability terms You offer. You may include additional
disclaimers of warranty and limitations of liability specific to any
jurisdiction.

4. Inability to Comply Due to Statute or Regulation
---------------------------------------------------

If it is impossible for You to comply with any of the terms of this
License with respect to some or all of the Covered Software due to
statute, judicial order, or regulation then You must: (a) comply with
the terms of this License to the maximum extent possible; and (b)
describe the limitations and the code they affect. Such description must
be placed in a text file included with all distributions of the Covered
Software under this License. Except to the extent prohibited by statute
or regulation, such description must be sufficiently detailed for a
recipient of ordinary skill to be able to understand it.

5. Termination
--------------

5.1. The rights granted under this License will terminate automatically
if You fail to comply with any of its terms. However, if You become
compliant, then the rights granted under this License from a particular
Contributor are reinstated (a) provisionally, unless and until such
Contributor explicitly and finally terminates Your grants, and (b) on an
ongoing basis, if such Contributor fails to notify You of the
non-compliance by some reasonable means prior to 60 days after You have
come back into compliance. Moreover, Your grants from a particular
Contributor are reinstated on an ongoing basis if such Contributor
notifies You of the non-compliance by some reasonable means, this is the
first time You have received notice of non-compliance with this License
from such Contributor, and You become compliant prior to 30 days after
Your receipt of the notice.

5.2. If You initiate litigation against any entity by asserting a patent
infringement claim (excluding declaratory judgment actions,
counter-claims, and cross-claims) alleging that a Contributor Version
directly or indirectly infringes any patent, then the rights granted to
You by any and all Contributors for the Covered Software under Section
2.1 of this License shall terminate.

5.3. In the event of termination under Sections 5.1 or 5.2 above, all
end user license agreements (excluding distributors and resellers) which
have been validly granted by You or Your distributors under this License
prior to termination shall survive termination.

************************************************************************
*                                                                      *
*  6. Disclaimer of Warranty                                           *
*  -------------------------                                           *
*                                                                      *
*  Covered Software is provided under this License on an "as is"       *
*  basis, without warranty of any kind, either expressed, implied, or  *
*  statutory, including, without limitation, warranties that the       *
*  Covered Software is free of defects, merchantable, fit for a        *
*  particular purpose or non-infringing. The entire risk as to the     *
*  quality and performance of the Covered Software is with You.        *
*  Should any Covered Software prove defective in any respect, You     *
*  (not any Contributor) assume the cost of any necessary servicing,   *
*  repair, or correction. This disclaimer of warranty constitutes an   *
*  essential part of this License. No use of any Covered Software is   *
*  authorized under this License except under this disclaimer.         *
*                                                                      *
************************************************************************

************************************************************************
*                                                                      *
*  7. Limitation of Liability                                          *
*  --------------------------                                          *
*                                                                      *
*  Under no circumstances and under no legal theory, whether tort      *
*  (including negligence), contract, or otherwise, shall any           *
*  Contributor, or anyone who distributes Covered Software as          *
*  permitted above, be liable to You for any direct, indirect,         *
*  special, incidental, or consequential damages of any character      *
*  including, without limitation, damages for lost profits, loss of    *
*  goodwill, work stoppage, computer failure or malfunction, or any    *
*  and all other commercial damages or losses, even if such party      *
*  shall have been informed of the possibility of such damages. This   *
*  limitation of liability shall not apply to liability for death or   *
*  personal injury resulting from such party's negligence to the       *
*  extent applicable law prohibits such limitation. Some               *
*  jurisdictions do not allow the exclusion or limitation of           *
*  incidental or consequential damages, so this exclusion and          *
*  limitation may not apply to You.                                    *
*                                                                      *
************************************************************************

8. Litigation
-------------

Any litigation relating to this License may be brought only in the
courts of a jurisdiction where the defendant maintains its principal
place of business and such litigation shall be governed by laws of that
jurisdiction, without reference to its conflict-of-law provisions.
Nothing in this Section shall prevent a party's ability to bring
cross-claims or counter-claims.

9. Miscellaneous
----------------

This License represents the complete agreement concerning the subject
matter hereof. If any provision of this License is held to be
unenforceable, such provision shall be reformed only to the extent
necessary to make it enforceable. Any law or regulation which provides
that the language of a contract shall be construed against the drafter
shall not be used to construe this License against a Contributor.

10. Versions of the License
---------------------------

10.1. New Versions

Mozilla Foundation is the license steward. Except as provided in Section
10.3, no one other than the license steward has the right to modify or
publish new versions of this License. Each version will be given a
distinguishing version number.

10.2. Effect of New Versions

You may distribute the Covered Software under the terms of the version
of the License under which You originally received the Covered Software,
or under the terms of any subsequent version published by the license
steward.

10.3. Modified Versions

If you create software not governed by this License, and you want to
create a new license for such software, you may create and use a
modified version of this License if you rename the license and remove
any references to the name of the license steward (except to note that
such modified license differs from this License).

10.4. Distributing Source Code Form that is Incompatible With Secondary
Licenses

If You choose to distribute Source Code Form that is Incompatible With
Secondary Licenses under the terms of this version of the License, the
notice described in Exhibit B of this License must be attached.

Exhibit A - Source Code Form License Notice
-------------------------------------------

  This Source Code Form is subject to the terms of the Mozilla Public
  License, v. 2.0. If a copy of the MPL was not distributed with this
  file, You can obtain one at https://mozilla.org/MPL/2.0/.

If it is not possible or desirable to put the notice in a particular
file, then You may include the notice in a location (such as a LICENSE
file in a relevant directory) where a recipient would be likely to look
for such a notice.

You may add additional accurate notices of copyright ownership.

Exhibit B - "Incompatible With Secondary Licenses" Notice
---------------------------------------------------------

  This Source Code Form is "Incompatible With Secondary Licenses", as
  defined by the Mozilla Public License, v. 2.0.
```
