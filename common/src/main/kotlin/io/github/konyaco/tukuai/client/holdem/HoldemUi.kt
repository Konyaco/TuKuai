package io.github.konyaco.tukuai.client.holdem

import io.github.konyaco.tukuai.client.CardArt
import io.github.konyaco.tukuai.client.ClientTable
import io.github.konyaco.tukuai.client.ClientTables
import io.github.konyaco.tukuai.client.GamePanel
import io.github.konyaco.tukuai.client.GameUi
import io.github.konyaco.tukuai.client.PanelHost
import io.github.konyaco.tukuai.client.PlayingCardScene
import io.github.konyaco.tukuai.client.SeatPlace
import io.github.konyaco.tukuai.client.TableCard
import io.github.konyaco.tukuai.client.TableScreen
import io.github.konyaco.tukuai.engine.holdem.Holdem
import io.github.konyaco.tukuai.engine.holdem.HoldemCodecs
import io.github.konyaco.tukuai.engine.holdem.HoldemEventKind
import io.github.konyaco.tukuai.engine.holdem.HoldemPhase
import io.github.konyaco.tukuai.engine.holdem.HoldemRank
import io.github.konyaco.tukuai.engine.holdem.HoldemView
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents

object HoldemUi : GameUi {
    override val gameId: String = Holdem.id

    override fun decodeView(data: ByteArray): Any = HoldemCodecs.VIEW.decode(data)

    override fun createPanel(host: PanelHost): GamePanel = HoldemPanel(host)

    override fun scene(table: ClientTable, seats: List<SeatPlace>): List<TableCard> {
        val view = table.view as? HoldemView ?: return emptyList()
        val scene = PlayingCardScene()
        val first = seats.firstOrNull()?.side ?: return emptyList()
        val upX = -first.stepX.toFloat()
        val upZ = -first.stepZ.toFloat()
        val rightX = first.stepZ.toFloat()
        val rightZ = -first.stepX.toFloat()

        // Deck stack tucked to the left of the center display; board cards fly out of it.
        val deckX = -rightX * DECK_SIDE
        val deckZ = -rightZ * DECK_SIDE
        for (layer in 0 until 4) {
            scene.cards += TableCard(
                deckX, deckZ, upX, upZ, CardArt.back(), BOARD_SCALE,
                layer = layer, fromX = deckX, fromZ = deckZ,
            )
        }

        // Five community cards laid cleanly across the center felt in front of the display.
        if (view.board.isNotEmpty()) {
            val baseX = first.stepX * BOARD_FORWARD
            val baseZ = first.stepZ * BOARD_FORWARD
            val n = view.board.size
            val mid = (5 - 1) / 2f
            view.board.forEachIndexed { i, card ->
                val offset = (i - mid) * BOARD_STEP
                scene.cards += TableCard(
                    x = baseX + rightX * offset,
                    z = baseZ + rightZ * offset,
                    upX = upX,
                    upZ = upZ,
                    sprite = CardArt.face(card),
                    scale = BOARD_SCALE,
                    layer = i,
                    fromX = deckX,
                    fromZ = deckZ,
                )
            }
        }

        // Each non-folded, non-busted player's two hole cards along their edge.
        for (seat in 0 until view.players) {
            val place = seats.getOrNull(seat) ?: continue
            if (view.busted[seat] || view.folded[seat]) continue
            val revealed = view.revealedHands.getOrNull(seat).orEmpty()
            val isMine = seat == view.seat && !view.finished
            val sprites = when {
                isMine && view.hand.isNotEmpty() -> view.hand.map(CardArt::face)
                revealed.isNotEmpty() -> revealed.map(CardArt::face)
                else -> listOf(CardArt.back(), CardArt.back())
            }
            val watched = revealed.isNotEmpty() && !isMine
            val showFlat = view.phase == HoldemPhase.HAND_OVER || view.phase == HoldemPhase.OVER
            scene.row(
                place = place,
                distance = if (showFlat && revealed.isNotEmpty()) SHOWDOWN_DISTANCE else HAND_DISTANCE,
                sprites = sprites,
                step = HAND_STEP,
                scale = HAND_SCALE,
                fromX = deckX,
                fromZ = deckZ,
                standing = !showFlat,
                bothSides = watched,
                mine = isMine && !showFlat,
            )
        }
        return scene.cards
    }

    override fun displayLines(table: ClientTable): List<Component> {
        val view = table.view as? HoldemView ?: return emptyList()
        val street = phaseName(view.phase)
        val line1 = Component.translatable("tukuai.holdem.display.pot", view.pot, street)
        val line2 = when {
            view.phase == HoldemPhase.HAND_OVER || view.phase == HoldemPhase.OVER -> {
                val s = view.settlement
                val w = s?.winners?.firstOrNull()
                if (w != null) Component.translatable("tukuai.holdem.display.won", seatName(table, w))
                else Component.translatable("tukuai.holdem.phase.showdown")
            }
            view.turn in 0 until view.players ->
                Component.translatable("tukuai.table.turn", seatName(table, view.turn))
            else -> Component.empty()
        }
        return listOf(line1, line2)
    }

    override fun turnSeat(table: ClientTable): Int? {
        val view = table.view as? HoldemView ?: return null
        return view.turn.takeIf { it in 0 until view.players && view.phase in HoldemView.BETTING_PHASES }
    }

    override fun isActing(table: ClientTable, seat: Int): Boolean {
        val view = table.view as? HoldemView ?: return false
        return seat in view.actors
    }

    override fun onUpdate(previous: ClientTable?, table: ClientTable) {
        val view = table.view as? HoldemView ?: return
        val prev = previous?.view as? HoldemView
        if (prev == null || view.log.size <= prev.log.size) return
        val added = view.log.drop(prev.log.size)
        val last = added.lastOrNull() ?: return
        when (last.kind) {
            HoldemEventKind.DEAL, HoldemEventKind.FLOP, HoldemEventKind.TURN, HoldemEventKind.RIVER ->
                ClientTables.playAt(table.pos, SoundEvents.BOOK_PAGE_TURN, 0.7f, 1.05f)
            HoldemEventKind.CHECK ->
                ClientTables.playAt(table.pos, SoundEvents.NOTE_BLOCK_HAT, 0.55f, 1.0f)
            HoldemEventKind.CALL ->
                ClientTables.playAt(table.pos, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.45f, 1.1f)
            HoldemEventKind.BET, HoldemEventKind.RAISE ->
                ClientTables.playAt(table.pos, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.55f, 1.35f)
            HoldemEventKind.ALL_IN ->
                ClientTables.playAt(table.pos, SoundEvents.NOTE_BLOCK_BELL, 0.75f, 1.15f)
            HoldemEventKind.FOLD ->
                ClientTables.playAt(table.pos, SoundEvents.BOOK_PAGE_TURN, 0.45f, 0.72f)
            HoldemEventKind.SHOWDOWN, HoldemEventKind.WIN_POT ->
                ClientTables.playAt(table.pos, SoundEvents.PLAYER_LEVELUP, 0.55f, 1.15f)
            HoldemEventKind.BLIND -> {}
        }
    }

    fun phaseName(phase: HoldemPhase): Component = Component.translatable(
        when (phase) {
            HoldemPhase.PREFLOP -> "tukuai.holdem.phase.preflop"
            HoldemPhase.FLOP -> "tukuai.holdem.phase.flop"
            HoldemPhase.TURN -> "tukuai.holdem.phase.turn"
            HoldemPhase.RIVER -> "tukuai.holdem.phase.river"
            HoldemPhase.HAND_OVER, HoldemPhase.OVER -> "tukuai.holdem.phase.showdown"
        }
    )

    fun rankName(rank: HoldemRank): Component = Component.translatable(rank.key)

    fun seatName(table: ClientTable, seat: Int): Component =
        TableScreen.seatName(table.snapshot.seats.getOrNull(seat)?.occupant, seat)

    private const val HAND_DISTANCE = 1.02f
    private const val SHOWDOWN_DISTANCE = 0.86f
    private const val HAND_STEP = 0.25f
    private const val HAND_SCALE = 0.36f
    private const val BOARD_FORWARD = 0.56f
    private const val BOARD_STEP = 0.25f
    private const val BOARD_SCALE = 0.29f
    private const val DECK_SIDE = 0.64f
}
