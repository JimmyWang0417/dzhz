// :thirdparty:pinyin —— vendor 进来的 xjtu-dzhz/kmp-pinyin（MIT，来源与同步方式见同目录 README.md）。
// 包名保持 io.github.xjtudzhz.pinyin 不变；根 build.gradle.kts 用 dependencySubstitution 把
// io.github.xjtu-dzhz:kmp-pinyin 顶替成本模块，上游发布到 Maven Central 后删掉本模块即可，调用点不用改。
plugins {
    id("toolbox.kmp.library")
}
