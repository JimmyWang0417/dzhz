// :feature:agent-rive —— 小岱骨骼角色（Rive）在安卓、桌面、网页上的画法。
// 单独一个模块：鸿蒙直接拿各模块的 commonMain 去编，Rive 没有给它的产物，不能进 :feature:agent。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

toolboxL10n {
    packageName.set("com.xjtu.toolbox.agent.rive.l10n")
    objectName.set("AgentRiveStrings")
}

/** Rive-CMP 的本机运行时按系统分包。安装包都在目标系统上打（jpackage 不能交叉构建），只带本机这一份。 */
val riveHost: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = if (System.getProperty("os.arch").lowercase() in setOf("aarch64", "arm64")) "arm64" else "x64"
    val system = when {
        "win" in os && "darwin" !in os -> "windows"
        "mac" in os || "darwin" in os -> "macos"
        else -> "linux"
    }
    "$system-$arch"
}

// 角色素材只有 res/ 这一份：安卓由 :app 当资源目录编进去，桌面走类路径，网页由 :web 拷进站点
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":feature:agent"))
        }
        androidMain.dependencies {
            api(libs.rive.android)
        }
        jvmMain {
            resources.srcDir("res")
            dependencies {
                // 只用它包好的 C++ 运行时，不用它的 Compose 组件；声明里还带着六个平台的原生库和 material3
                implementation(libs.rive.cmp.jvm.get().toString()) { isTransitive = false }
                runtimeOnly("dev.muazkadan:rive-cmp-runtime-$riveHost:${libs.versions.riveCmp.get()}")
            }
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
        wasmJsMain.dependencies {
            implementation(npm("@rive-app/canvas-advanced", libs.versions.riveWeb.get()))
            implementation(libs.kotlinx.browser)
        }
    }
}
