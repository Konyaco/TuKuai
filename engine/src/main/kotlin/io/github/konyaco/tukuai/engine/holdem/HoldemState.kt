package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.core.Seat

enum class HoldemPhase {
    PREFLOP,
    FLOP,
    TURN,
    RIVER,
    HAND_OVER,
    OVER,
}

sealed interface HoldemAction {
    data object Fold : HoldemAction
    data object Check : HoldemAction
    data object Call : HoldemAction
    /** Raise or bet up to [totalBet] chips on the current street. */
    data class Bet(val totalBet: Int) : HoldemAction
    data object AllIn : HoldemAction
    data object NextHand : HoldemAction
}

enum class HoldemEventKind {
    DEAL,
    BLIND,
    CHECK,
    CALL,
    BET,
    RAISE,
    ALL_IN,
    FOLD,
    FLOP,
    TURN,
    RIVER,
    SHOWDOWN,
    WIN_POT,
}

data class HoldemEvent(
    val seat: Seat,
    val kind: HoldemEventKind,
    val amount: Int = 0,
    val rank: HoldemRank? = null,
)

/** Summary of the just-finished hand shown during [HoldemPhase.HAND_OVER] and [HoldemPhase.OVER]. */
data class HoldemSettlement(
    /** Net chip change for each seat in this hand (winners positive, payers negative; sums to 0). */
    val deltas: List<Int>,
    /** Seats that won at least one pot in this hand. */
    val winners: List<Seat>,
    /** Whether the hand went to showdown (true) or everyone else folded (false). */
    val showdown: Boolean,
    /** Winning hand rank at showdown, or null if won uncontested by fold. */
    val bestRank: HoldemRank?,
    /** Best 5 cards of the primary winner at showdown, for highlighting. */
    val bestFive: List<PlayingCard>,
    /** Each seat's evaluated hand rank at showdown (null if folded, busted, or uncontested). */
    val seatRanks: List<HoldemRank?>,
)

data class HoldemState(
    val rules: HoldemRules,
    val seed: Long,
    /** 1-based hand number in this match. */
    val handNumber: Int,
    val phase: HoldemPhase,
    val dealer: Seat,
    val smallBlindSeat: Seat,
    val bigBlindSeat: Seat,
    val smallBlind: Int,
    val bigBlind: Int,
    /** Current chip stacks for each seat (not counting chips already put in the pot this hand). */
    val chips: List<Int>,
    /** Each seat's two private hole cards (empty if busted before the hand). */
    val hands: List<List<PlayingCard>>,
    /** Remaining deck for dealing flop / turn / river. */
    val deck: List<PlayingCard>,
    /** 0, 3, 4, or 5 community cards currently face up on the table. */
    val board: List<PlayingCard>,
    /** Chips each seat has bet on the CURRENT street. */
    val streetBets: List<Int>,
    /** Total chips each seat has put into the pot across the ENTIRE current hand (for side pots). */
    val handBets: List<Int>,
    /** Whether each seat folded this hand. */
    val folded: List<Boolean>,
    /** Whether each seat is all-in this hand. */
    val allIn: List<Boolean>,
    /** Whether each seat was already eliminated (0 chips) when this hand started. */
    val busted: List<Boolean>,
    /** Highest bet on the current street. */
    val currentBet: Int,
    /** Size of the last full bet or raise on the current street (for min-raise enforcement). */
    val lastRaise: Int,
    /** Seats that still need to act on this street (front = current turn). */
    val toActQueue: List<Seat>,
    /** During [HoldemPhase.HAND_OVER], which seats have clicked Next Hand. */
    val ready: List<Boolean>,
    val settlement: HoldemSettlement?,
    val log: List<HoldemEvent>,
) {
    val players: Int get() = rules.players
    val pot: Int get() = handBets.sum()
    val finished: Boolean get() = phase == HoldemPhase.OVER
    val turn: Seat get() = toActQueue.firstOrNull() ?: -1
}

/** What one seat (or a spectator when [seat] is null) sees on the client. */
data class HoldemView(
    val seat: Seat?,
    val rules: HoldemRules,
    val handNumber: Int,
    val phase: HoldemPhase,
    val dealer: Seat,
    val smallBlindSeat: Seat,
    val bigBlindSeat: Seat,
    val smallBlind: Int,
    val bigBlind: Int,
    val chips: List<Int>,
    val hand: List<PlayingCard>,
    val board: List<PlayingCard>,
    val streetBets: List<Int>,
    val handBets: List<Int>,
    val folded: List<Boolean>,
    val allIn: List<Boolean>,
    val busted: List<Boolean>,
    val currentBet: Int,
    val minRaiseTotal: Int,
    val turn: Seat,
    val actors: List<Seat>,
    val ready: List<Boolean>,
    val settlement: HoldemSettlement?,
    /** Revealed hole cards per seat (empty unless showdown, replay openView, or spectator open hands). */
    val revealedHands: List<List<PlayingCard>>,
    val log: List<HoldemEvent>,
) {
    val players: Int get() = rules.players
    val pot: Int get() = handBets.sum()
    val finished: Boolean get() = phase == HoldemPhase.OVER
    val isMyTurn: Boolean get() = seat != null && seat in actors

    /** Chips [seat] needs to add to match [currentBet] (0 if free to check). */
    fun toCall(s: Seat = seat ?: -1): Int =
        if (s !in chips.indices) 0 else (currentBet - streetBets[s]).coerceAtLeast(0)

    /** Total street bet if [s] goes all-in right now. */
    fun maxTotalBet(s: Seat = seat ?: -1): Int =
        if (s !in chips.indices) 0 else streetBets[s] + chips[s]

    fun canCheck(s: Seat = seat ?: -1): Boolean =
        phase in BETTING_PHASES && s == turn && toCall(s) == 0

    fun canCall(s: Seat = seat ?: -1): Boolean =
        phase in BETTING_PHASES && s == turn && toCall(s) > 0 && chips[s] > 0

    fun canRaise(s: Seat = seat ?: -1): Boolean =
        phase in BETTING_PHASES && s == turn && chips[s] > toCall(s) && maxTotalBet(s) > currentBet

    fun canFold(s: Seat = seat ?: -1): Boolean =
        phase in BETTING_PHASES && s == turn && toCall(s) > 0

    companion object {
        val BETTING_PHASES = setOf(HoldemPhase.PREFLOP, HoldemPhase.FLOP, HoldemPhase.TURN, HoldemPhase.RIVER)
    }
}
