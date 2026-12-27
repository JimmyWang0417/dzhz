// :shared:network —— Ktor 客户端：serve 模式下各域 *Source 的 HTTP 实现（`core.net`）与黄页接口，三端可用。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.l10n")
}

toolboxL10n {
    packageName.set("com.xjtu.toolbox.network.l10n")
    objectName.set("NetworkStrings")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:model"))
            api(project(":shared:navigation"))
            // api 而非 implementation：HttpClientEngine 出现在公开的 expect 声明里
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        wasmJsMain.dependencies {
            implementation(libs.ktor.client.js)
        }
        // 关掉 iOS 开关（toolbox.ios=false）时没有 iosMain 源集，不能用类型安全访问器；
        // iosMain 由默认层级模板稍后才建，此刻 findByName 拿到的是 null，所以按名字惰性匹配
        matching { it.name == "iosMain" }.configureEach {
            dependencies { implementation(libs.ktor.client.darwin) }
        }
    }
}
