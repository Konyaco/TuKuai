package io.github.konyaco.tukuai.client

import com.mojang.blaze3d.platform.InputConstants
import io.github.konyaco.tukuai.compat.*
import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.cave.CaveCard
import io.github.konyaco.tukuai.engine.core.GameRegistry
import io.github.konyaco.tukuai.engine.core.GuideBlock
import io.github.konyaco.tukuai.engine.core.GuideSection
import io.github.konyaco.tukuai.engine.core.guide
import io.github.konyaco.tukuai.engine.mahjong.Tile
import io.github.konyaco.tukuai.client.mahjong.MjArt
import io.github.konyaco.tukuai.engine.tutu.TutuFace
import io.github.konyaco.tukuai.engine.uno.UnoFace
import io.github.konyaco.tukuai.table.TableStatus
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.FormattedCharSequence

/**
 * The rule book: a tab for each game, its sections down the left and the open page on the
 * right, with example cards drawn from the real card art. Opened from a table, it starts
 * with what that table's rules are and goes back to the table when closed.
 */
class RulesScreen(
    private val parent: Screen?,
    /** The table it was opened from, for its rules and to tell the player when it's their turn. */
    private val tablePos: BlockPos?,
    gameId: String,
) : CompatScreen(Component.translatable("tukuai.guide.title")) {
    private val games = GameRegistry.all.map { it.id }.filter { GameUis[it] != null && GameRegistry[it]!!.guide(null).isNotEmpty() }
    private var game = gameId.takeIf { it in games } ?: games.firstOrNull() ?: gameId
    private var sections: List<GuideSection> = emptyList()
    private var section = 0
    private var scroll = 0
    private var page: List<Piece> = emptyList()
    private var pageHeight = 0
    private var wasMyTurn = myTurn()
    private var activeTabBounds: IntArray? = null
    private var draggingPageBar = false
    private var draggingListBar = false
    /** Tracks whether each collapsible fold ("<game>:<id>") is currently expanded. */
    private val foldStates = HashMap<String, Boolean>()

    init {
        openGame(game)
        if (!ClientConfig.guideSeen) {
            ClientConfig.guideSeen = true
            ClientConfig.save()
        }
    }

    /** Turns to the section called [id], such as `patterns`; used by the screenshot tests too. */
    @Suppress("SENSELESS_COMPARISON")
    fun showSection(id: String) {
        section = sections.indexOfFirst { it.id == id }.coerceAtLeast(0)
        scroll = 0
        listScroll = ((section * ROW - (listBottom() - top) / 2) / ROW * ROW).coerceAtLeast(0)
        if (minecraft != null) rebuildWidgets()
    }

    /** Expands or collapses a specific fold on the current game; useful in screenshot tests too. */
    @Suppress("SENSELESS_COMPARISON")
    fun setFoldOpen(foldId: String, open: Boolean) {
        foldStates["$game:$foldId"] = open
        if (minecraft != null) layOut()
    }

    private fun isFoldOpen(fold: GuideBlock.Fold): Boolean =
        foldStates.getOrDefault("$game:${fold.id}", fold.expandedByDefault)

    private fun currentFolds(): List<GuideBlock.Fold> =
        sections.getOrNull(section)?.blocks?.filterIsInstance<GuideBlock.Fold>().orEmpty()

    private fun expandAllFolds(open: Boolean) {
        for (fold in currentFolds()) foldStates["$game:${fold.id}"] = open
        ClientTables.playClick()
        layOut()
    }

    private fun table(): ClientTable? = tablePos?.let { ClientTables[it] }

    private fun openGame(id: String) {
        game = id
        // The table's own rules come first, but only in the book of the game it is set to.
        val preset = table()?.snapshot?.takeIf { it.gameId == id }?.presetId
        sections = GameRegistry[id]?.guide(preset) ?: emptyList()
        section = 0
        scroll = 0
    }

    // ---- Layout --------------------------------------------------------------------------------

    private fun sideWidth() = (width / 4).coerceIn(76, 120)

    private fun pageLeft() = MARGIN + sideWidth() + 10

    private fun pageRight() = width - MARGIN

    /** Room for the text, leaving space for the scroll bar on the right. */
    private fun textWidth() = pageRight() - pageLeft() - 12

    /** Where the sections and the page start, under the game tabs; lower when the tabs take two rows. */
    private var top = TOP

    private fun viewTop() = top + 22

    private fun viewBottom() = height - MARGIN - 4

    private fun maxScroll() = (pageHeight - (viewBottom() - viewTop())).coerceAtLeast(0)

    // ---- The list of sections -------------------------------------------------------------------

    /** How far the list of sections is scrolled, when it is longer than the room for it. */
    private var listScroll = 0

    /** The list ends on a whole row, so scrolling never leaves half a section showing. */
    private fun listBottom() = top + (height - MARGIN - (if (myTurn()) 24 else 0) - top) / ROW * ROW

    private fun maxListScroll() = (sections.size * ROW - (listBottom() - top)).coerceAtLeast(0)

    /** The section under ([x], [y]) in the list, or -1. */
    private fun sectionAt(x: Double, y: Double): Int {
        if (x < MARGIN || x >= MARGIN + sideWidth() || y < top || y >= listBottom()) return -1
        val i = ((y - top + listScroll) / ROW).toInt()
        return if (i in sections.indices) i else -1
    }

    /** The sections down the left, one row each, the open one lit; it scrolls when they do not all fit. */
    private fun renderSections(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val w = sideWidth()
        val bottom = listBottom()
        listScroll = listScroll.coerceIn(0, maxListScroll())
        g.fill(MARGIN - 1, top - 1, MARGIN + w + 1, bottom + 1, 0xCC000000.toInt())
        g.fill(MARGIN, top, MARGIN + w, bottom, 0xD6181410.toInt())
        g.fill(MARGIN, top, MARGIN + w, top + 1, 0xFFC9A44A.toInt())
        g.enableScissor(MARGIN, top, MARGIN + w, bottom)
        val hover = sectionAt(mouseX.toDouble(), mouseY.toDouble())
        var hoverClipped: Component? = null
        sections.forEachIndexed { i, s ->
            val y = top + i * ROW - listScroll
            if (y + ROW <= top || y >= bottom) return@forEachIndexed
            when {
                i == section -> {
                    g.fill(MARGIN, y, MARGIN + w, y + ROW, 0x45FFD24A)
                    g.fill(MARGIN, y, MARGIN + 2, y + ROW, 0xFFFFD24A.toInt())
                }
                i == hover -> g.fill(MARGIN, y, MARGIN + w, y + ROW, 0x30FFFFFF)
            }
            val titleComp = sectionTitle(s)
            val title = titleComp.string
            val truncated = font.width(title) > w - 10
            val fitted = if (!truncated) title else font.plainSubstrByWidth(title, w - 10 - font.width("…")) + "…"
            if (i == hover && truncated) hoverClipped = titleComp
            g.text(font, fitted, MARGIN + 6, y + (ROW - 8) / 2, if (i == section) TableScreen.YELLOW else TableScreen.WHITE, false)
        }
        g.disableScissor()
        hoverClipped?.let { g.setTooltipForNextFrame(font, it, mouseX, mouseY) }
        val max = maxListScroll()
        if (max > 0) {
            val track = bottom - top
            val thumb = maxOf(12, track * track / (track + max))
            val thumbY = top + (track - thumb) * listScroll / max
            g.fill(MARGIN + w - 3, top, MARGIN + w, bottom, 0x30FFFFFF)
            g.fill(MARGIN + w - 3, thumbY, MARGIN + w, thumbY + thumb, 0xB8FFD24A.toInt())
        }
    }

    private fun jumpSection(next: Int) {
        if (next !in sections.indices || next == section) return
        section = next
        scroll = 0
        val minScroll = ((section + 1) * ROW - (listBottom() - top)).coerceAtMost(section * ROW)
        listScroll = listScroll.coerceIn(minScroll, section * ROW).coerceAtLeast(0)
        ClientTables.playClick()
        rebuildWidgets()
    }

    private fun scrollPageToMouse(my: Double) {
        val max = maxScroll()
        if (max <= 0) return
        val top = viewTop()
        val track = (viewBottom() - top).coerceAtLeast(1)
        scroll = (((my - top) / track).coerceIn(0.0, 1.0) * max).toInt()
    }

    private fun scrollListToMouse(my: Double) {
        val max = maxListScroll()
        if (max <= 0) return
        val track = (listBottom() - top).coerceAtLeast(1)
        listScroll = (((my - top) / track).coerceIn(0.0, 1.0) * max).toInt()
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x()
        val my = event.y()
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            // Clickable "Your turn!" banner under the section list returns straight to the table.
            if (myTurn() && mx >= MARGIN && mx < MARGIN + sideWidth() && my >= listBottom() + 2 && my < height - MARGIN) {
                ClientTables.playClick()
                onClose()
                return true
            }
            // Interactive page scrollbar.
            if (maxScroll() > 0 && mx >= pageRight() - 8 && mx <= pageRight() && my >= viewTop() && my <= viewBottom()) {
                draggingPageBar = true
                scrollPageToMouse(my)
                return true
            }
            // Interactive section list scrollbar.
            val w = sideWidth()
            if (maxListScroll() > 0 && mx >= MARGIN + w - 6 && mx <= MARGIN + w && my >= top && my <= listBottom()) {
                draggingListBar = true
                scrollListToMouse(my)
                return true
            }
            // Inline Prev / Next section links and Expand/Collapse-all link in the page header.
            if (my >= top + 2 && my <= top + 18) {
                val right = pageRight() - 6
                val nextW = font.width("›") + 8
                val prevW = font.width("‹") + 8
                if (section < sections.lastIndex && mx >= right - nextW && mx <= right) {
                    jumpSection(section + 1)
                    return true
                }
                if (section > 0 && mx >= right - nextW - 4 - prevW && mx <= right - nextW - 4) {
                    jumpSection(section - 1)
                    return true
                }
                val folds = currentFolds()
                if (folds.isNotEmpty()) {
                    val anyClosed = folds.any { !isFoldOpen(it) }
                    val label = Component.translatable(if (anyClosed) "tukuai.guide.expand_all" else "tukuai.guide.collapse_all")
                    val toggleRight = right - nextW - 4 - prevW - 8
                    val toggleLeft = toggleRight - font.width(label) - 6
                    if (mx >= toggleLeft && mx <= toggleRight) {
                        expandAllFolds(anyClosed)
                        return true
                    }
                }
            }
            // Clickable pieces inside the page viewport (such as collapsible fold headers).
            val pLeft = pageLeft()
            val pTop = viewTop()
            val pBottom = viewBottom()
            if (mx >= pLeft && mx <= pLeft + textWidth() && my >= pTop && my < pBottom) {
                var y = pTop - scroll
                for (piece in page) {
                    if (my >= y && my < y + piece.height) {
                        piece.onClick?.let { click ->
                            click()
                            return true
                        }
                        break
                    }
                    y += piece.height
                }
            }
            val i = sectionAt(mx, my)
            if (i >= 0) {
                jumpSection(i)
                return true
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (draggingPageBar) {
                scrollPageToMouse(event.y())
                return true
            }
            if (draggingListBar) {
                scrollListToMouse(event.y())
                return true
            }
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            draggingPageBar = false
            draggingListBar = false
        }
        return super.mouseReleased(event)
    }

    override fun init() {
        // The tabs share the row left of the done button. When they do not all fit, they take two
        // rows, and if even those are too narrow, the tabs in a row narrow alike.
        val widths = games.map { font.width(TableScreen.gameName(it)) + 16 }
        val room = width - 2 * MARGIN - 60 - 4
        val rows = if (widths.sum() + 4 * games.size <= room) listOf(games.indices.toList()) else games.indices.chunked((games.size + 1) / 2)
        top = TOP + (rows.size - 1) * TAB_ROW
        activeTabBounds = null
        rows.forEachIndexed { row, tabs ->
            val total = tabs.sumOf { widths[it] }
            val fit = minOf(1f, (room - 4 * tabs.size).toFloat() / total)
            var x = MARGIN
            for (i in tabs) {
                val id = games[i]
                val w = (widths[i] * fit).toInt()
                val by = 6 + row * TAB_ROW
                val selected = id == game
                val label = TableScreen.gameName(id).let { if (selected) it.copy().withColor(TableScreen.GOLD and 0xFFFFFF) else it }
                button(label, x, by, w) {
                    if (id != game) {
                        openGame(id)
                        rebuildWidgets()
                    }
                }
                if (selected) activeTabBounds = intArrayOf(x, by, w, 20)
                x += w + 4
            }
        }
        button(CommonComponents.GUI_DONE, width - MARGIN - 60, 6, 60) { onClose() }

        listScroll = listScroll.coerceIn(0, maxListScroll())
        layOut()
    }

    private fun button(text: Component, x: Int, y: Int, w: Int, h: Int = 20, onPress: () -> Unit) =
        addRenderableWidget(Button.builder(text) { onPress() }.bounds(x, y, w, h).build())

    private fun sectionTitle(s: GuideSection): Component = Component.translatable("tukuai.guide.$game.${s.id}")

    // ---- The page ------------------------------------------------------------------------------

    /** One laid-out piece of the page: so many pixels tall, drawn with its top-left at (x, y). */
    private class Piece(
        val height: Int,
        val onClick: (() -> Unit)? = null,
        val draw: (GuiGraphicsExtractor, Int, Int, Boolean) -> Unit,
    )

    private fun layOut() {
        val s = sections.getOrNull(section)
        val w = textWidth()
        val pieces = ArrayList<Piece>()
        if (s != null) {
            if (s.id == GuideSection.TABLE) table()?.let { t -> pieces += tableHeader(t, w) }
            val examples = s.blocks.filterIsInstance<GuideBlock.Example>()
            // One card size for the whole page, so the examples line up.
            val scale = if (examples.all { cardsWidth(it, 1f) <= w }) 1f else 0.75f
            // When every named example is a card or two, as with the UNO action cards, the
            // cards go in a column on the left with their text beside them instead of below.
            val named = examples.filter { it.name != null }
            val beside = if (named.isNotEmpty() && named.all { cardsWidth(it, scale) <= w / 4 }) {
                named.maxOf { cardsWidth(it, scale) } + 14
            } else {
                null
            }
            for (block in s.blocks) addBlock(pieces, block, w, scale, beside, indent = 0)
            if (s.id == GuideSection.TABLE) table()?.let { t -> pieces += timer(t, w) }
        }
        page = pieces
        pageHeight = pieces.sumOf { it.height }
        scroll = scroll.coerceIn(0, maxScroll())
    }

    private fun tableHeader(t: ClientTable, w: Int): Piece {
        val s = t.snapshot
        return paragraph(Component.translatable("tukuai.table.rules", TableScreen.presetName(s.gameId, s.presetId)).withColor(YELLOW_RGB), w, 0, 6)
    }

    private fun timer(t: ClientTable, w: Int): Piece {
        val seconds = t.snapshot.turnSeconds
        val text = if (seconds > 0) Component.translatable("tukuai.guide.table.timer", seconds) else Component.translatable("tukuai.guide.table.timer.off")
        return bullet(text, w)
    }

    private fun addBlock(pieces: MutableList<Piece>, block: GuideBlock, w: Int, scale: Float, beside: Int?, indent: Int) {
        when (block) {
            is GuideBlock.Text -> pieces += paragraph(translate(block.key, block.args), w, indent, 6)
            is GuideBlock.Point -> pieces += bullet(translate(block.key, block.args), w, indent)
            is GuideBlock.Example -> pieces += if (beside != null && block.name != null) exampleBeside(block, w, scale, beside) else example(block, w, scale)
            is GuideBlock.Entry -> pieces += entryPiece(block, w, indent)
            is GuideBlock.Fold -> {
                val open = isFoldOpen(block)
                pieces += foldHeader(block, w, open)
                if (open) {
                    block.blocks.forEachIndexed { i, child ->
                        addBlock(pieces, child, w, scale, beside, indent = 10)
                    }
                    pieces += Piece(4) { _, _, _, _ -> }
                }
            }
        }
    }

    private fun foldHeader(fold: GuideBlock.Fold, w: Int, open: Boolean): Piece {
        val title = translate(fold.title, fold.args)
        val hint = Component.translatable(if (open) "tukuai.guide.fold.collapse" else "tukuai.guide.fold.expand")
        val hintW = font.width(hint)
        val arrow = if (open) "▾" else "▸"
        val key = "$game:${fold.id}"
        return Piece(
            height = 20,
            onClick = {
                foldStates[key] = !open
                ClientTables.playClick()
                layOut()
            },
        ) { g, x, y, hovered ->
            val bh = 16
            g.fill(x - 1, y - 1, x + w + 1, y + bh + 1, 0xAA000000.toInt())
            val bg = when {
                hovered -> 0xE6382E20.toInt()
                open -> 0xD82A2218.toInt()
                else -> 0xC8201A13.toInt()
            }
            g.fill(x, y, x + w, y + bh, bg)
            g.fill(x, y, x + 2, y + bh, if (open || hovered) TableScreen.GOLD else 0xFF8C7238.toInt())
            g.text(font, arrow, x + 6, y + 4, if (open || hovered) TableScreen.GOLD else 0xFFC9A44A.toInt(), false)
            val titleMax = (w - 18 - hintW - 8).coerceAtLeast(30)
            val fitted = font.plainSubstrByWidth(title.string, titleMax)
            g.text(font, fitted, x + 16, y + 4, if (open) TableScreen.YELLOW else TableScreen.WHITE, false)
            g.text(font, hint, x + w - hintW - 5, y + 4, if (hovered) TableScreen.GOLD else 0xFF8E8578.toInt(), false)
        }
    }

    private fun entryPiece(entry: GuideBlock.Entry, w: Int, indent: Int): Piece {
        val innerW = (w - indent).coerceAtLeast(40)
        val head = Component.translatable(entry.name).withColor(YELLOW_RGB)
        entry.note?.let { n ->
            head.append(Component.literal("  · ").withColor(0x8C7D60))
            head.append(Component.translatable(n).withColor(0xC9B482))
        }
        val headLines = font.split(head, innerW)
        val descLines = font.split(Component.translatable(entry.text), innerW)
        val hasVisual = entry.groups.isNotEmpty()
        val isTileGroup = entry.groups.firstOrNull()?.firstOrNull() is Tile
        val visualH = if (hasVisual) {
            if (isTileGroup) {
                val gaps = (entry.groups.size - 1) * 5
                val count = entry.groups.sumOf { it.size }.coerceAtLeast(1)
                val tileScale = minOf(0.62f, (innerW - gaps).toFloat() / count / CardArt.WIDTH)
                MjArt.height(tileScale) + 4
            } else {
                (CardArt.HEIGHT * 0.72f).toInt() + 4
            }
        } else {
            0
        }
        val totalH = headLines.size * LINE + descLines.size * LINE + visualH + 7
        return Piece(totalH) { g, x, y, _ ->
            if (indent > 0) g.fill(x + 3, y, x + 4, y + totalH, 0x45C9A44A)
            var cy = y + 1
            drawLines(g, headLines, x + indent, cy)
            cy += headLines.size * LINE
            descLines.forEachIndexed { i, line ->
                g.text(font, line, x + indent, cy + i * LINE, 0xFFE6E0D6.toInt(), false)
            }
            cy += descLines.size * LINE
            if (hasVisual) {
                if (isTileGroup) {
                    drawCompactTiles(g, entry.groups, x + indent, cy + 2, innerW)
                } else {
                    drawCompactCards(g, entry.groups, x + indent, cy + 2, innerW)
                }
            }
            g.fill(x + indent, y + totalH - 2, x + w - 2, y + totalH - 1, 0x1EFFFFFF)
        }
    }

    private fun drawCompactCards(g: GuiGraphicsExtractor, groups: List<List<Any>>, left: Int, top: Int, room: Int) {
        val scale = 0.72f
        val cw = (CardArt.WIDTH * scale).toInt()
        val gap = 4
        var x = left
        groups.forEachIndexed { i, group ->
            if (i > 0) x += 8
            group.forEachIndexed { j, card ->
                sprite(card)?.let { CardArt.draw(g, it, x + j * (cw + gap), top, scale) }
            }
            x += group.size * (cw + gap)
        }
    }

    private fun drawCompactTiles(g: GuiGraphicsExtractor, groups: List<List<Any>>, left: Int, top: Int, room: Int) {
        val groupGap = 5
        val gaps = (groups.size - 1) * groupGap
        val count = groups.sumOf { it.size }.coerceAtLeast(1)
        val tileScale = minOf(0.62f, (room - gaps).toFloat() / count / CardArt.WIDTH)
        val tileW = MjArt.width(tileScale)
        var x = left
        groups.forEachIndexed { i, group ->
            if (i > 0) x += groupGap
            for (tile in group) {
                MjArt.draw(g, tile as Tile, x, top, tileScale)
                x += tileW
            }
        }
    }

    private fun translate(key: String, args: List<Int>): Component = Component.translatable(key, *args.toTypedArray())

    private fun paragraph(text: Component, w: Int, indent: Int, gap: Int): Piece {
        val lines = font.split(text, w - indent)
        return Piece(lines.size * LINE + gap) { g, x, y, _ ->
            if (indent > 0) g.fill(x + 3, y, x + 4, y + lines.size * LINE + gap, 0x45C9A44A)
            drawLines(g, lines, x + indent, y)
        }
    }

    private fun bullet(text: Component, w: Int, indent: Int = 0): Piece {
        val lines = font.split(text, w - indent - BULLET_INDENT)
        return Piece(lines.size * LINE + 4) { g, x, y, _ ->
            if (indent > 0) g.fill(x + 3, y, x + 4, y + lines.size * LINE + 4, 0x45C9A44A)
            g.text(font, "•", x + indent + 2, y, TableScreen.GRAY, false)
            drawLines(g, lines, x + indent + BULLET_INDENT, y)
        }
    }

    private fun drawLines(g: GuiGraphicsExtractor, lines: List<FormattedCharSequence>, x: Int, y: Int) {
        lines.forEachIndexed { i, line -> g.text(font, line, x, y + i * LINE, TableScreen.WHITE, false) }
    }

    private fun caption(block: GuideBlock.Example): Component {
        val caption = Component.empty()
        block.name?.let { caption.append(Component.translatable(it).withColor(YELLOW_RGB)) }
        if (block.name != null && block.text != null) caption.append("  ")
        block.text?.let { caption.append(Component.translatable(it)) }
        return caption
    }

    /** Cards on the left, [column] wide, and the text beside them, centred against the cards. */
    private fun exampleBeside(block: GuideBlock.Example, w: Int, scale: Float, column: Int): Piece {
        val lines = font.split(caption(block), w - column)
        val cardHeight = (CardArt.HEIGHT * scale).toInt()
        val textHeight = lines.size * LINE
        return Piece(maxOf(cardHeight, textHeight) + 8) { g, x, y, _ ->
            drawCards(g, block, x + 4, y, column - 4, scale)
            drawLines(g, lines, x + column, y + ((cardHeight - textHeight) / 2).coerceAtLeast(0))
        }
    }

    private fun example(block: GuideBlock.Example, w: Int, scale: Float): Piece {
        val lines = if (block.name == null && block.text == null) emptyList() else font.split(caption(block), w)
        val cardHeight = (CardArt.HEIGHT * scale).toInt()
        val textHeight = lines.size * LINE + if (lines.isEmpty()) 0 else 3
        return Piece(textHeight + cardHeight + 10) { g, x, y, _ ->
            drawLines(g, lines, x, y)
            drawCards(g, block, x + 4, y + textHeight, w - 4, scale)
        }
    }

    private fun gap(block: GuideBlock.Example) = if (block.follows == null) 8 else 20

    /** Mahjong tiles stand side by side, where cards overlap. */
    private fun isTiles(block: GuideBlock.Example) = block.groups.firstOrNull()?.firstOrNull() is Tile

    /** How wide the example's cards are at their usual spacing for [scale]. */
    private fun cardsWidth(block: GuideBlock.Example, scale: Float, step: Int = step(scale)): Int {
        val cardW = (CardArt.WIDTH * scale).toInt()
        if (isTiles(block)) return block.groups.sumOf { it.size } * cardW + (block.groups.size - 1) * gap(block)
        return block.groups.sumOf { cardW + (it.size - 1) * step } + (block.groups.size - 1) * gap(block)
    }

    private fun step(scale: Float) = if (scale >= 1f) 18 else 13

    private fun drawCards(g: GuiGraphicsExtractor, block: GuideBlock.Example, left: Int, top: Int, room: Int, scale: Float) {
        if (isTiles(block)) return drawTiles(g, block, left, top, room, scale)
        val cardW = (CardArt.WIDTH * scale).toInt()
        val cardH = (CardArt.HEIGHT * scale).toInt()
        val overlaps = block.groups.sumOf { it.size - 1 }
        // Squeeze the cards together when the page is narrow, down to where the corner still shows.
        val step = if (cardsWidth(block, scale) <= room || overlaps == 0) {
            step(scale)
        } else {
            ((room - cardsWidth(block, scale, 0)) / overlaps).coerceIn(6, step(scale))
        }
        var x = left
        block.groups.forEachIndexed { i, group ->
            if (i > 0) {
                val gap = gap(block)
                when (block.follows) {
                    true -> g.centeredText(font, Component.literal("→"), x - gap / 2, top + cardH / 2 - 4, TableScreen.GREEN)
                    false -> g.centeredText(font, Component.literal("✗"), x - gap / 2, top + cardH / 2 - 4, TableScreen.RED)
                    null -> {}
                }
            }
            group.forEachIndexed { j, card -> sprite(card)?.let { CardArt.draw(g, it, x + j * step, top, scale) } }
            x += cardW + (group.size - 1) * step + gap(block)
        }
    }

    /** Tiles side by side, smaller when the page is too narrow for them, each group a set. */
    private fun drawTiles(g: GuiGraphicsExtractor, block: GuideBlock.Example, left: Int, top: Int, room: Int, scale: Float) {
        val gaps = (block.groups.size - 1) * gap(block)
        val count = block.groups.sumOf { it.size }.coerceAtLeast(1)
        val tileScale = minOf(scale, (room - gaps).toFloat() / count / CardArt.WIDTH)
        val tileW = MjArt.width(tileScale)
        val tileH = MjArt.height(tileScale)
        var x = left
        block.groups.forEachIndexed { i, group ->
            if (i > 0) {
                val gap = gap(block)
                when (block.follows) {
                    true -> g.centeredText(font, Component.literal("→"), x - gap / 2, top + tileH / 2 - 4, TableScreen.GREEN)
                    false -> g.centeredText(font, Component.literal("✗"), x - gap / 2, top + tileH / 2 - 4, TableScreen.RED)
                    null -> {}
                }
            }
            for (tile in group) {
                MjArt.draw(g, tile as Tile, x, top, tileScale)
                x += tileW
            }
            x += gap(block)
        }
    }

    private fun sprite(card: Any): Int? = when (card) {
        is PlayingCard -> CardArt.face(card)
        is UnoFace -> CardArt.unoFace(card)
        is TutuFace -> CardArt.tutu(card)
        is CaveCard -> CardArt.cave(card)
        else -> null
    }

    // ---- Drawing -------------------------------------------------------------------------------

    override fun extractRenderState(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val left = pageLeft()
        val right = pageRight()
        g.fill(left - 7, top - 1, right + 1, height - MARGIN + 1, 0xCC000000.toInt())
        g.fill(left - 6, top, right, height - MARGIN, 0xE0181410.toInt())
        g.fill(left - 6, top, right, top + 1, 0xFFC9A44A.toInt())
        sections.getOrNull(section)?.let { s ->
            g.text(font, sectionTitle(s), left, top + 6, TableScreen.YELLOW, true)
            // Quiet prev/next section arrows at the right of the header.
            val hr = right - 6
            val nextW = font.width("›") + 8
            val prevW = font.width("‹") + 8
            val hasNext = section < sections.lastIndex
            val hasPrev = section > 0
            val nextHover = hasNext && mouseX in (hr - nextW)..hr && mouseY in (top + 2)..(top + 18)
            val prevHover = hasPrev && mouseX in (hr - nextW - 4 - prevW)..(hr - nextW - 4) && mouseY in (top + 2)..(top + 18)
            g.text(font, "›", hr - nextW + 4, top + 6, if (nextHover) TableScreen.GOLD else if (hasNext) TableScreen.WHITE else 0xFF555555.toInt(), false)
            g.text(font, "‹", hr - nextW - 4 - prevW + 4, top + 6, if (prevHover) TableScreen.GOLD else if (hasPrev) TableScreen.WHITE else 0xFF555555.toInt(), false)
            val folds = currentFolds()
            if (folds.isNotEmpty()) {
                val anyClosed = folds.any { !isFoldOpen(it) }
                val label = Component.translatable(if (anyClosed) "tukuai.guide.expand_all" else "tukuai.guide.collapse_all")
                val toggleRight = hr - nextW - 4 - prevW - 8
                val toggleLeft = toggleRight - font.width(label) - 6
                val toggleHover = mouseX in toggleLeft..toggleRight && mouseY in (top + 2)..(top + 18)
                g.text(font, label, toggleLeft + 3, top + 6, if (toggleHover) TableScreen.GOLD else 0xFFD4BE88.toInt(), false)
            }
            g.fill(left, top + 17, right - 6, top + 18, 0x38C9A44A)
        }
        val top = viewTop()
        val bottom = viewBottom()
        val w = textWidth()
        g.enableScissor(left - 6, top, right, bottom)
        var y = top - scroll
        for (piece in page) {
            if (y + piece.height > top && y < bottom) {
                val hovered = mouseX >= left && mouseX <= left + w && mouseY >= maxOf(top, y) && mouseY < minOf(bottom, y + piece.height)
                piece.draw(g, left, y, hovered)
            }
            y += piece.height
        }
        g.disableScissor()
        val max = maxScroll()
        if (max > 0) {
            val track = bottom - top
            val thumb = maxOf(16, track * track / (track + max))
            val thumbY = top + (track - thumb) * scroll / max
            g.fill(right - 6, top, right - 3, bottom, 0x30FFFFFF)
            g.fill(right - 6, thumbY, right - 3, thumbY + thumb, 0xC8FFD24A.toInt())
        }
        if (myTurn()) {
            // Clickable warm-gold banner under the list of sections to return straight to the table.
            val y0 = listBottom() + 3
            val y1 = height - MARGIN
            val hoverTurn = mouseX in MARGIN until MARGIN + sideWidth() && mouseY in y0 until y1
            g.fill(MARGIN, y0, MARGIN + sideWidth(), y1, if (hoverTurn) 0x80806020.toInt() else 0x505C4618)
            g.fill(MARGIN, y0, MARGIN + sideWidth(), y0 + 1, TableScreen.GOLD)
            val lines = font.split(Component.translatable("tukuai.guide.your_turn"), sideWidth() - 6).take(2)
            lines.forEachIndexed { i, line -> g.text(font, line, MARGIN + 3, y0 + 3 + i * LINE, TableScreen.YELLOW, true) }
        }
        renderSections(g, mouseX, mouseY)
        super.extractRenderState(g, mouseX, mouseY, partialTick)
        activeTabBounds?.let { (tx, ty, tw, th) ->
            g.fill(tx + 1, ty + th - 2, tx + tw - 1, ty + th, TableScreen.GOLD)
        }
    }

    private fun myTurn(): Boolean {
        val t = table() ?: return false
        val you = t.snapshot.you ?: return false
        return t.snapshot.status == TableStatus.PLAYING && t.ui?.isActing(t, you) == true
    }

    override fun tick() {
        val mine = myTurn()
        if (mine && !wasMyTurn) mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4f))
        wasMyTurn = mine
    }

    // ---- Input ---------------------------------------------------------------------------------

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        if (x < MARGIN + sideWidth()) {
            listScroll = (listScroll - (scrollY * ROW).toInt()).coerceIn(0, maxListScroll())
            if (listScroll != maxListScroll()) listScroll = listScroll / ROW * ROW
        } else {
            scrollBy((-scrollY * 24).toInt())
        }
        return true
    }

    private fun scrollBy(amount: Int) {
        scroll = (scroll + amount).coerceIn(0, maxScroll())
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val view = viewBottom() - viewTop()
        when (event.key()) {
            InputConstants.KEY_UP -> scrollBy(-LINE * 2)
            InputConstants.KEY_DOWN -> scrollBy(LINE * 2)
            InputConstants.KEY_PAGEUP -> scrollBy(-(view - 20))
            InputConstants.KEY_PAGEDOWN, InputConstants.KEY_SPACE -> scrollBy(view - 20)
            InputConstants.KEY_HOME -> scroll = 0
            InputConstants.KEY_END -> scroll = maxScroll()
            InputConstants.KEY_LEFT, InputConstants.KEY_RIGHT -> {
                jumpSection(section + if (event.key() == InputConstants.KEY_LEFT) -1 else 1)
            }
            InputConstants.KEY_TAB -> if (games.size > 1) {
                openGame(games[(games.indexOf(game) + 1).mod(games.size)])
                ClientTables.playClick()
                rebuildWidgets()
            }
            else -> return super.keyPressed(event)
        }
        return true
    }

    override fun onClose() {
        mc.openScreen(parent)
    }

    override fun isPauseScreen(): Boolean = false

    companion object {
        private const val MARGIN = 8
        /** Where the sections and the page start, below the game tabs. */
        private const val TOP = 32

        /** How far down a second row of game tabs goes. */
        private const val TAB_ROW = 24
        private const val LINE = 10

        /** Height of one section in the list down the left. */
        private const val ROW = 14
        private const val BULLET_INDENT = 10
        private const val YELLOW_RGB = 0xFFDD55

        /** Opens the book on top of [parent], on the section about the table's rules when there is one. */
        fun open(parent: Screen?, table: ClientTable?, gameId: String) {
            net.minecraft.client.Minecraft.getInstance().openScreen(RulesScreen(parent, table?.pos, gameId))
        }
    }
}
