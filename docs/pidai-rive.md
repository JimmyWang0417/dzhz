# 小岱的骨骼角色（Rive）

「大肥鱼」是一条绑了骨骼的位图角色，用 [rive-android](https://github.com/rive-app/rive-android) 播放，随安装包内置。评估过程见 #1121。

**还没做的**：没有在中低端真机上量过帧率、功耗和显存，下面的开销都是模拟器数据。

## 选型

资料核对于 2026-12-22。

| | [rive-android](https://github.com/rive-app/rive-android) 11.17.2 | [Rive-CMP](https://github.com/muazkadan/Rive-CMP) 0.7.0 |
|---|---|---|
| 许可证 | MIT | Apache-2.0（issue 里写的 MIT 有误） |
| 维护 | 官方 | 社区项目，自称 experimental |
| 平台 | Android，minSdk 21 | Android、iOS、桌面、JS、Wasm |
| 与本项目 | 已编译并运行（Kotlin 2.4.20、Compose 1.13、minSdk 31） | 只核对了资料；版本要求吻合，内部锁定 rive-android 11.12.1，用的是旧版 View 接口 |

用的是官方库的 Compose 接口。它标着 Beta，官方建议新项目使用。

- State Machine Inputs 已被官方弃用，新接口也没有写入 input 的方法，所以改用 Data Binding 的属性。
- 鸿蒙没有官方运行时。社区有 `Rive-CMP` 的鸿蒙移植（0.6.0-ohos.1，Apache-2.0）和 `@ohos/rive`，两者都没有实测。

## 接入方式

`BloubBotIcon` 是所有小岱图标的入口，分发放在这里，底栏、子页、对话页都不用改。骨骼角色按 id 在 `PidaiRigHost.renderers` 里找渲染器，就绪之前、失败之后和缩略图都显示它的静态图；没有渲染器的端画经典小岱。

素材要有名为 `Pidai` 的 ViewModel，属性如下。缺一个或类型不对就按加载失败处理，多出来的不管。

| 属性 | 类型 | 来源 |
|---|---|---|
| `beat` | Number | `PidaiBeat`：REST 0、IDLE 1、ALERT 2、TAP 3、COMET 4、THINKING 5、LISTEN 6、TRANSCRIBE 7、WALK 8、STRUGGLE 9、PEEK 10、DANGLE 11 |
| `gazeX`、`gazeY` | Number，-1..1 | `gaze`；没有时用 `glance`，再没有用 `aim`（踱步看前面、探头看里侧） |
| `voice` | Number，0..1 | `voiceLevel`，只在聆听时写 |
| `poke`、`kick` | Trigger | `pokeSerial`、`kickSerial` 变化 |
| `blink` | Trigger | 应用在待命和探头时每 2.4–5.6 秒触发一次 |

- 只在值变化时写属性，待命时状态机才能停帧。
- 眨眼由应用触发，不要在素材里做成循环动画，否则永远不停帧。
- 主题色、角色选择（`ink`、`cast`、`shape`）没有传给素材，需要时再加属性。
- 静止角色只画一帧就停。模拟器上这一帧有时没正确上屏（5 次里 2 次），会一直花屏或空白，所以首帧之后补画一帧，之后 8 次都正常。真机是否有这个问题没有测。

## 体积

运行时让正式版安装包（R8 相同，不含 x86）多出多少，另加大肥鱼素材约 1 MB：

| | 不带 Rive | 带 Rive，只带 arm64、压缩 | 增量 |
|---|---:|---:|---:|
| 合计 | 11.18 MB | 14.51 MB | **+3.33 MB** |
| `.so` | 0.09 MB | 3.02 MB | +2.94 MB |
| dex | 9.81 MB | 10.20 MB | +0.38 MB |

两种架构都带、不压缩时是 26.55 MB（+15.38 MB）。

- App 最低 Android 12，32 位系统已经很少，不为它带 Rive 的 `.so`；应用本身仍支持 32 位。
- 32 位系统上加载不到 `.so`，显示静态图。加载失败会回退这一点在模拟器上用抽掉 `.so` 的包确认过（当时回退到内置角色），没有在真正的 32 位系统上跑。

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

`pidai_whale.riv` 和静态图 `pidai_whale.webp` 由 `tools/pidai-rive/make_whale.py` 从上游贴图生成，不经过 Rive 编辑器（免费账号导出的文件带 Rive 开屏动画）。

```bash
python tools/pidai-rive/make_whale.py texture_00.png 输出目录
```

- 贴图来自 [dsh-pet-live2d](https://github.com/A8Chann/dsh-pet-live2d)，CC BY-NC-SA 4.0，署名和范围见 `THIRD_PARTY_NOTICES.md`。改编后的素材沿用同一许可，商业分发要移除。
- 待命和探头必须是一个静止姿势，状态机才能停帧。走路没有脚，是一步一拱。
- 她趴着，下巴压着胳膊，画布底边就是栏；蹦、压扁都以底边为支点（`hop`）。举起来的胳膊是另画的一份（`upL`、`upR`），画在脸前面，和搁着的那双同一帧互换。
- 离开栏时（拎起、掉落、扒边）换成另一套身子（`air`）：衣领、领结、爱心围裙，围裙的花边收底，整只缩小一点腾出位置。
- 尾巴、呆毛、侧发、搭在肩上的两缕是网格：顶点绕根部转，离根越远越慢半拍。
- `make_riv.py` 是写文件格式的底层，也能单独生成一个几何体测试角色。
- Live2D 的模型文件（`.moc3`）不能给 Rive 用，动作都是重做的。
