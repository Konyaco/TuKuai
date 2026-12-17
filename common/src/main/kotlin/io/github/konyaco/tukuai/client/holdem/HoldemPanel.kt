package io.github.konyaco.tukuai.client.holdem

import com.mojang.blaze3d.platform.InputConstants
import io.github.konyaco.tukuai.client.CardArt
import io.github.konyaco.tukuai.client.ClientTable
import io.github.konyaco.tukuai.client.ClientTables
import io.github.konyaco.tukuai.client.GamePanel
import io.github.konyaco.tukuai.client.PanelHost
import io.github.konyaco.tukuai.client.PanelText
import io.github.konyaco.tukuai.client.SeatBoxes
import io.github.konyaco.tukuai.client.TableScreen
import io.github.konyaco.tukuai.compat.*
import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.core.Seat
import io.github.konyaco.tukuai.engine.holdem.HoldemAction
import io.github.konyaco.tukuai.engine.holdem.HoldemCodecs
import io.github.konyaco.tukuai.engine.holdem.HoldemEval
import io.github.konyaco.tukuai.engine.holdem.HoldemEvent
import io.github.konyaco.tukuai.engine.holdem.HoldemEventKind
import io.github.konyaco.tukuai.engine.holdem.HoldemPhase
import io.github.konyaco.tukuai.engine.holdem.HoldemView
import io.github.konyaco.tukuai.table.TableOp
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.network.chat.Component

/**
 * The Texas Hold'em table panel: 5 community card slots, pot & blinds HUD, 2–8 player boxes
 * with dealer/blind badges, live current-hand-rank helper, quick chip-sizing raise strip,
 * showdown card highlights, and immersive 3D pass-through.
 */
class HoldemPanel(private val screen: PanelHost) : GamePanel {
    private val mc get() = Minecraft.getInstance()
    private val font get() = mc.font
    private val width get() = screen.panelWidth
    private val height get() = screen.panelHeight

    /** Selected total street bet when raising/betting. */
    private var betTarget: Int = 0
    private var lastStepKey: Int = -1

    private fun view(table: ClientTable): HoldemView? = table.view as? HoldemView

    private fun buttonY(): Int = if (screen.inWorld) height - 62 else height - 76

    override fun controlsY(): Int = height - 82

    private fun syncBetTarget(view: HoldemView) {
        val me = view.seat ?: return
        val key = view.handNumber * 10000 + view.phase.ordinal * 1000 + view.currentBet
        val min = view.minRaiseTotal
        val max = view.maxTotalBet(me)
        if (key != lastStepKey || betTarget < min || betTarget > max) {
            betTarget = min.coerceAtMost(max)
            lastStepKey = key
        }
    }

    private fun sendAction(action: HoldemAction) {
        screen.send(TableOp.ACT, data = HoldemCodecs.ACTION.encode(action))
    }

    override fun rebuild(table: ClientTable) {
        val v = view(table) ?: return
        if (!screen.interactive) return
        if (v.phase == HoldemPhase.OVER) {
            val top = matchResultTop(v)
            val boxH = matchResultHeight(v)
            screen.finishButtons(table, width / 2, top + boxH - 24)
            return
        }
        val me = v.seat ?: return
        if (v.phase == HoldemPhase.HAND_OVER) {
            if (me in v.actors) {
                val top = showdownTop()
                val boxH = showdownHeight(v)
                val bw = 88
                screen.button(Component.translatable("tukuai.holdem.next_hand"), width / 2 - bw / 2, top + boxH - 24, bw) {
                    sendAction(HoldemAction.NextHand)
                }.setTooltip(Tooltip.create(Component.translatable("tukuai.holdem.tip.next_hand")))
            }
            return
        }
        if (v.phase !in HoldemView.BETTING_PHASES || v.turn != me) return

        syncBetTarget(v)
        val toCall = v.toCall(me)
        val canRaise = v.canRaise(me)
        val maxTotal = v.maxTotalBet(me)
        val minTotal = v.minRaiseTotal.coerceAtMost(maxTotal)
        val y = buttonY()

        // Quick raise-sizing strip right above the main action row when raising/betting is available.
        if (canRaise && maxTotal > minTotal) {
            val sy = y - 21
            val potTotal = (v.currentBet + v.pot + toCall).coerceIn(minTotal, maxTotal)
            val halfPotTotal = (v.currentBet + maxOf(v.bigBlind, (v.pot + toCall) / 2)).coerceIn(minTotal, maxTotal)
            data class PresetBtn(val label: Component, val w: Int, val onClick: () -> Unit)
            val presets = listOf(
                PresetBtn(Component.literal("-"), 20) {
                    betTarget = (betTarget - v.bigBlind).coerceIn(minTotal, maxTotal)
                    screen.refresh()
                },
                PresetBtn(Component.translatable("tukuai.holdem.size.min"), 36) {
                    betTarget = minTotal
                    screen.refresh()
                },
                PresetBtn(Component.translatable("tukuai.holdem.size.half"), 38) {
                    betTarget = halfPotTotal
                    screen.refresh()
                },
                PresetBtn(Component.translatable("tukuai.holdem.size.pot"), 38) {
                    betTarget = potTotal
                    screen.refresh()
                },
                PresetBtn(Component.literal("+"), 20) {
                    betTarget = (betTarget + v.bigBlind).coerceIn(minTotal, maxTotal)
                    screen.refresh()
                },
            )
            val gap = 3
            val totalW = presets.sumOf { it.w } + gap * (presets.size - 1)
            var sx = width / 2 - totalW / 2
            for (p in presets) {
                screen.button(p.label, sx, sy, p.w, active = true, h = 18, onPress = p.onClick)
                sx += p.w + gap
            }
        }

        // Main betting action buttons: Fold | Check/Call | Bet/Raise | All-In.
        val gap = 4
        val foldW = 48
        val callW = 72
        val raiseW = 80
        val allInW = 50
        val showRaise = canRaise && betTarget < maxTotal
        val buttonsW = foldW + gap + callW + (if (showRaise) gap + raiseW else 0) + gap + allInW
        var bx = width / 2 - buttonsW / 2

        val foldBtn = screen.button(Component.translatable("tukuai.holdem.fold"), bx, y, foldW, active = v.canFold(me)) {
            sendAction(HoldemAction.Fold)
        }
        foldBtn.setTooltip(Tooltip.create(Component.translatable(
            if (v.canFold(me)) "tukuai.holdem.tip.fold" else "tukuai.holdem.tip.fold_free"
        )))
        bx += foldW + gap

        val callLabel = when {
            toCall == 0 -> Component.translatable("tukuai.holdem.check")
            toCall >= v.chips[me] -> Component.translatable("tukuai.holdem.call_allin", v.chips[me])
            else -> Component.translatable("tukuai.holdem.call", toCall)
        }
        val callBtn = screen.button(callLabel, bx, y, callW, active = toCall == 0 || v.canCall(me)) {
            sendAction(if (toCall == 0) HoldemAction.Check else HoldemAction.Call)
        }
        callBtn.setTooltip(Tooltip.create(Component.translatable(
            if (toCall == 0) "tukuai.holdem.tip.check" else "tukuai.holdem.tip.call"
        )))
        bx += callW + gap

        if (showRaise) {
            val raiseLabel = if (v.currentBet == 0) {
                Component.translatable("tukuai.holdem.bet", betTarget)
            } else {
                Component.translatable("tukuai.holdem.raise", betTarget)
            }
            val raiseBtn = screen.button(raiseLabel, bx, y, raiseW) {
                sendAction(HoldemAction.Bet(betTarget))
            }
            raiseBtn.setTooltip(Tooltip.create(Component.translatable("tukuai.holdem.tip.raise")))
            bx += raiseW + gap
        }

        val allInLabel = Component.translatable("tukuai.holdem.allin").withColor(TableScreen.GOLD and 0xFFFFFF)
        val allInBtn = screen.button(allInLabel, bx, y, allInW, active = v.chips[me] > 0) {
            sendAction(HoldemAction.AllIn)
        }
        allInBtn.setTooltip(Tooltip.create(Component.translatable("tukuai.holdem.tip.allin", maxTotal)))
    }

    override fun keyPressed(table: ClientTable, key: Int): Boolean {
        if (!screen.interactive) return false
        val v = view(table) ?: return false
        val me = v.seat ?: return false
        if (v.phase == HoldemPhase.HAND_OVER) {
            if (me in v.actors && (key == InputConstants.KEY_SPACE || key == InputConstants.KEY_RETURN)) {
                ClientTables.playClick()
                sendAction(HoldemAction.NextHand)
                return true
            }
            return false
        }
        if (v.phase !in HoldemView.BETTING_PHASES || v.turn != me) return false
        syncBetTarget(v)
        val maxTotal = v.maxTotalBet(me)
        val minTotal = v.minRaiseTotal.coerceAtMost(maxTotal)
        return when (key) {
            InputConstants.KEY_F -> if (v.canFold(me)) {
                ClientTables.playClick(); sendAction(HoldemAction.Fold); true
            } else false
            InputConstants.KEY_C, InputConstants.KEY_SPACE -> {
                ClientTables.playClick()
                sendAction(if (v.toCall(me) == 0) HoldemAction.Check else HoldemAction.Call)
                true
            }
            InputConstants.KEY_R -> if (v.canRaise(me)) {
                ClientTables.playClick()
                sendAction(if (betTarget >= maxTotal) HoldemAction.AllIn else HoldemAction.Bet(betTarget))
                true
            } else false
            InputConstants.KEY_A -> if (v.chips[me] > 0) {
                ClientTables.playClick(); sendAction(HoldemAction.AllIn); true
            } else false
            InputConstants.KEY_LEFT -> if (v.canRaise(me) && maxTotal > minTotal) {
                betTarget = (betTarget - v.bigBlind).coerceIn(minTotal, maxTotal)
                ClientTables.playClick(0.9f); screen.refresh(); true
            } else false
            InputConstants.KEY_RIGHT -> if (v.canRaise(me) && maxTotal > minTotal) {
                betTarget = (betTarget + v.bigBlind).coerceIn(minTotal, maxTotal)
                ClientTables.playClick(1.1f); screen.refresh(); true
            } else false
            else -> false
        }
    }

    override fun render(g: GuiGraphicsExtractor, table: ClientTable, mouseX: Int, mouseY: Int) {
        val v = view(table) ?: return
        val me = v.seat ?: 0
        val recentBySeat = latestActionPerSeat(v)

        // Highlight set for best 5-card hand (showdown winner's bestFive, or player's live bestFive).
        val bestCards: Set<PlayingCard> = when {
            v.settlement?.showdown == true -> v.settlement.bestFive.toSet()
            v.seat != null && v.hand.size == 2 && v.board.size >= 3 && !v.folded[v.seat] ->
                HoldemEval.evaluate(v.hand + v.board).bestFive.toSet()
            else -> emptySet()
        }

        // Opponents around the table.
        val compact = v.players > 4
        val boxW = if (compact) 88 else 98
        val boxH = if (compact) 38 else 46
        for (seat in 0 until v.players) {
            if (seat == me) continue
            val (bx, by) = SeatBoxes.of(v.players, me, seat, width, boxW)
            renderOpponent(g, table, v, seat, recentBySeat[seat], bestCards, bx, by, boxW, boxH, compact)
        }

        // Center pot & community cards (or compact top pot strip in 3D immersive view); hidden behind match-over card.
        if (v.phase != HoldemPhase.OVER) {
            if (screen.inWorld) {
                renderImmersivePotStrip(g, v)
            } else {
                renderBoardAndPot(g, v, bestCards, compact)
            }
        }

        // Self info & hole cards.
        renderSelf(g, table, v, me, bestCards)

        // Showdown or Match-Over panel.
        when (v.phase) {
            HoldemPhase.HAND_OVER -> renderShowdown(g, table, v)
            HoldemPhase.OVER -> renderMatchOver(g, table, v)
            else -> {}
        }
    }

    private fun latestActionPerSeat(v: HoldemView): Map<Seat, HoldemEvent> {
        val map = HashMap<Seat, HoldemEvent>()
        // Scan back only to the latest DEAL event so previous-hand actions do not linger.
        val start = v.log.indexOfLast { it.kind == HoldemEventKind.DEAL }.coerceAtLeast(0)
        for (i in start until v.log.size) {
            val e = v.log[i]
            if (e.kind in ACTION_EVENTS) map[e.seat] = e
        }
        return map
    }

    private fun roleTag(v: HoldemView, seat: Seat): Component? = when (seat) {
        v.dealer -> Component.literal("D").withColor(TableScreen.GOLD and 0xFFFFFF)
        v.smallBlindSeat -> Component.translatable("tukuai.holdem.sb").withColor(0xC9B482)
        v.bigBlindSeat -> Component.translatable("tukuai.holdem.bb").withColor(0xC9B482)
        else -> null
    }

    private fun renderOpponent(
        g: GuiGraphicsExtractor,
        table: ClientTable,
        v: HoldemView,
        seat: Seat,
        recent: HoldemEvent?,
        bestCards: Set<PlayingCard>,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        compact: Boolean,
    ) {
        val acting = v.phase in HoldemView.BETTING_PHASES && v.turn == seat
        val inactive = v.busted[seat] || v.folded[seat]
        PanelText.hudBox(g, x, y, x + w, y + h, acting, muted = inactive)

        // Row 1: Name + role badge.
        val role = roleTag(v, seat)
        var rightEdge = x + w - 4
        if (role != null) {
            val rw = font.width(role)
            g.text(font, role, rightEdge - rw, y + 4, TableScreen.GOLD, false)
            rightEdge -= rw + 4
        }
        val nameRoom = (rightEdge - (x + 4)).coerceAtLeast(24)
        val nameStr = font.plainSubstrByWidth(HoldemUi.seatName(table, seat).string, nameRoom)
        g.text(font, nameStr, x + 4, y + 4, if (inactive) TableScreen.GRAY else TableScreen.WHITE, true)
        if (acting) PanelText.timer(g, table, x + w - 4, y + h - 11, alignRight = true)

        // Row 2: Chip count + current street bet.
        val chipsText = Component.translatable("tukuai.holdem.chips", v.chips[seat])
        g.text(font, chipsText, x + 4, y + 15, if (v.busted[seat]) TableScreen.RED else TableScreen.GOLD, false)
        val bet = v.streetBets[seat]
        if (bet > 0 && v.phase in HoldemView.BETTING_PHASES) {
            val betComp = Component.literal("+$bet")
            g.text(font, betComp, x + w - 4 - font.width(betComp), y + 15, TableScreen.GREEN, false)
        }

        // Row 3: Status / revealed showdown cards / mini backs.
        val row3Y = y + 26
        val revealed = v.revealedHands.getOrNull(seat).orEmpty()
        when {
            v.busted[seat] -> g.text(font, Component.translatable("tukuai.holdem.busted"), x + 4, row3Y, TableScreen.RED, false)
            v.folded[seat] -> g.text(font, Component.translatable("tukuai.holdem.folded"), x + 4, row3Y, TableScreen.GRAY, false)
            revealed.isNotEmpty() -> {
                val scale = if (compact) 0.42f else 0.46f
                val cw = (CardArt.WIDTH * scale).toInt()
                val ch = (CardArt.HEIGHT * scale).toInt()
                revealed.forEachIndexed { i, card ->
                    val cx = x + 4 + i * (cw + 2)
                    val cy = row3Y - 1
                    CardArt.draw(g, CardArt.face(card), cx, cy, scale)
                    if (card in bestCards) drawCardGlow(g, cx, cy, cw, ch)
                }
                val rank = v.settlement?.seatRanks?.getOrNull(seat)
                if (rank != null) {
                    val tx = x + 4 + revealed.size * (cw + 2) + 3
                    val rStr = font.plainSubstrByWidth(HoldemUi.rankName(rank).string, (x + w - 3 - tx).coerceAtLeast(16))
                    g.text(font, rStr, tx, row3Y + 3, TableScreen.YELLOW, false)
                }
            }
            v.allIn[seat] -> g.text(font, Component.translatable("tukuai.holdem.allin"), x + 4, row3Y, TableScreen.GOLD, true)
            recent != null -> {
                val text = eventShortText(recent)
                val color = if (recent.kind == HoldemEventKind.RAISE || recent.kind == HoldemEventKind.BET) TableScreen.YELLOW else TableScreen.GRAY
                g.text(font, font.plainSubstrByWidth(text.string, w - 8), x + 4, row3Y, color, false)
            }
        }
    }

    private fun eventShortText(e: HoldemEvent): Component = when (e.kind) {
        HoldemEventKind.BLIND -> Component.translatable("tukuai.holdem.event.blind", e.amount)
        HoldemEventKind.CHECK -> Component.translatable("tukuai.holdem.check")
        HoldemEventKind.CALL -> Component.translatable("tukuai.holdem.call", e.amount)
        HoldemEventKind.BET -> Component.translatable("tukuai.holdem.bet", e.amount)
        HoldemEventKind.RAISE -> Component.translatable("tukuai.holdem.raise", e.amount)
        HoldemEventKind.ALL_IN -> Component.translatable("tukuai.holdem.allin")
        HoldemEventKind.FOLD -> Component.translatable("tukuai.holdem.folded")
        else -> Component.empty()
    }

    private fun renderImmersivePotStrip(g: GuiGraphicsExtractor, v: HoldemView) {
        val handInfo = if (v.rules.hands > 0) {
            Component.translatable("tukuai.holdem.pot_strip_hands", v.handNumber, v.rules.hands, HoldemUi.phaseName(v.phase), v.pot)
        } else {
            Component.translatable("tukuai.holdem.pot_strip", v.handNumber, HoldemUi.phaseName(v.phase), v.pot)
        }
        val pw = font.width(handInfo) + 16
        val px = width / 2 - pw / 2
        val py = 52
        PanelText.hudBox(g, px, py, px + pw, py + 15, acting = true)
        g.centeredText(font, handInfo, width / 2, py + 4, TableScreen.YELLOW)
    }

    private fun renderBoardAndPot(g: GuiGraphicsExtractor, v: HoldemView, bestCards: Set<PlayingCard>, compact: Boolean) {
        val top = if (compact) 46 else 54
        val handStr = if (v.rules.hands > 0) {
            Component.translatable("tukuai.holdem.pot_strip_hands", v.handNumber, v.rules.hands, HoldemUi.phaseName(v.phase), v.pot)
        } else {
            Component.translatable("tukuai.holdem.pot_strip", v.handNumber, HoldemUi.phaseName(v.phase), v.pot)
        }
        val blindStr = Component.translatable("tukuai.holdem.blinds_line", v.smallBlind, v.bigBlind)
        val pillW = maxOf(font.width(handStr), font.width(blindStr)) + 18
        val px = width / 2 - pillW / 2
        PanelText.hudBox(g, px, top, px + pillW, top + 25, acting = true)
        g.centeredText(font, handStr, width / 2, top + 4, TableScreen.YELLOW)
        g.centeredText(font, blindStr, width / 2, top + 14, TableScreen.GRAY)

        // 5 community card slots centered right underneath the pot pill.
        val cardScale = if (compact) 0.85f else 1f
        val cw = (CardArt.WIDTH * cardScale).toInt()
        val ch = (CardArt.HEIGHT * cardScale).toInt()
        val gap = 4
        val totalW = 5 * cw + 4 * gap
        val bx0 = width / 2 - totalW / 2
        val by = top + 31
        for (i in 0 until 5) {
            val cx = bx0 + i * (cw + gap)
            val card = v.board.getOrNull(i)
            if (card != null) {
                CardArt.draw(g, CardArt.face(card), cx, by, cardScale)
                if (card in bestCards) drawCardGlow(g, cx, by, cw, ch)
            } else {
                // Subtle empty card slot outline so flop / turn / river progression is unmistakable.
                g.fill(cx, by, cx + cw, by + ch, 0x35000000)
                g.fill(cx, by, cx + cw, by + 1, 0x45C9A44A)
                g.fill(cx, by + ch - 1, cx + cw, by + ch, 0x45C9A44A)
                g.fill(cx, by, cx + 1, by + ch, 0x45C9A44A)
                g.fill(cx + cw - 1, by, cx + cw, by + ch, 0x45C9A44A)
            }
        }
    }

    private fun renderSelf(g: GuiGraphicsExtractor, table: ClientTable, v: HoldemView, me: Seat, bestCards: Set<PlayingCard>) {
        val leftY = height - 54
        val name = HoldemUi.seatName(table, me)
        val role = roleTag(v, me)
        val header = name.copy()
        if (role != null) header.append(Component.literal("  ")).append(role)
        if (table.snapshot.seats.getOrNull(me)?.auto == true) {
            header.append(Component.translatable("tukuai.table.auto.tag"))
        }
        g.text(font, header, 8, leftY, TableScreen.WHITE, true)

        val chipsLine = Component.translatable("tukuai.holdem.chips", v.chips[me]).copy().withColor(TableScreen.GOLD and 0xFFFFFF)
        if (v.streetBets[me] > 0 && v.phase in HoldemView.BETTING_PHASES) {
            chipsLine.append(Component.literal("  (+${v.streetBets[me]})").withColor(TableScreen.GREEN and 0xFFFFFF))
        }
        g.text(font, chipsLine, 8, leftY + 11, TableScreen.GOLD, true)

        // Live hand rank helper so beginners always know what hand they currently hold.
        val statusY = leftY + 22
        when {
            v.busted[me] -> g.text(font, Component.translatable("tukuai.holdem.busted"), 8, statusY, TableScreen.RED, true)
            v.folded[me] -> g.text(font, Component.translatable("tukuai.holdem.folded"), 8, statusY, TableScreen.GRAY, true)
            v.hand.size == 2 -> {
                val hv = HoldemEval.evaluatePartial(v.hand + v.board)
                if (hv != null) {
                    val hint = Component.translatable("tukuai.holdem.current_rank", HoldemUi.rankName(hv.category))
                    g.text(font, hint, 8, statusY, TableScreen.GREEN, true)
                }
            }
        }
        if (v.phase in HoldemView.BETTING_PHASES && v.turn == me) {
            PanelText.timer(g, table, 8, statusY + 11, alignRight = false)
        }

        // Draw our own 2 hole cards at bottom-center (skipped in 3D immersive view).
        if (!screen.inWorld && v.hand.isNotEmpty() && !v.busted[me]) {
            val gap = 6
            val totalW = v.hand.size * CardArt.WIDTH + (v.hand.size - 1) * gap
            val x0 = width / 2 - totalW / 2
            val y = height - CardArt.HEIGHT - 8
            v.hand.forEachIndexed { i, card ->
                val cx = x0 + i * (CardArt.WIDTH + gap)
                CardArt.draw(g, CardArt.face(card), cx, y)
                if (v.folded[me]) {
                    g.fill(cx, y, cx + CardArt.WIDTH, y + CardArt.HEIGHT, 0x80000000.toInt())
                } else if (card in bestCards) {
                    drawCardGlow(g, cx, y, CardArt.WIDTH, CardArt.HEIGHT)
                }
            }
        }
    }

    private fun showdownTop(): Int = if (screen.inWorld) 76 else 132

    private fun showdownHeight(v: HoldemView): Int {
        val activeRows = v.settlement?.deltas?.indices?.count { !v.busted[it] || v.settlement.deltas[it] != 0 } ?: 0
        return 34 + activeRows.coerceAtMost(4) * 11 + 28
    }

    private fun renderShowdown(g: GuiGraphicsExtractor, table: ClientTable, v: HoldemView) {
        val s = v.settlement ?: return
        val w = 236
        val h = showdownHeight(v)
        val x = width / 2 - w / 2
        val top = showdownTop()
        PanelText.resultBox(g, x, top, x + w, top + h)

        val winnerNames = s.winners.joinToString("、") { HoldemUi.seatName(table, it).string }
        val title = if (s.showdown && s.bestRank != null) {
            Component.translatable("tukuai.holdem.showdown_title", winnerNames, HoldemUi.rankName(s.bestRank))
        } else {
            Component.translatable("tukuai.holdem.uncontested_title", winnerNames)
        }
        g.centeredText(font, font.plainSubstrByWidth(title.string, w - 12), width / 2, top + 7, TableScreen.YELLOW)

        val rows = s.deltas.indices.filter { !v.busted[it] || s.deltas[it] != 0 }
            .sortedByDescending { s.deltas[it] }
            .take(4)
        rows.forEachIndexed { i, seat ->
            val ry = top + 22 + i * 11
            val delta = s.deltas[seat]
            val deltaText = if (delta >= 0) "+$delta" else "$delta"
            val deltaColor = when {
                delta > 0 -> TableScreen.GREEN
                delta < 0 -> TableScreen.RED
                else -> TableScreen.GRAY
            }
            val rankStr = s.seatRanks.getOrNull(seat)?.let { HoldemUi.rankName(it).string } ?: ""
            val rightStr = "$deltaText"
            val rightW = font.width(rightStr)
            g.text(font, rightStr, x + w - 8 - rightW, ry, deltaColor, false)
            if (rankStr.isNotEmpty()) {
                val rw = font.width(rankStr)
                g.text(font, rankStr, x + w - 8 - rightW - 8 - rw, ry, TableScreen.GRAY, false)
            }
            val nameRoom = w - 16 - rightW - (if (rankStr.isNotEmpty()) font.width(rankStr) + 12 else 6)
            val nameColor = if (seat == v.seat) TableScreen.YELLOW else TableScreen.WHITE
            g.text(font, font.plainSubstrByWidth(HoldemUi.seatName(table, seat).string, nameRoom.coerceAtLeast(30)), x + 8, ry, nameColor, false)
        }
    }

    private fun matchResultTop(v: HoldemView): Int = (height - matchResultHeight(v)) / 2 - 6

    private fun matchResultHeight(v: HoldemView): Int = 38 + v.players * 11 + 28

    private fun renderMatchOver(g: GuiGraphicsExtractor, table: ClientTable, v: HoldemView) {
        val w = 236
        val h = matchResultHeight(v)
        val x = width / 2 - w / 2
        val top = matchResultTop(v)
        PanelText.resultBox(g, x, top, x + w, top + h)

        val topChips = v.chips.max()
        val winners = v.chips.indices.filter { v.chips[it] == topChips }
        val me = v.seat
        val color = when {
            me == null -> TableScreen.WHITE
            me in winners -> TableScreen.GREEN
            else -> TableScreen.RED
        }
        val winnerText = winners.joinToString("、") { HoldemUi.seatName(table, it).string }
        g.centeredText(font, Component.translatable("tukuai.holdem.match_won", winnerText), width / 2, top + 7, color)
        g.centeredText(font, Component.translatable("tukuai.holdem.match_detail", v.handNumber), width / 2, top + 19, TableScreen.GRAY)

        val order = v.chips.indices.sortedByDescending { v.chips[it] }
        order.forEachIndexed { i, seat ->
            val ry = top + 33 + i * 11
            val diff = v.chips[seat] - v.rules.startingChips
            val diffText = if (diff >= 0) "+$diff" else "$diff"
            val diffColor = when {
                diff > 0 -> TableScreen.GREEN
                diff < 0 -> TableScreen.RED
                else -> TableScreen.GRAY
            }
            val diffW = font.width(diffText)
            g.text(font, diffText, x + w - 8 - diffW, ry, diffColor, false)
            val stackText = Component.translatable("tukuai.holdem.chips", v.chips[seat]).string
            val stackW = font.width(stackText)
            g.text(font, stackText, x + w - 8 - diffW - 10 - stackW, ry, TableScreen.GOLD, false)
            val nameColor = if (seat == me) TableScreen.YELLOW else TableScreen.WHITE
            val nameRoom = (w - 24 - diffW - stackW).coerceAtLeast(36)
            g.text(font, font.plainSubstrByWidth(HoldemUi.seatName(table, seat).string, nameRoom), x + 8, ry, nameColor, false)
        }
    }

    private fun drawCardGlow(g: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int) {
        g.fill(x - 1, y - 1, x + w + 1, y, TableScreen.GOLD)
        g.fill(x - 1, y + h, x + w + 1, y + h + 1, TableScreen.GOLD)
        g.fill(x - 1, y, x, y + h, TableScreen.GOLD)
        g.fill(x + w, y, x + w + 1, y + h, TableScreen.GOLD)
    }

    companion object {
        private val ACTION_EVENTS = setOf(
            HoldemEventKind.BLIND,
            HoldemEventKind.CHECK,
            HoldemEventKind.CALL,
            HoldemEventKind.BET,
            HoldemEventKind.RAISE,
            HoldemEventKind.ALL_IN,
            HoldemEventKind.FOLD,
        )
    }
}
