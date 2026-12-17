package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.core.RulesPreset
import io.github.konyaco.tukuai.engine.core.WireCodec
import io.github.konyaco.tukuai.engine.core.WireReader
import io.github.konyaco.tukuai.engine.core.WireWriter

/**
 * No-limit Texas Hold'em (德州扑克), for 2 to 8 players: everyone starts with [startingChips]
 * and plays hands until [hands] have been played (0 = elimination until one player holds all
 * chips) or only one player still has chips left. When [blindDoubleEvery] > 0, the blinds
 * double every that many hands (capped at [startingChips] / 2).
 */
data class HoldemRules(
    val players: Int = 4,
    val startingChips: Int = 1000,
    val smallBlind: Int = 10,
    val bigBlind: Int = 20,
    /** How many hands a match lasts, or 0 to play until only one player remains. */
    val hands: Int = 6,
    /** Double the blinds every N hands; 0 keeps blinds fixed. */
    val blindDoubleEvery: Int = 0,
) {
    init {
        require(players in 2..8) { "2 to 8 players" }
        require(startingChips >= 100) { "At least 100 starting chips" }
        require(smallBlind >= 1 && bigBlind >= smallBlind * 2) { "Big blind must be at least twice small blind" }
        require(hands >= 0) { "Hands cannot be negative" }
        require(blindDoubleEvery >= 0) { "blindDoubleEvery cannot be negative" }
    }

    /** Small and big blinds for 1-based [handNumber]. */
    fun blindsFor(handNumber: Int): Pair<Int, Int> {
        if (blindDoubleEvery <= 0) return smallBlind to bigBlind
        val level = ((handNumber - 1) / blindDoubleEvery).coerceIn(0, 6)
        val factor = 1 shl level
        val cap = (startingChips / 2).coerceAtLeast(bigBlind)
        val bb = (bigBlind * factor).coerceAtMost(cap)
        val sb = (smallBlind * factor).coerceAtMost(bb / 2).coerceAtLeast(1)
        return sb to bb
    }

    companion object {
        val CLASSIC = HoldemRules(players = 4, startingChips = 1000, smallBlind = 10, bigBlind = 20, hands = 6)
        val HEADS_UP = HoldemRules(players = 2, startingChips = 1000, smallBlind = 10, bigBlind = 20, hands = 6)
        val SIX = HoldemRules(players = 6, startingChips = 1000, smallBlind = 10, bigBlind = 20, hands = 8)
        val EIGHT = HoldemRules(players = 8, startingChips = 1500, smallBlind = 10, bigBlind = 20, hands = 8)
        val TURBO = HoldemRules(players = 4, startingChips = 600, smallBlind = 20, bigBlind = 40, hands = 0, blindDoubleEvery = 2)

        val PRESETS = listOf(
            RulesPreset("classic", CLASSIC),
            RulesPreset("heads_up", HEADS_UP),
            RulesPreset("six", SIX),
            RulesPreset("eight", EIGHT),
            RulesPreset("turbo", TURBO),
        )

        val CODEC = object : WireCodec<HoldemRules> {
            override fun write(writer: WireWriter, value: HoldemRules) {
                writer.int(value.players).int(value.startingChips).int(value.smallBlind)
                    .int(value.bigBlind).int(value.hands).int(value.blindDoubleEvery)
            }

            override fun read(reader: WireReader) = HoldemRules(
                players = reader.int(),
                startingChips = reader.int(),
                smallBlind = reader.int(),
                bigBlind = reader.int(),
                hands = reader.int(),
                blindDoubleEvery = reader.int(),
            )
        }
    }
}
