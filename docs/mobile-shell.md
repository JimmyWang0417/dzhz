# 手机外壳

安卓、iOS、鸿蒙的手机界面共用一套外壳，在 `:core` 的 `commonMain`。各端只接自己的数据和系统能力。

桌面和网页的窗口结构不同，只共用最底下的 `AppShell`（`core/.../shell/`）。

共享控件与交互见[界面约定](ui-guidelines.md)。鸿蒙端的 Ktor 会话、原生宿主和桥接边界见[鸿蒙适配](skills/dzhz-harmonyos/SKILL.md)。

## 从外到里

| 层 | 文件 | 管什么 |
|---|---|---|
| 窗口 | `main/MobileWindow.kt` | 导航、小岱、短提示的上下顺序；宽屏判断和界面风格往下传 |
| 导航 | `nav/MobileNavHost.kt` | 返回栈、放大转场、页面进退场时的遮挡和触摸、登录门禁、壁纸 |
| 跳转 | `main/MobileAppRouter.kt` | 打开一页的唯一入口：切底栏、压栈还是弹付款码。能不能开的判断在 `shared/navigation` 的 `MobileRoutePolicy` |
| 主界面 | `main/MobileMainScreen.kt` | 底栏、顶栏、首页搜索、扫一扫浮层、小岱球、返回键 |
| 移出底栏的页 | `main/StandalonePages.kt` | 日程、小岱、学辅压栈打开时的顶栏和留白 |
| 登录门禁 | `main/MobileLoginGate.kt` | 要登录的页先进，在页面里等登录 |
| 公告 | `main/LaunchBulletins.kt` | 首页公告条、启动弹框、投票，和消息收纳对账 |
| 首页 | `home/MobileHomeTab.kt` | 首页接上搜索和设置抽屉；连接状态、余额和考试那两块怎么写 |

## 各端要接什么

| 接口 | 内容 | 安卓侧对应入口 |
|---|---|---|
| `AppRouterHost` | 有没有网、有没有账号、记使用次数 | `app/.../main/AppRouter.kt` |
| `SiteLoginHost` | 会话在不在、登录某个站点 | `app/.../auth/AppLoginState.kt` |
| `MobilePageHost` | 上一条，加上是不是演示账号 | `AppPageDeps`（`app/.../nav/AppNavHost.kt`） |
| `mobilePage<路由>` | 登记这一端打得开的子页，只写页面内容 | `appPageEntries`（同上） |
| `MobileTabPages` | 底栏五格的内容 | `app/.../main/MainScreen.kt` |
| `MobileSearchHost`、`MobileScan` | 搜索里的 WebVPN 和插件入口、扫码页 | 同上 |
| `LaunchUpdateHost` | 应用更新 | `app/.../main/LaunchNotices.kt` |
| `HomeHost` | 首页数据 | `app/.../home/AppHomeHost.kt` |
| `PidaiStageEnv` | 小岱读界面文字、截图 | `app/.../main/AndroidPidaiStage.kt` |

屏幕圆角由各端读出来，以像素传给 `MobileNavHost` 和 `MobileMainScreen`；读不到传 0。

## 约定

- 关掉侧滑返回的页面只在 `MobileNavHost.kt` 的 `noSwipeBack` 里写一份。
- 没用 `mobilePage` 登记的路由，这一端就打不开；从首页等处进来前要先按路由筛掉入口。
- 外壳里不判断平台。某一端才有的东西（一镜到底、剪贴板提醒、插件覆盖层）从参数传进来。
