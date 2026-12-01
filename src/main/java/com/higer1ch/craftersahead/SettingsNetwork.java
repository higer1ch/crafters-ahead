package com.higer1ch.craftersahead;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Окно «Настройки» на сервере: какие настройки показать, и смена одной из них оператором.
 * Те же значения, что у /craftersahead config и в config/craftersahead-server.toml.
 */
public final class SettingsNetwork
{
    private SettingsNetwork() {}

    private static final String CRAFTER_PREFIX = "crafter.";

    /** Число: ключ, значение в конфиге, шаг кнопок. Границы берём такие же, как у команды /craftersahead config. */
    private record Number(String key, ModConfigSpec.IntValue value, int min, int max, int step) {}

    private static final List<Number> NUMBERS = List.of(
        new Number("interval", Config.CHECK_INTERVAL_SECONDS, 5, 600, 5),
        new Number("max", Config.MAX_ACTIVE_PER_BUILDER, 1, 10, 1),
        new Number("cooldown", Config.REREQUEST_COOLDOWN_SECONDS, 0, 3600, 30),
        new Number("timeout", Config.REQUEST_TIMEOUT_MINUTES, 0, 600, 5),
        new Number("reserve", Config.RESERVE, 0, 10000, 16),
        new Number("slots", Config.FREE_SLOT_RESERVE, 0, 54, 1),
        new Number("couriers", Config.COURIER_BUSY_TASKS, 1, 50, 1));

    static void register(final PayloadRegistrar registrar)
    {
        registrar.playToServer(SettingsPayloads.Request.TYPE, SettingsPayloads.Request.CODEC, SettingsNetwork::onRequest);
        registrar.playToServer(SettingsPayloads.Set.TYPE, SettingsPayloads.Set.CODEC, SettingsNetwork::onSet);
        // Ответ обрабатывает клиент; класс окна грузится, только когда пакет реально пришёл (а приходит он только клиенту)
        registrar.playToClient(SettingsPayloads.Data.TYPE, SettingsPayloads.Data.CODEC, (data, ctx) -> CraftersAheadClient.openSettings(data));
    }

    private static void onRequest(final SettingsPayloads.Request request, final IPayloadContext ctx)
    {
        if (ctx.player() instanceof ServerPlayer player)
        {
            reply(player, ctx);
        }
    }

    /** Смена одной настройки: только оператору; значение от клиента зажимаем в границы, неизвестный ключ — игнор. */
    private static void onSet(final SettingsPayloads.Set request, final IPayloadContext ctx)
    {
        if (!(ctx.player() instanceof ServerPlayer player))
        {
            return;
        }
        if (!ShowCommand.isOp(player))
        {
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.no_permission"), true);
            return;
        }
        try
        {
            if (!Config.SPEC.isLoaded())
            {
                player.displayClientMessage(ShowCommand.t("config_not_loaded"), true);
                return;
            }
            final String key = request.key();
            final boolean on = request.value() != 0;
            switch (key)
            {
                case "auto" -> AheadRequester.setAutoEnabled(on);
                case "mines" -> setBool(Config.INCLUDE_MINES, on);
                case "delivery" -> setBool(Config.PRE_DELIVERY, on);
                case "clipboard" -> setBool(Config.WINDOW_NEEDS_CLIPBOARD, on);
                default ->
                {
                    if (key.startsWith(CRAFTER_PREFIX))
                    {
                        final ModConfigSpec.BooleanValue crafter = Config.CRAFTERS.get(key.substring(CRAFTER_PREFIX.length()));
                        if (crafter != null)
                        {
                            setBool(crafter, on);
                        }
                    }
                    else
                    {
                        for (final Number n : NUMBERS)
                        {
                            if (n.key().equals(key))
                            {
                                n.value().set(Math.max(n.min(), Math.min(n.max(), request.value())));
                                n.value().save();
                            }
                        }
                    }
                }
            }
            reply(player, ctx);
        }
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not change a setting from the Crafters Ahead window", e);
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.error"), true);
        }
    }

    private static void setBool(final ModConfigSpec.BooleanValue value, final boolean on)
    {
        value.set(on);
        value.save();
    }

    private static void reply(final ServerPlayer player, final IPayloadContext ctx)
    {
        try
        {
            ctx.reply(new SettingsPayloads.Data(ShowCommand.isOp(player), collect()));
        }
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not collect settings for the Crafters Ahead window", e);
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.error"), true);
        }
    }

    /** Все настройки по порядку: общие переключатели, числа, затем ремесленники по группам. */
    private static List<SettingsPayloads.Entry> collect()
    {
        final List<SettingsPayloads.Entry> out = new ArrayList<>();
        out.add(header("general"));
        out.add(toggle("auto", Config.autoEnabled()));
        out.add(toggle("mines", Config.INCLUDE_MINES.get()));
        out.add(toggle("delivery", Config.PRE_DELIVERY.get()));
        out.add(toggle("clipboard", Config.WINDOW_NEEDS_CLIPBOARD.get()));
        for (final Number n : NUMBERS)
        {
            out.add(new SettingsPayloads.Entry(SettingsPayloads.Kind.NUMBER, n.key(),
                Component.translatable("craftersahead.gui.settings." + n.key()), n.value().get(), n.min(), n.max(), n.step(),
                "craftersahead.gui.settings.unit." + n.key()));
        }
        for (final Map.Entry<String, List<String>> group : Config.CRAFTER_GROUPS.entrySet())
        {
            out.add(header(group.getKey()));
            for (final String id : group.getValue())
            {
                final ModConfigSpec.BooleanValue value = Config.CRAFTERS.get(id);
                // Название хижины — из переводов самой MineColonies
                out.add(new SettingsPayloads.Entry(SettingsPayloads.Kind.TOGGLE, CRAFTER_PREFIX + id,
                    Component.translatable("com.minecolonies.building." + id), value != null && value.get() ? 1 : 0, 0, 1, 1, ""));
            }
        }
        return out;
    }

    /** Заголовок группы; key "group.<id>" — по нему окно помнит, свёрнута ли группа. */
    private static SettingsPayloads.Entry header(final String group)
    {
        return new SettingsPayloads.Entry(SettingsPayloads.Kind.HEADER, "group." + group,
            Component.translatable("craftersahead.gui.settings.group." + group), 0, 0, 0, 0, "");
    }

    private static SettingsPayloads.Entry toggle(final String key, final boolean on)
    {
        return new SettingsPayloads.Entry(SettingsPayloads.Kind.TOGGLE, key,
            Component.translatable("craftersahead.gui.settings." + key), on ? 1 : 0, 0, 1, 1, "");
    }
}
