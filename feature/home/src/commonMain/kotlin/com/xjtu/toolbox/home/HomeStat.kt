package com.xjtu.toolbox.home

import kotlinx.serialization.Serializable

/**
 * 一条首页状态：[value] 是大字主数据，[detail] 是补充说明，[lines] 是大尺寸小组件里列出的明细（最近几笔、今天的课……）。
 * [count] 是要处理的件数（加餐券的待领 + 待用），给入口按钮的数字气泡用；没有这个概念的功能为 null。
 */
@Serializable
data class HomeStat(
    val value: String = "",
    val detail: String? = null,
    val lines: List<HomeLine> = emptyList(),
    val count: Int? = null,
    /** 考试格专用：开考时刻（ISO，如 `2026-01-08T09:00`）；教务只给了日期时只有日期部分。 */
    val startAt: String? = null,
    /** 思源格专用：作业的截止时刻（epoch 毫秒）。摘要会存一整天，「明天」「已截止」要在读出来时按当下重写。 */
    val dueAt: Long? = null,
    /** 本轮只拿到部分数据。保留可用内容，但按失败间隔重试，不把调度状态写进摘要缓存。 */
    @kotlinx.serialization.Transient val needsRetry: Boolean = false,
)

/**
 * 小组件里的一条明细；[link] 非空时点这一行直接打开它（如某条通知的原文）。
 * [badge] 是窄卡里代替 [detail] 的短标记（如回复数），没有就照常显示 [detail]。
 */
@Serializable
data class HomeLine(val text: String, val link: String? = null, val detail: String? = null, val badge: String? = null)

/** 最近一场考试（名称 + 倒计时）在 `HomeStats.collect` 结果里的键。 */
const val EXAM_KEY = "exam_next"
