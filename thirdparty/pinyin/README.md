# :thirdparty:pinyin（vendored）

上游：[xjtu-dzhz/kmp-pinyin](https://github.com/xjtu-dzhz/kmp-pinyin) 0.1.0（MIT，同步自 `9d21e6b`），拼音搜索匹配：
搜索框用全拼、首字母、拼音汉字混打搜中文，多音字取全部读音，模糊音可开关。

## 为什么放进仓库

上游还没发布到 Maven Central。工具箱照常声明 `io.github.xjtu-dzhz:kmp-pinyin` 这条坐标
（`gradle/libs.versions.toml` 的 `kmp-pinyin`，由 `:shared:model` 以 `api` 带给各模块），
根 `build.gradle.kts` 用 `dependencySubstitution` 把它顶替成本模块。上游发布后删掉本目录和
那一行顶替，调用点一行都不用改。

## 同步

源码与测试原样取自上游同版本（`src/commonMain`、`src/commonTest`），不在这里改：
要改先改上游，再整目录覆盖过来，更新上面的提交号，版本号变了就把 `libs.versions.toml` 的 `kmpPinyin` 改成同一版本。
读音表 `PinyinTable.kt` 是上游 `tools/gen-pinyin-table.py` 从 mozillazg/pinyin-data 生成的，许可见 `NOTICE`。
