# 岱宗盒子开发文档

[贡献指南](../CONTRIBUTING.md)集中维护开发规范。[开发技能](skills/README.md)提供鸿蒙适配和主题制作的判断依据与实例。

## 界面与交互

| 要改什么 | 先看哪里 |
| --- | --- |
| 首页、底栏、下一件事的展示顺序 | [界面约定](ui-guidelines.md) · [首页大卡](ui-guidelines.md#首页大卡放什么) |
| 页面结构、字号、颜色、按钮、空状态 | [视觉刻度](ui-guidelines.md#视觉刻度) · [MIUIX 组件](ui-guidelines.md#页面与-miuix-组件) · [没有内容时](ui-guidelines.md#没有内容时) |
| 手势、键鼠、玻璃材质与动效 | [触屏与键鼠](ui-guidelines.md#触屏与键鼠) · [COUI 玻璃件](ui-guidelines.md#coui-玻璃件) · [动效](ui-guidelines.md#动效) |
| 手机页面注册、导航、卡片展开 | [手机外壳](mobile-shell.md) · [首页卡片转场](one-take-sharedview-kit.md) |
| 主题配色、图片、图标与状态图 | [制作主题](skills/dzhz-theme/SKILL.md) · [主题包格式](skills/dzhz-theme/themes.md) |

## 平台与发布

| 开发任务 | 参考 |
| --- | --- |
| 鸿蒙公共层接入、设备差异、构建和验包 | [鸿蒙适配](skills/dzhz-harmonyos/SKILL.md) · [构建说明](../harmony/README.md) · [路由验收](../harmony/OFFLINE_ROUTE_AUDIT.md) |
| 桌面端打包、凭据存储或 iOS 调试 | [桌面端](desktop.md) · [iOS](../iosApp/README.md) |
| 运行 serve、对接网页或其他客户端 | [服务与 API 契约](api-contract.md) |
| 预览构建、发行渠道与回退 | [发版与分发](release.md) |

## 功能与数据

| 开发任务 | 参考 |
| --- | --- |
| 小岱对话、工具调用、语音和形象 | [小岱](pidai.md) · [Rive 骨骼角色](pidai-rive.md) |
| 插件格式、接口与平台能力 | [插件开发](plugins.md) · [鸿蒙兼容范围](../harmony/PLUGIN_COMPATIBILITY.md) |
| 增补校园内容、通知或场馆资料 | [随包文本](bundled-content.md) · [历史通知](bulletin-history.md) · [校园体育](campus-sports.md) · [图书馆座位图](library-plan.md) |
| 存档互通、业务记录迁移与下载任务 | [存档格式](archive-format.md) · [Android 记录存储](android-record-storage.md) · [下载任务查询](download-room-queries.md) |
