package com.craftersahead;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

/**
 * Главный класс мода. NeoForge находит его по аннотации @Mod и создаёт при запуске игры.
 */
@Mod(CraftersAhead.MOD_ID)
public class CraftersAhead
{
    public static final String MOD_ID = "craftersahead";
    public static final Logger LOGGER = LogUtils.getLogger();

    public CraftersAhead(IEventBus modEventBus, ModContainer modContainer)
    {
        LOGGER.info("Crafters Ahead loaded");

        // Настройки: config/craftersahead-server.toml
        modContainer.registerConfig(ModConfig.Type.SERVER, Config.SPEC);

        // Экран настроек в меню «Моды» — только там, где есть окно игры
        if (FMLEnvironment.dist == Dist.CLIENT)
        {
            CraftersAheadClient.init(modContainer);
        }

        // Когда игра регистрирует команды — добавляем свою
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> ShowCommand.register(event.getDispatcher()));

        // Каждый серверный тик — автоматика (сама отсчитывает интервал)
        NeoForge.EVENT_BUS.addListener(AheadRequester::onServerTick);

        // Наши заказы хранятся в сохранении мира: подгрузить при запуске мира, забыть при выходе
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> OurRequestsData.onServerStarted(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> OurRequestsData.onServerStopped());

        // Метка «[заранее]» в журнале: сервер сообщает игрокам, какие заказы наши
        modEventBus.addListener(OurTokensPayload::register);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player)
            {
                OurTokensPayload.sendTo(player);
            }
        });
    }
}
