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
import java.util.List;

/**
 * Сеть для окна «Почему»: регистрирует пакеты и на сервере собирает ответ — той же логикой,
 * что команда /craftersahead why ({@link AheadRequester#explain}). Ничего в колонии не меняет.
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
        // Клавишей — только с планшетом MineColonies (или в креативе), если так в настройках.
        // Проверяем на сервере, чтобы это нельзя было обойти модом на клиенте.
        if (!request.fromHut() && Config.windowNeedsClipboard() && !player.getAbilities().instabuild && !hasClipboard(player))
        {
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.need_clipboard"), true);
            return;
        }
        ctx.reply(collect(player));
    }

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
        return new WhyPayloads.Data(AheadRequester.isAutoEnabled(), rows);
    }
}
