package io.github.konyaco.tukuai.client

import com.mojang.blaze3d.platform.InputConstants
import io.github.konyaco.tukuai.compat.*
import io.github.konyaco.tukuai.content.CardTableBlock
import io.github.konyaco.tukuai.engine.card.PlayingCard
import io.github.konyaco.tukuai.engine.card.Rank
import io.github.konyaco.tukuai.engine.card.Suit
import io.github.konyaco.tukuai.engine.core.BotLevel
import io.github.konyaco.tukuai.engine.core.GameRegistry
import io.github.konyaco.tukuai.engine.core.seatCount
import io.github.konyaco.tukuai.engine.doudizhu.DouDizhu
import io.github.konyaco.tukuai.network.TableActionPayload
import io.github.konyaco.tukuai.platform.Services
import io.github.konyaco.tukuai.table.Occupant
import io.github.konyaco.tukuai.table.TableOp
import io.github.konyaco.tukuai.table.TableSnapshot
import io.github.konyaco.tukuai.table.TableStatus
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.DyeColor

/**
 * The screen opened by right-clicking a card table. The lobby part (seats, rules, the
 * time limit, the length of a match) is the same for every game; the game itself is
 * drawn by that game's [GamePanel], with the [Scoreboard] in the top left corner.
 *
 * The top right corner holds the rule book, the view, the menu with the looks of the
 * cards and stopping the match, and one button for the moment: auto play during a game,
 * the lobby after one, or taking a seat in a game everyone left. Popups (the menu, the
 * leaderboard, the final standings, and making sure the player means to stop) are drawn
 * over everything else, and while one is open the buttons under it are left out.
 *
 * In immersive mode nothing covers the world, so the table and the cards on it stay in view.
 * There the player turns their head by dragging with the right mouse button, and picks
 * their cards by clicking them on the table; see [TablePointer].
 */
class TableScreen(val pos: BlockPos) : CompatScreen(Component.translatable("tukuai.table.title")), PanelHost {
    private var table: ClientTable? = ClientTables[pos]
    private var panel: GamePanel? = null
    private var panelGame: String? = null

    /** After a game ends, players may look at the lobby instead of the result. */
    private var showLobby = false

    private enum class Popup { MENU, SETTINGS, LEADERBOARD, STANDINGS, END }

    /** A match that was stopped before anyone opened the screen ends on its standings. */
    private var popup: Popup? = table?.snapshot?.takeIf { it.matchOver && it.status == TableStatus.LOBBY }?.let { Popup.STANDINGS }

    /** A setting the lobby picks from a list that drops down under its button. */
    private enum class Choice { GAME, RULES, TIMER, ROUNDS, BOTS, HARM }

    /**
     * One line of a [Choice]'s list: what it says, a note on its right (such as why it cannot
     * be picked), whether it is the one chosen now, and whether it cannot be picked here.
     */
    private class Option(val label: Component, val note: Component?, val chosen: Boolean, val blocked: Boolean = false, val pick: () -> Unit)

    /** The list open under one of the lobby's buttons, if any. */
    private var choice: Choice? = null

    /** True while [init] lays out a popup: the game panel still keeps up, but its buttons are not shown. */
    private var hidePanelButtons = false

    override val panelWidth: Int get() = width
    override val panelHeight: Int get() = height
    override val interactive: Boolean get() = true
    override val inWorld: Boolean get() = ClientConfig.immersive

    /** Set while the right mouse button turns the player's head: where the cursor was when it went down. */
    private var turnFrom: Pair<Double, Double>? = null

    /** How far the mouse has moved while turning, in screen pixels; a right click that barely moves is a click. */
    private var turned = 0.0

    /** Set while the left button sweeps over the player's cards on the table in the immersive view. */
    private var sweeping = false

    /** Last urgent countdown second (1..5) ticked for this turn, to avoid double ticks. */
    private var lastUrgentSecond = -1

    override fun send(op: TableOp, a: Int, b: Int, text: String, data: ByteArray) {
        Services.client.sendToServer(TableActionPayload(pos, op, a, b, text, data))
    }

    fun onTableChanged(updated: ClientTable) {
        update(updated)
        rebuildWidgets()
    }

    private fun update(updated: ClientTable) {
        val before = table?.snapshot
        table = updated
        val now = updated.snapshot
        if (now.status == TableStatus.PLAYING || before?.status != now.status) showLobby = false
        // A new game closes what was about the last one; a match everyone stopped ends on its standings.
        if (now.status == TableStatus.PLAYING && popup != Popup.MENU && popup != Popup.END) popup = null
        if (now.matchOver && before?.matchOver == false && now.status == TableStatus.LOBBY) popup = Popup.STANDINGS
        if (popup == Popup.STANDINGS && !now.matchOver) popup = null
        if (popup == Popup.END && !mayEnd(now)) popup = null
    }

    /** Opens the rule book on this table's game; closing it comes back here. */
    fun openRules() {
        RulesScreen.open(this, table, table?.snapshot?.gameId ?: DouDizhu.id)
    }

    override fun refresh() = rebuildWidgets()

    /** Back to the seats and rules once a game is over, to start the next one. */
    fun openLobby() {
        showLobby = true
        popup = null
        choice = null
        rebuildWidgets()
    }

    private fun openPopup(next: Popup?) {
        popup = next
        choice = null
        rebuildWidgets()
    }

    override fun button(text: Component, x: Int, y: Int, w: Int, active: Boolean, h: Int, onPress: () -> Unit): Button {
        val b = Button.builder(text) { onPress() }.bounds(x, y, w, h).build()
        b.active = active
        return if (hidePanelButtons) b else addRenderableWidget(b)
    }

    private fun inLobby(t: ClientTable?): Boolean =
        t == null || t.snapshot.status == TableStatus.LOBBY || (t.snapshot.status == TableStatus.FINISHED && showLobby) || t.view == null

    override fun init() {
        // Updates that came while another screen (the rule book) was open.
        ClientTables[pos]?.takeIf { it !== table }?.let(::update)
        ClientTables.forgetReminder()
        val t = table
        initCorner(t)
        if (t == null) return
        if (choice != null && !choiceOpen(choice!!, t)) choice = null
        val covered = popup != null
        if (inLobby(t)) {
            if (!covered) initLobby(t)
        } else {
            if (panel == null || panelGame != t.snapshot.gameId) {
                panel = t.ui?.createPanel(this)
                panelGame = t.snapshot.gameId
            }
            // The panel keeps up with the table even under a popup, so it still notices the player's turn.
            // A game everyone left waits; the only way on is to sit down, so its own buttons are left out.
            hidePanelButtons = covered || t.snapshot.paused
            panel?.rebuild(t)
            hidePanelButtons = false
        }
        when (popup) {
            Popup.MENU -> initMenu(t)
            Popup.SETTINGS -> initSettings(t)
            Popup.LEADERBOARD -> initLeaderboard()
            Popup.STANDINGS -> initStandings(t)
            Popup.END -> initEndPrompt(t)
            null -> {}
        }
    }

    // ---- The top right corner ------------------------------------------------------------------

    private fun hasCornerAction(t: ClientTable?): Boolean {
        if (t == null || popup == Popup.END) return false
        val s = t.snapshot
        return s.paused || (s.status == TableStatus.PLAYING && s.you != null && !inLobby(t)) || (s.status == TableStatus.FINISHED && !inLobby(t))
    }

    private fun cornerActionButton(text: Component, onPress: () -> Unit): Button {
        val w = maxOf(64, font.width(text) + 12)
        return button(text, width - 4 - w, 26, w) { onPress() }
    }

    private fun initCorner(t: ClientTable?) {
        val help = Component.literal("?")
        button(if (ClientConfig.guideSeen) help else help.withColor(YELLOW and 0xFFFFFF), width - 68, 4, 20) { openRules() }
            .setTooltip(Tooltip.create(Component.translatable("tukuai.guide.open")))
        val modeLabel = Component.translatable(if (ClientConfig.immersive) "tukuai.table.mode.immersive" else "tukuai.table.mode.full")
        val modeTip = Component.empty().append(modeLabel.copy().withColor(GOLD and 0xFFFFFF))
            .append("\n").append(Component.translatable("tukuai.table.mode.tip"))
        button(Component.empty(), width - 46, 4, 20) {
            ClientConfig.immersive = !ClientConfig.immersive
            ClientConfig.save()
            rebuildWidgets()
        }.setTooltip(Tooltip.create(modeTip))
        button(Component.literal("☰"), width - 24, 4, 20) {
            openPopup(if (popup == Popup.MENU) null else Popup.MENU)
        }.setTooltip(Tooltip.create(Component.translatable("tukuai.table.menu")))
        if (t == null || popup == Popup.END) return
        val s = t.snapshot
        if (s.paused && s.you == null) {
            // Everyone in the game left: a watcher may sit down to play on or end it.
            cornerActionButton(Component.translatable("tukuai.table.take_seat")) { send(TableOp.SIT, -1) }
                .setTooltip(Tooltip.create(Component.translatable("tukuai.table.take_seat.tip")))
        } else if (s.paused) {
            cornerActionButton(Component.translatable("tukuai.table.sit_back")) { send(TableOp.SIT, s.you ?: 0) }
        } else if (s.status == TableStatus.PLAYING && s.you != null && !inLobby(t)) {
            val auto = s.seats.getOrNull(s.you)?.auto == true
            cornerActionButton(Component.translatable(if (auto) "tukuai.table.auto.off" else "tukuai.table.auto.on")) {
                send(TableOp.AUTO, if (auto) 0 else 1)
            }
        } else if (s.status == TableStatus.FINISHED && !inLobby(t)) {
            cornerActionButton(Component.translatable("tukuai.table.lobby")) { openLobby() }
        }
    }

    // ---- After a game --------------------------------------------------------------------------

    /**
     * Under a finished game: play again, or fill the seats first when someone left; the
     * replay; and, mid-match, ending the match here rather than only from the menu.
     */
    override fun finishButtons(table: ClientTable, centerX: Int, y: Int) {
        val s = table.snapshot
        val ending = mayEnd(s)
        val replay = Component.translatable("tukuai.table.replay")
        val end = Component.translatable("tukuai.table.end.short")
        val replayW = if (ending) font.width(replay) + 16 else 98
        val endW = if (ending) font.width(end) + 16 else 0
        val firstW = if (ending) 90 else 98
        var x = centerX - (firstW + 4 + replayW + (if (ending) 4 + endW else 0)) / 2
        when {
            s.matchOver -> button(Component.translatable("tukuai.table.standings").withColor(YELLOW and 0xFFFFFF), x, y, firstW) {
                openPopup(Popup.STANDINGS)
            }
            // Someone stood up or walked off: the seats come first, in the lobby.
            s.seats.any { it.occupant == null } -> button(Component.translatable("tukuai.table.fill_seats").withColor(YELLOW and 0xFFFFFF), x, y, firstW) {
                openLobby()
            }.setTooltip(Tooltip.create(Component.translatable("tukuai.table.fill_seats.tip")))
            else -> readyButton(s, x, y, firstW, again = true)
        }
        x += firstW + 4
        button(replay, x, y, replayW) { send(TableOp.REPLAY) }
        if (ending) {
            button(end, x + replayW + 4, y, endW) { openPopup(Popup.END) }
                .setTooltip(Tooltip.create(Component.translatable("tukuai.table.end.tip")))
        }
    }

    /**
     * Start, play again or start a new match. With other players at the table it says how
     * many are ready, and pressing it again takes it back; the game starts when all are.
     */
    private fun readyButton(s: TableSnapshot, x: Int, y: Int, w: Int, again: Boolean) {
        val me = s.you
        val full = s.seats.all { it.occupant != null }
        val voters = s.voters
        val readyCount = voters.count { s.seats[it].ready }
        val mine = me != null && s.seats.getOrNull(me)?.ready == true
        val base = Component.translatable(
            when {
                s.matchOver -> "tukuai.table.new_match"
                again -> "tukuai.table.again"
                else -> "tukuai.table.start"
            },
        )
        val shared = voters.size > 1 && me in voters
        val text = when {
            !shared -> base
            mine -> Component.translatable("tukuai.table.unready", readyCount, voters.size)
            else -> Component.translatable("tukuai.table.ready_count", base, readyCount, voters.size)
        }
        val b = button(text, x, y, w, me != null && full && s.status != TableStatus.PLAYING) {
            send(if (mine) TableOp.UNREADY else TableOp.START)
        }
        // What keeps the game from starting, when it is not up to the others.
        val missing = when {
            s.status == TableStatus.PLAYING -> null
            me == null -> Component.translatable("tukuai.table.start.need_seat")
            !full -> Component.translatable("tukuai.table.start.need_full")
            else -> null
        }
        if (shared) {
            val waiting = voters.filter { !s.seats[it].ready }.joinToString(", ") { seatName(s.seats[it].occupant, it).string }
            val tip = Component.translatable("tukuai.table.ready.tip")
            if (waiting.isNotEmpty()) tip.append("\n").append(Component.translatable("tukuai.table.ready.waiting", waiting))
            if (missing != null) tip.append("\n").append(missing)
            b.setTooltip(Tooltip.create(tip))
        } else if (missing != null) {
            b.setTooltip(Tooltip.create(missing))
        }
    }

    // ---- Lobby ---------------------------------------------------------------------------------

    private val lobbyWidth = 276

    /** Centred, but pushed left on narrow screens so the panel stays clear of the top-right buttons. */
    private fun lobbyLeft() = maxOf(8, minOf((width - lobbyWidth) / 2, width - CORNER - 2 - 8 - lobbyWidth))

    /**
     * Centred, keeping a fixed height per table size (1 row of status chips for up to 4 seats,
     * 2 rows for 5–8) so nothing jumps while picking games and rules.
     */
    private fun lobbyTop(t: ClientTable): Int {
        val centred = (height - (8 + lobbyBottomRow(t, 0) + 26 + hintHeight(t))) / 2 + 8
        val underButtons = lobbyLeft() + lobbyWidth + 8 > width - CORNER - 2
        return if (underButtons) maxOf(centred, 56) else centred
    }

    /** Height reserved for the compact seat-status chips (1 row on 3x3 tables, 2 rows on 5x5 big tables). */
    private fun chipsHeight(t: ClientTable): Int = if (t.maxSeats > 4) CHIP_H * 2 + CHIP_GAP else CHIP_H

    /** The single bottom row of action buttons (Fill Computers + Start/Ready). */
    private fun lobbyBottomRow(t: ClientTable, top: Int) = top + CHIPS_Y + chipsHeight(t) + 22

    /** Until the player has opened the rule book, a line at the bottom of the lobby points to it. */
    private fun hintHeight(t: ClientTable) = if (!ClientConfig.guideSeen && t.snapshot.status != TableStatus.PLAYING) 12 else 0

    /** One clickable inline text link or recessed slot in the lobby. */
    private class LobbySlot(val x: Int, val y: Int, val w: Int, val h: Int, val active: Boolean, val onClick: () -> Unit)

    /** Where the trigger of a [Choice] sits: x, y, width and height. */
    private fun choiceRect(c: Choice, t: ClientTable): IntArray {
        val left = lobbyLeft()
        val top = lobbyTop(t)
        return when (c) {
            Choice.GAME -> intArrayOf(left, top + 16, 136, SLOT_H)
            Choice.RULES -> intArrayOf(left + 140, top + 16, 136, SLOT_H)
            Choice.BOTS -> {
                val label = Component.empty().append(botLevelText(ClientConfig.botLevel)).append(" ▾")
                val clearW = if (t.snapshot.status != TableStatus.PLAYING && t.snapshot.seats.any { it.occupant is Occupant.Computer }) {
                    font.width(Component.translatable("tukuai.table.clear_bots")) + 10
                } else {
                    0
                }
                val w = font.width(label) + 4
                intArrayOf(left + lobbyWidth - clearW - w, top + STATUS_Y - 2, w, 12)
            }
            Choice.TIMER -> intArrayOf(settingsLeft() + 10, settingsTop(t) + 24, settingsWidth - 20, 20)
            Choice.ROUNDS -> intArrayOf(settingsLeft() + 10, settingsTop(t) + 48, settingsWidth - 20, 20)
            Choice.HARM -> intArrayOf(settingsLeft() + 10, settingsTop(t) + 96, settingsWidth - 20, 20)
        }
    }

    /** Public helper for GameTests: center of an interactive slot/link in the lobby. */
    fun selectorCenter(which: String): Pair<Int, Int>? {
        val t = table?.takeIf { inLobby(it) && popup == null } ?: return null
        val s = t.snapshot
        val left = lobbyLeft()
        val top = lobbyTop(t)
        when (which) {
            "game" -> choiceRect(Choice.GAME, t).let { return it[0] + it[2] / 2 to it[1] + it[3] / 2 }
            "rules" -> choiceRect(Choice.RULES, t).let { return it[0] + it[2] / 2 to it[1] + it[3] / 2 }
            "bots" -> choiceRect(Choice.BOTS, t).let { return it[0] + it[2] / 2 to it[1] + it[3] / 2 }
        }
        var rx = left + lobbyWidth
        val boardW = font.width(Component.translatable("tukuai.table.leaderboard")) + 4
        rx -= boardW
        if (which == "leaderboard") return rx + boardW / 2 to top + 4
        rx -= 6
        val settingsW = font.width(Component.translatable("tukuai.table.settings")) + 4
        rx -= settingsW
        if (which == "settings") return rx + settingsW / 2 to top + 4
        if (s.you != null && s.status != TableStatus.PLAYING) {
            rx -= 6
            val standW = font.width(Component.translatable("tukuai.table.stand")) + 4
            rx -= standW
            if (which == "stand") return rx + standW / 2 to top + 4
        }
        if (mayEnd(s)) {
            rx -= 6
            val endW = font.width(Component.translatable("tukuai.table.end.short")) + 4
            rx -= endW
            if (which == "end") return rx + endW / 2 to top + 4
        }
        return null
    }

    /** Public helper for GameTests: bounds (x, y, width, height) of the Game and Rules selectors. */
    fun selectorBounds(which: String): List<Int>? {
        val t = table?.takeIf { inLobby(it) } ?: return null
        val c = when (which) {
            "game" -> Choice.GAME
            "rules" -> Choice.RULES
            else -> return null
        }
        val r = choiceRect(c, t)
        return listOf(r[0], r[1], r[2], r[3])
    }

    /** The button that opens the list of a [Choice] inside the Settings popup. */
    private fun choiceButton(c: Choice, t: ClientTable, text: Component, active: Boolean): Button {
        val (x, y, w, h) = choiceRect(c, t)
        return button(Component.empty().append(text).append(Component.literal(" ▾").withColor(GRAY and 0xFFFFFF)), x, y, w, active, h) {
            choice = if (choice == c) null else c
        }
    }

    private fun initLobby(t: ClientTable) {
        val s = t.snapshot
        val left = lobbyLeft()
        val top = lobbyTop(t)
        val canEdit = s.status != TableStatus.PLAYING
        // A list that can no longer be used closes, as when a game started meanwhile.
        if (choice != null && !choiceOpen(choice!!, t)) choice = null

        val bottom = lobbyBottomRow(t, top)
        button(Component.translatable("tukuai.table.fill_bots"), left, bottom, 108, canEdit && s.seats.any { it.occupant == null }) {
            send(TableOp.ADD_BOT, -1, ClientConfig.botLevel.ordinal)
        }
        if (s.status == TableStatus.PLAYING) {
            button(Component.translatable("tukuai.table.sit_back"), left + 112, bottom, lobbyWidth - 112, s.you != null) {
                send(TableOp.SIT, s.you ?: 0)
            }
        } else {
            readyButton(s, left + 112, bottom, lobbyWidth - 112, again = s.rounds > 0)
        }
    }

    /** Interactive non-button regions in the lobby: header links, game/rules slots, settings summary, bot controls, and per-bot remove crosses. */
    private fun lobbySlots(t: ClientTable): List<LobbySlot> {
        val s = t.snapshot
        val left = lobbyLeft()
        val top = lobbyTop(t)
        val canEdit = s.status != TableStatus.PLAYING
        val out = ArrayList<LobbySlot>()

        // Header links (right-aligned): Leaderboard, Settings, optional Leave Seat, optional End Match.
        var rx = left + lobbyWidth
        val boardText = Component.translatable("tukuai.table.leaderboard")
        val boardW = font.width(boardText) + 4
        rx -= boardW
        out += LobbySlot(rx, top - 2, boardW, 12, true) { openPopup(Popup.LEADERBOARD) }

        rx -= 6
        val settingsText = Component.translatable("tukuai.table.settings")
        val settingsW = font.width(settingsText) + 4
        rx -= settingsW
        out += LobbySlot(rx, top - 2, settingsW, 12, true) { openPopup(Popup.SETTINGS) }

        if (s.you != null && canEdit) {
            rx -= 6
            val standText = Component.translatable("tukuai.table.stand")
            val standW = font.width(standText) + 4
            rx -= standW
            out += LobbySlot(rx, top - 2, standW, 12, true) { send(TableOp.STAND) }
        }

        if (mayEnd(s)) {
            rx -= 6
            val endText = Component.translatable("tukuai.table.end.short")
            val endW = font.width(endText) + 4
            rx -= endW
            out += LobbySlot(rx, top - 2, endW, 12, true) { openPopup(Popup.END) }
        }

        // Game & Rules recessed dropdown slots.
        for (c in listOf(Choice.GAME, Choice.RULES)) {
            val r = choiceRect(c, t)
            out += LobbySlot(r[0], r[1], r[2], r[3], choiceOpen(c, t)) { choice = if (choice == c) null else c }
        }

        // Settings summary line opens More Settings.
        out += LobbySlot(left, top + 36, lobbyWidth, 12, true) { openPopup(Popup.SETTINGS) }

        // Bot difficulty selector & Clear Bots link.
        val botRect = choiceRect(Choice.BOTS, t)
        out += LobbySlot(botRect[0], botRect[1], botRect[2], botRect[3], true) {
            choice = if (choice == Choice.BOTS) null else Choice.BOTS
        }
        if (canEdit && s.seats.any { it.occupant is Occupant.Computer }) {
            val clearText = Component.translatable("tukuai.table.clear_bots")
            val clearW = font.width(clearText) + 4
            out += LobbySlot(left + lobbyWidth - clearW, top + STATUS_Y - 2, clearW, 12, true) {
                send(TableOp.REMOVE_BOT, -1)
            }
        }

        // Quiet "×" on each computer status chip to remove just that computer.
        if (canEdit) {
            val chips = seatChipRects(s.seats.size, left, top + CHIPS_Y)
            s.seats.forEachIndexed { seat, info ->
                if (info.occupant is Occupant.Computer) {
                    val (cx, cy, cw, ch) = chips[seat]
                    out += LobbySlot(cx + cw - 14, cy, 14, ch, true) { send(TableOp.REMOVE_BOT, seat) }
                }
            }
        }
        return out
    }

    /** Grid rectangles for each seat's status chip: 1 row for 2–4 seats, 2 balanced rows for 5–8. */
    private fun seatChipRects(count: Int, left: Int, top: Int): List<IntArray> {
        val cols = if (count <= 4) count.coerceAtLeast(1) else (count + 1) / 2
        val gap = CHIP_GAP
        val w = (lobbyWidth - gap * (cols - 1)) / cols
        return List(count) { i ->
            val row = i / cols
            val col = i % cols
            intArrayOf(left + col * (w + gap), top + row * (CHIP_H + gap), w, CHIP_H)
        }
    }

    private fun clickLobby(t: ClientTable, mx: Double, my: Double): Boolean {
        val x = mx.toInt()
        val y = my.toInt()
        val hit = lobbySlots(t).firstOrNull { it.active && inBox(x, y, it.x, it.y, it.w, it.h) } ?: return false
        ClientTables.playClick()
        hit.onClick()
        return true
    }

    // ---- Lists that drop down from the lobby's buttons ---------------------------------------

    /** Whether the list of [c] may be opened now: the table is between games, and only the host changes the harm. */
    private fun choiceOpen(c: Choice, t: ClientTable): Boolean {
        val s = t.snapshot
        if (!inLobby(t)) return false
        if (c == Choice.BOTS) return true
        if (s.status == TableStatus.PLAYING) return false
        return when (c) {
            Choice.GAME -> games().size > 1
            Choice.HARM -> GameRegistry[s.gameId]?.mayHarm == true && (s.host == null || s.host == s.you)
            else -> true
        }
    }

    /** The games this client can draw, in the order the mod lists them. */
    private fun games() = GameRegistry.all.map { it.id }.filter { GameUis[it] != null }

    /** What the list of [c] holds, with the one chosen now marked. */
    private fun options(c: Choice, t: ClientTable): List<Option> {
        val s = t.snapshot
        return when (c) {
            Choice.GAME -> games().map { id ->
                val seats = GameRegistry[id]?.let { g -> g.presets.map { g.seatCount(it.id) }.filter { it <= t.maxSeats } }.orEmpty()
                val note = when {
                    seats.isEmpty() -> null
                    seats.min() == seats.max() -> Component.translatable("tukuai.table.players", seats.min())
                    else -> Component.translatable("tukuai.table.players_range", seats.min(), seats.max())
                }
                Option(gameName(id), note, id == s.gameId) { send(TableOp.GAME, text = id) }
            }
            Choice.RULES -> {
                val game = GameRegistry[s.gameId] ?: return emptyList()
                game.presets.map { p ->
                    // Rules for more players than this table seats need the big table, and say so.
                    val tooMany = game.seatCount(p.id) > t.maxSeats
                    val why = if (tooMany) Component.translatable("tukuai.table.needs_big", Component.translatable("block.tukuai.big_card_table")) else null
                    Option(presetName(s.gameId, p.id), why, p.id == s.presetId, tooMany) { send(TableOp.PRESET, text = p.id) }
                }
            }
            Choice.TIMER -> TIMER_CHOICES.map { Option(timerText(it), null, it == s.turnSeconds) { send(TableOp.TIMER, it) } }
            Choice.ROUNDS -> ROUND_CHOICES.map { Option(matchText(it), null, it == s.matchRounds) { send(TableOp.ROUNDS, it) } }
            Choice.HARM -> HARM_NAMES.indices.map { Option(harmText(it), null, it == s.harm) { send(TableOp.HURT, it) } }
            Choice.BOTS -> BotLevel.entries.map { level ->
                Option(botLevelText(level), null, level == ClientConfig.botLevel) {
                    ClientConfig.botLevel = level
                    ClientConfig.save()
                    rebuildWidgets()
                }
            }
        }
    }

    /** Where the open list is drawn: x, y, width, and its options. It drops down from its button, or up where there is no room below. */
    private fun choiceBox(c: Choice, t: ClientTable): Pair<IntArray, List<Option>> {
        val opts = options(c, t)
        val (bx, by, bw, bh) = choiceRect(c, t)
        val w = maxOf(bw, opts.maxOfOrNull { 16 + font.width(it.label) + (it.note?.let { n -> 8 + font.width(n) } ?: 0) } ?: 0)
        val h = opts.size * CHOICE_ROW + 4
        val x = minOf(bx, width - 4 - w).coerceAtLeast(4)
        val y = when {
            by + bh + 1 + h <= height - 4 -> by + bh + 1
            by - 1 - h >= 4 -> by - 1 - h
            else -> (height - 4 - h).coerceAtLeast(4)
        }
        return intArrayOf(x, y, w, h) to opts
    }

    private fun renderChoice(g: GuiGraphicsExtractor, t: ClientTable, mouseX: Int, mouseY: Int) {
        val c = choice ?: return
        val (box, opts) = choiceBox(c, t)
        val (x, y, w, h) = box
        g.drawOnTop {
            // Solid, unlike the lobby's panel, so the buttons under it do not show through.
            g.fill(x, y, x + w, y + h, PANEL or 0xFF000000.toInt())
            panelBox(g, x, y, x + w, y + h)
            opts.forEachIndexed { i, o ->
                val rowY = y + 2 + i * CHOICE_ROW
                val hovered = inBox(mouseX, mouseY, x, rowY, w, CHOICE_ROW)
                if (o.chosen) g.fill(x + 1, rowY, x + w - 1, rowY + CHOICE_ROW, CHOSEN_ROW)
                if (hovered && !o.blocked) g.fill(x + 1, rowY, x + w - 1, rowY + CHOICE_ROW, HOVER_ROW)
                val color = when {
                    o.blocked -> DIM_TEXT
                    o.chosen -> GOLD
                    else -> WHITE
                }
                if (o.chosen) g.text(font, "✔", x + 4, rowY + 3, GOLD, false)
                g.text(font, o.label, x + 14, rowY + 3, color, false)
                o.note?.let { rightText(g, it, x + w - 6, rowY + 3, GRAY) }
            }
        }
    }

    /** A click on an option picks it; anywhere else closes the list without doing what is under it. */
    private fun clickChoice(t: ClientTable?, mx: Double, my: Double): Boolean {
        val c = choice ?: return false
        choice = null
        if (t == null) return true
        val (box, opts) = choiceBox(c, t)
        val (x, y, w, _) = box
        val i = Math.floorDiv(my.toInt() - y - 2, CHOICE_ROW)
        if (mx.toInt() in x until x + w && i in opts.indices) {
            val o = opts[i]
            if (o.blocked) {
                choice = c
            } else if (!o.chosen) {
                ClientTables.playClick()
                o.pick()
            }
        }
        return true
    }

    /** Whether others may see every hand. Only the host changes it; the server checks too. */
    private fun spectateButton(s: TableSnapshot, x: Int, y: Int, w: Int, canEdit: Boolean) {
        val mayChange = s.host == null || s.host == s.you
        val text = Component.translatable(if (s.spectators) "tukuai.table.spectate.on" else "tukuai.table.spectate.off")
        val tip = Component.translatable("tukuai.table.spectate.tip")
        if (!mayChange) tip.append("\n").append(Component.translatable("tukuai.table.spectate.host_only", seatName(s.seats.getOrNull(s.host)?.occupant)))
        button(text, x, y, w, canEdit && mayChange) { send(TableOp.SPECTATE, if (s.spectators) 0 else 1) }
            .setTooltip(Tooltip.create(tip))
    }

    private fun renderLobby(g: GuiGraphicsExtractor, t: ClientTable, mouseX: Int, mouseY: Int) {
        val s = t.snapshot
        val left = lobbyLeft()
        val top = lobbyTop(t)
        val canEdit = s.status != TableStatus.PLAYING
        val noChoice = choice == null && popup == null
        val panelBottom = lobbyBottomRow(t, top) + 26 + hintHeight(t)
        panelBox(g, left - 8, top - 8, left + lobbyWidth + 8, panelBottom)
        if (hintHeight(t) > 0) {
            g.text(font, Component.translatable("tukuai.guide.first_time"), left, panelBottom - 14, YELLOW, false)
        }

        // Header: title + round line on left; quiet inline links on right.
        val title = Component.translatable("tukuai.table.title")
        g.text(font, title, left, top, WHITE, true)
        if (s.rounds > 0) {
            g.text(font, Scoreboard.roundLine(t), left + font.width(title) + 8, top, if (s.matchOver) YELLOW else GRAY, false)
        }
        var rx = left + lobbyWidth
        fun drawLink(label: Component, color: Int = GRAY, hoverColor: Int = GOLD) {
            val w = font.width(label) + 4
            rx -= w
            val hovered = noChoice && inBox(mouseX, mouseY, rx, top - 2, w, 12)
            g.text(font, label, rx + 2, top, if (hovered) hoverColor else color, false)
            if (hovered) g.fill(rx + 2, top + 9, rx + w - 2, top + 10, hoverColor)
            rx -= 6
        }
        drawLink(Component.translatable("tukuai.table.leaderboard"))
        drawLink(Component.translatable("tukuai.table.settings"))
        if (s.you != null && canEdit) drawLink(Component.translatable("tukuai.table.stand"))
        if (mayEnd(s)) drawLink(Component.translatable("tukuai.table.end.short"))

        // Game & Rules recessed MC slots.
        drawSelectorSlot(g, t, Choice.GAME, Component.translatable("tukuai.table.game", gameName(s.gameId)), YELLOW, mouseX, mouseY)
        drawSelectorSlot(g, t, Choice.RULES, Component.translatable("tukuai.table.rules", presetName(s.gameId, s.presetId)), WHITE, mouseX, mouseY)

        // Compact one-line summary of secondary settings (clickable to open Settings).
        val game = GameRegistry[s.gameId]
        val summary = buildString {
            append(timerText(s.turnSeconds).string)
            append(" · ")
            append(matchText(s.matchRounds).string)
            append(" · ")
            append(Component.translatable(if (s.spectators) "tukuai.table.spectate.on" else "tukuai.table.spectate.off").string)
            if (game?.mayHarm == true) {
                append(" · ")
                append(harmText(s.harm).string)
            }
        }
        val sumHovered = noChoice && inBox(mouseX, mouseY, left, top + 36, lobbyWidth, 12)
        g.text(font, font.plainSubstrByWidth(summary, lobbyWidth), left, top + 38, if (sumHovered) GOLD else GRAY, false)

        g.fill(left, top + 51, left + lobbyWidth, top + 52, DIVIDER)

        // Table status section: occupancy count + bot difficulty / clear link.
        val filled = s.seats.count { it.occupant != null }
        val total = s.seats.size
        val full = filled == total
        val statusTitle = Component.translatable("tukuai.table.status.title")
        g.text(font, statusTitle, left, top + STATUS_Y, GRAY, false)
        val countText = Component.translatable("tukuai.table.display.seats", filled, total)
        g.text(font, countText, left + font.width(statusTitle) + 6, top + STATUS_Y, if (full) GREEN else YELLOW, false)

        val botRect = choiceRect(Choice.BOTS, t)
        val botLabel = Component.empty().append(botLevelText(ClientConfig.botLevel)).append(" ▾")
        val botHovered = noChoice && inBox(mouseX, mouseY, botRect[0], botRect[1], botRect[2], botRect[3])
        g.text(font, botLabel, botRect[0] + 2, top + STATUS_Y, if (botHovered || choice == Choice.BOTS) GOLD else GRAY, false)
        if (canEdit && s.seats.any { it.occupant is Occupant.Computer }) {
            val clearText = Component.translatable("tukuai.table.clear_bots")
            val clearW = font.width(clearText) + 4
            val clearX = left + lobbyWidth - clearW
            val clearHovered = noChoice && inBox(mouseX, mouseY, clearX, top + STATUS_Y - 2, clearW, 12)
            g.text(font, clearText, clearX + 2, top + STATUS_Y, if (clearHovered) RED else GRAY, false)
        }

        // Seat status chips (recessed MC HUD slots, zero bulky buttons inside).
        val voters = s.voters
        val chips = seatChipRects(total, left, top + CHIPS_Y)
        s.seats.forEachIndexed { seat, info ->
            val (cx, cy, cw, ch) = chips[seat]
            val occupant = info.occupant
            val mine = seat == s.you
            val slotFill = when {
                mine -> 0x38C9A44A
                occupant != null -> 0x7A000000
                else -> 0x45000000
            }
            val slotBorder = when {
                mine -> GOLD
                occupant != null -> 0xFF423A30.toInt()
                else -> 0xFF2B2620.toInt()
            }
            recessedSlot(g, cx, cy, cw, ch, slotFill, slotBorder)
            val textY = cy + (ch - 8) / 2
            if (occupant == null) {
                g.centeredText(font, Component.translatable("tukuai.table.empty"), cx + cw / 2, textY, 0xFF7A7268.toInt())
                return@forEachIndexed
            }

            var right = cx + cw - 4
            if (occupant is Occupant.Computer && canEdit) {
                val xHovered = noChoice && inBox(mouseX, mouseY, cx + cw - 14, cy, 14, ch)
                g.text(font, "×", cx + cw - 9, textY, if (xHovered) RED else GRAY, false)
                right = cx + cw - 13
            } else {
                val pointsText = if (s.rounds > 0) Scoreboard.signed(s.tally.getOrNull(seat) ?: 0) else ""
                if (pointsText.isNotEmpty()) {
                    right -= font.width(pointsText)
                    g.text(font, pointsText, right, textY, Scoreboard.pointsColor(s.tally.getOrNull(seat) ?: 0), false)
                    right -= 3
                }
                val ready = info.ready && seat in voters && voters.size > 1
                if (ready) {
                    right -= font.width("✔")
                    g.text(font, "✔", right, textY, GREEN, false)
                    right -= 2
                } else if (s.host == seat) {
                    val hostTag = Component.translatable("tukuai.table.host")
                    if (right - (cx + 4) > font.width(hostTag) + 40) {
                        right -= font.width(hostTag)
                        g.text(font, hostTag, right, textY, GOLD, false)
                        right -= 3
                    }
                }
            }
            val name = when {
                occupant is Occupant.Human && !info.present -> Component.translatable("tukuai.table.name_away", occupant.name)
                else -> seatName(occupant)
            }
            val nameColor = when {
                mine -> YELLOW
                occupant is Occupant.Computer -> 0xFFD0C8BE.toInt()
                !info.present -> GRAY
                else -> WHITE
            }
            val avail = (right - (cx + 4)).coerceAtLeast(0)
            g.text(font, font.plainSubstrByWidth(name.string, avail), cx + 4, textY, nameColor, false)
        }

        // Calm one-line contextual guidance directly under the actual chip rows.
        val actualChipsH = if (total > 4) CHIP_H * 2 + CHIP_GAP else CHIP_H
        val guideY = top + CHIPS_Y + actualChipsH + 6
        val (guide, guideColor) = when {
            s.you == null -> Component.translatable("tukuai.table.status.not_seated") to YELLOW
            !full -> Component.translatable("tukuai.table.status.need", total - filled) to GRAY
            else -> Component.translatable("tukuai.table.status.ready") to GREEN
        }
        g.text(font, font.plainSubstrByWidth(guide.string, lobbyWidth), left, guideY, guideColor, false)
    }

    /** A warm MC recessed selector bar for Game / Rules. */
    private fun drawSelectorSlot(g: GuiGraphicsExtractor, t: ClientTable, c: Choice, label: Component, textColor: Int, mouseX: Int, mouseY: Int) {
        val (x, y, w, h) = choiceRect(c, t)
        val open = choice == c
        val enabled = choiceOpen(c, t)
        val hovered = enabled && choice == null && popup == null && inBox(mouseX, mouseY, x, y, w, h)
        val fill = if (open || hovered) 0xA8241E18.toInt() else 0x8A000000.toInt()
        val border = when {
            open || hovered -> GOLD
            enabled -> 0xFF4A4035.toInt()
            else -> 0xFF2A2520.toInt()
        }
        recessedSlot(g, x, y, w, h, fill, border)
        val textY = y + (h - 8) / 2
        val arrowW = font.width("▾") + 4
        val shown = font.plainSubstrByWidth(label.string, (w - 8 - arrowW).coerceAtLeast(0))
        g.text(font, shown, x + 5, textY, if (enabled) textColor else DIM_TEXT, false)
        g.text(font, "▾", x + w - arrowW, textY, if (open || hovered) GOLD else GRAY, false)
    }

    /** Classic warm MC recessed slot with dark top-left inset shadow and soft border. */
    private fun recessedSlot(g: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, fill: Int, border: Int) {
        g.fill(x, y, x + w, y + h, fill)
        g.fill(x, y, x + w, y + 1, border)
        g.fill(x, y + h - 1, x + w, y + h, border)
        g.fill(x, y, x + 1, y + h, border)
        g.fill(x + w - 1, y, x + w, y + h, border)
    }

    // Secondary table settings popup (timer, match length, spectators, creeper harm).
    private val settingsWidth = 232
    private fun settingsLeft() = (width - settingsWidth) / 2
    private fun settingsHeight(t: ClientTable): Int = if (GameRegistry[t.snapshot.gameId]?.mayHarm == true) 152 else 128
    private fun settingsTop(t: ClientTable) = maxOf(50, (height - settingsHeight(t)) / 2)

    private fun initSettings(t: ClientTable) {
        val s = t.snapshot
        val left = settingsLeft()
        val top = settingsTop(t)
        val canEdit = s.status != TableStatus.PLAYING
        val mayChange = s.host == null || s.host == s.you
        val game = GameRegistry[s.gameId]
        choiceButton(Choice.TIMER, t, timerText(s.turnSeconds), canEdit)
        choiceButton(Choice.ROUNDS, t, matchText(s.matchRounds), canEdit)
            .setTooltip(Tooltip.create(Component.translatable("tukuai.table.match.tip")))
        spectateButton(s, left + 10, top + 72, settingsWidth - 20, canEdit)
        if (game?.mayHarm == true) {
            val tip = Component.translatable("tukuai.table.hurt.tip")
            if (!mayChange) tip.append("\n").append(Component.translatable("tukuai.table.spectate.host_only", seatName(s.seats.getOrNull(s.host)?.occupant)))
            choiceButton(Choice.HARM, t, harmText(s.harm), canEdit && mayChange).setTooltip(Tooltip.create(tip))
        }
        button(Component.translatable("tukuai.table.close"), left + settingsWidth / 2 - 40, top + settingsHeight(t) - 26, 80) {
            openPopup(null)
        }
    }

    private fun renderSettings(g: GuiGraphicsExtractor, t: ClientTable) {
        val left = settingsLeft()
        val top = settingsTop(t)
        panelBox(g, left, top, left + settingsWidth, top + settingsHeight(t))
        g.centeredText(font, Component.translatable("tukuai.table.settings.title"), width / 2, top + 8, GOLD)
    }

    // ---- Popups --------------------------------------------------------------------------------

    /** Whether this player may stop the match now: they are in it, and a game is on or at least one was played. */
    private fun mayEnd(s: TableSnapshot): Boolean = s.you != null && !s.matchOver && (s.status == TableStatus.PLAYING || s.rounds > 0)

    // The menu: under its button in the top right corner.
    private fun menuRight() = width - 4
    private fun menuLeft() = menuRight() - MENU_WIDTH
    private val menuTop get() = if (hasCornerAction(table)) 48 else 26
    private fun backX(i: Int) = menuLeft() + 8 + i * 22
    private val backY get() = menuTop + 18
    private fun faceX(i: Int) = menuLeft() + 8 + i * 30
    private val faceY get() = menuTop + 56
    private val menuButtonY get() = menuTop + 104
    private fun menuHasStand(t: ClientTable?): Boolean = t?.snapshot?.you != null
    private fun menuBottom(t: ClientTable?): Int = menuButtonY + if (menuHasStand(t)) 48 else 26

    private fun initMenu(t: ClientTable) {
        var y = menuButtonY
        if (menuHasStand(t)) {
            button(Component.translatable("tukuai.table.stand"), menuLeft() + 8, y, MENU_WIDTH - 16) {
                send(TableOp.STAND)
                openPopup(null)
            }
            y += 22
        }
        button(Component.translatable("tukuai.table.end"), menuLeft() + 8, y, MENU_WIDTH - 16, mayEnd(t.snapshot)) {
            openPopup(Popup.END)
        }.setTooltip(Tooltip.create(Component.translatable("tukuai.table.end.tip")))
    }

    private fun renderMenu(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        panelBox(g, menuLeft(), menuTop, menuRight(), menuBottom(table))
        g.text(font, Component.translatable("tukuai.table.card_back"), menuLeft() + 8, menuTop + 6, GRAY, false)
        for (i in 0 until CardArt.BACK_COUNT) {
            val x = backX(i)
            CardArt.draw(g, CardArt.back(i), x, backY, 0.5f)
            frame(g, x, backY, CardArt.WIDTH / 2, CardArt.HEIGHT / 2, i == ClientConfig.cardBack, inBox(mouseX, mouseY, x, backY, CardArt.WIDTH / 2, CardArt.HEIGHT / 2))
        }
        val faceLabel = Component.translatable("tukuai.table.card_face", faceName(ClientConfig.cardFace))
        g.text(font, faceLabel, menuLeft() + 8, menuTop + 44, GRAY, false)
        val w = (CardArt.WIDTH * FACE_SCALE).toInt()
        val h = (CardArt.HEIGHT * FACE_SCALE).toInt()
        for (i in CardArt.FACE_STYLES.indices) {
            val x = faceX(i)
            CardArt.draw(g, CardArt.face(SAMPLE_CARD, i), x, faceY, FACE_SCALE)
            frame(g, x, faceY, w, h, i == ClientConfig.cardFace, inBox(mouseX, mouseY, x, faceY, w, h))
        }
        g.fill(menuLeft() + 8, menuButtonY - 6, menuRight() - 8, menuButtonY - 5, DIVIDER)
    }

    /** A click inside the menu picks a card back or face; one outside closes it. */
    private fun clickMenu(x: Double, y: Double): Boolean {
        val mx = x.toInt()
        val my = y.toInt()
        for (i in 0 until CardArt.BACK_COUNT) {
            if (inBox(mx, my, backX(i), backY, CardArt.WIDTH / 2, CardArt.HEIGHT / 2)) {
                ClientTables.playClick()
                ClientConfig.cardBack = i
                ClientConfig.save()
                rebuildWidgets()
                return true
            }
        }
        for (i in CardArt.FACE_STYLES.indices) {
            if (inBox(mx, my, faceX(i), faceY, (CardArt.WIDTH * FACE_SCALE).toInt(), (CardArt.HEIGHT * FACE_SCALE).toInt())) {
                ClientTables.playClick()
                ClientConfig.cardFace = i
                ClientConfig.save()
                rebuildWidgets()
                return true
            }
        }
        if (mx in menuLeft()..menuRight() && my in menuTop..menuBottom(table)) return true
        openPopup(null)
        return true
    }

    // The leaderboard: the best players at this game in this world.
    private val boardWidth = 276
    private fun boardTop() = maxOf(34, (height - boardHeight()) / 2)
    private fun boardHeight() = 40 + maxOf(1, table?.snapshot?.leaderboard?.size ?: 0) * 11 + 30

    private fun initLeaderboard() {
        val left = (width - boardWidth) / 2
        button(Component.translatable("tukuai.table.close"), left + boardWidth / 2 - 40, boardTop() + boardHeight() - 26, 80) { openPopup(null) }
    }

    private fun renderLeaderboard(g: GuiGraphicsExtractor, t: ClientTable) {
        val s = t.snapshot
        val left = (width - boardWidth) / 2
        val top = boardTop()
        panelBox(g, left, top, left + boardWidth, top + boardHeight())
        g.centeredText(font, Component.translatable("tukuai.table.leaderboard.title", gameName(s.gameId)), width / 2, top + 7, GOLD)
        val cols = intArrayOf(left + 10, left + 28, left + 166, left + 206, left + boardWidth - 10)
        val headY = top + 23
        g.text(font, Component.translatable("tukuai.table.leaderboard.player"), cols[1], headY, GRAY, false)
        rightText(g, Component.translatable("tukuai.table.leaderboard.points"), cols[2], headY, GRAY)
        rightText(g, Component.translatable("tukuai.table.leaderboard.games"), cols[3], headY, GRAY)
        rightText(g, Component.translatable("tukuai.table.leaderboard.wins"), cols[4], headY, GRAY)
        if (s.leaderboard.isEmpty()) {
            g.centeredText(font, Component.translatable("tukuai.table.leaderboard.empty"), width / 2, top + 40, GRAY)
            return
        }
        val names = s.seats.mapNotNull { (it.occupant as? Occupant.Human)?.name }.toSet()
        val myName = mc.player?.plainTextName
        s.leaderboard.forEachIndexed { i, entry ->
            val y = top + 37 + i * 11
            val place = 1 + s.leaderboard.count { it.points > entry.points }
            val ptsStr = Scoreboard.signed(entry.points)
            val nameMax = (cols[2] - cols[1] - font.width(ptsStr) - 8).coerceAtLeast(36)
            val nameColor = when {
                entry.name == myName -> GOLD
                entry.name in names -> YELLOW
                else -> WHITE
            }
            g.text(font, place.toString(), cols[0], y, Scoreboard.placeColor(place), false)
            g.text(font, font.plainSubstrByWidth(entry.name, nameMax), cols[1], y, nameColor, false)
            rightText(g, Component.literal(ptsStr), cols[2], y, Scoreboard.pointsColor(entry.points))
            rightText(g, Component.literal(entry.games.toString()), cols[3], y, WHITE)
            val rate = if (entry.games > 0) entry.wins * 100 / entry.games else 0
            rightText(g, Component.literal("${entry.wins} ($rate%)"), cols[4], y, WHITE)
        }
    }

    // The final standings of a match.
    private val standingsWidth = 228
    private fun standingsRowH(t: ClientTable) = if (t.snapshot.seats.size > 4) 13 else 16
    private fun standingsTop(t: ClientTable) = maxOf(28, (height - standingsHeight(t)) / 2)
    private fun standingsHeight(t: ClientTable) = 36 + t.snapshot.seats.size * standingsRowH(t) + 32

    private fun initStandings(t: ClientTable) {
        val left = (width - standingsWidth) / 2
        val y = standingsTop(t) + standingsHeight(t) - 26
        readyButton(t.snapshot, left + 8, y, 104, again = true)
        val back = if (t.snapshot.status == TableStatus.LOBBY) "tukuai.table.lobby" else "tukuai.table.close"
        button(Component.translatable(back), left + standingsWidth - 112, y, 104) { openPopup(null) }
    }

    private fun renderStandings(g: GuiGraphicsExtractor, t: ClientTable) {
        val s = t.snapshot
        val left = (width - standingsWidth) / 2
        val top = standingsTop(t)
        val rowH = standingsRowH(t)
        panelBox(g, left, top, left + standingsWidth, top + standingsHeight(t))
        g.centeredText(font, Component.translatable("tukuai.table.standings.title"), width / 2, top + 7, GOLD)
        g.centeredText(font, Component.translatable("tukuai.table.standings.games", s.rounds), width / 2, top + 19, GRAY)
        for ((i, entry) in Scoreboard.standings(t).withIndex()) {
            val (place, seat) = entry
            val y = top + 36 + i * rowH
            val color = Scoreboard.placeColor(place)
            if (place <= 3) g.fill(left + 8, y - 2, left + standingsWidth - 8, y + rowH - 4, (color and 0xFFFFFF) or 0x30000000)
            g.text(font, Component.translatable("tukuai.table.place", place), left + 14, y, color, true)
            val name = seatName(s.seats[seat].occupant, seat)
            g.text(font, font.plainSubstrByWidth(name.string, 110), left + 60, y, if (seat == s.you) YELLOW else WHITE, true)
            val points = s.tally.getOrElse(seat) { 0 }
            rightText(g, Component.literal(Scoreboard.signed(points)), left + standingsWidth - 14, y, Scoreboard.pointsColor(points))
        }
    }

    // Stopping the match, which any one player may do for everyone: one more click to be sure.
    private val promptWidth = 240
    private fun endDetail(s: TableSnapshot): Component {
        val detail = when {
            s.status == TableStatus.PLAYING && s.rounds == 0 -> Component.translatable("tukuai.table.end.detail_none")
            s.status == TableStatus.PLAYING -> Component.translatable("tukuai.table.end.detail_drop", s.rounds)
            else -> Component.translatable("tukuai.table.end.detail", s.rounds)
        }
        val others = s.seats.indices.count { it != s.you && s.seats[it].occupant is Occupant.Human }
        if (others > 0) detail.append(" ").append(Component.translatable("tukuai.table.end.for_all"))
        return detail
    }
    private fun promptHeight(t: ClientTable): Int = maxOf(PROMPT_HEIGHT, 56 + font.split(endDetail(t.snapshot), promptWidth - 20).size * 10)
    private fun promptTop(t: ClientTable) = maxOf(28, (height - promptHeight(t)) / 2 - 12)

    private fun initEndPrompt(t: ClientTable) {
        val left = (width - promptWidth) / 2
        val y = promptTop(t) + promptHeight(t) - 26
        button(Component.translatable("tukuai.table.end.confirm"), left + 10, y, 106) {
            send(TableOp.END)
            openPopup(null)
        }
        button(Component.translatable("tukuai.table.end.keep"), left + promptWidth - 116, y, 106) { openPopup(null) }
    }

    private fun renderEndPrompt(g: GuiGraphicsExtractor, t: ClientTable) {
        val left = (width - promptWidth) / 2
        val top = promptTop(t)
        panelBox(g, left, top, left + promptWidth, top + promptHeight(t))
        g.centeredText(font, Component.translatable("tukuai.table.end.ask"), width / 2, top + 8, YELLOW)
        font.split(endDetail(t.snapshot), promptWidth - 20).forEachIndexed { i, line ->
            g.centeredText(font, line, width / 2, top + 24 + i * 10, GRAY)
        }
    }

    /** Closes modal popups cleanly when the player clicks outside their panel box. */
    private fun clickModalOutside(t: ClientTable?, mx: Double, my: Double): Boolean {
        if (t == null || popup == null) return true
        val x = mx.toInt()
        val y = my.toInt()
        val inside = when (popup) {
            Popup.SETTINGS -> inBox(x, y, settingsLeft(), settingsTop(t), settingsWidth, settingsHeight(t))
            Popup.LEADERBOARD -> inBox(x, y, (width - boardWidth) / 2, boardTop(), boardWidth, boardHeight())
            Popup.STANDINGS -> inBox(x, y, (width - standingsWidth) / 2, standingsTop(t), standingsWidth, standingsHeight(t))
            Popup.END -> inBox(x, y, (width - promptWidth) / 2, promptTop(t), promptWidth, promptHeight(t))
            else -> true
        }
        if (!inside) {
            ClientTables.playClick()
            openPopup(null)
        }
        return true
    }

    // ---- Drawing -------------------------------------------------------------------------------

    override fun extractBackground(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        // Keep the real 3D table and room visible behind the lobby so seating stays grounded in the world.
        if (inLobby(table)) {
            g.fill(0, 0, width, height, 0x48000000)
            return
        }
        if (ClientConfig.immersive) return
        val felt = DyeColor.byId(table?.snapshot?.felt ?: DyeColor.GREEN.id).textureDiffuseColor
        g.fill(0, 0, width, height, 0xFF000000.toInt() or darken(felt))
    }

    override fun extractRenderState(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val t = table
        val covered = t != null && popup != null && popup != Popup.MENU
        TablePointer.hovered = if (t != null && !inLobby(t) && !covered && popup == null && !t.snapshot.paused && turnFrom == null &&
            children().none { it.isMouseOver(mouseX.toDouble(), mouseY.toDouble()) }
        ) {
            tableCardAt(mouseX.toDouble(), mouseY.toDouble())
        } else {
            null
        }
        when {
            t == null -> g.centeredText(font, Component.translatable("tukuai.table.loading"), width / 2, height / 2, WHITE)
            inLobby(t) -> if (popup == null || popup == Popup.MENU) renderLobby(g, t, mouseX, mouseY)
            else -> {
                panel?.render(g, t, mouseX, mouseY)
                if (t.snapshot.paused) renderPaused(g, t)
                else renderAutoBanner(g, t)
            }
        }
        if (t != null) {
            // Popups dim what is under them, except the menu, which only drops down.
            if (covered) g.fill(0, 0, width, height, DIM)
            when (popup) {
                Popup.MENU -> renderMenu(g, mouseX, mouseY)
                Popup.SETTINGS -> renderSettings(g, t)
                Popup.LEADERBOARD -> renderLeaderboard(g, t)
                Popup.STANDINGS -> renderStandings(g, t)
                Popup.END -> renderEndPrompt(g, t)
                null -> {}
            }
        }
        // Under an open list the buttons do not light up, and the list is drawn over them.
        val overChoice = t != null && choice != null && choiceBox(choice!!, t).first.let { (x, y, w, h) -> inBox(mouseX, mouseY, x, y, w, h) }
        super.extractRenderState(g, if (overChoice) -1 else mouseX, if (overChoice) -1 else mouseY, partialTick)
        CardArt.drawViewIcon(g, ClientConfig.immersive, width - 44, 6)
        if (t != null && choice != null) renderChoice(g, t, mouseX, mouseY)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (clickChoice(table, event.x(), event.y())) return true
        if (super.mouseClicked(event, doubleClick)) return true
        val t = table
        if (popup == Popup.MENU) return clickMenu(event.x(), event.y())
        if (popup != null) return clickModalOutside(t, event.x(), event.y())
        if (t?.snapshot?.paused == true) return true
        if (inWorld && event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            startTurning()
            return true
        }
        if (t == null) return false
        if (inLobby(t)) return event.button() == InputConstants.MOUSE_BUTTON_LEFT && popup == null && clickLobby(t, event.x(), event.y())
        if (inWorld && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            val card = tableCardAt(event.x(), event.y())
            if (card != null && panel?.clickTableCard(t, card) == true) {
                sweeping = true
                return true
            }
        }
        return panel?.mouseClicked(t, event.x(), event.y(), event.button()) ?: false
    }

    // ---- The immersive view --------------------------------------------------------------------

    /** Whether one of the player's cards on the table stands raised, as the game panel says. */
    fun isRaised(t: ClientTable, card: TableCard): Boolean = !inLobby(t) && panel?.isRaised(t, card) == true

    private fun tableCardAt(x: Double, y: Double): TableCard? = if (inWorld) TablePointer.cardAt(pos, x, y, width, height) else null

    /**
     * Hides the cursor and holds it in place while the right button turns the head, so the
     * view can turn as far as the player likes, as in the world without a screen.
     */
    private fun startTurning() {
        val mouse = mc.mouseHandler
        turnFrom = mouse.xpos() to mouse.ypos()
        turned = 0.0
        grabMouse(mc, true, mouse.xpos(), mouse.ypos())
    }

    /** Shows the cursor again where it was when turning started. */
    private fun stopTurning() {
        val (x, y) = turnFrom ?: return
        turnFrom = null
        grabMouse(mc, false, x, y)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (turnFrom != null && event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            // Back to screen pixels, then turned as much as the same move would in the world.
            val window = mc.window
            val dx = dragX * window.screenWidth / window.guiScaledWidth
            val dy = dragY * window.screenHeight / window.guiScaledHeight
            turned += kotlin.math.abs(dx) + kotlin.math.abs(dy)
            val options = mc.options
            val s = options.sensitivity().get() * 0.6 + 0.2
            val k = s * s * s * 8.0
            mc.player?.turn(
                if (invertMouseX(options)) -dx * k else dx * k,
                if (invertMouseY(options)) -dy * k else dy * k,
            )
            return true
        }
        val t = table
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && t != null && !inLobby(t) && popup == null) {
            if (sweeping) {
                // Sampled along the way, so a quick sweep does not skip the cards it passes.
                val steps = maxOf(1, (kotlin.math.hypot(dragX, dragY) / 3).toInt())
                for (i in 1..steps) {
                    val card = tableCardAt(event.x() - dragX * (steps - i) / steps, event.y() - dragY * (steps - i) / steps) ?: continue
                    if (card.mine) panel?.dragTableCard(t, card)
                }
                return true
            }
            if (panel?.mouseDragged(t, event.x(), event.y()) == true) return true
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (turnFrom != null && event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            val (x, y) = turnFrom!!
            stopTurning()
            // A right click that did not turn the view still does what it does on the screen,
            // such as putting back the picked cards.
            val t = table
            if (turned < CLICK_SLOP && t != null && !inLobby(t)) {
                val window = mc.window
                panel?.mouseClicked(t, x * window.guiScaledWidth / window.screenWidth, y * window.guiScaledHeight / window.screenHeight, event.button())
            }
            return true
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            sweeping = false
            table?.let { panel?.mouseReleased(it) }
        }
        return super.mouseReleased(event)
    }

    override fun removed() {
        stopTurning()
        TablePointer.forget()
        super.removed()
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val t = table
        if (event.key() == InputConstants.KEY_ESCAPE && choice != null) {
            choice = null
            return true
        }
        if (event.key() == InputConstants.KEY_ESCAPE && popup != null) {
            openPopup(null)
            return true
        }
        if (t != null && !inLobby(t) && popup == null && !t.snapshot.paused && panel?.keyPressed(t, event.key()) == true) return true
        if (t != null && !inLobby(t) && popup == null && t.snapshot.status == TableStatus.FINISHED &&
            (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_SPACE)
        ) {
            val s = t.snapshot
            if (s.matchOver) {
                openPopup(Popup.STANDINGS)
                return true
            }
            if (s.you != null && s.seats.all { it.occupant != null }) {
                val mine = s.seats.getOrNull(s.you)?.ready == true
                send(if (mine) TableOp.UNREADY else TableOp.START)
                return true
            }
        }
        if (event.key() == InputConstants.KEY_TAB) {
            stopTurning()
            ClientConfig.immersive = !ClientConfig.immersive
            ClientConfig.save()
            rebuildWidgets()
            return true
        }
        return super.keyPressed(event)
    }

    override fun isPauseScreen(): Boolean = false

    override fun tick() {
        val player = mc.player
        val level = mc.level
        val broken = level != null && level.isLoaded(pos) && level.getBlockState(pos).block !is CardTableBlock
        if (player == null || broken || player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) > 10.0 * 10.0) {
            onClose()
            return
        }
        val t = table ?: return
        val s = t.snapshot
        val me = s.you
        val acting = !inLobby(t) && s.status == TableStatus.PLAYING && !s.paused && me != null &&
            s.seats.getOrNull(me)?.auto != true && t.ui?.isActing(t, me) == true
        val ticks = if (acting) t.timerTicks() else -1
        val sec = if (ticks >= 0) (ticks + 19) / 20 else -1
        if (sec in 1..5 && sec != lastUrgentSecond) {
            lastUrgentSecond = sec
            mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.2f + (5 - sec) * 0.1f, 0.35f))
        } else if (sec !in 1..5) {
            lastUrgentSecond = -1
        }
    }

    /** Subtle pill above the hand while auto play is active so a player never forgets it is on. */
    private fun renderAutoBanner(g: GuiGraphicsExtractor, t: ClientTable) {
        val s = t.snapshot
        val me = s.you ?: return
        if (s.status != TableStatus.PLAYING || s.seats.getOrNull(me)?.auto != true) return
        val text = Component.translatable("tukuai.table.auto.banner")
        val w = font.width(text) + 14
        val x = (width - w) / 2
        val y = if (inWorld) height - 60 else height - 74
        g.fill(x - 1, y - 1, x + w + 1, y + 13, 0xCC000000.toInt())
        g.fill(x, y, x + w, y + 12, 0xD84C3812.toInt())
        g.fill(x, y, x + w, y + 1, GOLD)
        g.centeredText(font, text, width / 2, y + 2, YELLOW)
    }

    /** In the middle, over the game: it waits because its players all left, and what anyone may do about it. */
    private fun renderPaused(g: GuiGraphicsExtractor, t: ClientTable) {
        val text = Component.translatable(if (t.snapshot.you == null) "tukuai.table.paused.watcher" else "tukuai.table.paused.player")
        val w = minOf(320, width - 40)
        val lines = font.split(text, w - 16)
        val h = 28 + lines.size * 10
        val left = (width - w) / 2
        // Below the scoreboard, which grows by a line or two for a watcher.
        val top = height / 2 - h / 2 - 10
        g.fill(0, 0, width, height, DIM)
        panelBox(g, left, top, left + w, top + h)
        g.centeredText(font, Component.translatable("tukuai.table.paused"), width / 2, top + 7, GOLD)
        lines.forEachIndexed { i, line -> g.centeredText(font, line, width / 2, top + 21 + i * 10, GRAY) }
    }

    // ---- Drawing bits --------------------------------------------------------------------------

    /** A warm dark MC panel with a crisp black outline and a thin brass top line. */
    private fun panelBox(g: GuiGraphicsExtractor, x0: Int, y0: Int, x1: Int, y1: Int) {
        g.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 0xCC000000.toInt())
        g.fill(x0, y0, x1, y1, PANEL)
        g.fill(x0, y0, x1, y0 + 1, PANEL_EDGE)
        g.fill(x0, y1 - 1, x1, y1, PANEL_SHADE)
        g.fill(x0, y0 + 1, x0 + 1, y1 - 1, 0xFF2E2720.toInt())
        g.fill(x1 - 1, y0 + 1, x1, y1 - 1, 0xFF2E2720.toInt())
    }

    /** A frame around a picture to choose: gold for the one chosen, white under the mouse. */
    private fun frame(g: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, chosen: Boolean, hovered: Boolean) {
        val color = when {
            chosen -> GOLD
            hovered -> WHITE
            else -> return
        }
        g.fill(x - 2, y - 2, x + w + 2, y - 1, color)
        g.fill(x - 2, y + h + 1, x + w + 2, y + h + 2, color)
        g.fill(x - 2, y - 1, x - 1, y + h + 1, color)
        g.fill(x + w + 1, y - 1, x + w + 2, y + h + 1, color)
    }

    private fun inBox(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int) = mx >= x && mx < x + w && my >= y && my < y + h

    private fun rightText(g: GuiGraphicsExtractor, text: Component, right: Int, y: Int, color: Int) {
        g.text(font, text, right - font.width(text), y, color, false)
    }

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val GRAY = 0xFFA0A0A0.toInt()
        const val YELLOW = 0xFFFFDD55.toInt()
        const val GREEN = 0xFF66DD66.toInt()
        const val RED = 0xFFFF6666.toInt()
        const val GOLD = 0xFFFFD24A.toInt()

        private const val PANEL = 0xE6181410.toInt()
        private const val PANEL_EDGE = 0xFFC9A44A.toInt()
        private const val PANEL_SHADE = 0xFF0A0806.toInt()
        private const val DIVIDER = 0x38C9A44A
        private const val DIM = 0x70000000.toInt()

        /** Layout constants for the compact world-first lobby. */
        private const val SLOT_H = 18
        private const val STATUS_Y = 58
        private const val CHIPS_Y = 71
        private const val CHIP_H = 20
        private const val CHIP_GAP = 4

        /** The height of one line in a list that drops down. */
        private const val CHOICE_ROW = 14
        private const val CHOSEN_ROW = 0x30FFD24A
        private const val HOVER_ROW = 0x30FFFFFF
        private const val DIM_TEXT = 0xFF606060.toInt()

        /** Turn time limits to choose from in the lobby, in seconds; 0 is none. */
        private val TIMER_CHOICES = listOf(0, 15, 30, 60)

        /** The language key ending for each harm setting, in [TableSnapshot.harm] order. */
        private val HARM_NAMES = listOf("off", "light", "lethal")

        /** Left edge of the top-right buttons. */
        private const val CORNER = 72

        private const val MENU_WIDTH = 104
        private const val FACE_SCALE = 0.75f
        private const val PROMPT_HEIGHT = 84

        /** The card the menu shows each face style with: a diamond, which the four-colour faces paint blue. */
        private val SAMPLE_CARD: PlayingCard = PlayingCard.Regular(Rank.TEN, Suit.DIAMONDS)

        /** Games in a match to choose from in the lobby, as the server allows. */
        private val ROUND_CHOICES = io.github.konyaco.tukuai.table.CardTableBlockEntity.ROUND_CHOICES

        /** How far, in screen pixels, the mouse may move during a right click before it turns the view instead. */
        private const val CLICK_SLOP = 6.0

        fun open(pos: BlockPos) {
            val mc = net.minecraft.client.Minecraft.getInstance()
            if (mc.currentScreen !is TableScreen) mc.openScreen(TableScreen(pos))
        }

        /**
         * Who sits in a seat. Given the [seat], a computer gets its seat number too, so that
         * several of them at one table can be told apart.
         */
        fun seatName(occupant: Occupant?, seat: Int = -1): Component = when (occupant) {
            null -> Component.translatable("tukuai.table.empty")
            is Occupant.Human -> Component.literal(occupant.name)
            is Occupant.Computer ->
                if (seat >= 0) Component.translatable("tukuai.table.bot_seat", botLevelName(occupant.level), seat + 1)
                else Component.translatable("tukuai.table.bot", botLevelName(occupant.level))
        }

        fun botLevelName(level: BotLevel): Component = Component.translatable("tukuai.bot.${level.name.lowercase()}")

        fun botLevelText(level: BotLevel): Component = Component.translatable("tukuai.table.bot_level", botLevelName(level))

        /** The name of a card face style, see [CardArt.FACE_STYLES]. */
        fun faceName(style: Int): Component = Component.translatable("tukuai.card_face.${CardArt.FACE_STYLES[style]}")

        fun gameName(gameId: String): Component = Component.translatable("tukuai.game.$gameId")

        fun presetName(gameId: String, presetId: String): Component = Component.translatable("tukuai.preset.$gameId.$presetId")

        /** How much a game that may hurt its players does, see [TableSnapshot.harm]. */
        fun harmText(harm: Int): Component = Component.translatable("tukuai.table.hurt.${HARM_NAMES.getOrElse(harm) { HARM_NAMES.last() }}")

        fun timerText(seconds: Int): Component =
            if (seconds == 0) Component.translatable("tukuai.table.timer.off") else Component.translatable("tukuai.table.timer", seconds)

        fun matchText(rounds: Int): Component =
            if (rounds == 0) Component.translatable("tukuai.table.match.off") else Component.translatable("tukuai.table.match", rounds)

        /** A dark version of a dye colour for the screen background, so white text stays readable. */
        fun darken(rgb: Int): Int {
            val r = (rgb shr 16 and 0xFF) * 35 / 100
            val gr = (rgb shr 8 and 0xFF) * 35 / 100
            val b = (rgb and 0xFF) * 35 / 100
            return (r shl 16) or (gr shl 8) or b
        }
    }
}
