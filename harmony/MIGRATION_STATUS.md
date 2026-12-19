# 鸿蒙薄壳迁移进度

**当前阶段为共享代码合并，尚未完成整体验收。** 2026-12-19 更新。本页记录 [f9e712ee8](https://github.com/JimmyWang0417/dzhz/commit/f9e712ee8ed1f827ad854fe9944fa45d8f16de18) 的源码状态。行号链接固定到该版本，后续改动以新的核对记录为准。

| 核对维度 | 结果 | 如何理解 |
| --- | --- | --- |
| [路由定义](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/AppRoute.kt) | 58 种 | 包括弹层、带参数的详情页和插件页。底栏「我的」与首页搜索另列 |
| 有处理路径 | 56 / 58，96.6% | 含功能不全的页面、普通网页和弹层。不能据此计算薄壳完成率 |
| 受限入口 | 2 / 58 | Plugin、PluginTools 仍依赖 DEX。仅显示限制，未计入接通 |
| 全部操作通过鸿蒙设备回归 | 本版本暂无逐条通过记录 | 旧版本的登录、冷启动与课表反馈不替代本版验收 |
| [薄壳例外清单](tests/policy/shell-exceptions.txt) | [4 条逐项核对](SHELL_REVIEW.md) | 包括平台绑定和历史差异。条数不等于缺失页面数，列入例外也不代表获得批准 |

## 距离薄壳还有哪些工作

1. **根页面和导航。** [手机端入口](client/src/ohosMain/kotlin/PhoneApp.kt) 仍有 1292 行。两端已共用登录门禁、部分路由策略、24 个校园页面、8 个游戏入口以及社区列表、帖子、反馈的分发。其余不少页面仍在 Android 与鸿蒙分别装配。验收时要检查上游修改页面后是否还需单独改鸿蒙分支。
2. **数据和状态。** [Campus.kt](client/src/commonMain/kotlin/Campus.kt) 只保留通用传输、登录过期异常及思源传输转接。教务课表与教材报表已移到共享层。思源待办的请求、解析和截止历史已共用。仍需消除其他站点的重复请求和缓存规则。
3. **界面和构建。** [底栏布局](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/MobileGlassNavigation.kt)与[顶栏渐变](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/glass/coui/MobileTopBarTint.kt)已共用。摘要已复用共享 Markdown 解析。社区正文与小岱回复使用共享渲染组件。JVM、Wasm 和鸿蒙共用 Skiko 页面采样入口，只有鸿蒙启用该图层。Android 保留原生材质，图片加载仍有平台实现。头像统一由共享组件绘制，授权选项只控制资源，缺图沿用 Android 的圆底。逐条区分必要系统适配与重复界面，检查 [构建选源](client/build.gradle.kts) 和 [MIUIX 兼容处理](miuix.gradle.kts)。不扩大例外表。
4. **验收。** 功能和架构收敛后，按[设备验收说明](README.md#模拟器验收)核对包、提交与 ABI。只在鸿蒙运行设备测试。分开记录访客、登录、离线、权限拒绝、进程恢复和切号结果。真实提交、领取、支付不由自动化代办。

**网络选型。** 鸿蒙仍用 Ktor Curl。本轮仅在隔离环境验证了 `shared:http`。JVM 对照原版通过 29/33 项，修补后通过 33/33 项，其中 14 项涉及重定向。原 Okio 依赖没有匹配的鸿蒙构件，改用 kotlinx-io 的试验版通过 ARM64 链接。另两项检查确认，默认跟跳在跨端口时可能重发 POST，关闭跟跳可避免重发，试验适配器还会缓冲整个响应。接入前需保留现有逐跳校验，并验证流式读取、取消和账号隔离。

## 近期进展与证据

| 提交 | 改动 | 仍需检查 |
| --- | --- | --- |
| [f9e712ee8](https://github.com/JimmyWang0417/dzhz/commit/f9e712ee8ed1f827ad854fe9944fa45d8f16de18) | 两端共用教材阅读器，本地 PDF 跳过在线会话。扫码页和图书馆扫码共用账号检查，切号时重建确认页 | 已测本地与在线教材门禁，静态检查扫码入口。待验相机释放、锁库、切号和座位跳转 |
| [bf1868f87](https://github.com/JimmyWang0417/dzhz/commit/bf1868f87e5690f0142872f9a6d5be7eec024aca) | 两端共用小岱独立页顶栏与全屏覆盖层。会话侧栏和设置由页面外层承载，返回按钮沿用原有面板规则 | 已测标题按钮清理与页面隔离，待验侧栏覆盖、键盘和返回手势 |
| [05cf9ac3a](https://github.com/JimmyWang0417/dzhz/commit/05cf9ac3a6e05728521578c17b94b81b05d53291) | 独立页、固定到底栏的子页共用登录判断和缓存放行规则。固定页安全区处理取自 Android，付款码和普通页面绑定同一套会话接口 | 已测同号重建会话、切换站点、免登录入口不读账号或网络。待验底栏留白、验证码及付款码弹窗 |
| [ca0483894](https://github.com/JimmyWang0417/dzhz/commit/ca048389455ed6ba7a353a81a55bd9b5ed18c88d) | 共用 Skiko 页面取样源，移除一条玻璃例外，补查 ArkUI 页面构建部分 | JVM 已测壁纸切换、图层复用及退出释放，待验鸿蒙渲染 |
| [3f6d4bc68](https://github.com/JimmyWang0417/dzhz/commit/3f6d4bc6817bf413fbc53779ed882e4e13b6b9d5) | 共用日程标题、滚动与编辑器布局，统一账号管理入口的可用性判断 | 待验日程滚动、系统日历和账号切换 |
| [4532d2b0d](https://github.com/JimmyWang0417/dzhz/commit/4532d2b0d2c3c8c940f2c8ad5a599a01d267ed3f) | 日程、手账和在修课程共用课表来源规则。鸿蒙只注入 WebVPN 编解码能力，由数据层分隔教材、场馆和智慧教室会话 | 已测历史学期回退、取消、切号、门户换票和按周查询，待校方实测 |
| [23b64cde4](https://github.com/JimmyWang0417/dzhz/commit/23b64cde4bb1d2e3fc9ac79c3818bd0175a8f438) | 个人页共用登录提交、等待和错误状态 | 已测连续提交、取消、失败和重试，待验输入法与真实校方认证 |
| [64f114985](https://github.com/JimmyWang0417/dzhz/commit/64f114985a5af2ae8b32e041ca4642faa948ddc4) | 插件管理和详情共用分发，教材两入口共用初始页签与阅读器跳转 | 未增加插件执行能力，待验页面恢复 |
| [73e84d05a](https://github.com/JimmyWang0417/dzhz/commit/73e84d05a39194df6e2cf7f476cbbcfdbcf99dd2) | 两端共用玻璃底栏组合、选择和配件位置，移除一条例外 | 待验手势、图层与视觉效果 |
| [cdec3a063](https://github.com/JimmyWang0417/dzhz/commit/cdec3a0631d6a9c7cdef26406db0c8c793925ca5) | 7 次提交统一底栏取样生命周期、思源入口、登录门禁、浏览器偏好和视口、图书馆分发、体育和手账的学籍回退。删除 2 条玻璃例外 | 待验转场采样、思源认证回跳、切号与网页隔离。鸿蒙仍缺 Android 的思源网页会话预热 |
| [4668d5f2d](https://github.com/JimmyWang0417/dzhz/commit/4668d5f2da9cc105e299b899acb96da6200080d8) | 官方服务按需复用校方 HTTPS 校园网判断，失败时保留手选 | 已测超时、取消、异常和校内外响应，待设备切网与回跳验证 |
| [878c1f162](https://github.com/JimmyWang0417/dzhz/commit/878c1f162d60545b155e1bc74a52518c5c95bd18) | 玻璃底栏按共享顺序采样可见正文。两页重叠时不再回退到整个窗口 | 已测顺序、去重和释放，待比对拖动和返回动画 |
| [706623c48](https://github.com/JimmyWang0417/dzhz/commit/706623c4820f0c1901775f33d2b08da76861d4cc) | 图书馆和空教室共用首次提示判定，保留旧版已读状态 | 已测旧键、独立标记、演示及恢复 |
| [f94fec753](https://github.com/JimmyWang0417/dzhz/commit/f94fec7531fe11a4d8bb8892bf40e365274e1c28) | 资源授权只影响素材。三个 Skiko 目标共用头像，缺图和 Android 共用圆底 | 不含头像的 ARM64 编译通过，含头像的包按源文件校验 |
| [2fde04626](https://github.com/JimmyWang0417/dzhz/commit/2fde04626a3f02897a826f5729946ababb4c257c) | 合并触感语义分发和拨号、分享的调用与结果处理 | 拨号失败不自动复制。待测静音、取消及无可用应用 |
| [5602f3201](https://github.com/JimmyWang0417/dzhz/commit/5602f320168943b5a03e21e0ff25d6932ab9aa84) | 共用文本和图片选择的生命周期、回调及保存结果 | 已测取消、空文本、迟到结果、重组后回调及保存提示 |
| [3c7df02a9](https://github.com/JimmyWang0417/dzhz/commit/3c7df02a9354a0ee9b154d8f10df6c25639f5b5f) | 共用系统栏、窗口宽度和常亮请求生命周期，鸿蒙只接窗口能力 | 已测手机旋转、双持有者、切窗与销毁，待核对设备前后台 |
| [eac402fbd](https://github.com/JimmyWang0417/dzhz/commit/eac402fbd1556b10c4824bda351dcae48088b7e3) | 共用社区、帖子和反馈分发。反馈页不初始化 GitHub 登录 | 只在用户勾选时提供诊断字段，待验拒权和回跳 |
| [b1f33e3a7](https://github.com/JimmyWang0417/dzhz/commit/b1f33e3a7db14dc9719ca88672f6ebaaa6524c8a) | 共用访客设置和账号设置选择规则，切换模式时释放旧页面 | 已测访客、登录及演示判定，鸿蒙未补齐演示入口 |
| [7696014f3](https://github.com/JimmyWang0417/dzhz/commit/7696014f3a07c10b4010be9bb067e5697bbc9220) | 系统通知显式传递目标应用、模块与入口名称，避免 ArkTS 隐式类型转换 | 设备待验通知回跳 |
| [d8620042d](https://github.com/JimmyWang0417/dzhz/commit/d8620042dc17404988fd53b503ec922a0eb968c3) | 打包时为 Hvigor 分配独立目录，避免项目路径中的空格被当成 CMake 参数分隔符 | 仅交付 ARM64 手机未签名包 |
| [2c6353274](https://github.com/JimmyWang0417/dzhz/commit/2c6353274b0132dcfde0a17ca693f76edb499ffb) | 直接编译 MIUIX 同版圆角组件源码包，删除按行截取 Gradle 的命令和检查器里的特例。7 份编译输入与原始实现一致 | 其余 MIUIX 兼容改动见[依赖说明](DEPENDENCIES.md) |
| [620c0ec86](https://github.com/JimmyWang0417/dzhz/commit/620c0ec868054a1a32b37846a4711c64579b487c) | 拨号盘返回打开结果，失败提示由共享代码处理。鸿蒙宿主不再自行弹提示 | 无电话应用、取消和退后台 |
| [57e16a50f](https://github.com/JimmyWang0417/dzhz/commit/57e16a50fdd091339d9de3b7e2d09540b340e3b9) | 鸿蒙、桌面和 Web 共用 Skia 原图解码、尺寸读取、缓存预算和背景图编码 | 鸿蒙保留原像素上限。设备待验大图和选图取消 |
| [c2d849b66](https://github.com/JimmyWang0417/dzhz/commit/c2d849b663584e8a67b5273d9a90e87dc4bbc3f8) | 设置共用 77 个版本的更新条目，桌面不再复制 Kotlin 源码，发布检查改读共享数据 | 不涉及鸿蒙签名、安装和商店发布 |
| [1f589157e](https://github.com/JimmyWang0417/dzhz/commit/1f589157ec92f3117ec070557ad8dedce5d218ad) | 共用底栏目标解析、访客教材页、书架筛选和 PDF 导入结果处理。详情页保留原参数 | 返回时的高亮、导入取消和文件授权 |
| [710d85b3c](https://github.com/JimmyWang0417/dzhz/commit/710d85b3c81f196aeca769c02a3a14f22d67ef39) | 玻璃底栏共用明暗两套材质参数，去掉鸿蒙单独设置的模糊、折射和饱和度 | 设备对照边缘、阴影和拖动融合 |
| [cd1911ebf](https://github.com/JimmyWang0417/dzhz/commit/cd1911ebfaa37670ba530bdac7183eeb4fd734f7) | 布局文件与日历导入共用读取通道，文件名和分享正文取自共享层 | 文件选择器和取消 |
| [f2d5c4192](https://github.com/JimmyWang0417/dzhz/commit/f2d5c4192451ec4f1bf02b99d53f55f57bcd4cf7) | 按对象身份隔离可重入锁，文件事务按文件串行 | 跨进程竞争和中断 |
| [60733d6eb](https://github.com/JimmyWang0417/dzhz/commit/60733d6eb373243ea7079346cc6e74eafc129b4e) | 首页课表、速览与生命周期共用，删除独立 PhoneHome 和对应例外，19 → 18 | 切号、后台恢复和日历权限变化 |
| [e216c3c13](https://github.com/JimmyWang0417/dzhz/commit/e216c3c1304bb9e7e40b6b71dbf4ac5f259b0f5e) | 直接编译上游社区正文、小岱 Markdown、公式及高亮，合并液体背景入口。撤销三条例外，22 → 19。 | 20 份字体已校验。图片重试、缩放、公式和动效待上机 |
| [1298bf52f](https://github.com/JimmyWang0417/dzhz/commit/1298bf52f4169ba6e41cde135abc6cfc7dbd0273) | 智能卡片共用本地考勤时间、消费、座位与通知提示规则。未新增后台考勤访问。 | 仍需核对设备刷新和切号 |
| [e36d82dd4](https://github.com/JimmyWang0417/dzhz/commit/e36d82dd44f1f4806ac839300d8f23cf5da728c5) | 社区列表和收纳公告使用上游 Markdown 摘要，保留各自的图片说明选项。 | 正文富文本仍待接通 |
| [4a31ecb62](https://github.com/JimmyWang0417/dzhz/commit/4a31ecb62c205d1aa045ba52a3756ce589b40b28) | 账号和页面使用 Lifecycle 的 rememberViewModelStoreOwner，删除鸿蒙自建 PageOwner 和对应例外 | 已验证组合内重排、移除、换号和同账号换会话，设备恢复待验 |
| [3475153f9](https://github.com/JimmyWang0417/dzhz/commit/3475153f9069e6ebd46b89eddee0b841d02d74c2) | 共享目录决定长按菜单的默认入口、标题和顺序。打包时生成系统声明，校验 HAP 内的实际内容 | 鸿蒙长按菜单不支持按用户顺序重排，设备点击待验 |
| [2ad334a2f](https://github.com/JimmyWang0417/dzhz/commit/2ad334a2f3d0d39499c5d6cb5fc96a6d3633c86d) | 手机首页共用学期、自建课程、系统日历合并与去重。共享窗口决定日历查询范围 | 待验切号和日历撤权 |
| [c6b8f1cf7](https://github.com/JimmyWang0417/dzhz/commit/c6b8f1cf7458e637d270e49645455794a6300b54) | 共享层生成通知任务。鸿蒙按编号批量登记、取消，按任务结果刷新卡片。未增加后台账号访问 | 待验系统延迟、进程重建和取消 |
| [6f268f51d](https://github.com/JimmyWang0417/dzhz/commit/6f268f51d1c84ee739698e237cdcd9ad17035092) | 首页复用饭点、空堂提示与显示优先级。系统日历只参与下一项 | 校园卡快照仅在当前会话可用。自动勿扰仍暂缓 |
| [907de1cf3](https://github.com/JimmyWang0417/dzhz/commit/907de1cf3632b47b403a3ff13f117163a9cb0288) | 智能卡片复用前台考勤查询结果，按账号和本研身份隔离当天有效刷卡。删号时仅清理归属明确的旧缓存 | 后台主动查询未启用，待验跨日与切号 |
| [d10b16338](https://github.com/JimmyWang0417/dzhz/commit/d10b163386639396ec5d12d401e562f3f686d245) | 智能卡片读取共享调课摘要，按账号区分含标点的编号。旧的歧义缓存不用于新账号的变更比较 | 特殊编号首次读取需重建基线，待验切号和删号 |
| [539d7e93d](https://github.com/JimmyWang0417/dzhz/commit/539d7e93dcf7ee84b828166f56645505117f439d) | 桌面课表共用日历开关、查询时间范围和自建日程去重。系统卡片不申请权限 | 待验系统延迟刷新、撤权、移除和多实例翻页 |
| [cc754d728](https://github.com/JimmyWang0417/dzhz/commit/cc754d728e3fa66e293a86b4e0471fa860594687) | 共用考场显示开关，默认关闭。旧系统按卡片编号和类型刷新。智能卡片复用原仲裁和布局规则。可翻页卡片共用选择与排序，复用日程、待办、余额模板 | 待验桌面操作、切号、尺寸与系统调度。智能卡片的座位操作和主动查询尚未接入 |
| [97331bbfc](https://github.com/JimmyWang0417/dzhz/commit/97331bbfc164a66f82b7a8d90591f644a58bd66a) | 日程卡片共用选日、周次、考试、节假日和自建日程规则 | 待接系统日历叠加和考场显示设置，待验桌面翻页、跨天、切号及列表滚动 |
| [3b81616fe](https://github.com/JimmyWang0417/dzhz/commit/3b81616fe7ad9215ecd08c1c7b9c354e86fd825b) | 校园卡和待办复用金额、日期、课程颜色和跳转规则。系统按已添加的卡片读取本地快照 | 待验添加、移除、切号、锁库、跨天和定时刷新 |
| [e08d201d5](https://github.com/JimmyWang0417/dzhz/commit/e08d201d56f7f2daf233d095a1af1f32962c49ac) | 教务通知卡片复用所选栏目、跨天日期、标题和跳转。个人档案与好友匹配共用路由分发 | 待验桌面添加、尺寸、跨天、移除及切号后扫码回执 |
| [eaa7ee616](https://github.com/JimmyWang0417/dzhz/commit/eaa7ee616471663a37102e946bf9e4f5a87498ca) | Gradle、CI、下载和安装校验统一为 ARM64 手机。逐个检查所有原生库的目录和 ELF 头 | 本地打包通过，云工作流和设备待验 |
| [333b1e765](https://github.com/JimmyWang0417/dzhz/commit/333b1e76547071821350e678d667b862532b17f6) | 校园卡与收纳纳入共享分发，校园卡跟随实时玻璃风格。思源首页共用最新学期筛选、活动排序和截止刷新，移除收纳页的独立待办请求与页面例外 | 待验首页到活动详情、课表截止联动、校园卡切换样式。鸿蒙收纳仍有补读首批思源消息的独立逻辑 |
| [05a7d3233](https://github.com/JimmyWang0417/dzhz/commit/05a7d3233bf2b32cbc62772e9124ab319c185b80) | 考勤、评教和第二课堂共用页面、跳转和数据源缺失时的返回规则。宿主提供会话、缓存与定位 | 待验切换账号、定位取消和评教结果回写 |
| [618385ebf](https://github.com/JimmyWang0417/dzhz/commit/618385ebf9bd358c8e8a544ff11395d410977e84) | 手账两端共用默认开启的音乐开关、选曲、播放地址校验和前后台暂停。鸿蒙复用系统播放器 | 待验真实歌曲可用性、系统中断和前后台切换，报告网页仍离线 |
| [66f84da42](https://github.com/JimmyWang0417/dzhz/commit/66f84da4280a0fc6beb1b3302fbd8223c934cc9f) | 学期与年度手账共用导出顺序、长页分段、进度和复位。鸿蒙只取本机报告组件的图片，交给系统相册和分享面板 | 待验打码后成图、长页交界、系统取消、切号和接收方读图。未调用整屏截图 |
| [a689f2c11](https://github.com/JimmyWang0417/dzhz/commit/a689f2c1137f8b60b050cfb8fcff3f6dcfe443a3) | 首页公告、重要公告弹窗、投票和收纳同步共用同一控制器。离线且缓存缺失时保留收纳记录，异常响应不会当成有效空列表 | 待验证冷启动弹窗顺序、离线恢复、外链及切号。测试未实际投票 |
| [dccf48e65](https://github.com/JimmyWang0417/dzhz/commit/dccf48e65b156b869a1e0425f8e8f9f4a50a3a80) | 成绩、成绩单、学业进度、加餐券、快速考勤流水和场馆预订由共享校园路由分发。成绩单入口、加餐券摘要回写和场馆回跳由同一处决定 | 原生来源、保存和 WebVPN 转换由各端提供。成绩报表仍缺，新版需验证返回与切号 |
| [212bcfa7c](https://github.com/JimmyWang0417/dzhz/commit/212bcfa7c384871740219494df42c9b068b74d42) | 教务通知接入系统延迟任务，后台只取公开来源，按账号交接最近一批通知 | 登记四小时周期，实际时机由系统决定。设备上仍须验证停止、冷启动、切号和权限撤回 |
| [7f6aaf726](https://github.com/JimmyWang0417/dzhz/commit/7f6aaf726a8c811ac3c0544a6a912b94041413ab) | H08a 通用文件锁、锁内重读与跨进程提交。沿用共享通知刷新和去重规则 | Linux 13 个并发写进程、持锁进程退出和锁失败用例通过。没有在联网期间持锁。跨文件中断恢复待鸿蒙验证 |
| [3913b3585](https://github.com/JimmyWang0417/dzhz/commit/3913b3585aaa0331bce1bc7822cc2f1dd609ab48) | 共用教务通知来源、关键词和摘要，接入前台刷新后的普通通知、问小岱草稿和可选标签 | 只在用户开启并配好模型时发送标题、来源和分类。设备授权、系统通知点击待验，当时尚未接入后台检查 |
| [a6551cf78](https://github.com/JimmyWang0417/dzhz/commit/a6551cf786c995e9f99ddc14b42cdd46eb175bd4) | 课表壁纸经相册确认后只读打开本次保存的图片，保留独立的存相册操作 | 查看器支持的操作因设备而异。仍由用户完成设置，图片不会自动更新 |
| [a2569768f](https://github.com/JimmyWang0417/dzhz/commit/a2569768f2ee63ff4b136bb1b19b5525d6f8a228) | 首页与收纳共用通知来源、首次基线、增量去重、摘要和缓存时限 | 校内通知推送、来源设置和后台调度待接入 |
| [14b4938db](https://github.com/JimmyWang0417/dzhz/commit/14b4938db166cfed5e19f3bc4353d33040535f79) | 删除共享蓝牙大厅遗留的 Android 专属导入，恢复通用 JVM 编译 | 真实双机联机仍待验 |
| [d43d91011](https://github.com/JimmyWang0417/dzhz/commit/d43d91011437d5f9d4288933a5ed9b500e76ce01) | 学院通知共用列表、日期、翻页、学校站内搜索与标题回退 | 需验证真实站点和无法直接访问的来源 |
| [d70f25e23](https://github.com/JimmyWang0417/dzhz/commit/d70f25e233e3bed3564def0e599b20ff213e89e7) | 图书馆共用座位操作、座位图缓存和收纳页预约刷新 | 待验实际选座、扫码和缓存失效 |
| [828888b8d](https://github.com/JimmyWang0417/dzhz/commit/828888b8d15d27293bf8d7f882b00f5d2b1c5df8) | 思源正文配图按来源分流，校外图使用无凭据的公开客户端 | 验证真实课程图源、过期链接和图片尺寸 |
| [d34af2ac5](https://github.com/JimmyWang0417/dzhz/commit/d34af2ac577173cfb8ba8e2170fd6bb0e95fc23b) | 两端共用课程列表、响应错误处理和缺失用户 ID 的回退规则 | 待核对不同版本学堂首页 |
| [b61fe6b67](https://github.com/JimmyWang0417/dzhz/commit/b61fe6b67cb3875bf152620e8a17297b89870eb6) | 同一 BLE 连接重复回调只订阅一次，用两组随机服务与特征验证连接隔离 | 尚未双机实测 |
| [128cd822b](https://github.com/JimmyWang0417/dzhz/commit/128cd822b42f6ca64b86f7d6d6b8c31429d1a056) | 共用思源公告、消息、讨论区和用户信息解析，接入公告已读与全部已读 | 仅验证合成回执，未标记用户真实消息 |
| [41df90f2b](https://github.com/JimmyWang0417/dzhz/commit/41df90f2beaa86e86da4e8b0d3a7f02f1e5b7e78) | 共用思源活动详情、个人和小组作业提交历史、批改附件、回放查询 | 待验课程实际数据、账号变化和网络中断 |
| [649f71a79](https://github.com/JimmyWang0417/dzhz/commit/649f71a79a7564b31e784b32b06443ee60f4addd) | 两端共用教务课表、调课、考试、学分查询与教材报表，移除鸿蒙独立教务地址 | 真实学期、报表回交路径与跨账号恢复待设备验收 |
| [433198f6f](https://github.com/JimmyWang0417/dzhz/commit/433198f6f95cdcba7aa5efb719a18f3b1b4cee41) | 校园卡共用查询、分页、解析和快照裁剪，删去重复资料请求及域名例外 | 鸿蒙仍仅保留账号会话内快照，续登和区间查询待设备验证 |
| [2307cea81](https://github.com/JimmyWang0417/dzhz/commit/2307cea81e4dca90f00b9359ad10050f36cd25a4) | 顶栏共用渐变、淡出高度和参考模糊半径 | 鸿蒙使用等半径模糊，仍需对照渐进模糊效果 |
| [1c67bc845](https://github.com/JimmyWang0417/dzhz/commit/1c67bc845020987a170186626f94d44ba040da38) | 共用玻璃底栏尺寸、附件布局、间距、触摸取消判断和两层底色 | 采样、按压和融球仍有平台差异，需验手势条和横屏 |
| [1e56e0fbc](https://github.com/JimmyWang0417/dzhz/commit/1e56e0fbc404cb4eb42cf8452f29558840da5c8b) | H11c 课表壁纸共用编辑器与绘制，鸿蒙接系统相册确认 | 手势、分屏分辨率、真实相册回执待验，直接设置桌面和锁屏未接 |
| [98d856ef0](https://github.com/JimmyWang0417/dzhz/commit/98d856ef0081bbef67a586e7751e8d67e1131dd5) | 课程、自建日程与收纳共用课名和配色，切号后旧回调不能写入新账号 | 选色、重启、切号、保留和删除缓存 |
| [379d04c7a](https://github.com/JimmyWang0417/dzhz/commit/379d04c7a0db3fd84435faf6ecaa0fea91a8d601) | 分离单个蓝牙连接关闭与前台权限失效，避免旧连接关闭阻断下一次连接 | 双机连续开房和加入 |
| [9d89fa914](https://github.com/JimmyWang0417/dzhz/commit/9d89fa914e7a7657edf591567d7929cdf48b0a0d) | H19b 两端映射同一 BLE 接口，共用大厅、扫码、分片、握手与时限 | 双机互通、离页释放、权限变化和断线后恢复 |
| [e609fd4f0](https://github.com/JimmyWang0417/dzhz/commit/e609fd4f07cdf37ed1e752fa5afdb5a0c65e3888) | 匹配页保存和日程叠加共用账号绑定的好友课表，删号清缓存时一并清理 | 跨学期显示、重启与切号 |
| [54693eb59](https://github.com/JimmyWang0417/dzhz/commit/54693eb59b9c66382d35f2678911a9c08ede6483) | 日程与收纳接入共享思源待办解析、截止历史和账号校验，例外减少 1 条 | 切号、删除缓存、离线恢复 |
| [37300cc19](https://github.com/JimmyWang0417/dzhz/commit/37300cc19051194e32331ce7940ed9a2c21c8ff2) | 全校课程、校历、证明材料、提示和 WebVPN 转换器改由共享入口分发 | 登录门禁、链接策略和返回栈 |
| [a6a5e739c](https://github.com/JimmyWang0417/dzhz/commit/a6a5e739c059282092a1fdd6f880dd5507d08ece) | ArkUI 提供系统品牌色，默认、系统、自选和首页背景取色由共享主题处理 | 系统换色、前后台恢复及读取失败时的实际配色 |
| [a4c713c5](https://github.com/JimmyWang0417/dzhz/commit/a4c713c509cb94d42e960bf89266e540d23bd085) | 共用节假日主源、跨年回退、离线缓存，课程详情接入教室座位数 | 断网及跨年显示 |
| [f7652805](https://github.com/JimmyWang0417/dzhz/commit/f76528057242a59d46a60ec3b558604efb20dedd) | 共用课程考勤、思源关联及设置项规则 | 学期变更、静默认证、切号和课程详情回跳 |
| [0a11a556](https://github.com/JimmyWang0417/dzhz/commit/0a11a556a7e2be8c88c99b83803dbdabe9696b46) | 注册表异常时停止清理插件包 | 存储写入中断和恢复 |

[鸿蒙离线测试](tools/test.sh)合计 692 项通过（JVM 446、Python 76、Node 170）。另有 81 项定向 JVM 测试通过，覆盖设计系统、核心层、课表、设置和教材。智慧教室通过模拟 WebVPN 连续读取两次，40 次周查询复用一次换票。鸿蒙 ARM64 和 Android 入口编译通过。手机交付目标为 `arm64-v8a`，未签名 HAP 已通过包校验，设备类型只有 `phone`，4 个原生库均为 AArch64。尚未进行设备回归或独立复审。

课程配色和好友课表对纯字母数字账号沿用原键。旧版会把含符号的不同账号映射到同一键，无法确认归属时不自动读取或清除旧键。受影响的用户可能需要重新选色或保存好友课表。

### H18a 桌面卡片

上游 [Manifest](../app/src/main/AndroidManifest.xml) 注册了 7 个入口，均已获准迁移。已核对 ARM64 手机包的 7 份系统扩展声明、配置文件和默认尺寸，尚无设备验收结果。桌面入口单独统计，不计入 58 个页面路由。

| 入口 | 代码进度 | 设备待验 |
| --- | --- | --- |
| [教务通知](host/entry/src/main/ets/forms/NoticeCard.ets) | 已打包。[共享规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/notification/NoticeCard.kt)使用现有刷新结果，最多 10 条。系统卡片不接收原文网址，点击时由本地缓存解析引用。 | 添加、尺寸、午夜更新、移除、过期引用。API 20 起由系统列出已添加卡片。旧系统只登记卡片编号和类型，登记失败时返回空内容。待验升级后首次更新和移除。 |
| [日程 2×2](host/entry/src/main/ets/forms/ScheduleCard.ets) | 已打包。按[共享规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/widget/ScheduleCards.kt)选择日期，保留自建日程和考试。[考场显示设置](../feature/settings/src/commonMain/kotlin/com/xjtu/toolbox/settings/MobileDataPrivacySection.kt)默认关闭。日历叠加需在应用内单独开启，仅读取本账号应用日历和获准勾选的日历 | 翻页、选日、跨周 |
| [日程 4×2](host/entry/src/main/ets/forms/TwoDayCard.ets) | 已打包。固定展示今天和明天，不受小卡翻页影响。与小卡共用系统日历和考试隐私设置 | 今天、明天、调课和考试 |
| [校园卡](host/entry/src/main/ets/forms/BalanceCard.ets) | 已打包。仅缓存余额、当日消费汇总及更新时间，历史区间查询保留当日汇总 | 余额、今日分餐消费、切号和跨天 |
| [待办](host/entry/src/main/ets/forms/TodoCard.ets) | 已打包。复用[待办规则](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/widget/LauncherCards.kt)，系统定时刷新最短 5 分钟，失效行回收纳箱 | 课程颜色、到期变化、点行跳转 |
| [智能卡片](host/entry/src/main/ets/forms/SmartCard.ets) | 已打包。两端共用[内容优先级和布局](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/widget/smart/SmartArbiter.kt)。鸿蒙读取本地快照，提供应用内跳转。已接入[调课差异提示](../feature/schedule/src/commonMain/kotlin/com/xjtu/toolbox/schedule/ScheduleDiff.kt)。考勤页刷新后可显示当天有效刷卡。座位快捷操作与后台主动考勤查询未接入 | 课程、考勤、饭点与图书馆场景切换 |
| [可翻页卡片](host/entry/src/main/ets/forms/StackCard.ets) | 已打包。复用日程、余额和待办模板。[选项与排序](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/widget/StackWidgetCard.kt)共用，鸿蒙用卡内编辑与翻页按钮。日程页沿用双日卡设置 | 选择内容、日程、校园卡和待办切换 |

### 蓝牙适配边界

- [通用接口](../shared/model/src/commonMain/kotlin/com/xjtu/toolbox/platform/BleGatt.kt)由调用者指定服务、写入和通知特征 UUID。它提供单个前台连接的广播、按服务发现、订阅、二进制收发与释放，不提供通用后台扫描。只允许用户主动创建或扫码加入时请求附近设备权限。
- [Android](../app/src/main/java/com/xjtu/toolbox/game/net/AndroidBleGatt.kt) 和 [鸿蒙](host/entry/src/main/ets/pages/BleGatt.ets)分别映射系统 GATT。[共享大厅](../core/src/commonMain/kotlin/com/xjtu/toolbox/game/net/MobileOnlineLobby.kt)调用现有二维码和相机接口。[共享控制器](../feature/game/src/commonMain/kotlin/com/xjtu/toolbox/game/net/MobileBleLobbyHost.kt)决定协议特征、口令、分片、180 秒开房等待、15 秒连接和 8 秒握手。其他功能不能凭接口存在自行申请权限。
- [接口测试](tests/bridge/ble.test.mjs)用随机 UUID 和任意字节验证过滤、收发与过期回调。[握手测试](../feature/game/src/jvmTest/kotlin/com/xjtu/toolbox/game/net/MobileBleLobbyTest.kt)使用内存连接。最终用两台鸿蒙设备交换房主角色，检查拒权、取消、断线重开、退后台停止、返回前台不自动扫描。鸿蒙目前按 20 字节发送，吞吐量待实测。

## 58 条路由逐项核对

每行的路由名链接到本次核对的处理位置。左列编号沿用源码声明顺序。最后一列同时标出已知差异与待测场景，待测不表示已发现故障。

| 序号 | 路由与源码 | 当前处理 | 缺口、限制或待验场景 |
| ---: | --- | --- | --- |
| 1 | [Main](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L717) | 首页、常用功能、卡片及摘要 | 部分分类统计和插件入口仍缺，核对默认排序和刷新 |
| 2 | [Schedule](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L825) | 课表、考试、调课、自建课程、考勤关联 | 共享教务、考勤门户和智慧教室的选择与回退。待验校外换票、切换来源、跨学期和断网。配色、好友课表、思源截止、相册和系统查看器待验，壁纸由用户手动设置 |
| 3 | [Agent](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L858) | 小岱会话、图片、语音与分享草稿 | 验证侧栏遮挡、语音中断、草稿恢复、工具范围及切号 |
| 4 | [Zyxf](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1058) | 学辅目录、检索、分块另存和历史 | 验证取消、打开失败与重下 |
| 5 | [PaymentCode](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/main/MobilePaymentOverlay.kt#L19) | 付款码弹层和加餐券选择 | 验证隐私保护、窗口亮度及退后台恢复 |
| 6 | [EmptyRoom](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L131) | 公开排课快照、楼栋与节次筛选 | 仅反映排课，不提供实时占用 |
| 7 | [Notification](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L131) | 多来源通知、检索、翻页和详情 | 站内搜索和列表已共用，待核对各学院真实页面和需要验证的来源 |
| 8 | [Attendance](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L136) | 学期、按课统计、打卡流水 | 校外 WebVPN、缓存及课表角标待验 |
| 9 | [Judge](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L136) | 评教列表、问卷、提交和撤回 | 仅合成验证，未操作真实问卷 |
| 10 | [SsActivity](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L136) | 活动报名、取消和现场签到签退 | 仅前台按需定位，附件及团体报名待核 |
| 11 | [TermReport](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L983) | 学期与年度手账、打码、单页分享及多页存图和分享 | 默认开启背景音乐，播放、打码与导出待设备验证 |
| 12 | [JwappScore](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L138) | 成绩查询、分项和精确分 | 成绩报表尚缺 |
| 13 | [Library](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L135) | 图书馆选座、扫码、预约及签到 | 验证会话恢复、拒权、座位状态和收纳更新 |
| 14 | [CampusCard](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L135) | 校园卡余额、流水、加餐券与餐报分享 | 原卡页展示充值流水和挂失状态，核对区间查询与首页统计隔离 |
| 15 | [Coupon](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L139) | 加餐券筛选、领取和首页摘要 | 未真实领取，临期提醒和跨进程恢复待验 |
| 16 | [Transcript](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L138) | 成绩单申请、短信验证和 PDF 另存 | 同源 PDF 限 32 MiB，未提交真实申请 |
| 17 | [Certificates](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L140) | 证明目录与成绩单入口 | 核对本研身份及校方网页免登录 |
| 18 | [StudentInfo](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L134) | 个人档案与验证后限时展示 | 验证取消、迟到回调和后台隐藏 |
| 19 | [Venue](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L137) | 场馆、时段、订单与校方验证 | 独立 HTTPS WebVPN 会话，网关到原站仍为 HTTP |
| 20 | [DownloadManager](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1061) | 下载记录、回放队列、暂停与恢复 | 验证重启续传、文件授权失效与切号 |
| 21 | [Lms](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1053) | 思源课程、活动、附件、回放和消息 | 验证双路音频、校园流、过期签名恢复及用户触发的已读操作 |
| 22 | [Jiaocai](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/LoginGateVisibility.kt#L34) | 教材服务、检索与分类 | 验证独立校方认证和超星回跳 |
| 23 | [Jiaocai1](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/nav/LoginGateVisibility.kt#L35) | 教材书架、全文入口与阅读进度 | 验证默认页签、离线文件和重启恢复 |
| 24 | [Jiaocai1Reader](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L972) | 共享阅读器与 PDFKit 按页阅读 | 插件批注与伴读依赖未定的执行方案 |
| 25 | [SchoolCourse](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L133) | 全校课程、学期和院系筛选、分页 | 真实教务权限和空结果待验 |
| 26 | [SchoolCalendar](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L133) | 校历、原图预览和另存 | 验证跨年、原图保存和取消 |
| 27 | [YellowPage](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L132) | 校园黄页、部门和号码预填 | 验证拨号盘与无处理应用时的反馈 |
| 28 | [DegreeProgress](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L139) | 培养方案、在修课程和学业进度 | 仅用户主动重算，权限失败待验 |
| 29 | [CampusBus](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L131) | 校车班次、站点和余量查询 | 上游学生无需预约，待验班次与余量刷新 |
| 30 | [Fitness](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1008) | 校园体育课程、体测、乐跑成绩与历史 | 实时乐跑定位仍待明确，单次定位不涵盖持续跟踪 |
| 31 | [Iclassface](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L137) | 快速考勤流水查询 | 只查询，核对日期及校外访问 |
| 32 | [Browser](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L429) | 应用内网页、历史返回和外跳 | 会话预热、跳转和关闭策略仍需统一 |
| 33 | [Plugin](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L430) | 受限 · DEX 插件页面 | 不执行，跨端执行器实验暂停 |
| 34 | [Plugins](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/MobilePluginsPage.kt#L112) | 插件列表、市场与本地导入 | 核对升级、损坏清单、重启和卸载 |
| 35 | [PluginWeb](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L431) | 普通网页插件启动前复验 | 独立认证包不支持，WebVPN 可能要求重新登录 |
| 36 | [PluginTools](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L430) | 受限 · DEX 插件工具 | 不执行，不增加脚本注入或桥接权限 |
| 37 | [PluginDetail](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/MobilePluginsPage.kt#L112) | 插件详情、签名和安装确认 | 验证换签、降级、写入中断及恢复 |
| 38 | [Settings](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L887) | 访客和登录设置分流、主题、底栏、默认页面与共享更新日志 | 已共用课表源选项。网络模式、后台提醒与应用升级仍有差异 |
| 39 | [Tips](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L140) | 小贴士、常见问题与路由跳转 | 核对链接、已读和返回 |
| 40 | [Inbox](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L135) | 收纳、消息和待办 | 思源待办与首页共用截止采集，消息补读仍需与上游统一，待验证切号和已读回写 |
| 41 | [QrScan](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L850) | 扫码与登录确认入口 | 验证相机拒权、取消、锁库、切号和释放 |
| 42 | [Community](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/community/MobileCommunityScreen.kt#L53) | 社区列表与独立 GitHub 登录 | 真实授权和锁库恢复待验 |
| 43 | [Feedback](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/community/MobileCommunityScreen.kt#L47) | 反馈中心与诊断预览 | 仅勾选附带诊断才提供机型和系统版本 |
| 44 | [CommunityPost](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/community/MobileCommunityScreen.kt#L57) | 社区帖子与回复 | 匿名图片受域名与重定向限制，富文本待设备验证 |
| 45 | [NoticeDetail](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L821) | 项目公告详情与编号查找 | 两端共用公告缓存和详情，待核对外链和无效编号 |
| 46 | [Faculty](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L132) | 教师检索、筛选、主页和照片 | 非规范主页与外站图片可能无法加载 |
| 47 | [Accounts](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L692) | 账号管理、添加、切换、退出及删除 | 核对锁库回滚、MFA、删除范围与隔离 |
| 48 | [WebVpnConverter](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L140) | WebVPN 地址转换与申请跳转 | 验证网关拒绝和返回行为 |
| 49 | [OfficialServices](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/harmony/client/src/ohosMain/kotlin/PhoneApp.kt#L1038) | 官方服务目录、检索和详情 | 已接按需 HTTPS 判定，未知时手选直连或 WebVPN。未接浏览器预热，切网与设备回跳待验 |
| 50 | [Games](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L28) | 游戏大厅、最近玩过和战绩 | 核对统计恢复、排行榜及返回 |
| 51 | [Game2048](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L29) | GPA 2048 本地玩法 | 核对存档与音效 |
| 52 | [GameMerge](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L30) | 合成西交大原包内页面 | 核对离线隔离、暂停、重开和销毁 |
| 53 | [GameBlocks](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L31) | 方块本地玩法 | 验证手势、切后台与恢复 |
| 54 | [GameHop](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L32) | 跳一跳及地标图片 | 验证贴图、音效与中断 |
| 55 | [GameGomoku](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L33) | 五子棋本地玩法与前台 BLE 联机 | 双机实测待验 |
| 56 | [GameGo](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L34) | 围棋本地玩法与前台 BLE 联机 | 双机实测待验 |
| 57 | [GameXiangqi](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/core/src/commonMain/kotlin/com/xjtu/toolbox/game/MobileGames.kt#L35) | 象棋本地玩法与前台 BLE 联机 | 双机实测待验 |
| 58 | [Match](https://github.com/JimmyWang0417/dzhz/blob/f9e712ee8ed1f827ad854fe9944fa45d8f16de18/data/src/commonMain/kotlin/com/xjtu/toolbox/nav/MobileCampusPage.kt#L134) | 匹配交友、分享码、本地对比与保存好友课表 | 验证相机、相册取消和账号隔离 |

## 不单独计入路由的入口

| 场景 | 当前进度 | 还要验证 |
| --- | --- | --- |
| 首启和账号恢复 | 共用协议版本与首次账号引导，安全库不可用时提供重试 | 首启中断、升级、锁库与解锁恢复 |
| 我的 | 共用登录表单、短信验证、头像裁剪、退出确认 | 进度、失败重试、头像更新及切换账号后的资料一致性 |
| 首页搜索 | 原地展开，支持别名、拼音与首字母匹配 | 键盘、返回、搜索结果跳转和原滚动位置 |
| 首页卡片与常用功能 | 共用部分统计、问候和布局规则，按当前账号读取缓存 | 分类统计和插件入口仍有差异，需要核对默认卡片与顺序 |
| 底栏与窗口 | 有共享底栏规则、窗口短边判断与系统栏适配 | 横屏、键盘、安全区、玻璃采样与动效开销 |
| 系统分享与深链 | 文字和链接进入材料面板，提示词仅填草稿 | 冷启动、重复投递、切号、取消和返回 |
| 日历 | 默认只读本应用创建的日程。选择其他日历后才申请扩大读取范围 | 权限拒绝、重复事件、跨学期隔离。当前版本仍禁止系统日历删除 |
| 通知与快捷方式 | 普通通知与 APK 默认四项长按菜单 | 后台准点切换尚缺，长按菜单不能按用户顺序重排 |
| 文件和媒体 | 接入用户选图、另存、预览、系统分享和回放队列 | 空间不足、中断、授权失效、音频焦点与跨账号清理 |

## 哪些能力保留暂缓

原 57 个 H 类子项初始记录为 48 项批准、8 项暂缓、1 项拒绝。该数字描述审批范围，不代表开发完成度。原 8 项中，6 项整体暂缓，H12b 仅开放现有分块和队列，H19b 后续批准前台蓝牙映射。A–F 原题缺失，不推定授权。

### 优先复核的四项

四项中的 H19b 已单独获批，余下三项仅复核可行性。过去合计 42～104 人时的粗估没有设备实测依据，不能据此推算交付日期。

| 项目 | 已核对的能力 | 下一步与放行条件 |
| --- | --- | --- |
| H19b 蓝牙联机 | 已批准并接入前台 BLE 映射，详见上方蓝牙适配边界 | 不启用后台发现，双机回归排在最终验收阶段 |
| 一镜到底 | [起点和展开效果](../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/nav/ExpandTransition.kt)已在共享层。[Android 导航](../app/src/main/java/com/xjtu/toolbox/nav/AppNavHost.kt)将 expandFromOrigin 传给 NavDisplay，鸿蒙尚缺这一步 | 优先让两端共用导航展示和返回手势。本机 SDK 的 geometryTransition 需要两个 ArkUI 组件绑定同一 ID。[当前宿主](host/entry/src/main/ets/pages/Index.ets)只挂一个 Compose 界面，尚无证据能绑定内部的卡片和目标页，暂缓独立原生接线 |
| H18c 实况窗 | [共享日程通知](../core/src/commonMain/kotlin/com/xjtu/toolbox/schedule/DynamicScheduleNoticeBinding.kt)已接[普通通知](host/entry/src/main/ets/pages/ScheduleNotice.ets)。本地 SDK 可检查启用状态和启动、更新、停止实况窗，也有无权限错误 | 仅作后续 P2 评估，核实调试资格、后台终止与耗电。最终设备回归先验普通通知、锁屏隐私、前后台切换和准点更新。确认有展示缺口且具备使用资格后再审，后台调度另验 |
| H17d 自动勿扰 | [原调度器](../app/src/main/java/com/xjtu/toolbox/notification/AutoDndScheduler.kt)需比较原状态与当前状态。本地公开 SDK 声明中尚未找到可验证完整恢复流程的接口 | 仅作后续 P3 预研，先核实智慧场景是否开放及能否到期恢复。先证明取消、崩溃重启、用户手动改动时均能正确恢复或保留用户选择。继续使用普通提醒，不改全局勿扰 |

### 按实际需求再审

- **H12b** 已接现有 Ktor 分块和共享思源队列。仅在续传、重启或切号出现可复现缺口时评估专用接口。
- **H19d** 保留共享 MobileAgentVoice、鸿蒙录音和现有 DeepSeek 识别。实施前先与用户讨论离线准确率、设备限制、音频隐私、云端回退和维护成本，待明确选择。
- **H20d** 交付范围限未签名 HAP。签名、凭据和商店发布另审。

### 继续暂缓

- **H05b、H08b** 继续使用现有 Ktor 与存储。出现无法处理的请求或可量化的存储瓶颈后再审。
- **[跨端插件执行器](PLUGIN_COMPATIBILITY.md)** 暂停实验。仅维护市场、详情、验签和普通网页插件，保持原 Web 格式与 web-ui 权限边界。

**其他边界**　H16c 已解除暂缓，范围见[单条移除方案](../docs/superpowers/specs/2026-12-19-h16c-calendar-design.md)，尚未实现。H18a 已批准上游现有的全部桌面卡片，未放开额外系统权限。

[审批边界测试](tests/policy/test_approval_boundaries.py)检查部分已知系统接口和配置，并用反例验证拦截。该检查不涵盖所有 Kotlin、原生调用与依赖，仍需人工核对。更多操作限制见[功能矩阵](FEATURES.md)。
