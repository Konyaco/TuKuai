package io.github.konyaco.tukuai.engine.holdem

import io.github.konyaco.tukuai.engine.core.WireCodec
import io.github.konyaco.tukuai.engine.core.WireReader
import io.github.konyaco.tukuai.engine.core.WireWriter
import io.github.konyaco.tukuai.engine.doudizhu.DdzCards

object HoldemCodecs {
    val ACTION = object : WireCodec<HoldemAction> {
        override fun write(writer: WireWriter, value: HoldemAction) {
            when (value) {
                HoldemAction.Fold -> writer.int(0)
                HoldemAction.Check -> writer.int(1)
                HoldemAction.Call -> writer.int(2)
                is HoldemAction.Bet -> writer.int(3).int(value.totalBet)
                HoldemAction.AllIn -> writer.int(4)
                HoldemAction.NextHand -> writer.int(5)
            }
        }

        override fun read(reader: WireReader): HoldemAction = when (val tag = reader.int()) {
            0 -> HoldemAction.Fold
            1 -> HoldemAction.Check
            2 -> HoldemAction.Call
            3 -> HoldemAction.Bet(reader.int())
            4 -> HoldemAction.AllIn
            5 -> HoldemAction.NextHand
            else -> throw IllegalArgumentException("Unknown HoldemAction $tag")
        }
    }

    private fun WireWriter.event(e: HoldemEvent) {
        int(e.seat).int(e.kind.ordinal).int(e.amount).int(e.rank?.ordinal ?: -1)
    }

    private fun WireReader.event() = HoldemEvent(
        seat = int(),
        kind = HoldemEventKind.entries[int()],
        amount = int(),
        rank = int().takeIf { it >= 0 }?.let { HoldemRank.entries[it] },
    )

    val VIEW = object : WireCodec<HoldemView> {
        override fun write(writer: WireWriter, value: HoldemView) {
            writer.int(value.seat ?: -1)
            HoldemRules.CODEC.write(writer, value.rules)
            writer.int(value.handNumber).int(value.phase.ordinal)
            writer.int(value.dealer).int(value.smallBlindSeat).int(value.bigBlindSeat)
            writer.int(value.smallBlind).int(value.bigBlind)
            writer.ints(value.chips)
            DdzCards.write(writer, value.hand)
            DdzCards.write(writer, value.board)
            writer.ints(value.streetBets).ints(value.handBets)
            writer.list(value.folded) { bool(it) }
            writer.list(value.allIn) { bool(it) }
            writer.list(value.busted) { bool(it) }
            writer.int(value.currentBet).int(value.minRaiseTotal).int(value.turn)
            writer.ints(value.actors)
            writer.list(value.ready) { bool(it) }
            writer.nullable(value.settlement) { s ->
                ints(s.deltas).ints(s.winners).bool(s.showdown)
                int(s.bestRank?.ordinal ?: -1)
                DdzCards.write(this, s.bestFive)
                list(s.seatRanks) { r -> int(r?.ordinal ?: -1) }
            }
            writer.list(value.revealedHands) { DdzCards.write(this, it) }
            writer.list(value.log) { event(it) }
        }

        override fun read(reader: WireReader): HoldemView = HoldemView(
            seat = reader.int().takeIf { it >= 0 },
            rules = HoldemRules.CODEC.read(reader),
            handNumber = reader.int(),
            phase = HoldemPhase.entries[reader.int()],
            dealer = reader.int(),
            smallBlindSeat = reader.int(),
            bigBlindSeat = reader.int(),
            smallBlind = reader.int(),
            bigBlind = reader.int(),
            chips = reader.ints(),
            hand = DdzCards.read(reader),
            board = DdzCards.read(reader),
            streetBets = reader.ints(),
            handBets = reader.ints(),
            folded = reader.list { bool() },
            allIn = reader.list { bool() },
            busted = reader.list { bool() },
            currentBet = reader.int(),
            minRaiseTotal = reader.int(),
            turn = reader.int(),
            actors = reader.ints(),
            ready = reader.list { bool() },
            settlement = reader.nullable {
                HoldemSettlement(
                    deltas = ints(),
                    winners = ints(),
                    showdown = bool(),
                    bestRank = int().takeIf { it >= 0 }?.let { HoldemRank.entries[it] },
                    bestFive = DdzCards.read(this),
                    seatRanks = list { int().takeIf { it >= 0 }?.let { HoldemRank.entries[it] } },
                )
            },
            revealedHands = reader.list { DdzCards.read(this) },
            log = reader.list { event() },
        )
    }
}
