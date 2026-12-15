// :testkit —— 假的校园上游，只给测试与离屏证据用；⚠️ 绝不能进任何交付物（假统一认证收任何密码）。
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    // JVM 21（与 miuix 对齐）。
    jvmToolchain(21)
}

dependencies {
    // 只给 makeWritable 这类辅助函数自己的用例用；JUnit4：kotlin-jvm 上 `kotlin("test")` 要显式给引擎。
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}
