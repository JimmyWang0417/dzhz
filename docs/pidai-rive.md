# 小岱 Rive 角色评估（#1121）

**结论：有条件继续。** 接入可行，运行时可以内置：只带 arm64、压缩存放，安装包多 3.33 MB。

满足下面两条再并入主包，否则停在原型：

1. 在一台中低端真机上补测帧率、功耗和显存，结果可接受。
2. 有一份许可证明确、能随应用分发的正式角色，而且待命姿势是静止的。

默认构建不含 Rive，内置角色 `CastIcon` 照旧。带 `-PpidaiRive` 才编入运行时、测试素材和台架，编入后开关仍默认关。

![上排：悬浮球、经典底栏、72dp，左边 Rive，右边内置角色；下排：提醒、思考、聆听、转写](pidai-rive.png)

## 选型

资料核对于 2026-12-22。

| | [rive-android](https://github.com/rive-app/rive-android) 11.17.2 | [Rive-CMP](https://github.com/muazkadan/Rive-CMP) 0.7.0 |
|---|---|---|
| 许可证 | MIT | Apache-2.0（issue 里写的 MIT 有误） |
| 维护 | 官方 | 社区项目，自称 experimental |
| 平台 | Android，minSdk 21 | Android、iOS、桌面、JS、Wasm |
| 与本项目 | 已编译并运行（Kotlin 2.4.20、Compose 1.13、minSdk 31） | 只核对了资料；版本要求吻合，内部锁定 rive-android 11.12.1，用的是旧版 View 接口 |

原型用官方库的 Compose 接口。它标着 Beta，官方建议新项目使用。

- State Machine Inputs 已被官方弃用，新接口也没有写入 input 的方法，所以改用 Data Binding 的属性。
- 鸿蒙没有官方运行时。社区有 `Rive-CMP` 的鸿蒙移植（0.6.0-ohos.1，Apache-2.0）和 `@ohos/rive`，两者都没有实测。

## 接入方式

`BloubBotIcon` 是所有小岱图标的入口，分发放在这里，底栏、子页、对话页都不用改。`PidaiRigHost.renderer` 为空时走内置角色；不为空时交给它画，就绪之前和失败之后都显示内置角色。

素材要有名为 `Pidai` 的 ViewModel，属性如下。缺一个或类型不对就按加载失败处理，多出来的不管。

| 属性 | 类型 | 来源 |
|---|---|---|
| `beat` | Number | `PidaiBeat`：REST 0、IDLE 1、ALERT 2、TAP 3、COMET 4、THINKING 5、LISTEN 6、TRANSCRIBE 7、WALK 8、STRUGGLE 9、PEEK 10 |
| `gazeX`、`gazeY` | Number，-1..1 | `gaze`；没有时用 `glance`，再没有用 `aim`（踱步看前面、探头看里侧） |
| `voice` | Number，0..1 | `voiceLevel`，只在聆听时写 |
| `poke`、`kick` | Trigger | `pokeSerial`、`kickSerial` 变化 |
| `blink` | Trigger | 应用在待命和探头时每 2.4–5.6 秒触发一次 |

- 只在值变化时写属性，待命时状态机才能停帧。
- 眨眼由应用触发，不要在素材里做成循环动画，否则永远不停帧。
- 主题色、角色选择（`ink`、`cast`、`shape`）没有传给素材，需要时再加属性。
- 静止角色只画一帧就停。模拟器上这一帧有时没正确上屏（5 次里 2 次），会一直花屏或空白，所以首帧之后补画一帧，之后 8 次都正常。真机是否有这个问题没有测。

## 体积

正式版安装包（R8 相同，不含 x86）的条目大小：

| | 不带 Rive | 带 Rive，只带 arm64、压缩 | 增量 |
|---|---:|---:|---:|
| 合计 | 11.18 MB | 14.51 MB | **+3.33 MB** |
| `.so` | 0.09 MB | 3.02 MB | +2.94 MB |
| dex | 9.81 MB | 10.20 MB | +0.38 MB |

两种架构都带、不压缩时是 26.55 MB（+15.38 MB）。

- App 最低 Android 12，32 位系统已经很少，不为它带 Rive 的 `.so`；应用本身仍支持 32 位。
- 32 位系统上加载不到 `.so`，显示内置角色。用抽掉 `.so` 的包在模拟器上确认过，没有在真正的 32 位系统上跑。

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

没有测的：真机上的任何数据、功耗、显存（模拟器读数恒为 0）、长时间运行、列表滚动时的表现。完整应用内的底栏和对话页也没有跑，只在台架里放了真正的 `PidaiOrb` 和 72dp 的 `BloubBotIcon`。

## 动作在 App 里看得到多少

换渲染方式不会改变动作出现的机会。按现在的交互（读代码，未在完整应用里跑）：

| 节拍 | 底栏和悬浮球 | 对话页首屏 |
|---|---|---|
| 被戳、连戳 | 点一下就打开对话，刚开始播就被盖住，连戳三下基本凑不齐 | 戳得到，但只有空对话才有这只小岱 |
| 微动 | 每 25–45 秒一次 | 进页面时一次 |
| 思考、提醒 | 看得到 | 不播 |
| 聆听、转写 | 长按说话时看得到 | 不播 |

所以给底栏和悬浮球做复杂的点击动作，用户看不到。要让它有意义，得先改交互，与用不用 Rive 无关。#1149 去掉了圆球，新增踱步、挣扎、探头，这三个平时就看得到；走动、摇晃、压扁由 `PidaiMotion` 做，素材只画表情和手脚。

## 素材

仓库里的两个 `.riv` 由 `tools/pidai-rive/make_riv.py` 生成，全是脚本里写的几何体，没有第三方内容，只用于验证，不是正式角色。

- Rive 免费账号导出的文件带 Rive 开屏动画，去掉要付费订阅。
- Rive 社区素材是 CC BY 4.0，要署名。
- Live2D 的模型文件（`.moc3`）不能给 Rive 用，要拿分层图在 Rive 编辑器里重新绑定。
- 美术是 CC BY-NC-SA 4.0 的角色可以随本应用分发，因为应用免费、非商业，例如 [dsh-pet-live2d](https://github.com/A8Chann/dsh-pet-live2d) 的鲸鱼娘。要署名作者、注明改动、改编后的素材沿用同一许可，并在 `THIRD_PARTY_NOTICES.md` 写明它不属于 GPL-3.0 的授权范围，下游商用要移除。本 PR 还没有放入这类素材，只用它的图在本机试过：位图角色能从应用外部文件目录加载并正常显示。

## 自己跑一遍

```bash
./gradlew :app:assembleDebug -PpidaiRive -PdebugSuffix
```

装好后用 adb 打开台架（只有 adb 和系统应用能打开），参数见 `PidaiRiveLabActivity`：

```bash
adb shell am start -n com.xjtu.toolbox.debug/com.xjtu.toolbox.agent.rive.PidaiRiveLabActivity --es renderer rive --es beat THINKING
```

`--es renderer rive_broken` 看加载失败的回退，`--ez enable true` 打开应用内的 Rive 角色。
