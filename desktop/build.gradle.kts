import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.EdECPrivateKey
import java.util.Base64
import java.nio.file.attribute.PosixFilePermissions
import java.io.ByteArrayOutputStream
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
import org.gradle.api.tasks.Exec

// :desktop —— 桌面端（Linux / Windows / macOS），Compose Desktop 原生窗口；离屏渲染证据在 test 源集（依赖 `:testkit`，不能进交付物）。
/**
 * 桌面包的版本号（jpackage 的 `--app-version`）。⚠️ 必须与 `:app` 的 `versionName` 逐字相同：
 * 两个手抄本会漂（App 5.2.0 / 安装包 5.1.1 就是这么来的），`PackagingConsistencyGuardTest` 盯着这件事。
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
                // （`JvmAppDirs.MAC_BUNDLE_ID`，`PackagingConsistencyGuardTest` 核对两边一致）。口径与 Android 的 applicationId 相同。
                bundleID = "com.xjtu.toolbox"
                minimumSystemVersion = "12.0"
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

/**
 * macOS Sparkle 接入：下载并校验 Sparkle 发行包 → 嵌入 Sparkle.framework、编译 JNI 桥 →
 * 写入 SUFeedURL / SUPublicEDKey → 从内到外 ad-hoc 重签（保留主程序 JIT entitlements）→
 * 标记 `.jpackage.xml` 已签名，避免 jpackage 打 DMG 时二次覆盖签名。
 */
abstract class EmbedSparkle : DefaultTask() {
    @get:Internal abstract val appBundleDir: DirectoryProperty
    @get:Internal abstract val workDir: DirectoryProperty
    @get:Input abstract val feedUrl: Property<String>
    @get:InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val bridgeSource: RegularFileProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun run() {
        val localDir = System.getenv("SPARKLE_LOCAL_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
        if (localDir != null && File(localDir, "Sparkle.framework").isDirectory) {
            embedFramework(localDir)
            return
        }
        val work = workDir.get().asFile.apply { mkdirs() }
        val tarball = File(work, "Sparkle-2.11.1.tar.xz")
        val expectedSha = "d1ab0b72bb04127d1bc3c530a65521a69399149c772d18937e4b5a18a73ade98"
        if (!tarball.isFile || sha256(tarball) != expectedSha) {
            tarball.delete()
            exec.exec {
                commandLine("curl", "-fL", "--retry", "3", "-o", tarball.absolutePath,
                    "https://github.com/sparkle-project/Sparkle/releases/download/2.11.1/Sparkle-2.11.1.tar.xz")
            }
        }
        check(sha256(tarball) == expectedSha) { "Sparkle 压缩包 SHA-256 不匹配" }

        val extracted = File(work, "extracted").apply { mkdirs() }
        val fwSrc = File(extracted, "Sparkle.framework")
        if (!File(fwSrc, "Versions/B/Sparkle").isFile || !File(extracted, "bin/generate_appcast").isFile) {
            exec.exec { commandLine("tar", "-xf", tarball.absolutePath, "-C", extracted.absolutePath, "./Sparkle.framework", "./bin") }
        }

        embedFramework(extracted)
    }

    private fun embedFramework(extracted: File) {
        val fwSrc = File(extracted, "Sparkle.framework")
        val app = File(appBundleDir.get().asFile, "xjtu-dzhz.app")
        check(app.isDirectory) { "找不到 app bundle：${app.absolutePath}" }
        val contents = File(app, "Contents")
        val frameworks = File(contents, "Frameworks").apply { mkdirs() }
        val fwDst = File(frameworks, "Sparkle.framework")
        if (fwDst.exists()) exec.exec { commandLine("rm", "-rf", fwDst.absolutePath) }
        exec.exec { commandLine("ditto", fwSrc.absolutePath, fwDst.absolutePath) }

        // 非沙盒包默认不走 XPC 安装服务（走 Autoupdate + Updater.app），移除 XPCServices 及其根符号链接
        exec.exec { commandLine("rm", "-rf", File(fwDst, "Versions/B/XPCServices").absolutePath) }
        val xpcLink = File(fwDst, "XPCServices")
        Files.deleteIfExists(xpcLink.toPath())

        // 编译 JNI 桥（arm64，最低 macOS 12.0，@rpath 指向同目录的 Sparkle.framework）
        val javaHome = System.getProperty("java.home")
        val dylib = File(frameworks, "libdzhzsparkle.dylib")
        exec.exec {
            commandLine(
                "clang", "-dynamiclib", "-arch", "arm64", "-mmacosx-version-min=12.0", "-fobjc-arc",
                "-I$javaHome/include", "-I$javaHome/include/darwin",
                "-F${frameworks.absolutePath}", "-framework", "Sparkle", "-framework", "Foundation", "-framework", "AppKit",
                "-Wl,-rpath,@loader_path", "-install_name", "@rpath/libdzhzsparkle.dylib",
                "-o", dylib.absolutePath, bridgeSource.get().asFile.absolutePath,
            )
        }

        // SUPublicEDKey：CI 正式发版用 SPARKLE_ED_PRIVATE_KEY 推导（保证与 appcast 签名同源）；
        // 本地开发未配置时生成并复用 ~/.config/xjtu-dzhz/sparkle-dev-ed25519.key。
        val pubKeyB64 = resolveSparklePublicKey()
        val plist = File(contents, "Info.plist").absolutePath
        setPlist(exec, plist, "SUFeedURL", "-string", feedUrl.get())
        setPlist(exec, plist, "SUPublicEDKey", "-string", pubKeyB64)
        setPlist(exec, plist, "SUEnableAutomaticChecks", "-bool", "true")
        setPlist(exec, plist, "SUScheduledCheckInterval", "-integer", "86400")

        // 从内到外 ad-hoc 重签（主 bundle 保留 JIT 所需 entitlements，不用 --deep 覆盖内层）
        // 告诉 jpackage 这个 app-image 已经签好，打 DMG 时直接沿用（否则它会用无 entitlements 的 codesign 重签一遍）
        val jpackageXml = File(contents, "app/.jpackage.xml")
        if (jpackageXml.isFile) {
            jpackageXml.writeText(jpackageXml.readText().replace("<signed>false</signed>", "<signed>true</signed>"))
        }

        val entOut = ByteArrayOutputStream()
        exec.exec {
            isIgnoreExitValue = true
            commandLine("codesign", "-d", "--entitlements", ":-", app.absolutePath)
            standardOutput = entOut
            errorOutput = ByteArrayOutputStream()
        }
        val entFile = File(temporaryDir, "app-entitlements.plist").apply {
            writeBytes(entOut.toByteArray())
        }
        val signTargets = listOf(
            File(fwDst, "Versions/B/Updater.app").absolutePath,
            File(fwDst, "Versions/B/Autoupdate").absolutePath,
            fwDst.absolutePath,
            dylib.absolutePath,
        )
        for (target in signTargets) {
            exec.exec { commandLine("codesign", "--force", "--sign", "-", target) }
        }
        exec.exec {
            val args = mutableListOf("codesign", "--force", "--sign", "-")
            if (entFile.length() > 0) args.addAll(listOf("--entitlements", entFile.absolutePath))
            args.add(app.absolutePath)
            commandLine(args)
        }
        exec.exec { commandLine("codesign", "--verify", "--deep", "--strict", app.absolutePath) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun setPlist(exec: ExecOperations, plist: String, key: String, typeFlag: String, value: String) {
        exec.exec { isIgnoreExitValue = true; commandLine("plutil", "-remove", key, plist); errorOutput = ByteArrayOutputStream() }
        exec.exec { commandLine("plutil", "-insert", key, typeFlag, value, plist) }
    }

    private fun resolveSparklePublicKey(): String {
        val envPub = System.getenv("SPARKLE_ED_PUBLIC_KEY")?.filter { !it.isWhitespace() }
        if (!envPub.isNullOrEmpty()) {
            val decoded = runCatching { Base64.getDecoder().decode(envPub) }
                .getOrElse { throw GradleException("SPARKLE_ED_PUBLIC_KEY 不是合法的 Base64", it) }
            check(decoded.size == 32) { "SPARKLE_ED_PUBLIC_KEY 解码后应为 32 字节 Ed25519 公钥，实际 ${decoded.size}" }
            return envPub
        }
        val envPriv = System.getenv("SPARKLE_ED_PRIVATE_KEY")?.filter { !it.isWhitespace() }
        val keyFile = File(System.getProperty("user.home"), ".config/xjtu-dzhz/sparkle-dev-ed25519.key")
        val seedB64: String = if (!envPriv.isNullOrEmpty()) {
            envPriv
        } else {
            if (!keyFile.isFile) {
                keyFile.parentFile.mkdirs()
                // 直接用 JDK 21 内置 Ed25519 生成，不依赖系统 openssl（macOS 自带 LibreSSL 不支持 Ed25519）
                val kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
                val generatedSeed = (kp.private as EdECPrivateKey).bytes.orElseThrow()
                check(generatedSeed.size == 32) { "JDK Ed25519 seed 长度异常：${generatedSeed.size}" }
                writeOwnerOnlyText(keyFile, Base64.getEncoder().encodeToString(generatedSeed))
            }
            keyFile.readText().trim()
        }
        val seed = runCatching { Base64.getDecoder().decode(seedB64) }
            .getOrElse { throw GradleException("SPARKLE_ED_PRIVATE_KEY 不是合法的 Base64", it) }
        check(seed.size == 32) { "SPARKLE_ED_PRIVATE_KEY 解码后应为 32 字节 seed，实际 ${seed.size}" }
        // 全程在内存按 RFC 8032 推导 Ed25519 公钥：不落临时私钥文件，也不依赖外部 openssl
        return Base64.getEncoder().encodeToString(ed25519PublicKeyFromSeed(seed))
    }

    private fun writeOwnerOnlyText(file: File, content: String) {
        val path = file.toPath()
        Files.deleteIfExists(path)
        runCatching {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        }.onFailure {
            if (!Files.exists(path)) Files.createFile(path)
        }
        file.writeText(content)
    }

    private fun ed25519PublicKeyFromSeed(seed: ByteArray): ByteArray {
        val p = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
        val d = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(p)).mod(p)
        val bx = BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202")
        val by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(p)).mod(p)
        fun add(p1: Pair<BigInteger, BigInteger>, p2: Pair<BigInteger, BigInteger>): Pair<BigInteger, BigInteger> {
            val (x1, y1) = p1
            val (x2, y2) = p2
            val dxy = d.multiply(x1).mod(p).multiply(x2).mod(p).multiply(y1).mod(p).multiply(y2).mod(p)
            val x3 = x1.multiply(y2).add(x2.multiply(y1)).mod(p).multiply(BigInteger.ONE.add(dxy).modInverse(p)).mod(p)
            val y3 = y1.multiply(y2).add(x1.multiply(x2)).mod(p).multiply(BigInteger.ONE.subtract(dxy).mod(p).modInverse(p)).mod(p)
            return x3 to y3
        }
        val h = MessageDigest.getInstance("SHA-512").digest(seed)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = ((h[31].toInt() and 127) or 64).toByte()
        val scalar = BigInteger(1, ByteArray(32) { h[31 - it] })
        var acc = BigInteger.ZERO to BigInteger.ONE
        var base = bx to by
        for (bit in 0 until 256) {
            if (scalar.testBit(bit)) acc = add(acc, base)
            base = add(base, base)
        }
        val yBytes = acc.second.toByteArray()
        val out = ByteArray(32) { i ->
            val idx = yBytes.size - 1 - i
            if (idx >= 0) yBytes[idx] else 0
        }
        if (acc.first.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }
}

if (isMacHost) {
    val embedSparkle = tasks.register<EmbedSparkle>("embedSparkle") {
        appBundleDir.set(layout.buildDirectory.dir("compose/binaries/main-release/app"))
        workDir.set(layout.buildDirectory.dir("sparkle"))
        feedUrl.set(System.getenv("SPARKLE_FEED_URL")?.takeIf { it.isNotBlank() }
            ?: "https://github.com/xjtu-dzhz/dzhz/releases/latest/download/appcast.xml")
        bridgeSource.set(file("src/main/native/sparkle_bridge.m"))
        dependsOn("createReleaseDistributable")
        outputs.upToDateWhen { false }
    }
    // embedSparkle 只处理 main-release 目录，绝不能挂到非 release 的 packageDmg（两者共享输出会相互污染）
    tasks.matching { it.name == "packageReleaseDmg" }.configureEach {
        dependsOn(embedSparkle)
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
