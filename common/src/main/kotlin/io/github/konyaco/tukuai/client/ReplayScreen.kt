package io.github.konyaco.tukuai.client

import com.mojang.blaze3d.platform.InputConstants
import io.github.konyaco.tukuai.TuKuai
import io.github.konyaco.tukuai.compat.*
import io.github.konyaco.tukuai.engine.core.BotLevel
import io.github.konyaco.tukuai.engine.core.GameRegistry
import io.github.konyaco.tukuai.engine.core.MatchHandle
import io.github.konyaco.tukuai.engine.core.Replay
import io.github.konyaco.tukuai.engine.core.presetIdOf
import io.github.konyaco.tukuai.engine.core.rebuildAny
import io.github.konyaco.tukuai.table.Occupant
import io.github.konyaco.tukuai.table.SeatInfo
import io.github.konyaco.tukuai.table.TableOp
import io.github.konyaco.tukuai.table.TableSnapshot
import io.github.konyaco.tukuai.table.TableStatus
import java.util.UUID
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.DyeColor

/**
 * Watches a saved game move by move, drawn by the same [GamePanel] as a live game but
 * with every hand shown. The viewer can step back and forth, scrub the timeline, change
 * playback speed, switch whose seat to watch from, and return cleanly to the previous screen.
 */
class ReplayScreen(
    private val name: String,
    private val replay: Replay,
    startSeat: Int = 0,
    private val parent: Screen? = null,
) : CompatScreen(Component.translatable("tukuai.replay.title")), PanelHost {

    private val ui = GameUis[replay.gameId]
    private val presetId = GameRegistry[replay.gameId]?.let { it.presetIdOf(replay.rules) ?: it.presets.first().id } ?: ""
    /** How many moves the game has. */
    val total = replay.steps.size

    private var match: MatchHandle? = null
    private var broken = false
    private var table: ClientTable? = null
    private var panel: GamePanel? = null

    /** How many moves have been played so far. */
    var step = 0
        private set
    var seat = startSeat.coerceIn(0, (replay.players.size - 1).coerceAtLeast(0))
        private set
    var playing = true
        private set
    private var wait = 0
    private var speedIndex = 1 // 1x (20 ticks/step)
    private var scrubbing = false

    private var barX = 0
    private var barY = 0
    private var barW = 0

    init {
        seek(0)
    }

    override val panelWidth: Int get() = width
    override val panelHeight: Int get() = height
    override val interactive: Boolean get() = false

    override fun send(op: TableOp, a: Int, b: Int, text: String, data: ByteArray) {}

    override fun refresh() = rebuildWidgets()

    override fun button(text: Component, x: Int, y: Int, w: Int, active: Boolean, h: Int, onPress: () -> Unit): Button {
        val b = Button.builder(text) { onPress() }.bounds(x, y, w, h).build()
        b.active = active
        return addRenderableWidget(b)
    }

    // ---- Moving through the game ---------------------------------------------------------------

    /** Shows the game after [target] moves. Going forward replays only the new moves. */
    fun seek(target: Int) {
        val to = target.coerceIn(0, total)
        try {
            var m = match
            if (m == null || to < step) {
                m = replay.rebuildAny(to)
            } else {
                for (i in step until to) {
                    val s = replay.steps[i]
                    m.submit(s.seat, s.action)?.let { error -> throw IllegalStateException("Move $i was refused: $error") }
                }
            }
            match = m
            step = to
        } catch (e: Exception) {
            TuKuai.LOGGER.warn("Could not play the replay {}", name, e)
            broken = true
            match = null
        }
        if (step >= total) playing = false
        wait = 0
        updateTable()
    }

    fun setSeat(target: Int) {
        seat = target.mod(replay.players.size.coerceAtLeast(1))
        updateTable()
    }

    fun pause() {
        playing = false
        if (minecraft != null) rebuildWidgets()
    }

    private fun togglePlaying() {
        if (step >= total) seek(0)
        playing = !playing
        wait = 0
        rebuildWidgets()
    }

    private fun updateTable() {
        val m = match
        table = if (m == null) {
            null
        } else {
            val snapshot = TableSnapshot(
                gameId = replay.gameId,
                presetId = presetId,
                felt = DyeColor.GREEN.id,
                turnSeconds = 0,
                seats = replay.players.map { SeatInfo(occupantOf(it), present = true, auto = false) },
                you = seat,
                tally = List(replay.players.size) { 0 },
                rounds = 0,
                status = if (m.result != null) TableStatus.FINISHED else TableStatus.PLAYING,
                step = step,
                timerTicks = -1,
                view = m.encodedOpenView(seat),
            )
            ClientTable(BlockPos.ZERO, snapshot, ClientTables.ticks)
        }
        if (minecraft != null) rebuildWidgets()
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % SPEED_TICKS.size
        wait = 0
        rebuildWidgets()
    }

    override fun tick() {
        if (!playing || broken) return
        if (++wait >= SPEED_TICKS[speedIndex]) seek(step + 1)
    }

    // ---- Layout --------------------------------------------------------------------------------

    override fun init() {
        button(CommonComponents.GUI_DONE, width - 54, 4, 50) { onClose() }
        val t = table ?: return
        if (panel == null) panel = ui?.createPanel(this)
        val p = panel ?: return
        p.rebuild(t)

        button(Component.translatable("tukuai.replay.seat", TableScreen.seatName(occupantOf(replay.players[seat]), seat)), width - 188, 4, 130) {
            setSeat(seat + 1)
        }.setTooltip(Tooltip.create(Component.translatable("tukuai.replay.tip.seat")))

        val y = p.controlsY()
        val widths = intArrayOf(24, 24, 44, 24, 24, 34)
        val gap = 4
        val totalW = widths.sum() + gap * (widths.size - 1)
        var x = (width - totalW) / 2
        barX = x
        barY = y + 23
        barW = totalW
        data class Ctrl(val text: Component, val active: Boolean, val tip: String, val action: () -> Unit)
        val controls = listOf(
            Ctrl(Component.translatable("tukuai.replay.first"), step > 0, "tukuai.replay.tip.first") { seek(0) },
            Ctrl(Component.translatable("tukuai.replay.back"), step > 0, "tukuai.replay.tip.back") { back() },
            Ctrl(Component.translatable(if (playing) "tukuai.replay.pause" else "tukuai.replay.play"), true, "tukuai.replay.tip.play") { togglePlaying() },
            Ctrl(Component.translatable("tukuai.replay.forward"), step < total, "tukuai.replay.tip.forward") { forward() },
            Ctrl(Component.translatable("tukuai.replay.last"), step < total, "tukuai.replay.tip.last") { seek(total) },
            Ctrl(Component.literal(SPEED_LABELS[speedIndex]), true, "tukuai.replay.tip.speed") { cycleSpeed() },
        )
        controls.forEachIndexed { i, c ->
            button(c.text, x, y, widths[i], c.active) { c.action() }.setTooltip(Tooltip.create(Component.translatable(c.tip)))
            x += widths[i] + gap
        }
        stepTextX = x + 4
        stepTextY = y + 6
    }

    private var stepTextX = 0
    private var stepTextY = 0

    private fun back() {
        playing = false
        seek(step - 1)
    }

    private fun forward() {
        playing = false
        seek(step + 1)
    }

    // ---- Drawing -------------------------------------------------------------------------------

    override fun extractBackground(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        g.fill(0, 0, width, height, 0xFF000000.toInt() or TableScreen.darken(DyeColor.GREEN.textureDiffuseColor))
    }

    override fun extractRenderState(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val t = table
        if (t == null || panel == null) {
            val key = if (broken || ui == null) "tukuai.replay.broken" else "tukuai.table.loading"
            g.centeredText(font, Component.translatable(key), width / 2, height / 2, TableScreen.WHITE)
        } else {
            panel?.render(g, t, mouseX, mouseY)
            val time = SAVED_AT.find(name)?.destructured?.let { (_, mo, d, h, mi) -> "$mo-$d $h:$mi" }
            val label = if (time == null) Component.translatable("tukuai.replay.title") else Component.translatable("tukuai.replay.named", time)
            g.text(font, label, 6, 17, TableScreen.YELLOW, true)
            val stepComp = Component.translatable("tukuai.replay.step", step, total)
            val sw = font.width(stepComp)
            g.fill(stepTextX - 3, stepTextY - 2, stepTextX + sw + 3, stepTextY + 10, 0xA0181410.toInt())
            g.text(font, stepComp, stepTextX, stepTextY, TableScreen.WHITE, true)
            if (total > 0 && barW > 0) {
                // Clickable & draggable playback scrubber bar directly under the controls.
                g.fill(barX - 1, barY - 1, barX + barW + 1, barY + 5, 0xCC000000.toInt())
                g.fill(barX, barY, barX + barW, barY + 4, 0xD0241E18.toInt())
                val fillW = (barW * step / total).coerceIn(0, barW)
                if (fillW > 0) g.fill(barX, barY, barX + fillW, barY + 4, TableScreen.GOLD)
                val knobX = (barX + fillW - 2).coerceIn(barX, barX + barW - 4)
                g.fill(knobX, barY - 1, knobX + 4, barY + 5, TableScreen.WHITE)
            }
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick)
    }

    private fun scrubTo(mx: Double) {
        if (total <= 0 || barW <= 0) return
        val ratio = ((mx - barX) / barW).coerceIn(0.0, 1.0)
        val target = (ratio * total + 0.5).toInt().coerceIn(0, total)
        playing = false
        if (target != step) seek(target) else rebuildWidgets()
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && total > 0 && barW > 0 &&
            event.x() >= barX - 2 && event.x() <= barX + barW + 2 &&
            event.y() >= barY - 3 && event.y() <= barY + 7
        ) {
            scrubbing = true
            ClientTables.playClick(1.1f)
            scrubTo(event.x())
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (scrubbing && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            scrubTo(event.x())
            return true
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) scrubbing = false
        return super.mouseReleased(event)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        when (event.key()) {
            InputConstants.KEY_SPACE -> togglePlaying()
            InputConstants.KEY_LEFT -> back()
            InputConstants.KEY_RIGHT -> forward()
            InputConstants.KEY_HOME -> seek(0)
            InputConstants.KEY_END -> seek(total)
            InputConstants.KEY_TAB -> setSeat(seat + 1)
            InputConstants.KEY_S -> cycleSpeed()
            else -> return super.keyPressed(event)
        }
        return true
    }

    override fun onClose() {
        mc.openScreen(parent)
    }

    override fun isPauseScreen(): Boolean = false

    companion object {
        /** Replay files are named after when the game ended, `yyyyMMdd-HHmmss-<game>`. */
        private val SAVED_AT = Regex("^(\\d{4})(\\d{2})(\\d{2})-(\\d{2})(\\d{2})")

        /** Playback intervals in ticks (0.5x, 1x, 2x, 4x). */
        private val SPEED_TICKS = intArrayOf(40, 20, 10, 5)
        private val SPEED_LABELS = arrayOf("0.5×", "1×", "2×", "4×")

        /** Opens a replay sent by the server, starting from the viewer's own seat if they played in it. */
        fun open(name: String, data: ByteArray) {
            val mc = net.minecraft.client.Minecraft.getInstance()
            val replay = try {
                Replay.decode(data)
            } catch (e: Exception) {
                TuKuai.LOGGER.warn("Could not read the replay {}", name, e)
                return
            }
            val own = mc.player?.let { replay.players.indexOf(it.name.string) } ?: -1
            mc.openScreen(ReplayScreen(name, replay, own.coerceAtLeast(0), parent = mc.currentScreen))
        }

        /** Replays store each seat as a player name, or `bot:<level>` for a computer player. */
        fun occupantOf(player: String): Occupant? = when {
            player.isEmpty() -> null
            player.startsWith("bot:") ->
                Occupant.Computer(BotLevel.entries.firstOrNull { it.name.equals(player.removePrefix("bot:"), ignoreCase = true) } ?: BotLevel.NORMAL)
            else -> Occupant.Human(UUID.nameUUIDFromBytes(player.toByteArray()), player)
        }
    }
}
