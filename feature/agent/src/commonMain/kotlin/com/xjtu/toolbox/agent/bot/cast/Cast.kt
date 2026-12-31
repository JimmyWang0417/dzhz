package com.xjtu.toolbox.agent.bot.cast

/** 小岱的角色名册（不含经典小岱：那只走 BotEngine）。顺序即设置页里的顺序。 */
val CAST: List<CastCharacter> = listOf(Clawd)

/**
 * 由外部骨骼素材画的角色：画法在 [com.xjtu.toolbox.agent.PidaiRigHost] 里按 [id] 找，只有装了渲染器的端才有。
 * 画布四边就是她的边：底边是平的，像趴在栏上。
 */
class RigCast(
    id: String,
    label: String,
    /** 形象的出处，选中时写在设置页；空 = 本应用自己画的，不写。 */
    val credit: String,
    /** 踱步时一直有脚踩着地，要匀速推着走（见 `PidaiMotion.glide`）；false = 一步一蹦。 */
    val glides: Boolean = false,
) : CastCharacter(id, label) {
    override val pokeSec = 1.0
    override val comboSec = 2.5
    override val floor = 122.0

    override fun draw(s: Sketch, p: CastPose) = Unit
}

val Whale = RigCast(
    "whale", "大肥鱼",
    credit = "形象：上善无形、ZipZipPipe；Live2D：氵六青。CC BY-NC-SA 4.0，本应用重新构图并改绑动作",
)

/** 「小猫」主题自带的那只橘猫，和主题里的是同一只；不用这个主题也能单独选。 */
val Kitten = RigCast("kitten", "橘猫", credit = "长相改自 MeltyCat（viztopia，MIT）；骨架和动作是自己做的", glides = true)

/** 一个永远睡不醒的大学生。旧版是只有一颗头的代码角色（#1149 移除），编号沿用它的，以前选过他的用户更新后还是他。 */
val Sleepy = RigCast("sleepy", "早八人", credit = "", glides = true)

/** 骨骼角色的名册，排在 [CAST] 后面。 */
val RIG_CAST: List<RigCast> = listOf(Whale, Kitten, Sleepy)

private val CAST_BY_ID = (CAST + RIG_CAST).associateBy { it.id }

fun castById(id: String?): CastCharacter? = CAST_BY_ID[id]
