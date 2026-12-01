package com.higer1ch.craftersahead;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Сетевой канал мода (Forge 1.20.1): все пакеты окна «Заказы наперёд» и «Настройки».
 * Обработчики выполняются в главном потоке игры, как и раньше в NeoForge.
 */
public final class Net
{
    /**
     * Версия сети: "3" — окно «Настройки» (0.4.0); "2" — вкладки (0.3.0). Клиент и сервер с разными версиями не соединятся.
     */
    private static final String VERSION = "3";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation(CraftersAhead.MOD_ID, "main"), () -> VERSION, VERSION::equals, VERSION::equals);

    private Net() {}

    public static void register()
    {
        int id = 0;
        // Клиент → сервер
        CHANNEL.messageBuilder(WhyPayloads.Request.class, id++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(WhyPayloads.Request::encode).decoder(WhyPayloads.Request::decode)
            .consumerMainThread(toServer(WhyNetwork::onRequest)).add();
        CHANNEL.messageBuilder(WhyPayloads.SetAuto.class, id++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(WhyPayloads.SetAuto::encode).decoder(WhyPayloads.SetAuto::decode)
            .consumerMainThread(toServer(WhyNetwork::onSetAuto)).add();
        CHANNEL.messageBuilder(WhyPayloads.Blacklist.class, id++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(WhyPayloads.Blacklist::encode).decoder(WhyPayloads.Blacklist::decode)
            .consumerMainThread(toServer(WhyNetwork::onBlacklist)).add();
        CHANNEL.messageBuilder(SettingsPayloads.Request.class, id++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(SettingsPayloads.Request::encode).decoder(SettingsPayloads.Request::decode)
            .consumerMainThread(toServer(SettingsNetwork::onRequest)).add();
        CHANNEL.messageBuilder(SettingsPayloads.Set.class, id++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(SettingsPayloads.Set::encode).decoder(SettingsPayloads.Set::decode)
            .consumerMainThread(toServer(SettingsNetwork::onSet)).add();

        // Сервер → клиент. Класс окна загружается только когда пакет реально пришёл,
        // а приходит он только клиенту, так что выделенному серверу клиентские классы не нужны
        CHANNEL.messageBuilder(WhyPayloads.Data.class, id++, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(WhyPayloads.Data::encode).decoder(WhyPayloads.Data::decode)
            .consumerMainThread((data, ctx) -> CraftersAheadClient.openWhy(data)).add();
        CHANNEL.messageBuilder(SettingsPayloads.Data.class, id++, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(SettingsPayloads.Data::encode).decoder(SettingsPayloads.Data::decode)
            .consumerMainThread((data, ctx) -> CraftersAheadClient.openSettings(data)).add();
    }

    /** Обработчик пакета на сервере получает игрока, который его прислал. */
    private static <T> BiConsumer<T, Supplier<NetworkEvent.Context>> toServer(final BiConsumer<T, ServerPlayer> handler)
    {
        return (msg, ctx) -> {
            final ServerPlayer player = ctx.get().getSender();
            if (player != null)
            {
                handler.accept(msg, player);
            }
        };
    }

    /** Ответ одному игроку (вместо reply в NeoForge). */
    public static void reply(final ServerPlayer player, final Object msg)
    {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
    }

    /** Клиент → сервер. */
    public static void toServer(final Object msg)
    {
        CHANNEL.sendToServer(msg);
    }
}
