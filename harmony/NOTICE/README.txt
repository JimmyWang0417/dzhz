岱宗盒子 HarmonyOS 客户端第三方声明

应用本身的许可与共享代码、素材的说明见仓库根目录 LICENSE 和
THIRD_PARTY_NOTICES.md。这里补充鸿蒙构建采用的代码与原生依赖。
下列 Apache-2.0 项目共享本目录的 Apache-2.0.txt 全文。版权和许可
归原作者所有。版本、来源和适配位置见仓库 harmony/DEPENDENCIES.md。

Kotlin 与 Compose

  Kotlin、kotlinx.coroutines、kotlinx.serialization、kotlinx-datetime、
  Compose Multiplatform、AndroidX Lifecycle、NavigationEvent、Skiko、
  Ktor 及 CPF-KMP-CMP 的鸿蒙适配使用 Apache-2.0。
  JetBrains、The Android Open Source Project、CPF-KMP-CMP 及各项目贡献者。
  Kotlin 发行包原始声明见 Kotlin.txt。
  https://gitcode.com/CPF-KMP-CMP

  OHOS libc++ 随原生桥接库使用。LLVM 项目采用 Apache-2.0 及附加例外，
  例外条款见 LLVM-exceptions.txt。
  https://llvm.org/

界面、配色与图标

  MIUIX 0.9.5-rc03, Apache-2.0
  Copyright 2025, 2026, compose-miuix-ui contributors
  https://github.com/compose-miuix-ui/miuix
  构建时在拷贝中调整状态计算、搜索动画、平台判定、裁剪、声明注解和系统圆角映射
  （LocalSystemCornerRadiusPx 与 NavSystemCornerRadius.skiko.kt），
  使用 Skiko 实现和移动端滚动逻辑，保留上游的图形生成程序。

  MaterialKolor 6.1.0, MIT
  Copyright (c) 2026 Jordon de Hoog
  许可全文见 MaterialKolor-MIT.txt。
  https://github.com/jordond/MaterialKolor
  其中 Material Color Utilities 使用 Apache-2.0。
  Copyright 2021–2026 Google LLC
  https://github.com/material-foundation/material-color-utilities
  构建时用 Kotlin 数据类生成值比较方法，调整数组比较和复制函数。

  AndroidX Compose Material Icons Core / Extended 1.7.3, Apache-2.0
  Copyright 2020, 2024 The Android Open Source Project
  https://github.com/JetBrains/compose-multiplatform
  只取项目引用的图标与支持代码。

  AndroidX Graphics Shapes 1.1.0, Apache-2.0
  Copyright 2022–2024 The Android Open Source Project
  https://developer.android.com/jetpack/androidx/releases/graphics

  Kyant Shapes 1.2.1、Backdrop 2.0.1, Apache-2.0
  Copyright 2025 Kyant
  https://github.com/Kyant0/Shapes
  https://github.com/Kyant0/backdrop
  Backdrop 的仓库内版本调整了采样、折射、绘制和滤镜缓存，
  具体改动见 thirdparty/backdrop/README.md。

网络

  curl 8.20.0，见 curl.txt。
  https://github.com/curl/curl/blob/curl-8_20_0/COPYING

  nghttp2 1.69.0，MIT，见 nghttp2.txt。
  https://github.com/nghttp2/nghttp2/blob/v1.69.0/COPYING

  This product includes software developed by the OpenSSL Project
  for use in the OpenSSL Toolkit (https://www.openssl.org/).
  OpenSSL 3.6.3, Apache-2.0
  Copyright (c) 1998-2026 The OpenSSL Project Authors
  Copyright (c) 1995-1998 Eric A. Young, Tim J. Hudson
  https://github.com/openssl/openssl/tree/openssl-3.6.3

Skia 渲染与图像处理

  Skia 及其模块，见 Skia.txt。
  https://github.com/JetBrains/skia/tree/m150-1f14f1166a
  字体、文字、图形和编解码组件随 Skiko 原生库提供。其上游版本
  及许可来源见同一 Skia 标签下的 DEPS 文件。

  Portions of this software are copyright © 2026 The FreeType Project
  (www.freetype.org). All rights reserved.
  This software is based in part on the work of the FreeType Team.
  This software is based in part on the work of the Independent JPEG Group.

  FreeType 许可和免责声明见 FreeType.txt。
  HarfBuzz 见 HarfBuzz.txt。ICU 和相关数据见 ICU.txt。
  Expat 见 Expat.txt。libjpeg-turbo 见 libjpeg-turbo.txt。
  libpng 见 libpng.txt。libwebp 见 libwebp.txt。
  Wuffs 使用 Apache-2.0。
  https://github.com/google/wuffs-mirror-release-c

搜索

  kmp-pinyin 与拼音数据采用 MIT 许可。原始版权与许可声明见
  kmp-pinyin-LICENSE.txt 和 kmp-pinyin-NOTICE.txt。

Markdown 解析与语法高亮

  JetBrains Markdown 0.7.9 和 SnipMe Highlights 1.1.0，Apache-2.0。
  对应源码坐标及 SHA-256 见 harmony/markdown-sources.lock。
  mikepenz/multiplatform-markdown-renderer 0.45.0、JetBrains
  kotlinx-collections-immutable 0.5.1 及 atomicfu，Apache-2.0。
  huarangmeng/latex 1.6.3 和 KaTeX 0.16.11 字体，MIT 授权及版权
  声明见同目录 THIRD_PARTY_NOTICES.md。

骨骼动画

  @ohos/rive 1.0.4 (ohos_tpc / Rive), MIT
  Copyright (c) 2020-2024 Rive
  许可全文见 ohos-rive-MIT.txt。
  OHPM: https://ohpm.openharmony.cn/#/cn/detail/@ohos%2Frive
  上游源码: https://gitcode.com/openharmony-tpc/openharmony_tpc_samples/tree/master/ohos_rive
  （基于 rive-android 10.5.0 移植）
  构建打包时仅在临时构建目录剔除 HAR 附带的 93 个未用上游示例/测试
  rawfile，不修改源码与原生库。

构建与发布工具（不随安装包分发）

  仓库中的 harmony/tools/hapstore_cli.py 为可选的 CI / 本地发布辅助脚本，
  仅在构建机或工作流环境按需运行，不打入 HAP。
