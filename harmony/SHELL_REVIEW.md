# 鸿蒙薄壳例外逐项核对

[例外表](tests/policy/shell-exceptions.txt)登记了 18 处需要人工判断的调用。它只覆盖检测脚本识别的模式，不统计独立路由、业务类或空实现。下表按检测条目逐一对应。保留平台绑定仍须通过设备回归。

| 位置与符号 | 审批和当前用途 | 边界、缺口与移除条件 |
| --- | --- | --- |
| [Avatar.ohos.kt](client/src/ohosMain/kotlin/Avatar.ohos.kt) · JiaoxiaoxiAvatar | H10a，美术授权差异 | 获授权构建直接编译原头像，其他构建保留项目印章。后者有视觉差异，待上游提供可分发资源后移除 |
| [CouiGlassBarSeam.ohos.kt](client/src/ohosMain/kotlin/CouiGlassBarSeam.ohos.kt) · CouiGlassBottomBar | H10b，Compose 玻璃底栏与 Skia 采样 | 共享布局、选择、配件和材质。边缘光、阴影、融合及系统手势仍须对照，不能认定完全一致 |
| 同文件 · rememberCouiGlassBarBackdrop | H10b，为底栏持有取样源 | 上游 JVM 绑定返回 null。需验证切页或拖动时取样源切换和释放 |
| 同文件 · rememberCouiPageBackdrop | H10b，向共享页面提供取样源 | 只承担原有页面背景接口，检查父子页面叠加 |
| 同文件 · rememberSkiaPage | H10b，创建并组合 Backdrop 图层 | 上游 Android 使用 RenderEffect 和 AGSL。待共享 Skiko 后端可用后合并，不能只内联函数减数 |
| [Dialer.ohos.kt](client/src/ohosMain/kotlin/Dialer.ohos.kt) · rememberPhoneDialer | H14b，向拨号盘交接号码 | 不自动拨出，待测无处理器及格式处理。失败提示已共用，宿主只返回结果 |
| [Haptics.ohos.kt](client/src/ohosMain/kotlin/Haptics.ohos.kt) · rememberHaptics | H14a，映射触感类别 | 共用开关，待验证静音和无振动器 |
| [HeroImageApi.ohos.kt](client/src/ohosMain/kotlin/HeroImageApi.ohos.kt) · rememberHeroImagePicker | H11b，背景图选择 | 仅此入口请求一张，底层接收数量。背景图编码与其他 Skia 端共用。待测选图取消和授权撤销 |
| [KeepScreenOn.ohos.kt](client/src/ohosMain/kotlin/KeepScreenOn.ohos.kt) · KeepScreenOn | H14d，窗口常亮 | 随组合释放，待测多请求重叠、退后台和窗口销毁 |
| [PhoneApp.kt](client/src/ohosMain/kotlin/PhoneApp.kt) · PhoneApp | H01，根组件仍有重复装配 | **未通过**。入口仍分发部分路由，设置已共用更新日志，课表源列表仍为空。需要继续共享根导航和能力接线，不能以测试通过代替 |
| [PlatformSystemBars.ohos.kt](client/src/ohosMain/kotlin/PlatformSystemBars.ohos.kt) · PlatformSystemBars | H04a，系统栏颜色 | 随主题转发明暗值，待测前台恢复和动态换色 |
| [Share.ohos.kt](client/src/ohosMain/kotlin/Share.ohos.kt) · rememberShareLink | H13d，系统分享面板 | 正文拼接已共用，待测取消和无目标应用 |
| [SmallestScreenWidth.ohos.kt](client/src/ohosMain/kotlin/SmallestScreenWidth.ohos.kt) · smallestScreenWidthDp | H04a，按窗口短边折算 dp | 窗口短边与设备配置可能不同，待测旋转、分屏、键盘变化。若框架提供等价配置则替换 |
| [TextFile.ohos.kt](client/src/ohosMain/kotlin/TextFile.ohos.kt) · rememberPickTextFile | H12a，选择 UTF-8 文本 | 共用读取失败文案，选中文本受 2 MiB 限制。日历复用读取通道，限 5 MiB |
| 同文件 · rememberSaveTextFile | H12a，另存文本 | 名称取自调用方，保存结果文案已共用。待测取消和磁盘满 |
| [Index.ets](host/entry/src/main/ets/pages/Index.ets) · @Entry | H01，系统页面入口 | 挂载 CPF 控制器，保留系统要求的入口声明 |
| 同文件 · @Component | H01/H02，ArkUI 宿主 | 承载控制器和系统视图。仍须检查桥接命令与窗口实例的隔离 |
| 同文件 · Web | H09a，ArkWeb 内容区域 | 验证共享控件、跳转策略、回退与 Cookie 隔离。不得用网页填补缺失的原生路由 |

先前移除的 Markdown、代码高亮、液体背景以及本轮移除的 PhoneHome 均不再登记。新增能力须单独核对授权，不能通过调整扫描范围或增加白名单使检查通过。
