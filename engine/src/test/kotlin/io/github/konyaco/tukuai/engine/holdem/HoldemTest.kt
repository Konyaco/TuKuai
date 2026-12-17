package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.card.Rank
import io.github.konyaco.tukuai.engine.card.Suit
import io.github.konyaco.tukuai.engine.core.BotLevel
import io.github.konyaco.tukuai.engine.core.IllegalActionException
import io.github.konyaco.tukuai.engine.core.Match
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HoldemTest {
    private fun c(rank: Rank, suit: Suit) = PlayingCard.Regular(rank, suit)

    @Test
    fun `evaluator orders all ten ranks and wheel straight accurately`() {
        val evaluated = HoldemGuide.RANK_EXAMPLES.map { (rank, cards) ->
            val v = HoldemEval.evaluate(cards)
            assertEquals(rank, v.category, "Expected $rank for $cards, got ${v.category}")
            v
        }
        // Strictly descending from Royal Flush down to High Card.
        for (i in 0 until evaluated.size - 1) {
            assertTrue(evaluated[i] > evaluated[i + 1], "${evaluated[i]} should beat ${evaluated[i + 1]}")
        }
        // Wheel straight A-2-3-4-5 beats three of a kind and loses to 6-high straight.
        val wheel = HoldemEval.evaluate(listOf(
            c(Rank.ACE, Suit.SPADES), c(Rank.TWO, Suit.HEARTS), c(Rank.THREE, Suit.CLUBS),
            c(Rank.FOUR, Suit.DIAMONDS), c(Rank.FIVE, Suit.SPADES),
        ))
        val sixHigh = HoldemEval.evaluate(listOf(
            c(Rank.SIX, Suit.SPADES), c(Rank.TWO, Suit.HEARTS), c(Rank.THREE, Suit.CLUBS),
            c(Rank.FOUR, Suit.DIAMONDS), c(Rank.FIVE, Suit.SPADES),
        ))
        assertEquals(HoldemRank.STRAIGHT, wheel.category)
        assertEquals(listOf(5), wheel.tiebreakers)
        assertTrue(sixHigh > wheel)
    }

    @Test
    fun `seven-card evaluation picks the best five cards`() {
        val seven = listOf(
            c(Rank.ACE, Suit.HEARTS), c(Rank.KING, Suit.HEARTS),
            c(Rank.TWO, Suit.CLUBS), c(Rank.QUEEN, Suit.HEARTS),
            c(Rank.JACK, Suit.HEARTS), c(Rank.TEN, Suit.HEARTS),
            c(Rank.TWO, Suit.DIAMONDS),
        )
        val v = HoldemEval.evaluate(seven)
        assertEquals(HoldemRank.ROYAL_FLUSH, v.category)
        assertEquals(5, v.bestFive.size)
    }

    @Test
    fun `heads-up posts dealer as small blind and acts first preflop`() {
        val state = Holdem.start(HoldemRules.HEADS_UP, 42L)
        assertEquals(state.dealer, state.smallBlindSeat)
        assertEquals(1 - state.dealer, state.bigBlindSeat)
        assertEquals(state.dealer, Holdem.toAct(state))
        assertEquals(10, state.streetBets[state.smallBlindSeat])
        assertEquals(20, state.streetBets[state.bigBlindSeat])
        assertEquals(30, state.pot)
        // Small blind cannot fold for free? Here toCall is 10, so fold IS legal; check is NOT.
        assertThrows(IllegalActionException::class.java) { Holdem.apply(state, state.dealer, HoldemAction.Check) }
        // Call by SB gives BB option to check; BB cannot fold for free.
        val afterCall = Holdem.apply(state, state.dealer, HoldemAction.Call)
        assertEquals(state.bigBlindSeat, Holdem.toAct(afterCall))
        assertThrows(IllegalActionException::class.java) { Holdem.apply(afterCall, state.bigBlindSeat, HoldemAction.Fold) }
        // BB checks -> Flop deals 3 cards, and BB (non-dealer) acts first post-flop.
        val flop = Holdem.apply(afterCall, state.bigBlindSeat, HoldemAction.Check)
        assertEquals(HoldemPhase.FLOP, flop.phase)
        assertEquals(3, flop.board.size)
        assertEquals(state.bigBlindSeat, Holdem.toAct(flop))
    }

    @Test
    fun `side pots award main and side pots accurately while conserving chips`() {
        // Construct a 3-way showdown:
        // Seat 0 (short stack, 100 chips all-in) has Trips Aces -> wins Main Pot (300).
        // Seat 1 (300 chips all-in) has Pair of Kings -> wins Side Pot (400).
        // Seat 2 (300 chips) has High Card Queen -> wins nothing.
        val rules = HoldemRules(players = 3, startingChips = 300, smallBlind = 10, bigBlind = 20, hands = 6)
        val board = listOf(
            c(Rank.ACE, Suit.CLUBS), c(Rank.SEVEN, Suit.DIAMONDS), c(Rank.TWO, Suit.SPADES),
            c(Rank.NINE, Suit.HEARTS), c(Rank.FOUR, Suit.CLUBS),
        )
        val state = HoldemState(
            rules = rules, seed = 1L, handNumber = 1, phase = HoldemPhase.RIVER,
            dealer = 0, smallBlindSeat = 1, bigBlindSeat = 2, smallBlind = 10, bigBlind = 20,
            chips = listOf(0, 0, 200),
            hands = listOf(
                listOf(c(Rank.ACE, Suit.SPADES), c(Rank.ACE, Suit.HEARTS)),
                listOf(c(Rank.KING, Suit.SPADES), c(Rank.KING, Suit.HEARTS)),
                listOf(c(Rank.QUEEN, Suit.SPADES), c(Rank.JACK, Suit.HEARTS)),
            ),
            deck = emptyList(),
            board = board,
            streetBets = listOf(0, 200, 0),
            handBets = listOf(100, 300, 100),
            folded = listOf(false, false, false),
            allIn = listOf(true, true, false),
            busted = listOf(false, false, false),
            currentBet = 200,
            lastRaise = 200,
            toActQueue = listOf(2),
            ready = listOf(false, false, false),
            settlement = null,
            log = emptyList(),
        )
        // Seat 2 calls 200 (now handBets = [100, 300, 300], pot = 700, chips = [0, 0, 0]).
        val settled = Holdem.apply(state, 2, HoldemAction.Call)
        assertEquals(HoldemPhase.HAND_OVER, settled.phase)
        // Main pot = 100*3 = 300 -> Seat 0. Side pot = 200*2 = 400 -> Seat 1.
        assertEquals(listOf(300, 400, 0), settled.chips)
        assertEquals(listOf(200, 100, -300), settled.settlement!!.deltas)
        assertEquals(0, settled.settlement.deltas.sum())
    }

    @Test
    fun `bots finish full matches cleanly across all presets and preserve chip conservation`() {
        for (preset in HoldemRules.PRESETS) {
            val rules = preset.rules
            val totalChips = rules.players * rules.startingChips
            for (seed in 1L..4L) {
                var state = Holdem.start(rules, seed)
                val bots = (0 until rules.players).map { s ->
                    Holdem.createBot(BotLevel.entries[s % BotLevel.entries.size], seed * 31 + s)
                }
                var steps = 0
                while (!state.finished) {
                    assertTrue(++steps < 5000, "Match stalled on preset ${preset.id} seed $seed")
                    val actor = Holdem.toAct(state)
                    assertNotNull(actor)
                    val view = Holdem.view(state, actor)
                    // Verify codec roundtrip on the view.
                    val decoded = HoldemCodecs.VIEW.decode(HoldemCodecs.VIEW.encode(view))
                    assertEquals(view, decoded)
                    val action = bots[actor!!].act(decoded)
                    val decodedAction = HoldemCodecs.ACTION.decode(HoldemCodecs.ACTION.encode(action))
                    assertEquals(action, decodedAction)
                    state = Holdem.apply(state, actor, decodedAction)
                    val inPlay = state.chips.sum() + if (state.phase == HoldemPhase.HAND_OVER || state.phase == HoldemPhase.OVER) 0 else state.pot
                    assertEquals(totalChips, inPlay, "Chip conservation violated on preset ${preset.id} step $steps")
                }
                val result = Holdem.result(state)
                assertNotNull(result)
                assertEquals(0, result!!.scores.sum())
                assertTrue(result.winners.isNotEmpty())
            }
        }
    }

    @Test
    fun `replay rebuild reproduces identical final state`() {
        val match = Match(Holdem, HoldemRules.CLASSIC, 777L)
        val bots = (0 until 4).map { Holdem.createBot(BotLevel.NORMAL, 100L + it) }
        while (match.result == null) {
            val actor = match.toAct!!
            val view = Holdem.view(match.state, actor)
            match.apply(actor, bots[actor].act(view))
        }
        val replay = match.replay(List(4) { "P$it" })
        val rebuilt = replay.rebuild(Holdem)
        assertEquals(match.state.chips, rebuilt.state.chips)
        assertEquals(Holdem.result(match.state), Holdem.result(rebuilt.state))
    }
}
