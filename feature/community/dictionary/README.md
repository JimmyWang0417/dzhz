# 反馈问答离线词典

改词只需编辑对应的 UTF-8 JSON，再重新构建应用。下面每行对应一个独立文件。测试样例只记录预期行为，加词无需同步复制到测试数据。

| 想改什么 | 文件 | 生效方式 |
| --- | --- | --- |
| 按功能找入口 | [serviceKeywords.json](serviceKeywords.json) | 在服务标题下加词。例如搜「订场」可找到「场馆预订」。直接命中优先，仅凭所属服务不会触发草稿查重。 |
| 口语问题 | [phrases.json](phrases.json) | 先识别完整短语，再去套话。「下载不了」可命中「下载失败」，反向不扩展。目标按字面匹配。 |
| 同一个意思的不同叫法 | [synonyms.json](synonyms.json) | 每组双向互查，例如「餐卡」与「校园卡」。一个词只放一组，首词用纯中文或纯英文数字。 |
| 仅整句关联 | [expandWhenAlone.json](expandWhenAlone.json) | 去掉套话后只剩「成绩」才关联「绩点」。目标若有同义词，自动复用整组。 |
| 过滤干扰词 | [filters.json](filters.json) | stopWords 去套话，draftOnly 仅过滤草稿，noServiceExpansion 禁止通用词推断所属服务。 |
| 切词和拼音 | [tokenization.json](tokenization.json) | 中文片段长度、草稿英文最短长度、拼音长度及长文本普通片段上限。 |
| 排序和推荐数量 | [ranking.json](ranking.json) | 标题与回答权重、搜索和查重最低覆盖率、长草稿分数上限、同分排序、推荐条数。 |
| 问答页面文案 | [labels.json](labels.json) | 搜索、类别、空状态及查重提示。保留类别占位符 `{category}`。 |

服务标题沿用 [AppServices](../../../shared/navigation/src/commonMain/kotlin/com/xjtu/toolbox/home/AppServices.kt) 的原名。服务目录已有的标题、别名和子功能名自动参与搜索，无需复制。其余检索词用半角小写英文，避免空词。短语同位置优先匹配长词。

## 验证

在仓库根目录执行 `./gradlew :feature:community:jvmTest`。测试会逐项核对打包内容、功能归属、短语命中、同义词切分和参数范围。需要新增回归场景时，在 [测试数据](../src/jvmTest/resources/feedback/) 中添加问答和预期结果。

构建任务 embedQaDictionary 按文件名排序，以文件名去掉扩展名作为字段，合并到各端的公共代码。现有层增删词条无需改 Kotlin 或构建脚本。新增一种规则类型时，需要为它定义数据结构和匹配逻辑。
