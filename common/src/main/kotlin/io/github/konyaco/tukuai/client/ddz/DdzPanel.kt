package io.github.konyaco.tukuai.client.ddz

import com.mojang.blaze3d.platform.InputConstants
import io.github.konyaco.tukuai.client.CardArt
import io.github.konyaco.tukuai.client.ClientConfig
import io.github.konyaco.tukuai.client.ClientTable
import io.github.konyaco.tukuai.client.ClientTables
import io.github.konyaco.tukuai.client.GamePanel
import io.github.konyaco.tukuai.client.PanelHost
import io.github.konyaco.tukuai.client.PanelText
import io.github.konyaco.tukuai.client.TableCard
import io.github.konyaco.tukuai.client.TableScreen
import io.github.konyaco.tukuai.client.gd.GdHand
import io.github.konyaco.tukuai.compat.*
import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.core.BotLevel
import io.github.konyaco.tukuai.engine.core.Seat
import io.github.konyaco.tukuai.engine.doudizhu.BiddingMode
import io.github.konyaco.tukuai.engine.doudizhu.DDZ_ORDER
import io.github.konyaco.tukuai.engine.doudizhu.DdzAction
import io.github.konyaco.tukuai.engine.doudizhu.DdzCodecs
import io.github.konyaco.tukuai.engine.doudizhu.DdzEvent
import io.github.konyaco.tukuai.engine.doudizhu.DdzEventKind
import io.github.konyaco.tukuai.engine.doudizhu.DdzPhase
import io.github.konyaco.tukuai.engine.doudizhu.DdzView
import io.github.konyaco.tukuai.engine.doudizhu.Patterns
import io.github.konyaco.tukuai.engine.doudizhu.bot.DdzBot
import io.github.konyaco.tukuai.table.TableOp
import io.github.konyaco.tukuai.table.TableStatus
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents

/**
 * The Dou Dizhu part of the table screen: your hand along the bottom, the other two
 * players left and right (the next player is on your right, as play goes
 * counterclockwise), the landlord's three cards at the top. With four players the one
 * across sits at the top, under the landlord's eight cards, and a long hand takes two rows.
 */
class DdzPanel(private val screen: PanelHost) : GamePanel {
    /** Two decks hold two of a card, so picks are kept by place in the hand. */
    private val picker = GdHand(screen, oneRowMost = 20, margin = 120)
    private val selected get() = picker.selected
    private var wasMyTurn = false

    private val width get() = screen.panelWidth
    private val height get() = screen.panelHeight
    private val font get() = Minecraft.getInstance().font

    private fun send(action: DdzAction) = screen.send(TableOp.ACT, data = DdzCodecs.ACTION.encode(action))

    // ---- Layout --------------------------------------------------------------------------------

    private fun buttonY() = picker.buttonY()

    override fun controlsY(): Int = buttonY()

    /** Your own hand, or for a watcher who may see every hand, that of seat 0 at the bottom. */
    private fun sortedHand(view: DdzView): List<PlayingCard> =
        (if (view.seat == null) view.revealedHands.getOrNull(0).orEmpty() else view.hand).sortedWith(DDZ_ORDER.reversed())

    // ---- Buttons -------------------------------------------------------------------------------

    override fun rebuild(table: ClientTable) {
        val view = table.view as? DdzView ?: return
        val s = table.snapshot
        picker.sync(s.step, sortedHand(view))
        if (!screen.interactive) return
        val myTurn = s.status == TableStatus.PLAYING && view.isMyTurn
        if (myTurn && !wasMyTurn) {
            Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4f))
        }
        wasMyTurn = myTurn

        if (s.status == TableStatus.FINISHED) screen.finishButtons(table, width / 2, RESULT_TOP + resultHeight(view) - 24)
        if (myTurn) addTurnButtons(view)
    }

    private fun addTurnButtons(view: DdzView) {
        val y = buttonY()
        data class Btn(val label: Component, val active: Boolean, val tip: Component? = null, val action: () -> Unit)
        val buttons = ArrayList<Btn>()
        when (view.phase) {
            DdzPhase.BIDDING -> when (view.rules.bidding) {
                BiddingMode.SCORE -> for (points in 0..3) {
                    val label = if (points == 0) Component.translatable("tukuai.ddz.no_bid") else Component.translatable("tukuai.ddz.bid", points)
                    val ok = points in view.allowedBids
                    val tip = if (!ok) Component.translatable("tukuai.tip.bid_higher") else null
                    buttons += Btn(label, ok, tip) { send(DdzAction.Bid(points)) }
                }
                BiddingMode.ROB -> {
                    val robbing = view.robbing
                    buttons += Btn(Component.translatable(if (robbing) "tukuai.ddz.no_rob" else "tukuai.ddz.no_call"), true) { send(DdzAction.Call(false)) }
                    buttons += Btn(Component.translatable(if (robbing) "tukuai.ddz.rob" else "tukuai.ddz.call"), true) { send(DdzAction.Call(true)) }
                }
            }
            DdzPhase.DOUBLING -> {
                buttons += Btn(Component.translatable("tukuai.ddz.no_double"), true) { send(DdzAction.Double(false)) }
                buttons += Btn(Component.translatable("tukuai.ddz.double"), true) { send(DdzAction.Double(true)) }
            }
            DdzPhase.PLAYING -> {
                val toBeat = view.toBeat
                val passTip = if (toBeat == null) Component.translatable("tukuai.tip.cant_pass") else Component.translatable("tukuai.tip.pass_key")
                buttons += Btn(Component.translatable("tukuai.ddz.pass"), toBeat != null, passTip) { send(DdzAction.Pass) }
                buttons += Btn(Component.translatable("tukuai.ddz.hint"), true, Component.translatable("tukuai.tip.hint")) { hint(view) }
                val valid = selected.isNotEmpty() && Patterns.readingFor(selected, toBeat, view.rules) != null
                val playTip = if (!valid) Component.translatable("tukuai.tip.need_cards") else Component.translatable("tukuai.tip.play_key")
                buttons += Btn(Component.translatable("tukuai.ddz.play"), valid, playTip) { send(DdzAction.PlayCards(selected.toList())) }
            }
            DdzPhase.FINISHED -> {}
        }
        val w = 56
        val gap = 6
        var x = (width - (buttons.size * w + (buttons.size - 1) * gap)) / 2
        for (b in buttons) {
            val btn = screen.button(b.label, x, y, w, b.active) { b.action() }
            b.tip?.let { btn.setTooltip(Tooltip.create(it)) }
            x += w + gap
        }
    }

    /** Picks cards for the player: first what the computer would play, then every other legal play in turn. Never auto-passes. */
    private fun hint(view: DdzView) {
        val found = picker.hint {
            val options = Patterns.options(view.hand, view.toBeat, view.rules)
                .sortedWith(compareBy({ it.pattern.isBomb }, { it.pattern.main }, { -it.cards.size }))
                .map { it.cards }
            val suggestion = (DdzBot(BotLevel.NORMAL, 0).act(view) as? DdzAction.PlayCards)?.cards
            listOfNotNull(suggestion) + options
        }
        if (!found) {
            picker.clear()
            ClientTables.playClick(0.7f)
        }
    }

    // ---- Input ---------------------------------------------------------------------------------

    override fun mouseClicked(table: ClientTable, x: Double, y: Double, button: Int): Boolean {
        if (!screen.interactive) return false
        val view = table.view as? DdzView ?: return false
        if (view.seat == null) return false
        return picker.click(x, y, button)
    }

    override fun clickTableCard(table: ClientTable, card: TableCard): Boolean {
        if (!screen.interactive) return false
        if (table.view !is DdzView) return false
        return picker.clickTableCard(card)
    }

    override fun isRaised(table: ClientTable, card: TableCard): Boolean = picker.isRaised(card)

    override fun mouseDragged(table: ClientTable, x: Double, y: Double): Boolean {
        if (table.view !is DdzView) return false
        return picker.drag(x)
    }

    override fun mouseReleased(table: ClientTable) = picker.release()

    override fun dragTableCard(table: ClientTable, card: TableCard) {
        if (table.view !is DdzView) return
        picker.dragTableCard(card)
    }

    override fun keyPressed(table: ClientTable, key: Int): Boolean {
        if (!screen.interactive) return false
        val view = table.view as? DdzView ?: return false
        if (key == InputConstants.KEY_ESCAPE) return picker.clear()
        if (!view.isMyTurn || table.snapshot.status != TableStatus.PLAYING) return false
        when (view.phase) {
            DdzPhase.BIDDING -> when (view.rules.bidding) {
                BiddingMode.SCORE -> {
                    val pts = when (key) {
                        InputConstants.KEY_0, InputConstants.KEY_N -> 0
                        InputConstants.KEY_1 -> 1
                        InputConstants.KEY_2 -> 2
                        InputConstants.KEY_3 -> 3
                        else -> -1
                    }
                    if (pts in view.allowedBids) {
                        send(DdzAction.Bid(pts))
                        return true
                    }
                    return false
                }
                BiddingMode.ROB -> return when (key) {
                    InputConstants.KEY_N, InputConstants.KEY_0, InputConstants.KEY_1 -> { send(DdzAction.Call(false)); true }
                    InputConstants.KEY_Y, InputConstants.KEY_2, InputConstants.KEY_SPACE, InputConstants.KEY_RETURN -> { send(DdzAction.Call(true)); true }
                    else -> false
                }
            }
            DdzPhase.DOUBLING -> return when (key) {
                InputConstants.KEY_N, InputConstants.KEY_0, InputConstants.KEY_1 -> { send(DdzAction.Double(false)); true }
                InputConstants.KEY_Y, InputConstants.KEY_2 -> { send(DdzAction.Double(true)); true }
                else -> false
            }
            DdzPhase.PLAYING -> return when (key) {
                InputConstants.KEY_SPACE, InputConstants.KEY_RETURN -> {
                    if (selected.isNotEmpty() && Patterns.readingFor(selected, view.toBeat, view.rules) != null) {
                        send(DdzAction.PlayCards(selected.toList()))
                    } else if (selected.isEmpty() && view.toBeat != null) {
                        send(DdzAction.Pass)
                    }
                    true
                }
                InputConstants.KEY_P -> {
                    if (view.toBeat != null) send(DdzAction.Pass)
                    true
                }
                InputConstants.KEY_H -> {
                    hint(view)
                    true
                }
                else -> false
            }
            DdzPhase.FINISHED -> return false
        }
    }

    // ---- Drawing -------------------------------------------------------------------------------

    override fun render(g: GuiGraphicsExtractor, table: ClientTable, mouseX: Int, mouseY: Int) {
        val view = table.view as? DdzView ?: return
        val s = table.snapshot
        val me = s.you ?: 0
        val seats = view.handCounts.size
        val right = (me + 1) % seats
        val left = (me + seats - 1) % seats
        val recent = recentActions(view)
        val finished = s.status == TableStatus.FINISHED

        if (!finished) renderTop(g, table, view) else renderTitle(g, table)
        renderOpponent(g, table, view, left, recent[left], Place.LEFT)
        renderOpponent(g, table, view, right, recent[right], Place.RIGHT)
        // At the end the result covers the player across, so only their revealed hand goes below it.
        if (seats == 4) {
            val across = (me + 2) % seats
            if (!finished) {
                renderOpponent(g, table, view, across, recent[across], Place.TOP)
            } else {
                view.revealedHands.getOrNull(across)?.let { cards ->
                    PanelText.cards(g, cards.sortedWith(DDZ_ORDER.reversed()), width / 2, RESULT_TOP + resultHeight(view) + 4, 0.5f, 4, PanelText.Align.CENTER)
                }
            }
        }

        // Your own last move above your hand, or on your turn, whether anything beats the table and what you picked.
        if (!finished) {
            recent[me]?.let {
                if (seats == 4) renderEvent(g, view, it, width / 2, buttonY() - 28, PanelText.Align.CENTER, scale = 0.5f, step = 9)
                else renderEvent(g, view, it, width / 2, buttonY() - 40, PanelText.Align.CENTER)
            }
            if (screen.interactive && view.isMyTurn && view.phase == DdzPhase.PLAYING) renderTurnNote(g, table, view)
        }
        renderSelf(g, table, view, me)
        picker.render(g, mouseX, mouseY) { false }
        if (finished) renderResult(g, table, view)
    }

    /** Over the buttons when nothing in hand beats the table; beside them, what the picked cards make. */
    private fun renderTurnNote(g: GuiGraphicsExtractor, table: ClientTable, view: DdzView) {
        if (view.toBeat != null && nothingBeats(table, view)) {
            g.centeredText(font, Component.translatable("tukuai.ddz.note.nothing"), width / 2, buttonY() - 12, TableScreen.YELLOW)
        }
        if (selected.isEmpty()) return
        val pattern = Patterns.readingFor(selected, view.toBeat, view.rules)
        val text = when {
            pattern != null -> Component.translatable("tukuai.guide.doudizhu.pattern.${pattern.type.name.lowercase()}")
            Patterns.classify(selected, view.rules).isNotEmpty() -> Component.translatable("tukuai.play.too_small")
            else -> Component.translatable("tukuai.play.no_pattern")
        }
        PanelText.picked(g, text, pattern != null, width / 2 + 98, buttonY() + 6, width)
    }

    private var nothingOf: Any? = null
    private var nothing = false

    /** Whether no play in hand beats the table, worked out once an update rather than every frame. */
    private fun nothingBeats(table: ClientTable, view: DdzView): Boolean {
        if (nothingOf !== table.snapshot) {
            nothingOf = table.snapshot
            nothing = Patterns.options(view.hand, view.toBeat, view.rules).isEmpty()
        }
        return nothing
    }

    private fun renderTitle(g: GuiGraphicsExtractor, table: ClientTable) = PanelText.title(g, table, screen.interactive, width)

    private fun renderTop(g: GuiGraphicsExtractor, table: ClientTable, view: DdzView) {
        renderTitle(g, table)

        // The landlord's cards: face down until someone takes them. Eight of them, with four
        // players, overlap smaller to leave room for the player across.
        val count = view.rules.kittySize
        val four = count > 3
        val scale = if (four) 0.5f else 0.75f
        val cw = (CardArt.WIDTH * scale).toInt()
        val step = if (four) 13 else cw + 2
        val x0 = width / 2 - (cw + step * (count - 1)) / 2
        for (i in 0 until count) {
            val card = view.kitty.getOrNull(i)
            val x = x0 + i * step
            if (card != null) CardArt.drawCard(g, card, x, KITTY_Y, scale) else CardArt.draw(g, CardArt.back(), x, KITTY_Y, scale)
        }
        val line = Component.translatable("tukuai.ddz.stake", view.rules.baseScore, multiplier(view))
        g.centeredText(font, line, width / 2, KITTY_Y + (CardArt.HEIGHT * scale).toInt() + 4, TableScreen.WHITE)
    }

    private enum class Place { LEFT, TOP, RIGHT }

    private fun renderOpponent(g: GuiGraphicsExtractor, table: ClientTable, view: DdzView, seat: Seat, recent: DdzEvent?, place: Place) {
        // With the world in view, the table's own hands stand in the middle of the screen, so
        // the boxes shrink to the edges and keep everything they show in their own column.
        // With four players the plays go below the boxes too, clear of the player across.
        val four = view.handCounts.size == 4
        val compact = (ClientConfig.immersive && screen.interactive) || four
        val boxW = if (ClientConfig.immersive && screen.interactive) 74 else 96
        val margin = if (compact) 4 else 8
        val onLeft = place == Place.LEFT
        val x = when (place) {
            Place.LEFT -> margin
            Place.TOP -> width / 2 - boxW / 2
            Place.RIGHT -> width - margin - boxW
        }
        val y = if (place == Place.TOP) TOP_BOX_Y else SIDE_BOX_Y
        // Four players leave less room up and down, so the boxes are only as tall as the name and the count.
        val boxH = if (four) SHORT_BOX_H else 54
        val acting = view.turn == seat && table.snapshot.status == TableStatus.PLAYING
        PanelText.hudBox(g, x - 2, y - 2, x + boxW + 2, y + boxH, acting)
        if (view.landlord != null) CardArt.drawHat(g, view.isLandlord(seat), x, y)
        val nameX = if (view.landlord != null) x + 18 else x
        g.text(font, font.plainSubstrByWidth(PanelText.seatLabel(table, seat).string, boxW - (nameX - x)), nameX, y + 4, TableScreen.WHITE, true)

        CardArt.draw(g, CardArt.back(), x, y + 18, 0.5f)
        g.text(font, Component.literal("× ${view.handCounts[seat]}"), x + 20, y + 26, TableScreen.YELLOW, true)
        if (view.doubles.getOrNull(seat) == true) {
            if (compact && !four) g.text(font, Component.translatable("tukuai.ddz.doubled"), x, y + 42, TableScreen.RED, true)
            else if (!(four && acting && boxW < 85)) g.text(font, Component.translatable("tukuai.ddz.doubled"), x + 46, y + 26, TableScreen.RED, true)
        }
        if (acting) PanelText.timer(g, table, x + boxW - 4, if (four) y + 26 else y + 42, alignRight = true)

        // What they just did beside the box, or below it when compact. Their whole hand, once
        // it is shown (at the end, or in a replay), goes below the box so the result in the
        // middle does not cover it.
        val align = when (place) {
            Place.LEFT -> PanelText.Align.LEFT
            Place.TOP -> PanelText.Align.CENTER
            Place.RIGHT -> PanelText.Align.RIGHT
        }
        val edgeX = when (place) {
            Place.LEFT -> x
            Place.TOP -> width / 2
            Place.RIGHT -> x + boxW
        }
        val revealed = view.revealedHands.getOrNull(seat)
        val finished = table.snapshot.status == TableStatus.FINISHED
        // Two decks make long hands; they squeeze closer to stay on their side of the screen.
        val handStep = if (four) 5 else 7
        if (revealed != null) {
            val cards = revealed.sortedWith(DDZ_ORDER.reversed())
            if (place == Place.TOP) {
                // In a replay the across player's hand goes beside their box.
                PanelText.cards(g, cards, x + boxW + 8, y, 0.5f, 4, PanelText.Align.LEFT)
            } else {
                // A watcher sees hands while play goes on; with the box compact, its last move comes first.
                val under = boxH + 4
                val below = if (compact && !finished && recent != null) under + CardArt.HEIGHT / 2 + 4 else under + 2
                PanelText.cards(g, cards, edgeX, y + below, 0.5f, handStep, align)
            }
        }
        if (recent == null || (finished && revealed != null)) return
        if (place == Place.TOP) {
            renderEvent(g, view, recent, edgeX, if (recent.kind == DdzEventKind.PLAY) y + boxH + 4 else y + boxH - 8, align, scale = 0.5f, step = 9)
        } else if (compact) {
            renderEvent(g, view, recent, edgeX, if (recent.kind == DdzEventKind.PLAY) y + boxH + 4 else y + boxH - 6, align, scale = 0.5f, step = 7)
        } else {
            renderEvent(g, view, recent, if (onLeft) x + boxW + 8 else x - 8, y + 4, align)
        }
    }

    private fun renderSelf(g: GuiGraphicsExtractor, table: ClientTable, view: DdzView, me: Seat) {
        val y = buttonY() + 4
        val x = 8
        // A watcher who sees every hand watches from seat 0; one who does not just watches.
        val seen = table.snapshot.you != null || view.revealedHands.isNotEmpty()
        val hasHat = view.landlord != null && seen
        if (hasHat) CardArt.drawHat(g, view.isLandlord(me), x, y - 4)
        val textX = if (hasHat) x + 20 else x
        val label = if (!seen) Component.translatable("tukuai.table.watching") else PanelText.seatLabel(table, me)
        g.text(font, label, textX, y, TableScreen.WHITE, true)
        if (view.turn == me && table.snapshot.status == TableStatus.PLAYING && seen) {
            PanelText.timer(g, table, textX, y + 12, alignRight = false)
        }
    }

    private fun renderEvent(g: GuiGraphicsExtractor, view: DdzView, event: DdzEvent, x: Int, y: Int, align: PanelText.Align, scale: Float = 0.75f, step: Int = 13) {
        if (event.kind == DdzEventKind.PLAY) {
            PanelText.cards(g, event.cards.sortedWith(DDZ_ORDER.reversed()), x, y, scale, step, align)
            return
        }
        val text = eventText(event) ?: return
        PanelText.text(g, text, x, y + 10, TableScreen.YELLOW, align)
    }

    private fun renderResult(g: GuiGraphicsExtractor, table: ClientTable, view: DdzView) {
        val settlement = view.settlement ?: return
        val w = 210
        val x = width / 2 - w / 2
        val top = RESULT_TOP
        PanelText.resultBox(g, x, top, x + w, top + resultHeight(view))
        val me = table.snapshot.you
        val iWon = me != null && settlement.scores.getOrElse(me) { 0 } > 0
        val title = Component.translatable(if (settlement.landlordWon) "tukuai.ddz.landlord_won" else "tukuai.ddz.farmers_won")
        g.centeredText(font, title, width / 2, top + 6, if (me == null) TableScreen.WHITE else if (iWon) TableScreen.GREEN else TableScreen.RED)
        val detail = Component.translatable(
            if (settlement.spring) "tukuai.ddz.result_spring" else "tukuai.ddz.result_detail",
            settlement.bidMultiplier,
            settlement.bombs,
            settlement.multiplier,
        )
        g.centeredText(font, detail, width / 2, top + 18, TableScreen.GRAY)
        for (seat in view.handCounts.indices) {
            val y = top + 32 + seat * 12
            CardArt.drawHat(g, view.isLandlord(seat), x + 8, y - 4)
            g.text(font, PanelText.seatLabel(table, seat), x + 28, y, if (seat == me) TableScreen.YELLOW else TableScreen.WHITE, false)
            val points = settlement.scores.getOrElse(seat) { 0 }
            val text = Component.literal(if (points > 0) "+$points" else points.toString())
            g.text(font, text, x + w - 8 - font.width(text), y, if (points >= 0) TableScreen.GREEN else TableScreen.RED, false)
        }
    }

    companion object {
        /** The multiplier so far: the bid, doubled for each bomb when the rules say so. */
        fun multiplier(view: DdzView): Int {
            var multiplier = view.bidMultiplier
            if (view.rules.bombsDouble) repeat(view.bombs) { multiplier *= 2 }
            return multiplier
        }

        /** The result box sits at the top, over the landlord's cards, clear of both players' boxes. */
        private const val RESULT_TOP = 4

        /** Room for the title, the detail and a line for each seat, and the buttons below. */
        private fun resultHeight(view: DdzView) = 62 + view.handCounts.size * 12

        private const val KITTY_Y = 6

        /** The player across, with four players: under the landlord's cards and the stake. */
        private const val TOP_BOX_Y = 44
        private const val SHORT_BOX_H = 38
        private const val SIDE_BOX_Y = 70

        fun eventText(event: DdzEvent): Component? = when (event.kind) {
            DdzEventKind.BID -> if (event.value == 0) Component.translatable("tukuai.ddz.no_bid") else Component.translatable("tukuai.ddz.bid", event.value)
            DdzEventKind.CALL -> Component.translatable("tukuai.ddz.call")
            DdzEventKind.NO_CALL -> Component.translatable("tukuai.ddz.no_call")
            DdzEventKind.ROB -> Component.translatable("tukuai.ddz.rob")
            DdzEventKind.NO_ROB -> Component.translatable("tukuai.ddz.no_rob")
            DdzEventKind.DOUBLE -> Component.translatable("tukuai.ddz.double")
            DdzEventKind.NO_DOUBLE -> Component.translatable("tukuai.ddz.no_double")
            DdzEventKind.PASS -> Component.translatable("tukuai.ddz.pass")
            DdzEventKind.REDEAL, DdzEventKind.LANDLORD, DdzEventKind.PLAY -> null
        }

        private val BID_KINDS = setOf(DdzEventKind.BID, DdzEventKind.CALL, DdzEventKind.NO_CALL, DdzEventKind.ROB, DdzEventKind.NO_ROB)
        private val PLAY_KINDS = setOf(DdzEventKind.PLAY, DdzEventKind.PASS)

        /** Each seat's latest move in the current round of the current phase; the seat to act shows nothing. */
        fun recentActions(view: DdzView): Map<Seat, DdzEvent> {
            val out = HashMap<Seat, DdzEvent>()
            val events = view.log.asReversed()
            when (view.phase) {
                DdzPhase.BIDDING -> for (e in events) {
                    if (e.kind == DdzEventKind.REDEAL) break
                    if (e.kind in BID_KINDS) out.putIfAbsent(e.seat, e)
                }
                DdzPhase.DOUBLING -> for (e in events) {
                    if (e.kind == DdzEventKind.LANDLORD) break
                    if (e.kind == DdzEventKind.DOUBLE || e.kind == DdzEventKind.NO_DOUBLE) out.putIfAbsent(e.seat, e)
                }
                DdzPhase.PLAYING, DdzPhase.FINISHED -> {
                    val seats = view.handCounts.size
                    val wanted = if (view.phase == DdzPhase.FINISHED) seats else seats - 1
                    var seen = 0
                    for (e in events) {
                        if (e.kind !in PLAY_KINDS) break
                        out.putIfAbsent(e.seat, e)
                        if (++seen >= wanted) break
                    }
                }
            }
            if (view.phase != DdzPhase.FINISHED) out.remove(view.turn)
            return out
        }
    }
}
