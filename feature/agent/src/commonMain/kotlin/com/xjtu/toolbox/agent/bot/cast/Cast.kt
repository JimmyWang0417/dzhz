package com.xjtu.toolbox.agent.bot.cast

/** 小岱的角色名册（不含经典小岱：那只走 BotEngine）。顺序即设置页里的顺序。 */
val CAST: List<CastCharacter> = listOf(Clawd)

/**
 * 由外部骨骼素材画的角色：画法在 [com.xjtu.toolbox.agent.PidaiRigHost] 里按 [id] 找，只有装了渲染器的端才有。
 * 画布四边就是她的边：底边是平的，像趴在栏上。
 */
class RigCast(id: String, label: String, val credit: String) : CastCharacter(id, label) {
    override val pokeSec = 1.0
    override val comboSec = 2.5
    override val floor = 122.0

    override fun draw(s: Sketch, p: CastPose) = Unit
}

val Whale = RigCast(
    "whale", "大肥鱼",
    credit = "形象：上善无形、ZipZipPipe；Live2D：氵六青。CC BY-NC-SA 4.0，本应用重新构图并改绑动作",
)

/** 骨骼角色的名册，排在 [CAST] 后面。 */
val RIG_CAST: List<RigCast> = listOf(Whale)

private val CAST_BY_ID = (CAST + RIG_CAST).associateBy { it.id }

fun castById(id: String?): CastCharacter? = CAST_BY_ID[id]
