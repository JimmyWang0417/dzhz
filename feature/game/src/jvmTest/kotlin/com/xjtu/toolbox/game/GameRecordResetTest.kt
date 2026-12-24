package com.xjtu.toolbox.game

import com.xjtu.toolbox.game.blocks.BlocksMode
import com.xjtu.toolbox.game.blocks.blocksRecordId
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameRecordResetTest {
    private fun withRecords(block: () -> Unit) {
        val previous = keyValueStoreRootOverride
        val directory = Files.createTempDirectory("game-record-reset").toFile()
        keyValueStoreRootOverride = directory
        try {
            block()
        } finally {
            keyValueStoreRootOverride = previous
            directory.deleteRecursively()
        }
    }

    @Test
    fun clearsLegacyGomokuAiCountersAcrossDifficulties() = withRecords {
        val persisted = keyValueStore("games")
        persisted.putInt("gomoku_loss_easy", 12)
        persisted.putInt("gomoku_win_hard", 2)
        persisted.putInt("gomoku_draw_hell", 1)
        persisted.putInt("gomoku_win_local", 3)
        persisted.putInt("gomoku_win_online", 4)
        persisted.putInt("go_loss_local", 5)
        GameStore.recordOpened(AppRoute.GameGomoku.id)
        val version = GameStore.version

        GameStore.clearRecord(LocalGameRecord.GOMOKU_AI)

        assertEquals(version + 1, GameStore.version)
        assertFalse(GameStore.hasRecord(LocalGameRecord.GOMOKU_AI))
        assertEquals(3, GameStore.wins(GameIds.GOMOKU, "local"))
        assertEquals(4, GameStore.wins(GameIds.GOMOKU, "online"))
        assertEquals(5, GameStore.losses(GameIds.GO, "local"))
        assertEquals(listOf(AppRoute.GameGomoku.id), GameStore.recentRoutes())
        GameStore.recordResult(GameIds.GOMOKU, "easy", GameResult.LOSS)
        assertEquals(1, GameStore.losses(GameIds.GOMOKU, "easy"))
    }

    @Test
    fun clearsAllBlocksModesAndLeavesOtherScoresAndSettings() = withRecords {
        for (mode in BlocksMode.entries) GameStore.submitScore(blocksRecordId(mode), 100)
        GameStore.submitScore(GameIds.BLOCKS, 50)
        GameStore.submitScore(GameIds.HOP, 80)
        GameStore.putString("game_setting", "saved")
        assertTrue(GameStore.hasRecord(LocalGameRecord.BLOCKS))

        GameStore.clearRecord(LocalGameRecord.BLOCKS)

        assertFalse(GameStore.hasRecord(LocalGameRecord.BLOCKS))
        assertTrue(BlocksMode.entries.all { GameStore.bestScore(blocksRecordId(it)) == 0 })
        assertEquals(80, GameStore.bestScore(GameIds.HOP))
        assertEquals("saved", GameStore.getString("game_setting"))
        val version = GameStore.version
        GameStore.clearRecord(LocalGameRecord.BLOCKS)
        assertEquals(version, GameStore.version)
    }

    @Test
    fun undoRestoresEachBlocksScoreAndPreservesNewHigherScores() = withRecords {
        val marathon = blocksRecordId(BlocksMode.MARATHON)
        val ultra = blocksRecordId(BlocksMode.ULTRA)
        GameStore.submitScore(marathon, 100)
        GameStore.submitScore(ultra, 255)
        GameStore.submitScore(GameIds.BLOCKS, 80)

        val previous = GameStore.bestScoreSnapshot(LocalGameRecord.BLOCKS)
        GameStore.clearRecord(LocalGameRecord.BLOCKS)
        assertFalse(GameStore.hasRecord(LocalGameRecord.BLOCKS))

        GameStore.submitScore(ultra, 300)
        GameStore.restoreBestScores(previous)

        assertEquals(100, GameStore.bestScore(marathon))
        assertEquals(300, GameStore.bestScore(ultra))
        assertEquals(80, GameStore.bestScore(GameIds.BLOCKS))
        assertEquals(0, GameStore.bestScore(blocksRecordId(BlocksMode.RISE)))
    }

    @Test
    fun undoRestoresUltraAfterClearingItsOnlyScore() = withRecords {
        val ultra = blocksRecordId(BlocksMode.ULTRA)
        GameStore.submitScore(ultra, 255)

        val previous = GameStore.bestScoreSnapshot(LocalGameRecord.BLOCKS)
        GameStore.clearRecord(LocalGameRecord.BLOCKS)
        assertEquals(0, GameStore.bestScore(ultra))

        GameStore.restoreBestScores(previous)
        assertEquals(255, GameStore.bestScore(ultra))
    }
}
