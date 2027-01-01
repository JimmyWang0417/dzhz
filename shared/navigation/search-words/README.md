# 搜索词表

首页搜索和反馈问答读同一份。改词只需编辑对应的 UTF-8 JSON，再重新构建应用。

| 想改什么 | 文件 | 生效方式 |
| --- | --- | --- |
| 一个功能的口语叫法 | [serviceKeywords.json](serviceKeywords.json) | 在功能标题下加词，例如搜「挂科」能找到「成绩」。一个词只放一个功能，对应的功能要真的存在。 |
| 同一个意思的不同叫法 | [synonyms.json](synonyms.json) | 每组双向互查，例如「学生卡」与「校园卡」。一个词只放一组，首词用纯中文或纯英文数字。 |
| 过滤套话 | [stopWords.json](stopWords.json) | 「怎么」「请问」这类词先去掉再匹配。 |
| 太宽泛的词 | [genericWords.json](genericWords.json) | 「今天」「建议」不据此推断是哪个功能。 |
| 首页直接回答的问法 | [answers.json](answers.json) | 余额、第几周、接下来的安排、下场考试。两个字的说法只认句末，「考试成绩」不算问考试；句子里有 except 的词就不答，例如「电费余额」。 |
| 问句的说法 | [askWords.json](askWords.json) | 「在哪」「是多少」这类词从首尾去掉，剩下问的是什么。 |

功能标题沿用 [AppServices](../src/commonMain/kotlin/com/xjtu/toolbox/home/AppServices.kt) 的原名，目录里已有的标题、别名和子功能名自动参与搜索，不用再抄一遍。词条用半角小写英文，避免空词。

匹配逻辑在 [SearchWords](../src/commonMain/kotlin/com/xjtu/toolbox/home/SearchWords.kt)。改词后执行 `./gradlew :shared:navigation:jvmTest :feature:home:jvmTest :feature:community:jvmTest`。
