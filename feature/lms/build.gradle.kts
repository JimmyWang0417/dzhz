// :feature:lms —— 思源学堂与下载 / 播放。只依赖 :shared:*，不依赖别的 feature。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

kotlin {
    sourceSets {
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            // 界面测试里触发系统返回
            implementation(libs.navigationevent.compose)
        }
        commonMain.dependencies {
            api(project(":shared:model"))
            api(project(":shared:navigation"))
            api(project(":shared:designsystem"))
            api(project(":shared:network"))
        }
        commonTest.dependencies {
            // 下载那一族的 serve 支（`ServeDownloadsApi`）要喂假响应
            implementation(libs.ktor.client.mock)
        }
    }
}
