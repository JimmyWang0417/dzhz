# 鸿蒙薄壳例外逐项核对

[例外表](tests/policy/shell-exceptions.txt)当前登记了 3 处需要人工判断的调用。移除调用时同步收减对应例外。检查按文件、类型和次数与历史基线对照，不能用删掉的条目抵扣另一处新增调用。它只覆盖检测脚本识别的模式，不统计独立路由、业务类或空实现。下表按检测条目逐一对应。保留平台绑定仍须通过设备回归。

| 位置与符号 | 审批和当前用途 | 边界、缺口与移除条件 |
| --- | --- | --- |
| [Index.ets](host/entry/src/main/ets/pages/Index.ets) · @Entry | H01，系统页面入口 | 挂载 CPF 控制器，保留系统要求的入口声明 |
| 同文件 · @Component | H01/H02，ArkUI 宿主 | 承载控制器和系统视图。仍须检查桥接命令与窗口实例的隔离 |
| 同文件 · Web | H09a，ArkWeb 内容区域 | 验证共享控件、跳转策略、回退与 Cookie 隔离。不得用网页填补缺失的原生路由 |

## 累计移除的 15 条记录

移除的依据是多端现在执行相同的 Compose 代码。平台仍负责系统调用。检查器和批准范围没有放宽。

| 范围 | 共享入口 | 仍需设备核对 |
| --- | --- | --- |
| H01，1 条 | [页面登记表](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePageCatalog.kt)和[主界面外壳](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileMainShell.kt)由两端调用。鸿蒙入口挂载 [MobileApplication](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileApplication.kt)，移除 PhoneApp 根组件 | 返回、重入、手势取消、切号销毁及草稿隔离 |
| H10b，1 条 | [Skiko 页面采样](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/glass/SkikoPageBackdrop.kt) 共用采样源与父层组合，复用录制图层作为页面键。鸿蒙只声明支持，桌面和网页保持关闭 | 壁纸切换、跨页面叠加与图层释放 |
| H10b，1 条 | [玻璃底栏](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/MobileGlassNavigation.kt) 统一底栏内容、选择与配件位置，鸿蒙提供取样图层 | 边缘光、融合、手势与滚动时的更新 |
| H10b，2 条 | [共享外壳](../core/src/commonMain/kotlin/com/xjtu/toolbox/shell/AppShell.kt) 统一管理玻璃底栏采样层，移除鸿蒙的 rememberCouiGlassBarBackdrop 和 rememberSkiaPage | 经典底栏及侧栏不录制底栏背景。待验页面叠加、切换样式和退出释放 |
| H04a、H14d，3 条 | [窗口宽度和常亮](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/platform/SkikoWindow.kt)、[系统栏](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/theme/PlatformSystemBars.skiko.kt) | 旋转、键盘、分屏、切后台及窗口重建。手机按窗口短边计算 |
| H11b、H12a，3 条 | [文件回调和保存结果](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/platform/SkikoFiles.kt)、[主页选图](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/components/SkikoHeroPicker.kt) | 取消、文件权限和磁盘满。主页选一张，底层仍支持传数量 |
| H13d、H14b，2 条 | [分享和拨号](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/platform/SkikoHandoff.kt) | 只预填拨号，取消分享不复制。待测系统返回和无处理器 |
| H14a，1 条 | [共享触感](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/Haptics.kt) | 系统静音、开关、无振动器 |
| H10a，1 条 | [共享头像](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/components/JiaoxiaoxiAvatar.skiko.kt) | 授权版显示原图。缺图使用 Android 原有圆底，不再由鸿蒙另画印章 |

[日程布局](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileStandalonePage.kt)与[账号管理入口](../feature/account/src/commonMain/kotlin/com/xjtu/toolbox/account/AccountManagerScreen.kt)已由两端共用。[页面入口](../core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobileRouteEntry.kt)共用登录与缓存判断、固定子页的横向安全区和底栏留白。付款码与页面复用同一账号绑定，付款码仍以弹窗显示。

Android 经 AppNavHost 安装登记表，鸿蒙单窗口按同一份登记表直接展示。两端展示方式仍有差异。PhoneApp.kt 仍提供会话和页面回调，需继续核对各项行为。原检查器与加强后的检查器均识别到下列三处系统绑定。

另外三处是系统宿主声明。Index.ets 的 @Entry 和 @Component 挂载 CPF 控制器，Web 提供系统网页内容区。保留检查，防止在宿主内新增业务控件或用网页替代原生页面。
