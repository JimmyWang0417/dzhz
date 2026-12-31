---
name: dzhz-ui-review
description: 审查岱宗盒子的界面，找出按钮堆叠、主次不清、危险操作不醒目、用错控件这类问题并改好。用户说「看看这页好不好看」「查一遍界面」，或改完界面要自查时用。
---

# 审查岱宗盒子的界面

看什么、怎么查，用组件库的那一份：[`thirdparty/compose-dzhz-ui/skills/ui-review`](../../thirdparty/compose-dzhz-ui/skills/ui-review/SKILL.md)，先读它。子模块目录为空时，先运行 `git submodule update --init`，或到[组件库仓库](https://github.com/xjtu-dzhz/compose-dzhz-ui/blob/main/skills/ui-review/SKILL.md)看。

盒子另有几条：

- 控件和尺寸以 [docs/ui-guidelines.md](../../docs/ui-guidelines.md) 为准，它比组件库的设计原则更具体。
- 桌面端可以离屏出图，在 `desktop/src/test`，如 `./gradlew :desktop:renderHomePreview`。
- 同一页安卓、iOS、桌面、网页共用一份，改完想一下键鼠和宽屏。
- 地图、插画、海报、小游戏可以有自己的颜色和字号，不按这里统一。
- 控件本身的问题到组件库改，合并后在盒子里升级子模块，不在页面里绕过去。
