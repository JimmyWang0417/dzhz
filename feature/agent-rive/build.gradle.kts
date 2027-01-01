// :feature:agent-rive —— 小岱骨骼角色（Rive）的公共绑定与安卓、桌面、网页入口。
// 具体运行时与播放器实现由 compose-dzhz-ui 的 :rive 模块提供。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
}

// 角色素材只有 res/ 这一份：安卓由 :app 当资源目录编进去，桌面走类路径，网页由 :web 拷进站点
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":feature:agent"))
            implementation(libs.dzhz.rive)
        }
        jvmMain {
            resources.srcDir("res")
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
    }
}
