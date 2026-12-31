// :feature:agent —— 屁岱（Agent）对话、富控件与形象。只依赖 :shared:*，不依赖别的 feature。
plugins {
    id("toolbox.kmp.library")
    id("toolbox.kmp.compose")
    id("toolbox.kmp.l10n")
}

toolboxL10n {
    packageName.set("com.xjtu.toolbox.agent.l10n")
    objectName.set("AgentStrings")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:model"))
            api(project(":shared:navigation"))
            api(project(":shared:designsystem"))
            api(project(":shared:network"))
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(libs.navigationevent.compose)
        }
    }
}
