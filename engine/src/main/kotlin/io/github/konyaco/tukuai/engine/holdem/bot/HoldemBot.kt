package io.github.konyaco.tukuai.engine.holdem.bot

import io.github.konyaco.tukuai.engine.core.Bot
import io.github.konyaco.tukuai.engine.core.BotLevel
import io.github.konyaco.tukuai.engine.holdem.HoldemAction
import io.github.konyaco.tukuai.engine.holdem.HoldemEval
import io.github.konyaco.tukuai.engine.holdem.HoldemPhase
import io.github.konyaco.tukuai.engine.holdem.HoldemRank
import io.github.konyaco.tukuai.engine.holdem.HoldemView
import kotlin.random.Random

/**
 * Three-tier Texas Hold'em AI:
 * - [BotLevel.EASY]: loose-passive, likes to see flops, rarely bluffs.
 * - [BotLevel.NORMAL]: solid ABC poker using hand strength and pot odds.
 * - [BotLevel.HARD]: position-aware, semi-bluffs strong draws, value-bets aggressively.
 */
class HoldemBot(private val level: BotLevel, seed: Long) : Bot<HoldemView, HoldemAction> {
    private val random = Random(seed)

    override fun act(view: HoldemView): HoldemAction {
        if (view.phase == HoldemPhase.HAND_OVER) return HoldemAction.NextHand
        val seat = view.seat ?: return HoldemAction.Check
        val toCall = view.toCall(seat)
        val stack = view.chips[seat]
        val maxTotal = view.maxTotalBet(seat)
        val pot = view.pot.coerceAtLeast(view.bigBlind)

        val strength = evaluateStrength(view)
        val potOdds = if (toCall == 0) 0.0 else toCall.toDouble() / (pot + toCall).toDouble()
        val draw = HoldemEval.hasStrongDraw(view.hand, view.board)
        val effective = (strength + if (draw && level != BotLevel.EASY) 0.14 else 0.0).coerceIn(0.0, 1.0)
        val noise = when (level) {
            BotLevel.EASY -> (random.nextDouble() - 0.5) * 0.22
            BotLevel.NORMAL -> (random.nextDouble() - 0.5) * 0.10
            BotLevel.HARD -> (random.nextDouble() - 0.5) * 0.06
        }
        val score = (effective + noise).coerceIn(0.0, 1.0)

        fun raiseTo(desiredTotal: Int): HoldemAction {
            if (!view.canRaise(seat)) return if (toCall == 0) HoldemAction.Check else HoldemAction.Call
            if (maxTotal <= view.minRaiseTotal) return HoldemAction.AllIn
            val clamped = desiredTotal.coerceIn(view.minRaiseTotal, maxTotal)
            if (clamped >= maxTotal || maxTotal - clamped < view.bigBlind) return HoldemAction.AllIn
            val rounded = ((clamped + view.smallBlind - 1) / view.smallBlind) * view.smallBlind
            val finalBet = rounded.coerceIn(view.minRaiseTotal, maxTotal)
            return if (finalBet >= maxTotal) HoldemAction.AllIn else HoldemAction.Bet(finalBet)
        }

        // Free to check: decide between betting for value / semi-bluff or checking.
        if (toCall == 0) {
            val betThreshold = when (level) {
                BotLevel.EASY -> 0.72
                BotLevel.NORMAL -> 0.60
                BotLevel.HARD -> 0.54
            }
            val bluffChance = when (level) {
                BotLevel.EASY -> 0.04
                BotLevel.NORMAL -> 0.08
                BotLevel.HARD -> if (draw) 0.35 else 0.14
            }
            if (score >= betThreshold || random.nextDouble() < bluffChance) {
                val sizing = when {
                    score >= 0.86 -> (pot * 0.75).toInt()
                    score >= 0.70 -> (pot * 0.55).toInt()
                    else -> (pot * 0.45).toInt()
                }.coerceAtLeast(view.bigBlind)
                return raiseTo(view.streetBets[seat] + sizing)
            }
            return HoldemAction.Check
        }

        // Facing a bet: compare strength against pot odds & stack commitment.
        val raiseThreshold = when (level) {
            BotLevel.EASY -> 0.86
            BotLevel.NORMAL -> 0.76
            BotLevel.HARD -> 0.72
        }
        val alreadyRaisedBig = view.currentBet >= view.bigBlind * 6
        if (score >= raiseThreshold && view.canRaise(seat) && (!alreadyRaisedBig || score >= 0.88)) {
            val factor = if (score >= 0.92) 1.0 else 0.6
            val desired = view.currentBet + maxOf(view.bigBlind * 2, (pot * factor).toInt())
            return raiseTo(desired)
        }

        val callMargin = when (level) {
            BotLevel.EASY -> potOdds * 0.65
            BotLevel.NORMAL -> potOdds * 0.95 + 0.06
            BotLevel.HARD -> potOdds * 1.02 + 0.05
        }
        // Always call tiny bets relative to pot if hand isn't total junk, or when already nearly all-in.
        val cheapCall = toCall <= view.bigBlind && score >= 0.28
        val committed = toCall <= stack / 6 && score >= 0.42
        return if (score >= callMargin || cheapCall || committed) HoldemAction.Call else HoldemAction.Fold
    }

    private fun evaluateStrength(view: HoldemView): Double {
        if (view.board.isEmpty()) return HoldemEval.preflopStrength(view.hand)
        val hv = HoldemEval.evaluate(view.hand + view.board)
        val base = when (hv.category) {
            HoldemRank.HIGH_CARD -> 0.16 + ((hv.tiebreakers.firstOrNull() ?: 7) - 2) / 12.0 * 0.14
            HoldemRank.ONE_PAIR -> {
                val pairRank = hv.tiebreakers.firstOrNull() ?: 7
                // Check if the pair is strictly on the board (so we only play kickers).
                val boardVals = view.board.filterIsInstance<io.github.konyaco.tukuai.engine.card.PlayingCard.Regular>()
                    .map { HoldemEval.value(it.rank) }
                val boardPair = boardVals.count { it == pairRank } >= 2
                if (boardPair) 0.28 else 0.42 + (pairRank - 2) / 12.0 * 0.22
            }
            HoldemRank.TWO_PAIR -> 0.70 + ((hv.tiebreakers.firstOrNull() ?: 8) - 2) / 12.0 * 0.08
            HoldemRank.THREE_OF_A_KIND -> 0.80 + ((hv.tiebreakers.firstOrNull() ?: 8) - 2) / 12.0 * 0.06
            HoldemRank.STRAIGHT -> 0.87
            HoldemRank.FLUSH -> 0.90
            HoldemRank.FULL_HOUSE -> 0.95
            HoldemRank.FOUR_OF_A_KIND -> 0.98
            HoldemRank.STRAIGHT_FLUSH -> 0.99
            HoldemRank.ROYAL_FLUSH -> 1.0
        }
        return base.coerceIn(0.05, 1.0)
    }
}
