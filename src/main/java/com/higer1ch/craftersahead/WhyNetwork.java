package com.higer1ch.craftersahead;


import com.minecolonies.api.colony.ICitizenData;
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
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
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
        // Версия сети: "3" — окно «Настройки» (0.4.0); "2" — вкладки (0.3.0). Клиент и сервер с разными версиями не соединятся
        final PayloadRegistrar registrar = event.registrar("3");
        SettingsNetwork.register(registrar);
        registrar.playToServer(WhyPayloads.Request.TYPE, WhyPayloads.Request.CODEC, WhyNetwork::onRequest);
        registrar.playToServer(WhyPayloads.SetAuto.TYPE, WhyPayloads.SetAuto.CODEC, WhyNetwork::onSetAuto);
        registrar.playToServer(WhyPayloads.Blacklist.TYPE, WhyPayloads.Blacklist.CODEC, WhyNetwork::onBlacklist);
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
        // now < last — игрок перешёл в другой мир, где время меньше (в одиночной игре таблица общая на всю игру)
        // Клавиша (её можно зажать) — раз в секунду; кнопки (хижина, «назад» из настроек) — до 4 раз в секунду,
        // иначе «назад» сразу после открытия настроек молча не обновлял бы окно. Совсем без лимита нельзя:
        // флаг fromHut присылает клиент, а каждый запрос — полный проход по колонии
        final long minGap = request.fromHut() ? 5 : 20;
        if (last != null && now >= last && now - last < minGap)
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
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not collect data for the Crafters Ahead window", e);
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.error"), true);
        }
    }

    /** Кнопка автоматики: только оператору (как /craftersahead auto on|off), в ответ — обновлённое окно. */
    private static void onSetAuto(final WhyPayloads.SetAuto request, final IPayloadContext ctx)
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
            AheadRequester.setAutoEnabled(request.enabled());
            ctx.reply(collect(player));
        }
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not switch automation from the Crafters Ahead window", e);
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.error"), true);
        }
    }

    /**
     * «Исключения» из окна: только оператору (как /craftersahead blacklist add|remove).
     * Добавляется то, что у игрока в главной руке, — это смотрит сервер, клиенту не верим.
     */
    private static void onBlacklist(final WhyPayloads.Blacklist request, final IPayloadContext ctx)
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
            final String entry;
            if (request.add())
            {
                final ItemStack hand = player.getMainHandItem();
                if (hand.isEmpty())
                {
                    player.displayClientMessage(Component.translatable("craftersahead.gui.blacklist.hand_empty"), true);
                    return;
                }
                entry = BuiltInRegistries.ITEM.getKey(hand.getItem()).toString();
            }
            else
            {
                entry = request.entry();
            }
            final List<String> list = new ArrayList<>(Config.blacklist());
            final boolean changed = request.add() ? !list.contains(entry) && list.add(entry) : list.remove(entry);
            // В строке над хотбаром — название предмета на языке игрока, а не id (у тега названия нет — пишем сам тег)
            final Component shown = displayName(entry);
            if (!changed)
            {
                player.displayClientMessage(ShowCommand.t(request.add() ? "blacklist.already" : "blacklist.missing", shown), true);
                return;
            }
            Config.BLACKLIST.set(list);
            Config.BLACKLIST.save();
            player.displayClientMessage(ShowCommand.t(request.add() ? "blacklist.added" : "blacklist.removed", shown), true);
            ctx.reply(collect(player));
        }
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not change the blacklist from the Crafters Ahead window", e);
            player.displayClientMessage(Component.translatable("craftersahead.gui.why.error"), true);
        }
    }

    /** Название записи для сообщения: у предмета — его имя (переводится на клиенте), у тега и неизвестного id — как есть. */
    private static Component displayName(final String entry)
    {
        final ResourceLocation id = entry.startsWith("#") ? null : ResourceLocation.tryParse(entry);
        return id == null
            ? Component.literal(entry)
            : BuiltInRegistries.ITEM.getOptional(id).map(item -> (Component) item.getDescription()).orElse(Component.literal(entry));
    }

    /** Вкладка «Исключения»: каждая запись чёрного списка с иконкой (у тега — первый его предмет). */
    private static List<WhyPayloads.Row> collectBlacklist()
    {
        final List<WhyPayloads.Row> rows = new ArrayList<>();
        for (final String entry : Config.blacklist())
        {
            ItemStack icon = ItemStack.EMPTY;
            if (entry.startsWith("#"))
            {
                final ResourceLocation tag = ResourceLocation.tryParse(entry.substring(1));
                if (tag != null)
                {
                    icon = BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM, tag))
                        .flatMap(set -> set.stream().findFirst())
                        .map(holder -> new ItemStack(holder.value()))
                        .orElse(ItemStack.EMPTY);
                }
            }
            else
            {
                final ResourceLocation id = ResourceLocation.tryParse(entry);
                if (id != null)
                {
                    icon = BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
                }
            }
            rows.add(WhyPayloads.Row.entry(icon, entry));
        }
        if (rows.isEmpty())
        {
            rows.add(WhyPayloads.Row.note(Component.translatable("craftersahead.gui.blacklist.empty")));
        }
        return rows;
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
            return new WhyPayloads.Data(AheadRequester.isAutoEnabled(), ShowCommand.isOp(player), rows, rows, collectBlacklist());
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
            rows.add(WhyPayloads.Row.builder(builderTitle(colony, builder.getPosition())));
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
        return new WhyPayloads.Data(AheadRequester.isAutoEnabled(), ShowCommand.isOp(player), limit(rows), limit(collectOrders(colony)),
            limit(collectBlacklist()));
    }

    /** Вкладка «Заказано»: активные заказы мода (как /craftersahead list), сгруппированные по строителям. */
    private static List<WhyPayloads.Row> collectOrders(final IColony colony)
    {
        final List<WhyPayloads.Row> rows = new ArrayList<>();
        final List<OurRequests.OurEntry> entries = OurRequests.listOurs(colony);
        if (entries.isEmpty())
        {
            rows.add(WhyPayloads.Row.note(ShowCommand.t("list.none")));
            return rows;
        }
        // listOurs отсортирован от старых к новым — строители идут в порядке своего самого старого заказа
        final Map<BlockPos, List<OurRequests.OurEntry>> byBuilder = new LinkedHashMap<>();
        for (final OurRequests.OurEntry e : entries)
        {
            byBuilder.computeIfAbsent(e.builder(), k -> new ArrayList<>()).add(e);
        }
        final long timeout = Config.requestTimeoutTicks();
        for (final Map.Entry<BlockPos, List<OurRequests.OurEntry>> group : byBuilder.entrySet())
        {
            rows.add(WhyPayloads.Row.builder(builderTitle(colony, group.getKey())));
            for (final OurRequests.OurEntry e : group.getValue())
            {
                final Component crafter = e.crafter() == null
                    ? Component.translatable("craftersahead.gui.orders.nobody")
                    : Component.literal("§6").append(Component.translatable(e.crafter().getBuildingDisplayName()));
                final Object left = timeout <= 0 ? "" : ShowCommand.t("list.timeout", Math.max(0, (timeout - e.ageTicks()) / 1200));
                rows.add(WhyPayloads.Row.item(e.stack(), e.count(),
                    Component.translatable("craftersahead.gui.orders.entry", crafter, e.ageTicks() / 1200, left)));
            }
        }
        return rows;
    }

    /** Заголовок строителя: «Хижина → что строит» (у шахты и без заказа — только хижина, у снесённой — координаты). */
    private static Component builderTitle(final IColony colony, final BlockPos pos)
    {
        if (!(colony.getServerBuildingManager().getBuilding(pos) instanceof AbstractBuildingStructureBuilder builder))
        {
            return Component.literal(pos.toShortString());
        }
        final Component hut = hutName(builder);
        if (!builder.hasWorkOrder())
        {
            return hut;
        }
        final Component order = builder.getWorkOrder().getDisplayName();
        // У шахты MineColonies называет заказ путём к схеме (infrastructure/mineshafts/...) — его не показываем
        return order.getString().contains("/") ? hut : Component.translatable("craftersahead.gui.why.builder", hut, order);
    }

    /**
     * Чем отличить одну хижину строителя от другой: своё имя хижины (если игрок его задал), иначе имя строителя,
     * иначе — общее «Хижина строителя». Раньше всегда было общее название, и несколько хижин не различались (04.12).
     */
    private static Component hutName(final AbstractBuildingStructureBuilder builder)
    {
        final String custom = builder.getCustomName();
        if (!custom.isBlank())
        {
            return Component.literal(custom);
        }
        for (final ICitizenData citizen : builder.getAllAssignedCitizen())
        {
            if (citizen != null && !citizen.getName().isBlank())
            {
                return Component.literal(citizen.getName());
            }
        }
        return Component.translatable(builder.getBuildingDisplayName());
    }

    /** Не больше MAX_ROWS строк, остальное — одной строкой «…и ещё N». */
    private static List<WhyPayloads.Row> limit(final List<WhyPayloads.Row> rows)
    {
        if (rows.size() <= MAX_ROWS)
        {
            return rows;
        }
        final List<WhyPayloads.Row> cut = new ArrayList<>(rows.subList(0, MAX_ROWS));
        cut.add(WhyPayloads.Row.note(Component.translatable("craftersahead.gui.why.more", rows.size() - MAX_ROWS)));
        return cut;
    }
}
