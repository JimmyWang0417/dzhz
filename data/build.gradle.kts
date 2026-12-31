// :data —— 同时用到 :shared:data 和功能模块的代码：小岱工具层、通知检查、学辅资料页、存档读写等，这里把取数与界面接起来。
// commonMain 三端共用（iOS 直接依赖本模块）；用到 OkHttp、java.* 的在 jvmAndAndroidMain。取数与会话本身在 :shared:data。
plugins {
    id("toolbox.kmp.mobile-jvm")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

kotlin {
    sourceSets {
        // 手动声明 dependsOn 后默认层级模板不再套用（同 :shared:data）
        val jvmAndAndroidMain = create("jvmAndAndroidMain") { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmAndAndroidMain)
        jvmMain.get().dependsOn(jvmAndAndroidMain)

        commonMain.dependencies {
            api(project(":shared:data"))
            api(project(":core"))
            // 学期手账的统计、网页和页面；联网取数那半（SiteTermReportEnv）在本模块
            api(project(":feature:termreport"))
        }
        jvmAndAndroidMain.dependencies {
            // BrotliInterceptor（校园网某些接口只发 br）
            implementation(libs.okhttp.brotli)
            implementation(libs.okhttp.java.net.cookiejar)
            implementation(libs.ktor.client.okhttp)
        }
        jvmMain.dependencies {
            implementation(libs.jna.platform)
        }
        jvmTest.dependencies {
            // 假上游在 `:testkit`（桌面端离屏渲染也要用，test 源集跨模块共享不了）
            implementation(project(":testkit"))
        }
        androidMain.dependencies {
            implementation(libs.security.crypto)
        }
    }
}
