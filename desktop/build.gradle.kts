import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask

// :desktop —— 桌面端（Linux / Windows / macOS），Compose Desktop 原生窗口；离屏渲染证据在 test 源集（依赖 `:testkit`，不能进交付物）。
/**
 * 桌面包的版本号（jpackage 的 `--app-version`）。⚠️ 必须与 `:app` 的 `versionName` 逐字相同：
 * 两个手抄本会漂（App 5.2.0 / 安装包 5.1.1 就是这么来的），`DesktopPackageVersionJvmTest` 盯着这件事。
 */
val desktopPackageVersion = "6.7.0"

/** 打包机是不是 Windows：jpackage 不能交叉构建，安装包与 app-image 都在本机系统上产出。 */
val isWindowsHost = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
val isMacHost = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
val isLinuxHost = !isWindowsHost && !isMacHost

/** 本机对应的 JNA 原生库目录前缀；不认识的宿主返回 null（不裁剪）。 */
val jnaHostPrefix: String? = run {
    val osName = System.getProperty("os.name").orEmpty()
    val os = when {
        isWindowsHost -> "win32"
        isMacHost -> "darwin"
        osName.contains("linux", ignoreCase = true) -> "linux"
        else -> return@run null
    }
    val arch = when (System.getProperty("os.arch").lowercase()) {
        "amd64", "x86_64", "x64" -> "x86-64"
        "aarch64", "arm64" -> "aarch64"
        "x86", "i386", "i486", "i586", "i686" -> "x86"
        else -> return@run null
    }
    "com/sun/jna/$os-$arch/"
}

/** 反馈后端地址（与 `:app` 的 `BuildConfig.FEEDBACK_BASE_URL` 同一份来源） */
val desktopFeedbackBaseUrl: String = run {
    val fp = rootProject.file("feedback.properties")
    val props = Properties().apply { if (fp.exists()) fp.inputStream().use { load(it) } }
    System.getenv("FEEDBACK_BASE_URL")?.trim()
        ?: props.getProperty("baseUrl")?.trim()
        ?: "https://api.dzhz.top/feedback"
}

/** 把上面那份配置生成成一个 Kotlin 常量对象（`DesktopBuildConfig`） */
val generateDesktopBuildConfig = tasks.register("generateDesktopBuildConfig") {
    val outDir = layout.buildDirectory.dir("generated/desktopBuildConfig/kotlin").get().asFile
    val feedbackBaseUrl = desktopFeedbackBaseUrl
    val version = desktopPackageVersion
    inputs.property("feedbackBaseUrl", feedbackBaseUrl)
    inputs.property("version", version)
    outputs.dir(outDir)
    doLast {
        val pkgDir = File(outDir, "com/xjtu/toolbox/desktop").apply { mkdirs() }
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        val text = buildString {
            appendLine("package com.xjtu.toolbox.desktop")
            appendLine()
            appendLine("// 由 `:desktop` 的 `generateDesktopBuildConfig` 任务生成，**不要手改**：")
            appendLine("// 值来自仓库根目录的 `feedback.properties`（gitignored）或环境变量 `FEEDBACK_BASE_URL`，")
            appendLine("// 与 `:app` 的 `BuildConfig.FEEDBACK_BASE_URL` 同一份来源（见 desktop/build.gradle.kts）。")
            appendLine("internal object DesktopBuildConfig {")
            appendLine("    const val VERSION_NAME = \"${esc(version)}\"")
            appendLine("    const val FEEDBACK_BASE_URL = \"${esc(feedbackBaseUrl)}\"")
            appendLine("}")
        }
        File(pkgDir, "DesktopBuildConfig.kt").writeText(text)
    }
}

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    id("toolbox.kmp.l10n")
}

kotlin {
    // JVM 21（与 miuix 对齐）。
    jvmToolchain(21)
    sourceSets["main"].kotlin.srcDir(generateDesktopBuildConfig)
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(project(":feature:agent-rive"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.core)
    // 桌面的 `Dispatchers.Main`（viewModelScope 要用），Compose Desktop 自己不带。
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)

    // ── test：离屏渲染证据与桌面装配验收（假上游 `:testkit` 不进任何交付物）──
    testImplementation(project(":testkit"))
    testImplementation(kotlin("test"))
    // JUnit4：kotlin-jvm 上 `kotlin("test")` 要显式给引擎。
    testImplementation(libs.junit)
    // 黄页是 Ktor 接口 ⇒ 用 MockEngine 喂假响应。
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.zxing.core)
    // 手势测试用虚拟时钟推进长按超时
    testImplementation(libs.kotlinx.coroutines.test)
}

/** `./gradlew :desktop:run` —— 真窗口。 */
compose.desktop {
    application {
        mainClass = "com.xjtu.toolbox.desktop.MainKt"
        buildTypes.release.proguard {
            // ProGuard 7.8.0（CMP 1.13 默认）带的 kotlin-metadata-jvm 2.2.0 读不了 Kotlin 2.4 元数据；7.10.0 带 2.4.0。
            version.set("7.10.0")
            isEnabled.set(true)
            // 仅裁剪 + 剥离调试属性，不做字节码重写优化（避免 Compose 状态机在 PartialEvaluator 卡数分钟或改坏验证）。
            optimize.set(false)
            // 开启混淆阶段仅用于触发 AttributeShrinker 清理 LocalVariableTable / SourceDebugExtension；
            // proguard-rules.pro 里用 -keepnames / -keepclassmembernames 保留全部存活类与成员原名。
            obfuscate.set(true)
            configurationFiles.from(
                rootProject.file("gradle/proguard-common.pro"),
                project.file("proguard-rules.pro"),
            )
        }
        // Windows 只让 jpackage 出免安装目录，安装程序由 `packageInstaller` 打（见 desktop/installer/）。
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.AppImage, TargetFormat.Dmg)
            // 应用名 = 启动器的名字。Linux 的 deb 包名与 /opt 目录只认 ASCII（desktop-linux.yml 的图标校验跟着它）。
            packageName = if (isWindowsHost) "岱宗盒子" else "xjtu-dzhz"
            // jpackage 只接受 x.y.z 形式的版本号。
            packageVersion = desktopPackageVersion
            // Windows 上是任务管理器与通知里显示的名字
            description = if (isWindowsHost) "岱宗盒子" else "Daizong Box"
            vendor = "XJTU ToolBox"
            copyright = "Copyright © XJTU ToolBox contributors"

            // jlink 要收进运行时的那套 JDK 模块。插件自带的只有 java.base / java.desktop /
            // java.logging / jdk.crypto.ec 四个，其余靠 jdeps 看完字节码去猜。
            // 这里的回环代理直接用 `com.sun.net.httpserver.HttpServer`（media/LoopbackStreamProxy.kt），
            // 不赌 jdeps 的自动建议 —— 漏了不会编译失败，只会在**装好的包**里「取不到流」，
            // 而那台机器上没 JDK、看不到 stacktrace。重复点名无害（jlink 多给 --add-modules 是并集）。
            modules("jdk.httpserver")

            linux {
                // 由 App 图标导出（见 docs/desktop.md）。
                iconFile.set(project.file("icons/linux.png"))
                menuGroup = "Education"
                appCategory = "Education"
                // ⚠️ jpackage 的 `--linux-deb-maintainer` 只收邮箱，自己会拼成 `<vendor> <邮箱>`。
                debMaintainer = "114236693+Triangle-GitHub@users.noreply.github.com"
            }

            windows {
                iconFile.set(project.file("icons/windows.ico"))
            }

            macOS {
                // 只出 arm64：jpackage 不能交叉构建，CI 用 Apple Silicon 的 macos-latest（见 desktop-macos.yml）。
                iconFile.set(project.file("icons/macos.icns"))
                // ⚠️ 发版后不可更改：它决定 `xjtu://` 协议的登记、偏好设置与系统通知的归属，也是 `~/Library` 下数据与缓存目录的名字
                // （`JvmAppDirs.MAC_BUNDLE_ID`，`JvmAppDirsJvmTest` 核对两边一致）。口径与 Android 的 applicationId 相同。
                bundleID = "com.xjtu.toolbox"
                // 菜单栏里的应用名（jpackage `--mac-package-name`，上限 16 个字符）；文件名仍是 ASCII 的 xjtu-dzhz，
                // 访达里看到的中文名由下面的 CFBundleDisplayName 给出。
                dockName = "岱宗盒子"
                infoPlist {
                    extraKeysRawXml = """
                        <key>CFBundleDisplayName</key>
                        <string>岱宗盒子</string>
                        <key>CFBundleURLTypes</key>
                        <array>
                            <dict>
                                <key>CFBundleURLName</key>
                                <string>com.xjtu.toolbox</string>
                                <key>CFBundleURLSchemes</key>
                                <array>
                                    <string>xjtu</string>
                                </array>
                            </dict>
                        </array>
                    """.trimIndent()
                }
                // 签名与公证需要 Apple Developer 账号，暂不做；有了之后在这里配 signing { } / notarization { }（见 docs/desktop.md）。
            }
        }
    }
}

// --compress=1（常量字符串共享）让 lib/modules 少占约 18 MB 磁盘空间，且不会像 zip-6/zip-9 那样破坏外层 LZMA2/XZ/GZIP 压缩率。
tasks.withType<AbstractJLinkTask>().configureEach {
    freeArgs.add("--compress=1")
}

// ProGuard 完成后：裁掉 JNA 中非本机平台的 native 分发库，并把 JAR 改为 ZipEntry.STORED（level 0），
// 让外层压缩器（gzip / deb xz / Inno lzma2/max solid / macOS ULMO）直接做跨 JAR 压缩。
tasks.withType<AbstractProguardTask>().configureEach {
    val outputDir = destinationDir
    val keepJnaPrefix = jnaHostPrefix
    inputs.property("jnaHostPrefix", keepJnaPrefix ?: "all")
    inputs.property("repackStoredJars", true)
    doLast {
        val jnaNativeNames = listOf("jnidispatch.dll", "libjnidispatch.so", "libjnidispatch.jnilib", "libjnidispatch.a")
        outputDir.get().asFile.listFiles { f -> f.isFile && f.extension == "jar" }.orEmpty().forEach { jar ->
            val tmp = File(jar.parentFile, "${jar.name}.repack.tmp")
            try {
                ZipFile(jar).use { zin ->
                    ZipOutputStream(tmp.outputStream().buffered()).use { zout ->
                        val entries = zin.entries()
                        while (entries.hasMoreElements()) {
                            val entry = entries.nextElement()
                            val name = entry.name
                            val dropJnaNative = keepJnaPrefix != null &&
                                name.startsWith("com/sun/jna/") &&
                                jnaNativeNames.any { name.endsWith(it) } &&
                                !name.startsWith(keepJnaPrefix)
                            if (dropJnaNative) continue
                            val bytes = if (entry.isDirectory) ByteArray(0) else zin.getInputStream(entry).use { it.readBytes() }
                            val outEntry = ZipEntry(name).apply {
                                method = ZipEntry.STORED
                                size = bytes.size.toLong()
                                compressedSize = bytes.size.toLong()
                                crc = CRC32().apply { update(bytes) }.value
                                if (entry.time >= 0) time = entry.time
                            }
                            zout.putNextEntry(outEntry)
                            if (bytes.isNotEmpty()) zout.write(bytes)
                            zout.closeEntry()
                        }
                    }
                }
                Files.move(tmp.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                tmp.delete()
            }
        }
    }
}

/** `./gradlew :desktop:renderScreens` —— 离屏把 :core 的屏渲染成 PNG。 */
tasks.register<JavaExec>("renderScreens") {
    group = "verification"
    description = "把 :core 的屏离屏渲染成 PNG（无需显示服务器；含真登录后的图书馆）"
    mainClass.set("com.xjtu.toolbox.desktop.RenderScreensKt")
    classpath = sourceSets["test"].runtimeClasspath
    args = listOf(layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
}

tasks.register<JavaExec>("renderDegreePreview") {
    group = "verification"
    description = "Render the degree progress screen with offline fixtures"
    mainClass.set("com.xjtu.toolbox.desktop.RenderDegreePreviewKt")
    classpath = sourceSets["test"].runtimeClasspath
    args = listOf(layout.buildDirectory.dir("degree-preview").get().asFile.absolutePath)
}

tasks.register<JavaExec>("renderBusPreview") {
    group = "verification"
    description = "Render the campus bus screen with offline fixtures at phone, landscape and tablet sizes"
    mainClass.set("com.xjtu.toolbox.desktop.RenderBusPreviewKt")
    classpath = sourceSets["test"].runtimeClasspath
    args = listOf(layout.buildDirectory.dir("bus-preview").get().asFile.absolutePath)
}

tasks.register<JavaExec>("renderHomePreview") {
    group = "verification"
    description = "Render the shared home screen with offline fixtures at phone and desktop sizes"
    mainClass.set("com.xjtu.toolbox.desktop.RenderHomePreviewKt")
    classpath = sourceSets["test"].runtimeClasspath
    // -PhomePreview=home-head-busy.png,home-mobile.png 只渲染这几张；-Ptheme=文件夹 渲染那里的 theme.json
    args = listOfNotNull(
        layout.buildDirectory.dir("home-preview").get().asFile.absolutePath,
        providers.gradleProperty("homePreview").orElse("").get(),
        providers.gradleProperty("theme").orNull?.let { rootProject.file(it).absolutePath },
    )
}

tasks.register<JavaExec>("renderInterfaceRefinements") {
    group = "verification"
    mainClass.set("com.xjtu.toolbox.desktop.RenderInterfaceRefinementsKt")
    classpath = sourceSets["test"].runtimeClasspath
    args = listOf(layout.buildDirectory.dir("interface-preview").get().asFile.absolutePath)
}

tasks.register<JavaExec>("renderCampusExperience") {
    group = "verification"
    description = "Render offline previews of the meal report and notification filters"
    mainClass.set("com.xjtu.toolbox.desktop.RenderCampusExperienceKt")
    classpath = sourceSets["test"].runtimeClasspath
    args = listOf(layout.buildDirectory.dir("campus-experience-preview").get().asFile.absolutePath)
}

/** `./gradlew :desktop:packageTarGz` —— 把 jpackage 的 app-image（免安装目录）打成 `tar.gz`。 */
tasks.register<org.gradle.api.tasks.bundling.Tar>("packageTarGz") {
    group = "distribution"
    description = "把 app-image 打成 tar.gz（免安装：解压后直接跑 bin/xjtu-dzhz）"
    dependsOn("createReleaseDistributable")
    outputs.upToDateWhen { false }
    useFileSystemPermissions()
    compression = org.gradle.api.tasks.bundling.Compression.GZIP
    archiveFileName.set("xjtu-dzhz-$desktopPackageVersion-linux-x64.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("compose/binaries/main-release/tar"))
    from(layout.buildDirectory.dir("compose/binaries/main-release/app"))
}

/**
 * Windows 安装程序：卸载程序（不带安装内容的界面）→ Inno 静默引擎 → 把引擎嵌进界面，得到单个 exe。
 */
abstract class PackageInstaller : DefaultTask() {
    @get:InputDirectory abstract val appImage: DirectoryProperty
    @get:InputDirectory abstract val sources: DirectoryProperty
    @get:InputDirectory abstract val icons: DirectoryProperty
    @get:Input abstract val version: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun run() {
        val dir = output.get().asFile
        buildUi("uninstall", null)
        exec.exec {
            commandLine(
                findIscc().path, "/Q", "/DAppVersion=${version.get()}", "/DSourceDir=${appImage.get().asFile.path}",
                "/DUninstallerExe=${File(dir, "uninstall/uninstall.exe").path}", "/DOutputDir=${dir.path}",
                File(sources.get().asFile, "engine.iss").path,
            )
        }
        buildUi("setup", File(dir, "engine.exe"))
        File(dir, "setup/setup.exe").copyTo(File(dir, "xjtu-dzhz-${version.get()}.exe"), overwrite = true)
    }

    private fun buildUi(name: String, payload: File?) {
        exec.exec {
            commandLine(
                "dotnet", "build", File(sources.get().asFile, "ui/Installer.csproj").path, "-c", "Release", "-nologo",
                "-v", "quiet", "--no-incremental", "-o", File(output.get().asFile, name).path,
                "-p:AssemblyName=$name", "-p:Version=${version.get()}",
            )
            if (payload != null) {
                val size = appImage.get().asFileTree.files.sumOf { it.length() }
                args("-p:Payload=${payload.path}", "-p:InstalledSize=$size")
            }
        }
    }

    /** Inno Setup 6 的编译器：环境变量 `INNO_SETUP`（目录）优先，其次是两个默认安装位置。 */
    private fun findIscc(): File = listOfNotNull(
        System.getenv("INNO_SETUP"),
        System.getenv("LOCALAPPDATA")?.let { "$it/Programs/Inno Setup 6" },
        System.getenv("ProgramFiles(x86)")?.let { "$it/Inno Setup 6" },
    ).map { File(it, "ISCC.exe") }.firstOrNull(File::isFile)
        ?: error("找不到 Inno Setup 6，先装它：winget install JRSoftware.InnoSetup")
}

if (isWindowsHost) {
    tasks.register<PackageInstaller>("packageInstaller") {
        group = "distribution"
        description = "打 Windows 安装程序（需要 Inno Setup 6 与 .NET SDK）"
        dependsOn("createReleaseDistributable")
        appImage.set(layout.buildDirectory.dir("compose/binaries/main-release/app/岱宗盒子"))
        sources.set(layout.projectDirectory.dir("installer"))
        icons.set(layout.projectDirectory.dir("icons"))
        version.set(desktopPackageVersion)
        output.set(layout.buildDirectory.dir("installer"))
    }
}

/** 给 deb 补上推荐依赖（jpackage 只会写硬依赖，而没有 libsecret 时凭据按明文加 0600 存也能用），并用 xz 重压避免 Ubuntu 24.04 默认 zstd。 */
abstract class AddDebRecommends : DefaultTask() {
    @get:Internal abstract val debDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun run() {
        debDir.get().asFile.listFiles { f -> f.extension == "deb" }.orEmpty().forEach { deb ->
            val work = File(temporaryDir, "root").apply { deleteRecursively() }
            exec.exec { commandLine("dpkg-deb", "-R", deb.path, work.path) }
            val control = File(work, "DEBIAN/control")
            val lines = control.readLines().filterNot { it.startsWith("Recommends:") }
            control.writeText(lines.flatMap { if (it.startsWith("Depends:")) listOf(it, "Recommends: libsecret-1-0") else listOf(it) }
                .joinToString("\n", postfix = "\n"))
            exec.exec { commandLine("dpkg-deb", "-Zxz", "-z6", "--root-owner-group", "-b", work.path, deb.path) }
        }
    }
}

if (isLinuxHost) {
    val addDebRecommends = tasks.register<AddDebRecommends>("addDebRecommends") {
        debDir.set(layout.buildDirectory.dir("compose/binaries/main/deb"))
    }
    tasks.matching { it.name == "packageDeb" }.configureEach { finalizedBy(addDebRecommends) }

    val addReleaseDebRecommends = tasks.register<AddDebRecommends>("addReleaseDebRecommends") {
        debDir.set(layout.buildDirectory.dir("compose/binaries/main-release/deb"))
    }
    tasks.matching { it.name == "packageReleaseDeb" }.configureEach { finalizedBy(addReleaseDebRecommends) }
}

/** 用 ULMO（LZMA）重压 macOS .dmg（Apple Silicon 最低 macOS 11，ULMO 自 10.15 起受支持）。 */
abstract class RecompressDmg : DefaultTask() {
    @get:Internal abstract val dmgDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun run() {
        dmgDir.get().asFile
            .listFiles { f -> f.isFile && f.extension == "dmg" && !f.name.startsWith(".") }
            .orEmpty()
            .forEach { dmg ->
                val tmp = File(dmg.parentFile, ".${dmg.nameWithoutExtension}.ulmo-tmp.dmg").apply { delete() }
                val tmpDmg = File("${tmp.path}.dmg").apply { delete() }
                try {
                    exec.exec { commandLine("hdiutil", "convert", dmg.path, "-format", "ULMO", "-o", tmp.path) }
                    val produced = tmp.takeIf(File::isFile) ?: tmpDmg
                    check(produced.isFile) { "hdiutil 没有产出 ${produced.path}" }
                    try {
                        Files.move(
                            produced.toPath(),
                            dmg.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(produced.toPath(), dmg.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    tmp.delete()
                    tmpDmg.delete()
                }
            }
    }
}

if (isMacHost) {
    val recompressReleaseDmg = tasks.register<RecompressDmg>("recompressReleaseDmg") {
        dmgDir.set(layout.buildDirectory.dir("compose/binaries/main-release/dmg"))
    }
    tasks.matching { it.name == "packageReleaseDmg" }.configureEach { finalizedBy(recompressReleaseDmg) }
}

tasks.named<Test>("test") {
    val root = layout.buildDirectory.dir("testStoreRoot")
    doFirst { root.get().asFile.deleteRecursively() }
    systemProperty("xjtu.toolbox.keyValueRoot", root.get().asFile.absolutePath)
}
