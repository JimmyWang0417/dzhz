// l10n-ignore-file: 给模型看的工具结果
package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentDocBackend
import com.xjtu.toolbox.agent.AgentDocReader
import com.xjtu.toolbox.agent.AgentOcrClient

/** 每次读取固定使用调用时的识别设置。同一个阅读器的翻页复用缓存，切换账号后不共享。 */
internal abstract class HarmonyDocumentBackend(
    private val instanceKey: String,
    protected val offlineOcr: Boolean,
) : AgentDocBackend {
    final override fun ocrCacheKey(bytes: ByteArray): String = "$instanceKey:${AgentDocReader.contentKey(bytes)}"

    suspend fun read(
        name: String,
        bytes: ByteArray,
        options: AgentDocReader.Options,
        cloudOcr: () -> AgentOcrClient?,
    ): AgentDocReader.Doc {
        val ocr = if (offlineOcr) null else cloudOcr()
        if (ocr == null && AgentDocReader.ext(name) in setOf("doc", "ppt")) {
            val note = if (offlineOcr) {
                "当前为「本机离线识别」，老式 doc/ppt 无法本机解析且未上传。" +
                    "请在小岱设置中将「扫描件识别方式」切换为「DeepSeek 云端识别」并配置 DeepSeek Key 后重试。"
            } else {
                "老式 doc/ppt 无法本机解析，请在小岱设置中选择「DeepSeek 云端识别」并配置 DeepSeek Key 后重试。"
            }
            return AgentDocReader.Doc("result: needs_cloud_ocr; file: $name; $note")
        }
        return AgentDocReader.read(this, name, bytes, options, ocr)
    }
}
