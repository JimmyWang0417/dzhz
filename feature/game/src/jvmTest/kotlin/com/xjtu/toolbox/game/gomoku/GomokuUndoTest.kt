package com.xjtu.toolbox.game.gomoku

import kotlin.test.Test
import kotlin.test.assertEquals

class GomokuUndoTest {
    @Test
    fun `人机：轮到玩家时连 AI 那手一起撤，玩家刚赢时只撤自己的`() {
        // 对局中和输给 AI 时都轮到玩家
        assertEquals(2, gomokuUndoSteps(versusAi = true, playersTurn = true))
        assertEquals(1, gomokuUndoSteps(versusAi = true, playersTurn = false))
        assertEquals(1, gomokuUndoSteps(versusAi = false, playersTurn = true))
    }
}
