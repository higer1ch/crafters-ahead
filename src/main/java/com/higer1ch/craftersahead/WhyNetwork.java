package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.items.ModItems;
import net.minecraft.world.item.Item;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.List;

/**
 * Сеть для окна «Заказы наперёд»: регистрирует пакеты и на сервере собирает ответ — той же логикой,
 * что команда /craftersahead why ({@link AheadRequester#explain}). Запросов не создаёт (только чистит
 * у себя в памяти записи об уже закрытых запросах — как и сама команда).
 */
public final class WhyNetwork
{
    private WhyNetwork() {}

    public static void register(final RegisterPayloadHandlersEvent event)
    {
        final PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(WhyPayloads.Request.TYPE, WhyPayloads.Request.CODEC, WhyNetwork::onRequest);
        // Обработчик ответа — на клиенте. Класс окна загружается только когда пакет реально пришёл,
        // а приходит он только клиенту, так что выделенному серверу клиентские классы не нужны.
        registrar.playToClient(WhyPayloads.Data.TYPE, WhyPayloads.Data.CODEC, (data, ctx) -> CraftersAheadClient.openWhy(data));
    }

    private static void onRequest(final WhyPayloads.Request request, final IPayloadContext ctx)
    {
        if (!(ctx.player() instanceof ServerPlayer player))
        {
            return;
        }
        // Не чаще раза в секунду на игрока: зажатая клавиша не должна гонять полный проход по колонии каждый тик
        final long now = player.serverLevel().getGameTime();
        final Long last = LAST_REQUEST.get(player.getUUID());
        if (last != null && now - last < 20)
        {
            return;
        }
        LAST_REQUEST.put(player.getUUID(), now);

        // Клавишей — только с планшетом MineColonies (или в креативе), если так в настройках.
        // Это про погружение, а не защита: «из хижины» сообщает клиент, а те же данные и так
        // даёт команда /craftersahead why.
        if (!request.fromHut() && Config.windowNeedsClipboard() && !player.getAbilities().instabuild && !hasClipboard(player))
        {
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.need_clipboard"), true);
            return;
        }
        // Ошибка в обработчике пакета выкидывает игрока из мира — окно того не стоит
        try
        {
            ctx.reply(collect(player));
        }
        catch (final RuntimeException e)
        {
            CraftersAhead.LOGGER.error("Could not collect data for the Crafters Ahead window", e);
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.error"), true);
        }
    }

    /** Когда игрок последний раз запрашивал окно (игровое время), чтобы не чаще раза в секунду. */
    private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();

    /** Больше строк в один пакет не кладём: огромная колония не должна превысить лимит размера пакета. */
    private static final int MAX_ROWS = 1000;

    private static boolean hasClipboard(final ServerPlayer player)
    {
        final Item clipboard = ModItems.clipboard;
        return clipboard != null && player.getInventory().hasAnyMatching(stack -> stack.is(clipboard));
    }

    /** Строки окна для колонии, в которой стоит игрок. */
    static WhyPayloads.Data collect(final ServerPlayer player)
    {
        final List<WhyPayloads.Row> rows = new ArrayList<>();
        final IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(player.serverLevel(), player.blockPosition());
        if (colony == null)
        {
            rows.add(WhyPayloads.Row.note(ShowCommand.t("not_in_colony")));
            return new WhyPayloads.Data(AheadRequester.isAutoEnabled(), rows);
        }
        // Сначала строители, для которых мод работает, потом выключенные (например, шахты при mines off)
        final List<AbstractBuildingStructureBuilder> builders = new ArrayList<>();
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (building instanceof AbstractBuildingStructureBuilder builder && builder.hasWorkOrder())
            {
                builders.add(builder);
            }
        }
        builders.sort(Comparator.comparing(b -> !AheadRequester.isEligible(b)));

        for (final AbstractBuildingStructureBuilder builder : builders)
        {
            final Component hut = Component.translatable(builder.getBuildingDisplayName());
            final Component order = builder.getWorkOrder().getDisplayName();
            // У шахты MineColonies называет заказ путём к схеме (infrastructure/mineshafts/...) — его не показываем
            rows.add(WhyPayloads.Row.builder(order.getString().contains("/")
                ? hut
                : Component.translatable("craftersahead.gui.why.builder", hut, order)));
            AheadRequester.explain(colony, builder, new AheadRequester.Reporter()
            {
                @Override
                public void builder(final Component reason)
                {
                    rows.add(WhyPayloads.Row.note(reason));
                }

                @Override
                public void item(final ItemStack stack, final int amount, final Component verdict)
                {
                    rows.add(WhyPayloads.Row.item(stack, amount, verdict));
                }
            });
        }
        if (rows.isEmpty())
        {
            rows.add(WhyPayloads.Row.note(ShowCommand.t("no_orders")));
        }
        if (rows.size() > MAX_ROWS)
        {
            final int hidden = rows.size() - MAX_ROWS;
            final List<WhyPayloads.Row> cut = new ArrayList<>(rows.subList(0, MAX_ROWS));
            cut.add(WhyPayloads.Row.note(Component.translatable("craftersahead.gui.why.more", hidden)));
            return new WhyPayloads.Data(AheadRequester.isAutoEnabled(), cut);
        }
        return new WhyPayloads.Data(AheadRequester.isAutoEnabled(), rows);
    }
}
