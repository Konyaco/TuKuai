package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.card.Rank

/** The ten standard Texas Hold'em hand ranks, lowest to highest. */
enum class HoldemRank {
    HIGH_CARD,
    ONE_PAIR,
    TWO_PAIR,
    THREE_OF_A_KIND,
    STRAIGHT,
    FLUSH,
    FULL_HOUSE,
    FOUR_OF_A_KIND,
    STRAIGHT_FLUSH,
    ROYAL_FLUSH;

    val key: String get() = "tukuai.holdem.rank.${name.lowercase()}"
}

/**
 * The evaluated strength of a poker hand: its [category], lexicographic [tiebreakers] (using
 * 2..14 where Ace is 14, or 5 for an A-2-3-4-5 straight), and the exact [bestFive] cards that
 * form the hand (empty if evaluated on fewer than 5 cards).
 */
data class HandValue(
    val category: HoldemRank,
    val tiebreakers: List<Int>,
    val bestFive: List<PlayingCard.Regular> = emptyList(),
) : Comparable<HandValue> {
    override fun compareTo(other: HandValue): Int {
        val c = category.ordinal.compareTo(other.category.ordinal)
        if (c != 0) return c
        for (i in 0 until minOf(tiebreakers.size, other.tiebreakers.size)) {
            val d = tiebreakers[i].compareTo(other.tiebreakers[i])
            if (d != 0) return d
        }
        return tiebreakers.size.compareTo(other.tiebreakers.size)
    }
}

/** Fast, exact evaluator for 5-to-7 card Texas Hold'em hands and pre-flop strength. */
object HoldemEval {
    /** Poker value of a rank: 2..14 (Ace high). */
    fun value(rank: Rank): Int = if (rank == Rank.ACE) 14 else rank.ordinal + 1

    /** Evaluates the best 5-card hand from [cards] (must contain 5..7 regular playing cards). */
    fun evaluate(cards: List<PlayingCard>): HandValue {
        val regular = cards.filterIsInstance<PlayingCard.Regular>()
        require(regular.size in 5..7) { "Need 5 to 7 cards to evaluate, got ${regular.size}" }
        if (regular.size == 5) return evalFive(regular)
        var best: HandValue? = null
        val n = regular.size
        val chosen = ArrayList<PlayingCard.Regular>(5)
        for (a in 0 until n - 4) {
            for (b in a + 1 until n - 3) {
                for (c in b + 1 until n - 2) {
                    for (d in c + 1 until n - 1) {
                        for (e in d + 1 until n) {
                            chosen.clear()
                            chosen.add(regular[a])
                            chosen.add(regular[b])
                            chosen.add(regular[c])
                            chosen.add(regular[d])
                            chosen.add(regular[e])
                            val v = evalFive(chosen)
                            if (best == null || v > best) best = v
                        }
                    }
                }
            }
        }
        return best!!
    }

    /** Evaluates a partial hand (2..7 cards) for live player hints even pre-flop. */
    fun evaluatePartial(cards: List<PlayingCard>): HandValue? {
        val regular = cards.filterIsInstance<PlayingCard.Regular>()
        if (regular.size < 2) return null
        if (regular.size >= 5) return evaluate(regular)
        val sorted = regular.sortedByDescending { value(it.rank) }
        val groups = sorted.groupBy { value(it.rank) }.entries
            .sortedWith(compareByDescending<Map.Entry<Int, List<PlayingCard.Regular>>> { it.value.size }.thenByDescending { it.key })
        val sizes = groups.map { it.value.size }
        val keys = groups.map { it.key }
        val cat = when {
            sizes[0] == 4 -> HoldemRank.FOUR_OF_A_KIND
            sizes[0] == 3 -> HoldemRank.THREE_OF_A_KIND
            sizes[0] == 2 && sizes.getOrNull(1) == 2 -> HoldemRank.TWO_PAIR
            sizes[0] == 2 -> HoldemRank.ONE_PAIR
            else -> HoldemRank.HIGH_CARD
        }
        return HandValue(cat, keys, sorted)
    }

    private fun evalFive(five: List<PlayingCard.Regular>): HandValue {
        val sorted = five.sortedByDescending { value(it.rank) }
        val vals = sorted.map { value(it.rank) }
        val flush = sorted.all { it.suit == sorted[0].suit }

        // Check straight: 5 distinct values either consecutive or A-5-4-3-2 wheel.
        val distinct = vals.distinct()
        val straightHigh = when {
            distinct.size != 5 -> 0
            distinct[0] - distinct[4] == 4 -> distinct[0]
            distinct == listOf(14, 5, 4, 3, 2) -> 5
            else -> 0
        }
        if (flush && straightHigh > 0) {
            val cat = if (straightHigh == 14) HoldemRank.ROYAL_FLUSH else HoldemRank.STRAIGHT_FLUSH
            val ordered = if (straightHigh == 5) sorted.drop(1) + sorted.first() else sorted
            return HandValue(cat, listOf(straightHigh), ordered)
        }

        val groups = sorted.groupBy { value(it.rank) }.entries
            .sortedWith(compareByDescending<Map.Entry<Int, List<PlayingCard.Regular>>> { it.value.size }.thenByDescending { it.key })
        val counts = groups.map { it.value.size }
        val ordered = groups.flatMap { it.value }
        val tie = groups.map { it.key }

        return when {
            counts[0] == 4 -> HandValue(HoldemRank.FOUR_OF_A_KIND, tie, ordered)
            counts[0] == 3 && counts[1] == 2 -> HandValue(HoldemRank.FULL_HOUSE, tie, ordered)
            flush -> HandValue(HoldemRank.FLUSH, vals, sorted)
            straightHigh > 0 -> {
                val ord = if (straightHigh == 5) sorted.drop(1) + sorted.first() else sorted
                HandValue(HoldemRank.STRAIGHT, listOf(straightHigh), ord)
            }
            counts[0] == 3 -> HandValue(HoldemRank.THREE_OF_A_KIND, tie, ordered)
            counts[0] == 2 && counts[1] == 2 -> HandValue(HoldemRank.TWO_PAIR, tie, ordered)
            counts[0] == 2 -> HandValue(HoldemRank.ONE_PAIR, tie, ordered)
            else -> HandValue(HoldemRank.HIGH_CARD, vals, sorted)
        }
    }

    /**
     * Heuristic 0.0..1.0 pre-flop strength for two hole cards (Chen-inspired), used by bots.
     */
    fun preflopStrength(hole: List<PlayingCard>): Double {
        val r = hole.filterIsInstance<PlayingCard.Regular>()
        if (r.size != 2) return 0.3
        val v1 = value(r[0].rank)
        val v2 = value(r[1].rank)
        val hi = maxOf(v1, v2)
        val lo = minOf(v1, v2)
        val suited = r[0].suit == r[1].suit
        var score = when (hi) {
            14 -> 10.0
            13 -> 8.0
            12 -> 7.0
            11 -> 6.0
            else -> hi / 2.0
        }
        if (hi == lo) {
            score = maxOf(5.0, score * 2.0)
        } else {
            if (suited) score += 2.0
            val gap = hi - lo - 1
            score -= when {
                gap == 0 -> 0.0
                gap == 1 -> 1.0
                gap == 2 -> 2.0
                gap == 3 -> 4.0
                else -> 5.0
            }
            if (gap <= 1 && hi < 12) score += 1.0
        }
        return (score / 20.0).coerceIn(0.05, 1.0)
    }

    /** Whether [hole] + [board] holds a 4-card flush draw or open-ended straight draw (pre-river). */
    fun hasStrongDraw(hole: List<PlayingCard>, board: List<PlayingCard>): Boolean {
        if (board.size !in 3..4) return false
        val all = (hole + board).filterIsInstance<PlayingCard.Regular>()
        if (all.groupBy { it.suit }.values.any { it.size == 4 }) return true
        val vals = all.map { value(it.rank) }.toSet().let { if (14 in it) it + 1 else it }
        return (1..10).any { start -> (start..start + 3).all { it in vals } }
    }
}
