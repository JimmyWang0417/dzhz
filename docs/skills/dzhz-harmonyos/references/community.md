# 按问题查阅社区经验

以下链接指向原项目维护的技能，可按需查阅。项目代码、目标 SDK 和实测结果决定建议是否适用。无需安装这些技能。

## 鸿蒙专项

- **还没调用原生方法，启动就慢了？** [GitCode · N-API 模块加载](https://gitcode.com/HarmonyOS_Skills/harmonyos-agent-skills/blob/main/02-development/arkts/hmos-arkts-napi-side-effect-fixer/SKILL.md) 解释如何区分模块注册与加载时触发的业务初始化。检查全局对象构造和注册回调，评估延迟初始化是否影响首次调用。
- **冷启动慢在哪一段？** [GitCode · HarmonyOS DFX](https://gitcode.com/HarmonyOS_Skills/harmonyos-agent-skills/blob/main/06-solutions/stability/hmos-dfx-analyzer/SKILL.md) 涵盖启动 trace、首帧与可交互时间、主线程阻塞和模块加载。区分有崩溃日志的故障与没有崩溃的白屏。
- **崩溃栈顶是系统库，问题在谁？** [GitCode · OpenHarmony SIG CppCrash](https://gitcode.com/openharmony-sig/developtools_dfx_skills/blob/master/01-fault-analysis/cppcrash-analysis/SKILL.md) 区分崩溃位置、运行时调用方和应用侧栈帧，结合原始日志及对应构建的符号定位。
- **网页已加载，为什么桥接没有响应？** [Gitee · HarmonyOS App Skill](https://gitee.com/huisoul/harmony-os-app-skill/blob/master/SKILL.md) 的 ArkWeb 专题覆盖页面生命周期、JSBridge 注册与移除、Cookie 和调试。项目的来源校验和账号隔离仍要单独核对。
- **ArkUI 宿主是否有状态或线程问题？** [Gitee · ArkUI 静态体检](https://gitee.com/lili-peer/ark-skill-kit/blob/main/skills/harmonyos-arkui-audit/SKILL.md) 提供 ArkTS 状态管理、列表复用和并发检查案例。适用于 `.ets`，不能据此推断 Compose 页面性能。

## 开发与排错

- **同一个故障横跨多层，先查哪里？** [obra · systematic-debugging](https://github.com/obra/superpowers/blob/main/skills/systematic-debugging/SKILL.md) 介绍如何在组件交界处采集证据。排查白屏时，可分别确认共享层发出了什么、ArkTS 收到了什么、ArkWeb 最终加载了什么。
- **什么时候能删掉鸿蒙的旧副本？** [Addy Osmani · deprecation-and-migration](https://github.com/addyosmani/agent-skills/blob/main/skills/deprecation-and-migration/SKILL.md) 讨论如何识别旧调用方和验证迁移。项目里除了 Kotlin 引用，还要留意生成目录、资源打包和桥接注册。
- **返回手势取消后，谁负责恢复状态？** [Android · navigation-event](https://github.com/android/skills/blob/main/navigation/navigation-event/SKILL.md) 可对照共享导航事件的分发、取消和释放时机。Android 的窗口接口与 SDK 配置仅适用于该端。

## 鸿蒙与共享技术栈

- **ArkWeb 是否收到了桥接字段？** [linhay · harmony-next](https://github.com/linhay/harmony-next.skills/blob/master/harmony-next/SKILL.md) 提供 ArkTS、ArkWeb、DevEco 与设备诊断资料索引。先核对本机 SDK、系统版本与应用权限，区分普通应用和系统应用能力。
- **页面退出后为什么还在收事件？** [Chris Banes · compose-state-and-effects](https://github.com/chrisbanes/skills/blob/main/skills/compose-state-and-effects/SKILL.md) 帮助判断状态归属、Effect 的键和订阅的生命周期。重点看切号、重组和窗口重建时谁负责取消。
- **原生构建慢在编译还是链接？** [Kotlin · native-build-performance](https://github.com/Kotlin/kotlin-agent-skills/blob/main/skills/kotlin-tooling-native-build-performance/SKILL.md) 讨论怎样区分冷构建、增量构建和多目标并发链接。原文以 iOS 为例，可借鉴测量方法，鸿蒙任务名与参数以 CPF 工具链为准。
