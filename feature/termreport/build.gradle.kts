// :feature:termreport —— 学期手账、年度手账：统计、文案、网页和页面。
// 报告要把校园卡、小游戏、小岱、首页几处的数据放在一起算，所以依赖那几个功能模块，这是「功能模块互不依赖」的例外（见 CONTRIBUTING.md §4）。
// 没有 wasmJs：取数在 :shared:data，那边没有网页目标。
plugins {
    id("toolbox.kmp.mobile-jvm")
    id("toolbox.kmp.compose")
}

kotlin {
    sourceSets {
        // 手动声明 dependsOn 后默认层级模板不再套用，父子关系要全部写出来（同 :shared:data）
        val jvmAndAndroidMain = create("jvmAndAndroidMain") { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmAndAndroidMain)
        jvmMain.get().dependsOn(jvmAndAndroidMain)
        if ((findProperty("toolbox.ios") as? String)?.trim()?.lowercase() != "false") {
            val ktorMain = create("ktorMain") { dependsOn(commonMain.get()) }
            val iosMain = create("iosMain") { dependsOn(ktorMain) }
            getByName("iosArm64Main").dependsOn(iosMain)
            getByName("iosSimulatorArm64Main").dependsOn(iosMain)
        }
        commonMain.dependencies {
            api(project(":shared:data"))
            api(project(":shared:designsystem"))
            api(project(":feature:agent"))
            api(project(":feature:campus"))
            api(project(":feature:game"))
            api(project(":feature:home"))
        }
    }
}
