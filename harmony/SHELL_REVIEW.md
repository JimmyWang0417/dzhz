# 鸿蒙薄壳例外逐项核对

[例外表](tests/policy/shell-exceptions.txt)登记了 5 处需要人工判断的调用。它只覆盖检测脚本识别的模式，不统计独立路由、业务类或空实现。下表按检测条目逐一对应。保留平台绑定仍须通过设备回归。

| 位置与符号 | 审批和当前用途 | 边界、缺口与移除条件 |
| --- | --- | --- |
| [CouiGlassBarSeam.ohos.kt](client/src/ohosMain/kotlin/CouiGlassBarSeam.ohos.kt) · rememberCouiPageBackdrop | H10b，向共享页面提供取样源 | 组合 Skia 父子图层。Android 原生材质使用 RenderEffect 和 AGSL，待共享 Skiko 后端可用后再合并 |
| [PhoneApp.kt](client/src/ohosMain/kotlin/PhoneApp.kt) · PhoneApp | H01，根组件仍有重复装配 | **未通过**。入口仍分发部分路由，已共用访客设置和社区入口，课表源选项、请求与回退已共用。需要继续共享根导航和能力接线，不能以测试通过代替 |
| [Index.ets](host/entry/src/main/ets/pages/Index.ets) · @Entry | H01，系统页面入口 | 挂载 CPF 控制器，保留系统要求的入口声明 |
| 同文件 · @Component | H01/H02，ArkUI 宿主 | 承载控制器和系统视图。仍须检查桥接命令与窗口实例的隔离 |
| 同文件 · Web | H09a，ArkWeb 内容区域 | 验证共享控件、跳转策略、回退与 Cookie 隔离。不得用网页填补缺失的原生路由 |

## 累计移除的 13 条记录

移除的依据是多端现在执行相同的 Compose 代码。平台仍负责系统调用。检查器和批准范围没有放宽。

| 范围 | 共享入口 | 仍需设备核对 |
| --- | --- | --- |
| H10b，1 条 | [玻璃底栏](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/MobileGlassNavigation.kt) 统一底栏内容、选择与配件位置，鸿蒙提供取样图层 | 边缘光、融合、手势与滚动时的更新 |
| H10b，2 条 | [共享外壳](../core/src/commonMain/kotlin/com/xjtu/toolbox/shell/AppShell.kt) 统一管理玻璃底栏采样层，移除鸿蒙的 rememberCouiGlassBarBackdrop 和 rememberSkiaPage | 经典底栏及侧栏不录制底栏背景。待验页面叠加、切换样式和退出释放 |
| H04a、H14d，3 条 | [窗口宽度和常亮](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/platform/SkikoWindow.kt)、[系统栏](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/theme/PlatformSystemBars.skiko.kt) | 旋转、键盘、分屏、切后台及窗口重建。手机按窗口短边计算 |
| H11b、H12a，3 条 | [文件回调和保存结果](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/platform/SkikoFiles.kt)、[主页选图](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/components/SkikoHeroPicker.kt) | 取消、文件权限和磁盘满。主页选一张，底层仍支持传数量 |
| H13d、H14b，2 条 | [分享和拨号](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/platform/SkikoHandoff.kt) | 只预填拨号，取消分享不复制。待测系统返回和无处理器 |
| H14a，1 条 | [共享触感](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/Haptics.kt) | 系统静音、开关、无振动器 |
| H10a，1 条 | [共享头像](../shared/designsystem/src/skikoMain/kotlin/com/xjtu/toolbox/ui/components/JiaoxiaoxiAvatar.skiko.kt) | 授权版显示原图。缺图使用 Android 原有圆底，不再由鸿蒙另画印章 |

剩余 1 条玻璃接口需要真实的 Skia 图层和采样。直接套用桌面空实现会关闭玻璃效果。3 条 ArkUI 声明承载 CPF 和应用内网页。根入口仍需把两端页面依赖和状态管理统一后再撤销例外。不能靠移动文件或取消检查消除这些记录。
