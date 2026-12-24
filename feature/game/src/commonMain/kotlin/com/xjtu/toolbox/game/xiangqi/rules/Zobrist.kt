package com.xjtu.toolbox.game.xiangqi.rules

import kotlin.random.Random

/** 局面哈希（Zobrist）：固定种子 PRNG 生成的随机数表。 */
object Zobrist {
    private const val PIECE_TYPES = Piece.BZU - Piece.WSHUAI + 1
    private const val BOARD_SQUARES = Board.BOARD_PIECE_WIDTH * Board.BOARD_PIECE_HEIGHT

    private val zobristPlayer: Long
    private val zobristTable: LongArray

    init {
        val rng = Random(0x584A5455_5A4F4252L)
        zobristPlayer = rng.nextLong()
        zobristTable = LongArray(PIECE_TYPES * BOARD_SQUARES) { rng.nextLong() }
    }

    fun getZobristFromBoard(board: Array<IntArray>, redGo: Boolean): Long {
        var zobrist = 0L
        for (y in 0 until Board.BOARD_PIECE_HEIGHT) {
            for (x in 0 until Board.BOARD_PIECE_WIDTH) {
                val piece = board[y][x]
                if (Piece.isValid(piece)) {
                    zobrist = zobrist xor zobristTable[(piece - 1) * BOARD_SQUARES + y * Board.BOARD_PIECE_WIDTH + x]
                }
            }
        }
        if (redGo) {
            zobrist = zobrist xor zobristPlayer
        }
        return zobrist
    }
}
