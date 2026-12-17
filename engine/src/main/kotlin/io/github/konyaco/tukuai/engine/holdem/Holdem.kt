package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.card.Decks
import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.core.Bot
import io.github.konyaco.tukuai.engine.core.BotLevel
import io.github.konyaco.tukuai.engine.core.GameDefinition
import io.github.konyaco.tukuai.engine.core.GameResult
import io.github.konyaco.tukuai.engine.core.GuideSection
import io.github.konyaco.tukuai.engine.core.IllegalActionException
import io.github.konyaco.tukuai.engine.core.RulesPreset
import io.github.konyaco.tukuai.engine.core.Seat
import io.github.konyaco.tukuai.engine.core.WireCodec
import io.github.konyaco.tukuai.engine.holdem.bot.HoldemBot
import kotlin.random.Random

/**
 * No-limit Texas Hold'em (德州扑克), for 2 to 8 players: authentic blinds, dealer rotation,
 * pre-flop / flop / turn / river betting streets, exact side-pot settlement, and 10-tier
 * hand evaluation.
 */
object Holdem : GameDefinition<HoldemRules, HoldemState, HoldemAction, HoldemView> {
    override val id: String = "holdem"
    override val rulesCodec: WireCodec<HoldemRules> = HoldemRules.CODEC
    override val actionCodec: WireCodec<HoldemAction> = HoldemCodecs.ACTION
    override val viewCodec: WireCodec<HoldemView> = HoldemCodecs.VIEW
    override val presets: List<RulesPreset<HoldemRules>> = HoldemRules.PRESETS

    private val DECK_52: List<PlayingCard> = Decks.STANDARD_54.filterIsInstance<PlayingCard.Regular>()

    override fun seatCount(rules: HoldemRules): Int = rules.players

    override fun start(rules: HoldemRules, seed: Long): HoldemState {
        val random = Random(seed)
        val firstDealer = random.nextInt(rules.players)
        val initial = HoldemState(
            rules = rules,
            seed = seed,
            handNumber = 0,
            phase = HoldemPhase.PREFLOP,
            dealer = firstDealer,
            smallBlindSeat = firstDealer,
            bigBlindSeat = firstDealer,
            smallBlind = rules.smallBlind,
            bigBlind = rules.bigBlind,
            chips = List(rules.players) { rules.startingChips },
            hands = List(rules.players) { emptyList() },
            deck = emptyList(),
            board = emptyList(),
            streetBets = List(rules.players) { 0 },
            handBets = List(rules.players) { 0 },
            folded = List(rules.players) { false },
            allIn = List(rules.players) { false },
            busted = List(rules.players) { false },
            currentBet = 0,
            lastRaise = rules.bigBlind,
            toActQueue = emptyList(),
            ready = List(rules.players) { false },
            settlement = null,
            log = emptyList(),
        )
        return dealHand(initial, firstDealer)
    }

    private fun nextAliveSeat(chips: List<Int>, after: Seat): Seat {
        val n = chips.size
        for (i in 1..n) {
            val s = (after + i) % n
            if (chips[s] > 0) return s
        }
        return after
    }

    private fun clockwiseAlive(players: Int, fromExclusive: Seat, predicate: (Seat) -> Boolean): List<Seat> =
        (1..players).map { (fromExclusive + it) % players }.filter(predicate)

    private fun dealHand(prev: HoldemState, dealer: Seat): HoldemState {
        val n = prev.players
        val handNum = prev.handNumber + 1
        val random = Random(prev.seed xor (handNum * -0x61c8864680b583ebL))
        val deck = DECK_52.shuffled(random)
        val busted = prev.chips.map { it <= 0 }
        val aliveCount = busted.count { !it }
        check(aliveCount >= 2) { "Need at least 2 alive players to deal a hand" }

        val (sbAmt, bbAmt) = prev.rules.blindsFor(handNum)
        val sbSeat = if (aliveCount == 2) dealer else nextAliveSeat(prev.chips, dealer)
        val bbSeat = nextAliveSeat(prev.chips, sbSeat)

        var cursor = 0
        val hands = (0 until n).map { s ->
            if (busted[s]) emptyList() else listOf(deck[cursor++], deck[cursor++])
        }
        val remainingDeck = deck.drop(cursor)

        val chips = prev.chips.toMutableList()
        val streetBets = MutableList(n) { 0 }
        val handBets = MutableList(n) { 0 }
        val allIn = MutableList(n) { false }
        val events = ArrayList<HoldemEvent>()
        events += HoldemEvent(dealer, HoldemEventKind.DEAL, amount = handNum)

        fun postBlind(seat: Seat, amount: Int) {
            val paid = minOf(amount, chips[seat])
            chips[seat] -= paid
            streetBets[seat] += paid
            handBets[seat] += paid
            if (chips[seat] == 0) allIn[seat] = true
            events += HoldemEvent(seat, HoldemEventKind.BLIND, amount = paid)
        }
        postBlind(sbSeat, sbAmt)
        postBlind(bbSeat, bbAmt)

        val currentBet = maxOf(streetBets[sbSeat], streetBets[bbSeat])
        val queue = clockwiseAlive(n, bbSeat) { s -> !busted[s] && !allIn[s] }

        val dealt = HoldemState(
            rules = prev.rules,
            seed = prev.seed,
            handNumber = handNum,
            phase = HoldemPhase.PREFLOP,
            dealer = dealer,
            smallBlindSeat = sbSeat,
            bigBlindSeat = bbSeat,
            smallBlind = sbAmt,
            bigBlind = bbAmt,
            chips = chips,
            hands = hands,
            deck = remainingDeck,
            board = emptyList(),
            streetBets = streetBets,
            handBets = handBets,
            folded = busted, // busted seats are treated as folded out of the hand
            allIn = allIn,
            busted = busted,
            currentBet = currentBet,
            lastRaise = bbAmt,
            toActQueue = queue,
            ready = List(n) { false },
            settlement = null,
            log = prev.log + events,
        )
        // If blinds put everyone (or all but one who already covers the bet) all-in, run out straight to showdown.
        val canBetCount = (0 until n).count { !dealt.folded[it] && !dealt.allIn[it] }
        return if (canBetCount == 0 || (canBetCount == 1 && dealt.toActQueue.all { dealt.streetBets[it] >= dealt.currentBet })) {
            runOutToShowdown(dealt)
        } else {
            dealt
        }
    }

    override fun toAct(state: HoldemState): Seat? = actors(state).firstOrNull()

    override fun actors(state: HoldemState): List<Seat> = when (state.phase) {
        HoldemPhase.PREFLOP, HoldemPhase.FLOP, HoldemPhase.TURN, HoldemPhase.RIVER ->
            state.toActQueue.firstOrNull()?.let { listOf(it) } ?: emptyList()
        HoldemPhase.HAND_OVER ->
            (0 until state.players).map { (state.dealer + it) % state.players }
                .filter { !state.ready[it] && state.chips[it] > 0 }
        HoldemPhase.OVER -> emptyList()
    }

    override fun apply(state: HoldemState, seat: Seat, action: HoldemAction): HoldemState {
        if (seat !in actors(state)) {
            throw IllegalActionException(if (state.finished) "The game is over" else "It is not your turn")
        }
        if (state.phase == HoldemPhase.HAND_OVER) {
            if (action !is HoldemAction.NextHand) throw IllegalActionException("Click Next Hand to continue")
            val ready = state.ready.mapIndexed { s, r -> r || s == seat }
            val next = state.copy(ready = ready)
            return if (actors(next).isEmpty()) {
                val nextDealer = nextAliveSeat(next.chips, next.dealer)
                dealHand(next, nextDealer)
            } else {
                next
            }
        }
        val toCall = (state.currentBet - state.streetBets[seat]).coerceAtLeast(0)
        return when (action) {
            HoldemAction.Fold -> {
                if (toCall == 0) throw IllegalActionException("You can check for free")
                val folded = state.folded.mapIndexed { s, f -> f || s == seat }
                val next = state.copy(
                    folded = folded,
                    toActQueue = state.toActQueue.drop(1),
                    log = state.log + HoldemEvent(seat, HoldemEventKind.FOLD),
                )
                advanceIfNeeded(next)
            }
            HoldemAction.Check -> {
                if (toCall > 0) throw IllegalActionException("You must call $toCall, raise, or fold")
                val next = state.copy(
                    toActQueue = state.toActQueue.drop(1),
                    log = state.log + HoldemEvent(seat, HoldemEventKind.CHECK),
                )
                advanceIfNeeded(next)
            }
            HoldemAction.Call -> {
                if (toCall <= 0) throw IllegalActionException("Nothing to call; check instead")
                val pay = minOf(toCall, state.chips[seat])
                val isAllIn = pay == state.chips[seat]
                val chips = state.chips.replace(seat, state.chips[seat] - pay)
                val streetBets = state.streetBets.replace(seat, state.streetBets[seat] + pay)
                val handBets = state.handBets.replace(seat, state.handBets[seat] + pay)
                val allIn = state.allIn.replace(seat, state.allIn[seat] || isAllIn)
                val kind = if (isAllIn) HoldemEventKind.ALL_IN else HoldemEventKind.CALL
                val next = state.copy(
                    chips = chips,
                    streetBets = streetBets,
                    handBets = handBets,
                    allIn = allIn,
                    toActQueue = state.toActQueue.drop(1),
                    log = state.log + HoldemEvent(seat, kind, amount = streetBets[seat]),
                )
                advanceIfNeeded(next)
            }
            is HoldemAction.Bet -> applyBet(state, seat, action.totalBet)
            HoldemAction.AllIn -> applyBet(state, seat, state.streetBets[seat] + state.chips[seat])
            HoldemAction.NextHand -> throw IllegalActionException("Hand is still in progress")
        }
    }

    private fun applyBet(state: HoldemState, seat: Seat, targetTotal: Int): HoldemState {
        val maxTotal = state.streetBets[seat] + state.chips[seat]
        if (targetTotal <= state.streetBets[seat]) throw IllegalActionException("Bet must add chips")
        if (targetTotal > maxTotal) throw IllegalActionException("Not enough chips")

        val isAllIn = targetTotal == maxTotal
        val minRaiseTotal = minRaiseTotal(state)
        if (!isAllIn && targetTotal < minRaiseTotal) {
            throw IllegalActionException("Minimum bet/raise is to $minRaiseTotal")
        }
        val pay = targetTotal - state.streetBets[seat]
        val chips = state.chips.replace(seat, state.chips[seat] - pay)
        val streetBets = state.streetBets.replace(seat, targetTotal)
        val handBets = state.handBets.replace(seat, state.handBets[seat] + pay)
        val allIn = state.allIn.replace(seat, state.allIn[seat] || isAllIn)

        val wasZero = state.currentBet == 0
        val raised = targetTotal > state.currentBet
        val raiseDelta = (targetTotal - state.currentBet).coerceAtLeast(0)
        val newCurrentBet = maxOf(state.currentBet, targetTotal)
        val newLastRaise = if (raiseDelta >= state.lastRaise) raiseDelta else state.lastRaise

        val newQueue = if (raised) {
            clockwiseAlive(state.players, seat) { s ->
                s != seat && !state.folded[s] && !allIn[s]
            }
        } else {
            state.toActQueue.drop(1)
        }

        val kind = when {
            isAllIn -> HoldemEventKind.ALL_IN
            wasZero -> HoldemEventKind.BET
            raised -> HoldemEventKind.RAISE
            else -> HoldemEventKind.CALL
        }
        val next = state.copy(
            chips = chips,
            streetBets = streetBets,
            handBets = handBets,
            allIn = allIn,
            currentBet = newCurrentBet,
            lastRaise = newLastRaise,
            toActQueue = newQueue,
            log = state.log + HoldemEvent(seat, kind, amount = targetTotal),
        )
        return advanceIfNeeded(next)
    }

    /** Minimum legal total street bet when raising/betting (unless going all-in with fewer chips). */
    fun minRaiseTotal(state: HoldemState): Int =
        if (state.currentBet == 0) state.bigBlind else state.currentBet + maxOf(state.lastRaise, state.bigBlind)

    private fun advanceIfNeeded(state: HoldemState): HoldemState {
        val contenders = (0 until state.players).filter { !state.folded[it] && !state.busted[it] }
        if (contenders.size == 1) return settleUncontested(state, contenders.first())
        if (state.toActQueue.isNotEmpty()) return state

        // Street is complete: if fewer than 2 players can still make bets, run out the rest of the board.
        val canBet = contenders.count { !state.allIn[it] && state.chips[it] > 0 }
        if (canBet <= 1) return runOutToShowdown(state)

        return when (state.phase) {
            HoldemPhase.PREFLOP -> openStreet(state, HoldemPhase.FLOP, 3, HoldemEventKind.FLOP)
            HoldemPhase.FLOP -> openStreet(state, HoldemPhase.TURN, 1, HoldemEventKind.TURN)
            HoldemPhase.TURN -> openStreet(state, HoldemPhase.RIVER, 1, HoldemEventKind.RIVER)
            HoldemPhase.RIVER -> settleShowdown(state)
            else -> state
        }
    }

    private fun openStreet(state: HoldemState, nextPhase: HoldemPhase, dealCount: Int, kind: HoldemEventKind): HoldemState {
        val dealt = state.deck.take(dealCount)
        val queue = clockwiseAlive(state.players, state.dealer) { s -> !state.folded[s] && !state.busted[s] && !state.allIn[s] }
        return state.copy(
            phase = nextPhase,
            deck = state.deck.drop(dealCount),
            board = state.board + dealt,
            streetBets = List(state.players) { 0 },
            currentBet = 0,
            lastRaise = state.bigBlind,
            toActQueue = queue,
            log = state.log + HoldemEvent(state.dealer, kind),
        )
    }

    private fun runOutToShowdown(state: HoldemState): HoldemState {
        var cur = state
        val events = ArrayList<HoldemEvent>()
        while (cur.board.size < 5) {
            val (count, kind) = when (cur.board.size) {
                0 -> 3 to HoldemEventKind.FLOP
                3 -> 1 to HoldemEventKind.TURN
                else -> 1 to HoldemEventKind.RIVER
            }
            cur = cur.copy(
                board = cur.board + cur.deck.take(count),
                deck = cur.deck.drop(count),
            )
            events += HoldemEvent(cur.dealer, kind)
        }
        return settleShowdown(cur.copy(streetBets = List(cur.players) { 0 }, currentBet = 0, toActQueue = emptyList(), log = cur.log + events))
    }

    private fun settleUncontested(state: HoldemState, winner: Seat): HoldemState {
        val pot = state.pot
        val chips = state.chips.replace(winner, state.chips[winner] + pot)
        val deltas = (0 until state.players).map { s -> (if (s == winner) pot else 0) - state.handBets[s] }
        val settlement = HoldemSettlement(
            deltas = deltas,
            winners = listOf(winner),
            showdown = false,
            bestRank = null,
            bestFive = emptyList(),
            seatRanks = List(state.players) { null },
        )
        return finishHand(
            state.copy(
                chips = chips,
                streetBets = List(state.players) { 0 },
                currentBet = 0,
                toActQueue = emptyList(),
                log = state.log + HoldemEvent(winner, HoldemEventKind.WIN_POT, amount = pot),
            ),
            settlement,
        )
    }

    private fun settleShowdown(state: HoldemState): HoldemState {
        val n = state.players
        val contenders = (0 until n).filter { !state.folded[it] && !state.busted[it] }
        val evals = arrayOfNulls<HandValue>(n)
        for (s in contenders) evals[s] = HoldemEval.evaluate(state.hands[s] + state.board)

        val payouts = IntArray(n)
        val levels = state.handBets.filter { it > 0 }.distinct().sorted()
        var prev = 0
        for (level in levels) {
            val slice = (0 until n).sumOf { s -> (minOf(state.handBets[s], level) - prev).coerceAtLeast(0) }
            prev = level
            if (slice <= 0) continue
            val eligible = contenders.filter { state.handBets[it] >= level }
            if (eligible.isEmpty()) continue
            val best = eligible.maxOf { evals[it]!! }
            val potWinners = eligible.filter { evals[it]!! == best }
                .sortedBy { (it - state.dealer - 1).mod(n) }
            val share = slice / potWinners.size
            var rem = slice % potWinners.size
            for (w in potWinners) {
                payouts[w] += share + if (rem-- > 0) 1 else 0
            }
        }

        val chips = (0 until n).map { s -> state.chips[s] + payouts[s] }
        val deltas = (0 until n).map { s -> payouts[s] - state.handBets[s] }
        val winners = (0 until n).filter { payouts[it] > 0 }
        val primary = contenders.maxWithOrNull(compareBy<Seat> { evals[it]!! }.thenBy { payouts[it] })
        val primaryEval = primary?.let { evals[it] }
        val settlement = HoldemSettlement(
            deltas = deltas,
            winners = winners,
            showdown = true,
            bestRank = primaryEval?.category,
            bestFive = primaryEval?.bestFive.orEmpty(),
            seatRanks = (0 until n).map { evals[it]?.category },
        )
        val winEvents = listOf(HoldemEvent(primary ?: state.dealer, HoldemEventKind.SHOWDOWN, rank = primaryEval?.category)) +
            winners.map { w -> HoldemEvent(w, HoldemEventKind.WIN_POT, amount = payouts[w], rank = evals[w]?.category) }

        return finishHand(
            state.copy(
                chips = chips,
                streetBets = List(n) { 0 },
                currentBet = 0,
                toActQueue = emptyList(),
                log = state.log + winEvents,
            ),
            settlement,
        )
    }

    private fun finishHand(state: HoldemState, settlement: HoldemSettlement): HoldemState {
        val alive = state.chips.count { it > 0 }
        val matchOver = alive <= 1 || (state.rules.hands > 0 && state.handNumber >= state.rules.hands)
        return state.copy(
            phase = if (matchOver) HoldemPhase.OVER else HoldemPhase.HAND_OVER,
            ready = List(state.players) { false },
            settlement = settlement,
        )
    }

    override fun view(state: HoldemState, seat: Seat?): HoldemView = buildView(state, seat, open = false)

    override fun openView(state: HoldemState, seat: Seat?): HoldemView = buildView(state, seat, open = true)

    private fun buildView(state: HoldemState, seat: Seat?, open: Boolean): HoldemView {
        val showdownReveal = (state.phase == HoldemPhase.HAND_OVER || state.phase == HoldemPhase.OVER) &&
            state.settlement?.showdown == true
        val revealed = (0 until state.players).map { s ->
            when {
                open -> state.hands[s]
                showdownReveal && !state.folded[s] && !state.busted[s] -> state.hands[s]
                else -> emptyList()
            }
        }
        return HoldemView(
            seat = seat,
            rules = state.rules,
            handNumber = state.handNumber,
            phase = state.phase,
            dealer = state.dealer,
            smallBlindSeat = state.smallBlindSeat,
            bigBlindSeat = state.bigBlindSeat,
            smallBlind = state.smallBlind,
            bigBlind = state.bigBlind,
            chips = state.chips,
            hand = if (seat != null && seat in state.hands.indices) state.hands[seat] else emptyList(),
            board = state.board,
            streetBets = state.streetBets,
            handBets = state.handBets,
            folded = state.folded,
            allIn = state.allIn,
            busted = state.busted,
            currentBet = state.currentBet,
            minRaiseTotal = minRaiseTotal(state),
            turn = state.turn,
            actors = actors(state),
            ready = state.ready,
            settlement = state.settlement,
            revealedHands = revealed,
            log = state.log,
        )
    }

    override fun result(state: HoldemState): GameResult? {
        if (!state.finished) return null
        val scores = state.chips.map { it - state.rules.startingChips }
        val top = state.chips.max()
        val winners = state.chips.indices.filter { state.chips[it] == top }.toSet()
        return GameResult(scores, winners)
    }

    override fun createBot(level: BotLevel, seed: Long): Bot<HoldemView, HoldemAction> = HoldemBot(level, seed)

    override fun guide(rules: HoldemRules?): List<GuideSection> = HoldemGuide.sections(rules)

    private fun <T> List<T>.replace(index: Int, value: T): List<T> =
        mapIndexed { i, old -> if (i == index) value else old }
}
