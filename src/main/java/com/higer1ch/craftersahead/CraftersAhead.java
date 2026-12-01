package com.higer1ch.craftersahead;

import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;

/**
 * Главный класс мода. Forge находит его по аннотации @Mod и создаёт при запуске игры.
 */
@Mod(CraftersAhead.MOD_ID)
public class CraftersAhead
{
    public static final String MOD_ID = "craftersahead";
    public static final Logger LOGGER = LogUtils.getLogger();

    public CraftersAhead()
    {
        LOGGER.info("Crafters Ahead loaded");
        final IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();

        // Настройки: <мир>/serverconfig/craftersahead-server.toml
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, Config.SPEC);

        // Клавиша и кнопка в хижине — только там, где есть окно игры
        if (FMLEnvironment.dist == Dist.CLIENT)
        {
            CraftersAheadClient.init(modEventBus);
        }

        // Пакеты для окна «Заказы наперёд» (клиент просит — сервер отвечает)
        Net.register();

        // Когда игра регистрирует команды — добавляем свою
        MinecraftForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> ShowCommand.register(event.getDispatcher()));

        // Каждый серверный тик — автоматика (сама отсчитывает интервал); в конце тика, как ServerTickEvent.Post в NeoForge
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, TickEvent.ServerTickEvent.class, event -> {
            if (event.phase == TickEvent.Phase.END)
            {
                AheadRequester.onServerTick(event.getServer());
            }
        });

        // Наши заказы хранятся в сохранении мира: подгрузить при запуске мира, забыть при выходе
        MinecraftForge.EVENT_BUS.addListener((ServerStartedEvent event) -> OurRequestsData.onServerStarted(event.getServer()));
        MinecraftForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> OurRequestsData.onServerStopped());
    }
}
