# 手机外壳

安卓、iOS、鸿蒙的手机界面共用一套外壳，在 `:core` 的 `commonMain`。各端只接自己的数据和系统能力。

桌面和网页的窗口结构不同，只共用最底下的 `AppShell`（`core/.../shell/`）。

## 从外到里

| 层 | 文件 | 管什么 |
|---|---|---|
| 窗口 | `main/MobileWindow.kt` | 导航、小岱、短提示的上下顺序；宽屏判断和界面风格往下传 |
| 导航 | `nav/MobileNavHost.kt` | 返回栈、放大转场、页面进退场时的遮挡和触摸、登录门禁、壁纸 |
| 跳转 | `main/AppRouter.kt` | 打开一页的唯一入口：切底栏、压栈还是弹付款码。能不能开的判断在 `shared/navigation` 的 `MobileRoutePolicy` |
| 主界面 | `main/MobileMainScreen.kt` | 底栏、顶栏、首页搜索、小岱球、返回键 |
| 移出底栏的页 | `main/StandalonePages.kt` | 日程、小岱、学辅压栈打开时的顶栏和留白 |
| 登录门禁 | `main/LoginGate.kt` | 要登录的页先进，在页面里等登录 |
| 登录失效 | `main/StayOnAuthExpiry.kt` | 进页面后登录失效的，留在原地重登一次，页面已有的内容不收起；什么都没有时显示原因和重试。登录不随界面中断；登不上或 30 秒内又失效就停下，只有用户重试才再登。桌面共用 |
| 公告 | `main/LaunchBulletins.kt` | 首页公告条、启动弹框、投票，和消息收纳对账 |
| 首页 | `home/MobileHomeTab.kt` | 首页接上搜索和设置抽屉；连接状态、余额和考试那两块怎么写 |

## 各端要接什么

| 接口 | 内容 | 安卓的实现 |
|---|---|---|
| `AppRouterHost` | 有没有网、有没有账号、记使用次数 | `app/.../main/AndroidRouterHost.kt` |
| `SiteLoginHost` | 会话在不在、登录某个站点 | `app/.../auth/AppLoginState.kt` |
| `MobilePageHost` | 上一条，加上是不是演示账号 | `AppPageDeps`（`app/.../nav/AppNavHost.kt`） |
| `mobilePage<路由>` | 登记这一端打得开的子页，只写页面内容 | `appPageEntries`（同上） |
| `MobileTabPages` | 底栏五格的内容 | `app/.../main/MainScreen.kt` |
| `MobileSearchHost` | 搜索里的 WebVPN、插件入口，和一起查的目录（官方服务、地图、黄页） | 同上 |
| `LaunchUpdateHost` | 应用更新 | `app/.../main/LaunchNotices.kt` |
| `HomeHost` | 首页数据 | `app/.../home/AppHomeHost.kt` |
| `PidaiStageEnv` | 小岱读界面文字、截图 | `app/.../main/AndroidPidaiStage.kt` |

屏幕圆角由各端读出来，以像素传给 `MobileNavHost` 和 `MobileMainScreen`；读不到传 0。

## 加一个页面

页面、ViewModel 和取数写在公共层，再到下面几处登记：

| 端 | 位置 | 做什么 |
|---|---|---|
| 公共 | `shared/navigation/.../nav/AppRoute.kt` | 声明路由；不带参数的加进 `simpleRoutes`，带参数的在 `appRouteOf` 里解析 |
| 公共 | `shared/navigation/.../home/AppServices.kt`、`feature/home/.../HomeIcons.kt` | 要在首页和搜索里出现的，写名称、分类和图标 |
| 安卓 | `app/.../nav/AppNavHost.kt` 的 `appPageEntries` | `page<路由>`，接数据 |
| iOS | `ios/.../IosPages.kt`、`IosShell.kt` | `page<路由>()`，在 `IosPage` 加分支，并加进 `IOS_OPENABLE_ROUTE_IDS`；暂时做不了的写 `unsupported<路由>()` |
| 桌面 | `desktop/.../ToolboxDesktopApp.kt` | 在 `DesktopPage` 那几组 `when` 里加分支，并加进 `DESKTOP_SUPPORTED_ROUTES`；暂时做不了的写 `NotPortedScreen` |
| 网页 | `web/.../ToolboxWebApp.kt`、`WebSupport.kt` | 在 `AppPage` 那几组 `when` 里加分支，并加进 `openableRouteTypes`；暂时做不了的在 `WebSupport` 文件头写明原因 |

iOS 的插件运行页和 Web 页使用已安装插件的 ID，由 `PluginHomeServices.kt` 提供入口，`IosHome.kt` 将这些路由加入首页可打开的名单。插件详情和工具从其他页面带参数进入，在 `RouteRegistrationGuardTest.iosOpenedFromPages` 登记。

漏登记由测试拦下：安卓、iOS 是 `RouteRegistrationGuardTest`，桌面是 `DesktopRouteCoverageJvmTest`，网页是 `WebRouteCoverageTest`。`AppServices`、图标和桌面的 `DESKTOP_SUPPORTED_ROUTES` 没有测试，要自己看；最后一项漏了，桌面首页不显示入口。

## 约定

- 关掉侧滑返回的页面只在 `MobileNavHost.kt` 的 `noSwipeBack` 里写一份。
- 没用 `mobilePage` 登记的路由，这一端就打不开；从首页等处进来前要先按路由筛掉入口。
- 外壳里不判断平台。某一端才有的东西（一镜到底、剪贴板提醒、插件覆盖层）从参数传进来。
