package io.github.konyaco.tukuai.client

import io.github.konyaco.tukuai.TuKuai
import io.github.konyaco.tukuai.client.bluff.BluffUi
import io.github.konyaco.tukuai.client.cave.CaveUi
import io.github.konyaco.tukuai.client.ddz.DdzUi
import io.github.konyaco.tukuai.client.gd.GdUi
import io.github.konyaco.tukuai.client.holdem.HoldemUi
import io.github.konyaco.tukuai.client.mahjong.GbUi
import io.github.konyaco.tukuai.client.mahjong.MjUi
import io.github.konyaco.tukuai.client.mahjong.RcUi
import io.github.konyaco.tukuai.client.pdk.PdkUi
import io.github.konyaco.tukuai.client.tutu.TutuUi
import io.github.konyaco.tukuai.client.uno.UnoUi
import io.github.konyaco.tukuai.compat.currentScreen
import io.github.konyaco.tukuai.compat.isLoading
import io.github.konyaco.tukuai.platform.ClientPlatform
import io.github.konyaco.tukuai.platform.Services
import net.minecraft.world.item.DyeColor

/** Client setup shared by both loaders; each loader also registers the renderers and network handlers. */
object TuKuaiClient {
    fun init(platform: ClientPlatform) {
        Services.client = platform
        Services.openTable = TableScreen::open
        Services.receiveTable = ClientTables::receive
        Services.openReplay = ReplayScreen::open
        Services.tableFelt = { pos -> ClientTables[pos]?.snapshot?.felt?.let(DyeColor::byId) }
        GameUis.register(DdzUi)
        GameUis.register(UnoUi)
        GameUis.register(TutuUi)
        GameUis.register(PdkUi)
        GameUis.register(GdUi)
        GameUis.register(BluffUi)
        GameUis.register(HoldemUi)
        GameUis.register(CaveUi)
        GameUis.register(MjUi)
        GameUis.register(GbUi)
        GameUis.register(RcUi)
    }

    private var ready = false

    fun tick() {
        if (!ready) {
            val mc = net.minecraft.client.Minecraft.getInstance()
            if (!mc.isLoading && mc.currentScreen != null) {
                ready = true
                // CI waits for this line to know the client finished loading with TuKuai in it.
                TuKuai.LOGGER.info("TuKuai client ready")
            }
        }
        ClientTables.tick()
    }
}
