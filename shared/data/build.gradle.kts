// :shared:data —— 取数与会话（JVM / Android 保持 OkHttp + jsoup；iOS 走 Ktor + 原生加密/钥匙串占位）。
plugins {
    id("toolbox.kmp.mobile-jvm")
    id("toolbox.kmp.l10n")
}

toolboxL10n {
    packageName.set("com.xjtu.toolbox.shared.data.l10n")
    objectName.set("SharedDataStrings")
}

kotlin {
    sourceSets {
        // 手动声明 dependsOn 后默认层级模板不再套用，因此各源集父子关系需显式连接（与 :shared:designsystem 一致）。
        val jvmAndAndroidMain = create("jvmAndAndroidMain") { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmAndAndroidMain)
        jvmMain.get().dependsOn(jvmAndAndroidMain)
        if ((findProperty("toolbox.ios") as? String)?.trim()?.lowercase() != "false") {
            val ktorMain = create("ktorMain") { dependsOn(commonMain.get()) }
            val iosMain = create("iosMain") { dependsOn(ktorMain) }
            getByName("iosArm64Main").dependsOn(iosMain)
            getByName("iosSimulatorArm64Main").dependsOn(iosMain)
            ktorMain.dependencies {
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.serialization.kotlinx.json)
            }
            iosMain.dependencies {
                implementation(libs.ktor.client.darwin)
            }
        }
        commonMain.dependencies {
            api(project(":shared:model"))
            api(project(":shared:navigation"))
            api(project(":shared:network"))
        }
        jvmAndAndroidMain.dependencies {
            // api：okhttp 与 jsoup 的类型出现在 JVM/Android 公开签名里。
            api(libs.okhttp)
            api(libs.jsoup)
            // BrotliInterceptor（校园网某些接口只发 br）。
            implementation(libs.okhttp.brotli)
            implementation(libs.okhttp.java.net.cookiejar)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        jvmMain.dependencies {
            implementation(libs.jna.platform)
        }
        jvmTest.dependencies {
            // 假上游在 `:testkit`（桌面端离屏渲染也要用，test 源集跨模块共享不了）。
            implementation(project(":testkit"))
            // 307/308 凭据降级跳转的动态验证（CodeRabbit 七轮 Major）
            implementation(libs.okhttp.mockwebserver3)
            implementation(libs.okhttp.tls)
        }
        androidMain.dependencies {
            implementation(libs.security.crypto)
        }
    }
}

// Tests use loopback fixtures. A missed proxy must not resolve a campus hostname.
tasks.withType<Test>().configureEach {
    if (name == "jvmTest") {
        systemProperty("jdk.net.hosts.file", file("src/jvmTest/loopback.hosts").absolutePath)
    }
}
