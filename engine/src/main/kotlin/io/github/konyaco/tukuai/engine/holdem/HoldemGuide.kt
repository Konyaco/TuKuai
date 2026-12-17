package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.card.Rank
import io.github.konyaco.tukuai.engine.card.Suit
import io.github.konyaco.tukuai.engine.core.GuideBlock
import io.github.konyaco.tukuai.engine.core.GuideBlock.Entry
import io.github.konyaco.tukuai.engine.core.GuideBlock.Fold
import io.github.konyaco.tukuai.engine.core.GuideBlock.Point
import io.github.konyaco.tukuai.engine.core.GuideBlock.Text
import io.github.konyaco.tukuai.engine.core.GuideSection

/**
 * The Texas Hold'em rule book: every hand rank from Royal Flush to High Card comes with a
 * plain-language explanation and a real 5-card example verified by [HoldemEval].
 */
object HoldemGuide {
    private const val K = "tukuai.guide.holdem"

    private fun c(rank: Rank, suit: Suit) = PlayingCard.Regular(rank, suit)

    /** All ten hand rankings from strongest to weakest, each with a verified 5-card example. */
    val RANK_EXAMPLES: List<Pair<HoldemRank, List<PlayingCard>>> = listOf(
        HoldemRank.ROYAL_FLUSH to listOf(
            c(Rank.ACE, Suit.SPADES), c(Rank.KING, Suit.SPADES), c(Rank.QUEEN, Suit.SPADES),
            c(Rank.JACK, Suit.SPADES), c(Rank.TEN, Suit.SPADES),
        ),
        HoldemRank.STRAIGHT_FLUSH to listOf(
            c(Rank.NINE, Suit.HEARTS), c(Rank.EIGHT, Suit.HEARTS), c(Rank.SEVEN, Suit.HEARTS),
            c(Rank.SIX, Suit.HEARTS), c(Rank.FIVE, Suit.HEARTS),
        ),
        HoldemRank.FOUR_OF_A_KIND to listOf(
            c(Rank.ACE, Suit.SPADES), c(Rank.ACE, Suit.HEARTS), c(Rank.ACE, Suit.CLUBS),
            c(Rank.ACE, Suit.DIAMONDS), c(Rank.KING, Suit.SPADES),
        ),
        HoldemRank.FULL_HOUSE to listOf(
            c(Rank.QUEEN, Suit.SPADES), c(Rank.QUEEN, Suit.HEARTS), c(Rank.QUEEN, Suit.DIAMONDS),
            c(Rank.NINE, Suit.CLUBS), c(Rank.NINE, Suit.SPADES),
        ),
        HoldemRank.FLUSH to listOf(
            c(Rank.KING, Suit.DIAMONDS), c(Rank.JACK, Suit.DIAMONDS), c(Rank.EIGHT, Suit.DIAMONDS),
            c(Rank.FIVE, Suit.DIAMONDS), c(Rank.TWO, Suit.DIAMONDS),
        ),
        HoldemRank.STRAIGHT to listOf(
            c(Rank.TEN, Suit.SPADES), c(Rank.NINE, Suit.HEARTS), c(Rank.EIGHT, Suit.CLUBS),
            c(Rank.SEVEN, Suit.DIAMONDS), c(Rank.SIX, Suit.SPADES),
        ),
        HoldemRank.THREE_OF_A_KIND to listOf(
            c(Rank.JACK, Suit.SPADES), c(Rank.JACK, Suit.HEARTS), c(Rank.JACK, Suit.CLUBS),
            c(Rank.ACE, Suit.DIAMONDS), c(Rank.SEVEN, Suit.SPADES),
        ),
        HoldemRank.TWO_PAIR to listOf(
            c(Rank.KING, Suit.SPADES), c(Rank.KING, Suit.HEARTS), c(Rank.EIGHT, Suit.CLUBS),
            c(Rank.EIGHT, Suit.DIAMONDS), c(Rank.ACE, Suit.SPADES),
        ),
        HoldemRank.ONE_PAIR to listOf(
            c(Rank.TEN, Suit.SPADES), c(Rank.TEN, Suit.HEARTS), c(Rank.ACE, Suit.CLUBS),
            c(Rank.NINE, Suit.DIAMONDS), c(Rank.FOUR, Suit.SPADES),
        ),
        HoldemRank.HIGH_CARD to listOf(
            c(Rank.ACE, Suit.SPADES), c(Rank.QUEEN, Suit.HEARTS), c(Rank.NINE, Suit.CLUBS),
            c(Rank.SIX, Suit.DIAMONDS), c(Rank.THREE, Suit.SPADES),
        ),
    )

    fun sections(rules: HoldemRules?): List<GuideSection> = listOfNotNull(
        rules?.let { GuideSection(GuideSection.TABLE, table(it)) },
        GuideSection("goal", texts("goal", 2)),
        GuideSection("streets", texts("streets", 1..1) + points("streets", 2..6)),
        GuideSection("actions", texts("actions", 1..1) + points("actions", 2..6)),
        GuideSection(
            "ranks",
            listOf(
                Text("$K.ranks.1"),
                Fold(
                    id = "holdem_top",
                    title = "$K.ranks.fold.top",
                    args = listOf(5),
                    expandedByDefault = true,
                    blocks = RANK_EXAMPLES.take(5).map { (rank, cards) ->
                        Entry(
                            name = rank.key,
                            text = "$K.rank_desc.${rank.name.lowercase()}",
                            groups = listOf(cards),
                        )
                    },
                ),
                Fold(
                    id = "holdem_low",
                    title = "$K.ranks.fold.low",
                    args = listOf(5),
                    expandedByDefault = false,
                    blocks = RANK_EXAMPLES.drop(5).map { (rank, cards) ->
                        Entry(
                            name = rank.key,
                            text = "$K.rank_desc.${rank.name.lowercase()}",
                            groups = listOf(cards),
                        )
                    },
                ),
            ),
        ),
        GuideSection("end", texts("end", 1..2) + points("end", 3..4)),
    )

    private fun table(rules: HoldemRules): List<GuideBlock> {
        val t = "$K.table"
        return listOf(
            Point("$t.players", listOf(rules.players)),
            Point("$t.chips", listOf(rules.startingChips)),
            Point("$t.blinds", listOf(rules.smallBlind, rules.bigBlind)),
            if (rules.hands > 0) Point("$t.hands", listOf(rules.hands)) else Point("$t.elimination"),
            if (rules.blindDoubleEvery > 0) Point("$t.escalate", listOf(rules.blindDoubleEvery)) else Point("$t.fixed_blinds"),
        )
    }

    private fun texts(section: String, count: Int): List<GuideBlock> = texts(section, 1..count)
    private fun texts(section: String, numbers: IntRange): List<GuideBlock> = numbers.map { Text("$K.$section.$it") }
    private fun points(section: String, numbers: IntRange): List<GuideBlock> = numbers.map { Point("$K.$section.$it") }
}
