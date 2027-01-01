# 小岱的骨骼角色（Rive）

「大肥鱼」是一条绑了骨骼的位图角色，「橘猫」是一只全矢量的猫（小猫主题自带），「早八人」是一个全矢量的 Q 版学生（#1485），随安装包内置，在安卓、桌面和网页上都能动。评估过程见 #1121。

**还没做的**：没有在中低端真机上量过帧率、功耗和显存，下面的开销都是模拟器数据；桌面和网页没有量过开销。

## 各端用什么

画法都在 `:feature:agent-rive`，公共层只留接口 `PidaiRigRenderer`，由各端启动时填进 `PidaiRigHost.renderers`。单独一个模块，是因为鸿蒙直接拿各模块的 `commonMain` 去编，Rive 没有给它的产物。

| | 运行时 | 怎么上屏 |
|---|---|---|
| 安卓 | [rive-android](https://github.com/rive-app/rive-android) 11.17.2，MIT | 官方 Compose 组件 |
| 桌面 | [Rive-CMP](https://github.com/muazkadan/Rive-CMP) 0.7.0，Apache-2.0。社区项目，里面打包的是官方 C++ 运行时 | CPU 画进一块位图，贴到 Compose |
| 网页 | 官方 [`@rive-app/canvas-advanced`](https://github.com/rive-app/rive-wasm) 2.61.0，MIT | 画在不上屏的画布上，读回像素贴到 Compose |
| iOS、鸿蒙 | 还没接，见[下面](#ios-和鸿蒙怎么接) | |

- 桌面和网页不嵌原生视图或网页画布（`WebElementView`）：小岱要整只歪倒、压扁，这是图层变换，外面的视图跟不了，还会盖住弹窗。两端使用 `RivePidaiRigRenderer`，素材加载与绘制交给组件库的 Rive 会话。
- 桌面只用 Rive-CMP 的底层类，不用它的 Compose 组件：组件不能指定 ViewModel 名，缺属性也不报。它标着实验性，升级时先跑 `DesktopRiveTest`。
- 桌面安装包只带本机平台的原生库，由 `feature/agent-rive/build.gradle.kts` 按打包机的系统和架构选。加载失败（架构不对、被拦下）时显示静态图。Windows 上它会把 dll 解到 `%LOCALAPPDATA%\rive-cmp`。
- 网页的运行时和素材都从本站取，不走 CDN；选了骨骼角色才下载。
- 素材只有 `feature/agent-rive/res/` 这一份：安卓由 `:app` 当资源目录编进去，桌面走类路径，网页由 `:web` 拷到站点的 `pidai/`。

## 安卓为什么用官方库

资料核对于 2026-12-22。

| | [rive-android](https://github.com/rive-app/rive-android) 11.17.2 | [Rive-CMP](https://github.com/muazkadan/Rive-CMP) 0.7.0 |
|---|---|---|
| 许可证 | MIT | Apache-2.0（issue 里写的 MIT 有误） |
| 维护 | 官方 | 社区项目，自称 experimental |
| 平台 | Android，minSdk 21 | Android、iOS、桌面、JS、Wasm |
| 与本项目 | 已编译并运行（Kotlin 2.4.20、Compose 1.13、minSdk 31） | 只核对了资料；版本要求吻合，内部锁定 rive-android 11.12.1，用的是旧版 View 接口 |

用的是官方库的 Compose 接口。它标着 Beta，官方建议新项目使用。

- State Machine Inputs 已被官方弃用，新接口也没有写入 input 的方法，所以改用 Data Binding 的属性。

## 接入方式

`BloubBotIcon` 是所有小岱图标的入口，分发放在这里，底栏、子页、对话页都不用改。骨骼角色按 id 在 `PidaiRigHost.renderers` 里找渲染器，就绪之前、失败之后和缩略图都显示它的静态图；没有渲染器的端画经典小岱。

换一只角色不用改代码里的画法：素材按下表提供属性，在 `Cast.kt` 登记一个 `RigCast`，再在各端的 `renderers` 里加一行。

素材要有名为 `Pidai` 的 ViewModel，属性如下。缺一个或类型不对就按加载失败处理，多出来的不管。

| 属性 | 类型 | 来源 |
|---|---|---|
| `beat` | Number | `PidaiBeat`：REST 0、IDLE 1、ALERT 2、TAP 3、COMET 4、THINKING 5、LISTEN 6、TRANSCRIBE 7、WALK 8、STRUGGLE 9、PEEK 10、DANGLE 11 |
| `gazeX`、`gazeY` | Number，-1..1 | `gaze`；没有时用 `glance`，再没有用 `aim`（踱步看前面、探头看里侧） |
| `voice` | Number，0..1 | `voiceLevel`，只在聆听时写 |
| `side` | Number，右 1、左 -1 | 可选。踱步往哪边走、扒在屏幕哪一边，左右姿势不同的角色才用。身子朝向不能用 `gazeX` 判断：视线会被手指引走 |
| `poke`、`kick` | Trigger | `pokeSerial`、`kickSerial` 变化 |
| `blink` | Trigger | 应用在待命和探头时每 2.4–5.6 秒触发一次 |

- 只在值变化时写属性，待命时状态机才能停帧。
- 眨眼由应用触发，不要在素材里做成循环动画，否则永远不停帧。
- 主题色、角色选择（`ink`、`cast`、`shape`）没有传给素材，需要时再加属性。
- 静止角色只画一帧就停。模拟器上这一帧有时没正确上屏（5 次里 2 次），会一直花屏或空白，所以首帧之后补画一帧，之后 8 次都正常。真机是否有这个问题没有测。

### iOS 和鸿蒙怎么接

要实现的只有 `PidaiRigRenderer`：`Still` 画静态图，`Render` 把角色画出来，第一帧上屏后调一次 `onReady`，素材不能用就调 `onFailed`。启动时把它按角色 id 填进 `PidaiRigHost.renderers`。

- 状态不用自己翻译：每只新建一个 `PidaiRigDriver`，每帧调 `step`，它会把该写的属性交给你实现的 `PidaiRigSink`。写数值和触发触发器两件事各接到运行时的 ViewModel 实例上。
- 用名为 `Pidai` 的 ViewModel 的默认实例，同时绑到画板和状态机。先用 `PidaiRigContract.missing` 核对属性，缺了调 `onFailed`；有没有 `side` 传给 `PidaiRigDriver` 的 `sided`。
- 只在值变了时才有写入。状态机静止、又没有新写入时要停下不画，不然待命也一直占 CPU。
- 页面看不见或正在转场（`LocalPageVisible`、`LocalPageSettling`）时停下。
- 外面有 `PidaiMotion` 的歪倒和压扁。嵌原生视图时先确认它跟得上图层变换；渲染适配放在 `:feature:agent-rive` 的 `RivePidaiRigRenderer` 中，提供 Rive 素材和静态预览。
- 能点的是外面那一层，角色自己不接触摸。

iOS 用官方 [rive-ios](https://github.com/rive-app/rive-ios)，等 iOS 骨架（#990）合入。鸿蒙可用 `@ohos/rive` 1.0.4（移植自 rive-android 10.5.0）：文档写了 `autoBind`，没写怎么写数值属性，要先在设备上确认；写不了就只实现 `Still`、`Render` 里直接调 `onFailed`，显示静态图。鸿蒙工程编不了 `:feature:agent-rive`，实现放在它自己的工程里。两端都还没有实测过。

## 体积

安卓：运行时让正式版安装包（R8 相同，不含 x86）多出多少，另加大肥鱼素材约 1 MB。

| | 不带 Rive | 带 Rive，只带 arm64、压缩 | 增量 |
|---|---:|---:|---:|
| 合计 | 11.18 MB | 14.51 MB | **+3.33 MB** |
| `.so` | 0.09 MB | 3.02 MB | +2.94 MB |
| dex | 9.81 MB | 10.20 MB | +0.38 MB |

两种架构都带、不压缩时是 26.55 MB（+15.38 MB）。

- App 最低 Android 12，32 位系统已经很少，不为它带 Rive 的 `.so`；应用本身仍支持 32 位。
- 32 位系统上加载不到 `.so`，显示静态图。加载失败会回退这一点在模拟器上用抽掉 `.so` 的包确认过（当时回退到内置角色），没有在真正的 32 位系统上跑。

桌面和网页多出来的，运行时加大肥鱼、橘猫的素材（早八人另加约 0.1 MB）：

| | 增量 | 怎么得来的 |
|---|---:|---|
| Windows x64 安装包 | 5.2 MB（125.4 → 130.6） | CI 打包实测 |
| Linux x64，deb 和 tar.gz 平均每个 | 6.0 MB | CI 打包实测 |
| macOS arm64 安装包 | 约 5.4 MB | 按依赖包大小算，没有实测 |
| 网页站点 | 约 4.4 MB | 按文件大小算 |

网页平时不多下载。选了骨骼角色才取运行时（压缩后约 1.07 MB）和那一只的素材（压缩后橘猫 0.07 MB、早八人 0.09 MB、大肥鱼 0.97 MB）。

## 运行开销

Android 14 x86_64 **模拟器**，电脑显卡渲染，`benchmarkRelease` 包，60dp 画布，每组冷启动后稳定 5 秒、采样 8 秒，共两轮。CPU 以单核为 100%。这些数只能看相对关系，不代表真机。

| 场景 | 界面帧率 | CPU | PSS |
|---|---:|---:|---:|
| 空页面 | 0 | 0% | 38 MB |
| 待命，内置角色 | 4 | 3.7% / 3.7% | 41 MB |
| 待命，Rive 静止 | 2 | 3.8% / 3.1% | 59 MB |
| 待命，Rive 持续呼吸 | 55 | 40.7% / 33.3% | 61 MB |
| 思考，内置角色 | 63 | 19.4% / 20.6% | 46 MB |
| 思考，Rive | 55 | 38.2% / 31.3% | 62 MB |
| 思考 160dp，内置角色 | 62 | 25.0% / 24.2% | 45 MB |
| 思考 160dp，Rive | 53 / 57 | 41.6% / 28.3% | 62 MB |

- 待命能停帧时与内置角色持平；素材一直在动，就和播放动画一样贵。
- 播放动画时 CPU 约为内置角色的 1.2–2 倍，多出来的主要在 Rive 自己的线程。
- 内存多约 15–20 MB。四只同时待命为 64 MB，共用一条线程和一个 GL 上下文，不按只数翻倍。

表里的 Rive 角色是几何体测试角色；大肥鱼是带网格的位图，动起来的开销没有单独量过。

没有测的：真机上的任何数据、功耗、显存（模拟器读数恒为 0）、长时间运行、列表滚动时的表现。完整应用内的底栏和对话页也没有跑，只在台架里放了真正的 `PidaiOrb` 和 72dp 的 `BloubBotIcon`。

## 素材

`pidai_whale.riv` 和静态图 `pidai_whale.webp`（在 `feature/agent-rive/res/`）由 `tools/pidai-rive/make_whale.py` 从上游贴图生成，不经过 Rive 编辑器（免费账号导出的文件带 Rive 开屏动画）。

```bash
python tools/pidai-rive/make_whale.py texture_00.png 输出目录
```

- 贴图来自 [dsh-pet-live2d](https://github.com/A8Chann/dsh-pet-live2d)，CC BY-NC-SA 4.0，署名和范围见 `THIRD_PARTY_NOTICES.md`。改编后的素材沿用同一许可，商业分发要移除。
- 待命和探头必须是一个静止姿势，状态机才能停帧。走路没有脚，是一步一拱。
- 她趴着，下巴压着胳膊，画布底边就是栏；蹦、压扁都以底边为支点（`hop`）。举起来的胳膊是另画的一份（`upL`、`upR`），画在脸前面，和搁着的那双同一帧互换。
- 离开栏时（拎起、掉落、扒边）换成另一套身子（`air`）：衣领、领结、爱心围裙，围裙的花边收底，整只缩小一点腾出位置。
- 尾巴、呆毛、侧发、搭在肩上的两缕是网格：顶点绕根部转，离根越远越慢半拍。
- `make_riv.py` 是写文件格式的底层，也能单独生成一个几何体测试角色。

橘猫 `pidai_cat.riv` 由 `tools/pidai-rive/make_cat.py` 生成，图形全写在脚本里，约 300 KB。长相改自 MeltyCat（MIT，见 `THIRD_PARTY_NOTICES.md`），骨架和动作是自己做的。

- 从头到尾只有一套身子：一圈 48 点的轮廓和 13 点的尾巴。每个姿势（`POSES`：正面、侧身、长条、缩成球、贴边探头）给一组点，切换动作时逐点插过去，所以待命到踱步是转身，不是淡入淡出。
- 状态机按 `STATES` 走，每个动作有自己的过渡毫秒数；表情（`FACE`）另放一层，切得快。向左、向右走是两个状态，贴边探头也分左右，都按 `side` 选。
- 贴边时应用把画布往屏幕外推、往里歪 14 度。橘猫只画脑袋和两只扒着边的爪子，屏幕边落在画布的哪条线上由 `wall()` 算；改了 `PidaiStage` 的 `HANG_OUT`、`HANG_LEAN`，它也要改。
- 画不能碰到画布四边，否则会被切平。用预览页的 `edges=1` 检查，趴着的爪子和笔记本底下贴着栏是正常的。
- 走路时脚的位置是算出来的（`steps()`）：踩在地上的脚按 `SPEED` 往后退，和应用推着它走的速度一致，才不打滑。改了 `PidaiMotion` 的步速，这里要一起改。
- `make_riv.py` 的 `PULSES` 可以换掉戳、眨眼、彩蛋中再戳这三个小动作，不写就用默认的。
- 想换一只角色，照着它改 `BONES`（骨架）、`parts()`（图形）和 `beats()`（动作）最快。

早八人 `pidai_sleepy.riv` 由 `tools/pidai-rive/make_sleepy.py` 生成，约 530 KB。头沿用旧版代码角色（#1149 移除）的形状和颜色，坐标也没变；身子、骨架和动作是新做的。

```bash
python tools/pidai-rive/make_sleepy.py feature/agent-rive/res/raw
```

- 身子分成几块（`MORPHS`：书包、卫衣、下摆、肩带、帽子），正面、侧身、被拎起各有一组点，切换动作时逐点变过去。侧身只写朝右的，朝左由 `mirror()` 翻。
- 胳膊、腿是能弯的粗线，由肩（胯）、弯的方向、手腕（脚腕）三个点定，见 `arm()`、`leg()`。要换前后层的画几份叠在一起，同一帧互换（`front()`）。
- 头里的零件用旧版的坐标，下巴在 (0, 92)；头以外是画布坐标。`INSIDE` 记着两套坐标在哪根骨头上接起来。
- 视线、音量绑定的骨头，支点必须和父骨头重合：绑定写的是绝对值，会盖掉它原来的位置。
- 睡着时的点头跟着应用的 `blink` 播（`BLINK`），平时停帧。探头时眼皮往下掉只播一次，掉到底就停住。
- 被拎着的支点是书包提手（`hang`）；探头时身子收起来不画，只有头和两只手，位置用橘猫的 `wall()`、步速用橘猫的 `SPEED`，改了 `PidaiStage` 或 `PidaiMotion` 两只要一起重新生成。

看效果用 `tools/pidai-rive/preview.html`：它从 CDN 加载 Rive 官方网页运行时，把十二个动作逐帧排开，下面几行是动作之间的过渡和真正的状态机。静态图也是用它的 `still=1` 截的。
- Live2D 的模型文件（`.moc3`）不能给 Rive 用，动作都是重做的。
