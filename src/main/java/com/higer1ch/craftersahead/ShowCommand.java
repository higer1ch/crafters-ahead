package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import com.minecolonies.core.colony.buildings.utils.BuildingBuilderResource;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import java.util.ArrayList;
import java.util.List;
import net.minecraftforge.common.ForgeConfigSpec;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Команда /craftersahead show — пишет в чат, какие ресурсы нужны строителям колонии.
 * Только читает данные, ничего в колонии не меняет.
 */
public class ShowCommand
{
    /** Сообщение из lang-файла (assets/craftersahead/lang): ключ craftersahead.cmd.<key>. */
    static MutableComponent t(final String key, final Object... args)
    {
        return Component.translatable("craftersahead.cmd." + key, args);
    }

    /** «вкл» / «выкл» на языке игрока. */
    private static MutableComponent onOff(final boolean on)
    {
        return t(on ? "on" : "off");
    }

    /**
     * Обёртка для каждой команды. Мод опирается на внутренние классы MineColonies: если обновление MineColonies
     * их поменяло, Java бросает LinkageError, а его Minecraft в командах не ловит (ловит только Exception) —
     * упал бы весь сервер. С обёрткой команда пишет ошибку в чат и в лог, сервер работает дальше.
     */
    private static Command<CommandSourceStack> guard(final Command<CommandSourceStack> command)
    {
        return ctx -> {
            try
            {
                return command.run(ctx);
            }
            catch (final LinkageError e)
            {
                CraftersAhead.LOGGER.error("Crafters Ahead command failed: MineColonies probably changed in a way this version "
                    + "doesn't support. Please report it at https://github.com/higer1ch/crafters-ahead/issues", e);
                ctx.getSource().sendFailure(t("broken_by_update"));
                return 0;
            }
        };
    }

    public static void register(final CommandDispatcher<CommandSourceStack> dispatcher)
    {
        dispatcher.register(
          Commands.literal("craftersahead")
            .executes(guard(ShowCommand::show)) // просто /craftersahead — то же, что show
            .then(Commands.literal("show").executes(guard(ShowCommand::show)))
            .then(Commands.literal("request").requires(ShowCommand::isOp).executes(guard(ShowCommand::request))
                    .then(Commands.argument("item", ResourceLocationArgument.id())
                            .suggests((c, b) -> SharedSuggestionProvider.suggestResource(BuiltInRegistries.ITEM.keySet(), b))
                            .executes(guard(c -> requestCustom(c, ResourceLocationArgument.getId(c, "item"), 1)))
                            .then(Commands.argument("count", IntegerArgumentType.integer(1, 4096))
                                    .executes(guard(c -> requestCustom(c, ResourceLocationArgument.getId(c, "item"), IntegerArgumentType.getInteger(c, "count")))))))
            .then(Commands.literal("auto")
                    .executes(guard(ShowCommand::autoStatus))
                    .then(Commands.literal("on").requires(ShowCommand::isOp).executes(guard(c -> autoSet(c, true))))
                    .then(Commands.literal("off").requires(ShowCommand::isOp).executes(guard(c -> autoSet(c, false)))))
            .then(Commands.literal("debug").requires(ShowCommand::isOp)
                    // Без on/off — показать, включён ли лог (раньше голое «debug» давало «неполная команда»)
                    .executes(guard(c -> {
                        c.getSource().sendSystemMessage(t("debug", onOff(RequestTrace.isDebug())));
                        return 1;
                    }))
                    .then(Commands.literal("on").executes(guard(c -> debugSet(c, true))))
                    .then(Commands.literal("off").executes(guard(c -> debugSet(c, false)))))
            .then(Commands.literal("config")
                    .executes(guard(ShowCommand::configShow))
                    .then(Commands.literal("interval").requires(ShowCommand::isOp)
                            .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
                                    .executes(guard(c -> configSet(c, Config.CHECK_INTERVAL_SECONDS, IntegerArgumentType.getInteger(c, "seconds"))))))
                    .then(Commands.literal("cooldown").requires(ShowCommand::isOp)
                            .then(Commands.argument("seconds", IntegerArgumentType.integer(0, 3600))
                                    .executes(guard(c -> configSet(c, Config.REREQUEST_COOLDOWN_SECONDS, IntegerArgumentType.getInteger(c, "seconds"))))))
                    .then(Commands.literal("max").requires(ShowCommand::isOp)
                            .then(Commands.argument("count", IntegerArgumentType.integer(1, 10))
                                    .executes(guard(c -> configSet(c, Config.MAX_ACTIVE_PER_BUILDER, IntegerArgumentType.getInteger(c, "count"))))))
                    .then(Commands.literal("reserve").requires(ShowCommand::isOp)
                            .then(Commands.argument("count", IntegerArgumentType.integer(0, 10000))
                                    .executes(guard(c -> configSet(c, Config.RESERVE, IntegerArgumentType.getInteger(c, "count"))))))
                    .then(Commands.literal("delivery").requires(ShowCommand::isOp)
                            .then(Commands.literal("on").executes(guard(c -> configSetBool(c, Config.PRE_DELIVERY, true))))
                            .then(Commands.literal("off").executes(guard(c -> configSetBool(c, Config.PRE_DELIVERY, false)))))
                    .then(Commands.literal("slots").requires(ShowCommand::isOp)
                            .then(Commands.argument("count", IntegerArgumentType.integer(0, 54))
                                    .executes(guard(c -> configSet(c, Config.FREE_SLOT_RESERVE, IntegerArgumentType.getInteger(c, "count"))))))
                    .then(Commands.literal("couriers").requires(ShowCommand::isOp)
                            .then(Commands.argument("tasks", IntegerArgumentType.integer(1, 50))
                                    .executes(guard(c -> configSet(c, Config.COURIER_BUSY_TASKS, IntegerArgumentType.getInteger(c, "tasks"))))))
                    .then(Commands.literal("mines").requires(ShowCommand::isOp)
                            .then(Commands.literal("on").executes(guard(c -> configSetBool(c, Config.INCLUDE_MINES, true))))
                            .then(Commands.literal("off").executes(guard(c -> configSetBool(c, Config.INCLUDE_MINES, false)))))
                    .then(Commands.literal("crafter").requires(ShowCommand::isOp)
                            .then(Commands.argument("building", StringArgumentType.word())
                                    .suggests((c, b) -> SharedSuggestionProvider.suggest(Config.CRAFTERS.keySet(), b))
                                    .then(Commands.literal("on").executes(guard(c -> crafterSet(c, StringArgumentType.getString(c, "building"), true))))
                                    .then(Commands.literal("off").executes(guard(c -> crafterSet(c, StringArgumentType.getString(c, "building"), false))))))
                    .then(Commands.literal("timeout").requires(ShowCommand::isOp)
                            .then(Commands.argument("minutes", IntegerArgumentType.integer(0, 600))
                                    .executes(guard(c -> configSet(c, Config.REQUEST_TIMEOUT_MINUTES, IntegerArgumentType.getInteger(c, "minutes")))))))
            .then(Commands.literal("blacklist")
                    .executes(guard(ShowCommand::blacklistShow))
                    .then(Commands.literal("add").requires(ShowCommand::isOp)
                            .then(Commands.argument("item", StringArgumentType.greedyString())
                                    .suggests((c, b) -> SharedSuggestionProvider.suggestResource(BuiltInRegistries.ITEM.keySet(), b))
                                    .executes(guard(c -> blacklistChange(c, StringArgumentType.getString(c, "item"), true)))))
                    .then(Commands.literal("remove").requires(ShowCommand::isOp)
                            .then(Commands.argument("item", StringArgumentType.greedyString())
                                    .suggests((c, b) -> SharedSuggestionProvider.suggest(Config.blacklist().stream().map(String::valueOf), b))
                                    .executes(guard(c -> blacklistChange(c, StringArgumentType.getString(c, "item"), false))))))
            .then(Commands.literal("list").executes(guard(ShowCommand::list)))
            .then(Commands.literal("bench").requires(ShowCommand::isCreativeOrConsole).executes(guard(ShowCommand::bench))
                    .then(Commands.literal("on").executes(guard(c -> benchSet(c, true))))
                    .then(Commands.literal("off").executes(guard(c -> benchSet(c, false))))
                    .then(Commands.literal("reset").executes(guard(c -> {
                        BenchTracker.reset();
                        c.getSource().sendSystemMessage(t("bench.reset"));
                        return 1;
                    }))))
            .then(Commands.literal("why").executes(guard(ShowCommand::why)))
            .then(Commands.literal("help").executes(guard(ShowCommand::help))));
    }

    /** /craftersahead why — почему автоматика сейчас (не) заказывает каждый предмет. Ничего не создаёт. */
    private static int why(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack source = ctx.getSource();
        final IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(source.getLevel(), BlockPos.containing(source.getPosition()));
        if (colony == null)
        {
            source.sendFailure(t("not_in_colony"));
            return 0;
        }
        if (!AheadRequester.isAutoEnabled())
        {
            source.sendSystemMessage(t("why.auto_off"));
        }
        int builders = 0;
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (!(building instanceof AbstractBuildingStructureBuilder builder) || !builder.hasWorkOrder())
            {
                continue;
            }
            builders++;
            source.sendSystemMessage(t("builder_header", Component.translatable(builder.getBuildingDisplayName()),
                                       builder.getPosition().toShortString(), builder.getWorkOrder().getDisplayName()));
            AheadRequester.explain(colony, builder, new AheadRequester.Reporter()
            {
                @Override
                public void builder(final Component reason)
                {
                    source.sendSystemMessage(Component.literal("  ").append(reason));
                }

                @Override
                public void item(final ItemStack stack, final int amount, final Component verdict)
                {
                    source.sendSystemMessage(Component.literal("  " + amount + " × ").append(stack.getHoverName())
                                               .append(Component.literal("§r: ")).append(verdict));
                }
            });
        }
        if (builders == 0)
        {
            source.sendSystemMessage(t("no_orders"));
        }
        return builders;
    }

    /** /craftersahead help — краткая справка по командам. */
    private static int help(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(t("help.title"));
        s.sendSystemMessage(t("help.show"));
        s.sendSystemMessage(t("help.why"));
        s.sendSystemMessage(t("help.list"));
        s.sendSystemMessage(t("help.auto"));
        s.sendSystemMessage(t("help.config"));
        s.sendSystemMessage(t("help.blacklist"));
        s.sendSystemMessage(t("help.request"));
        s.sendSystemMessage(t("help.request_item"));
        s.sendSystemMessage(t("help.debug"));
        s.sendSystemMessage(t("help.bench"));
        return 1;
    }

    /** /craftersahead blacklist — показать чёрный список. */
    private static int blacklistShow(final CommandContext<CommandSourceStack> ctx)
    {
        final List<? extends String> list = Config.blacklist();
        ctx.getSource().sendSystemMessage(t("blacklist.title", list.size()));
        ctx.getSource().sendSystemMessage(list.isEmpty() ? t("blacklist.empty") : Component.literal("  " + String.join(", ", list)));
        return list.size();
    }

    /** /craftersahead blacklist add|remove <предмет> — изменить список и сохранить в файл. */
    private static int blacklistChange(final CommandContext<CommandSourceStack> ctx, final String raw, final boolean add)
    {
        final CommandSourceStack source = ctx.getSource();
        if (!Config.SPEC.isLoaded())
        {
            source.sendFailure(t("config_not_loaded"));
            return 0;
        }
        String entry = raw.trim();
        // Разрешаем писать коротко: "diamond" → "minecraft:diamond"
        if (!entry.contains(":"))
        {
            entry = (entry.startsWith("#") ? "#minecraft:" + entry.substring(1) : "minecraft:" + entry);
        }
        if (add && !entry.startsWith("#"))
        {
            final ResourceLocation id = ResourceLocation.tryParse(entry);
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id))
            {
                source.sendFailure(t("no_such_item", entry));
                return 0;
            }
        }

        final List<String> list = new ArrayList<>(Config.blacklist());
        final boolean changed = add ? !list.contains(entry) && list.add(entry) : list.remove(entry);
        if (!changed)
        {
            source.sendFailure(t(add ? "blacklist.already" : "blacklist.missing", entry));
            return 0;
        }
        Config.BLACKLIST.set(list);
        Config.BLACKLIST.save();
        source.sendSystemMessage(t(add ? "blacklist.added" : "blacklist.removed", entry));
        return blacklistShow(ctx);
    }

    /**
     * Менять что-либо может оператор (уровень прав 2, как у /gamerule) или хозяин одиночного мира —
     * даже если читы выключены (иначе в своём же мире нельзя было бы выключить автоматику).
     */
    private static boolean isOp(final CommandSourceStack source)
    {
        if (source.hasPermission(2))
        {
            return true;
        }
        final ServerPlayer player = source.getPlayer();
        return player != null && source.getServer().isSingleplayerOwner(player.getGameProfile());
    }

    /** То же правило для игрока, нажавшего кнопку в окне. */
    static boolean isOp(final ServerPlayer player)
    {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    /** bench — инструмент замеров: только игроку в творческом режиме и консоли сервера. */
    private static boolean isCreativeOrConsole(final CommandSourceStack source)
    {
        final ServerPlayer player = source.getPlayer();
        return player == null || player.isCreative();
    }

    /** /craftersahead list — активные заказы мода в колонии, где стоит игрок (замена метки «»» в окнах MineColonies). */
    private static int list(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack source = ctx.getSource();
        final IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(source.getLevel(), BlockPos.containing(source.getPosition()));
        if (colony == null)
        {
            source.sendFailure(t("not_in_colony"));
            return 0;
        }
        final List<OurRequests.OurEntry> entries = OurRequests.listOurs(colony);
        if (entries.isEmpty())
        {
            source.sendSystemMessage(t("list.none"));
            return 0;
        }
        source.sendSystemMessage(t("list.title", entries.size()));
        final long timeout = Config.requestTimeoutTicks();
        for (final OurRequests.OurEntry e : entries)
        {
            final Object crafter = e.crafter() == null ? "" : t("list.crafter", Component.translatable(e.crafter().getBuildingDisplayName()));
            final Object left = timeout <= 0 ? "" : t("list.timeout", Math.max(0, (timeout - e.ageTicks()) / 1200));
            source.sendSystemMessage(t("list.entry", e.count(), e.stack().getHoverName(), e.builder().toShortString(),
              e.ageTicks() / 1200, crafter, left));
        }
        return entries.size();
    }

    /** /craftersahead config — показать все настройки. */
    private static int configShow(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack source = ctx.getSource();
        if (!Config.SPEC.isLoaded())
        {
            source.sendFailure(t("config_not_loaded"));
            return 0;
        }
        source.sendSystemMessage(t("config.title"));
        source.sendSystemMessage(t("config.auto", onOff(Config.AUTO_ENABLED.get())));
        source.sendSystemMessage(t("config.interval", Config.CHECK_INTERVAL_SECONDS.get()));
        source.sendSystemMessage(t("config.cooldown", Config.REREQUEST_COOLDOWN_SECONDS.get()));
        source.sendSystemMessage(t("config.max", Config.MAX_ACTIVE_PER_BUILDER.get()));
        source.sendSystemMessage(t("config.reserve", Config.RESERVE.get()));
        source.sendSystemMessage(t("config.mines", onOff(Config.INCLUDE_MINES.get())));
        source.sendSystemMessage(t("config.delivery", onOff(Config.PRE_DELIVERY.get())));
        source.sendSystemMessage(t("config.slots", Config.FREE_SLOT_RESERVE.get()));
        source.sendSystemMessage(t("config.couriers", Config.COURIER_BUSY_TASKS.get()));
        final List<String> off = new ArrayList<>();
        Config.CRAFTERS.forEach((id, v) -> { if (!v.get()) off.add(id); });
        source.sendSystemMessage(t("config.disabled", off.isEmpty() ? t("config.disabled_none") : Component.literal("§c" + String.join(", ", off))));
        source.sendSystemMessage(t("config.timeout", Config.REQUEST_TIMEOUT_MINUTES.get()));
        source.sendSystemMessage(t("config.blacklist", Config.BLACKLIST.get().size()));
        return 1;
    }

    /** /craftersahead config <параметр> <значение> — изменить и сохранить в serverconfig/craftersahead-server.toml мира. */
    private static int configSet(final CommandContext<CommandSourceStack> ctx, final ForgeConfigSpec.IntValue value, final int newValue)
    {
        if (!Config.SPEC.isLoaded())
        {
            ctx.getSource().sendFailure(t("config_not_loaded"));
            return 0;
        }
        value.set(newValue);
        value.save();
        return configShow(ctx);
    }

    /** /craftersahead bench — замеры для сравнения «с модом / без мода» (то же пишется в лог строками [bench]). */
    private static int bench(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack s = ctx.getSource();
        s.sendSystemMessage(t("bench.title", onOff(Config.autoEnabled())));
        s.sendSystemMessage(t("bench.state", onOff(BenchTracker.isEnabled())));
        final List<String> cur = BenchTracker.current();
        s.sendSystemMessage(t("bench.running", cur.isEmpty() ? t("bench.none") : ""));
        cur.forEach(l -> s.sendSystemMessage(Component.literal("  " + l)));
        s.sendSystemMessage(t("bench.finished", BenchTracker.FINISHED.isEmpty() ? t("bench.none") : ""));
        BenchTracker.FINISHED.forEach(l -> s.sendSystemMessage(Component.literal("  " + l)));
        return 1;
    }

    /** /craftersahead bench on|off — включить или выключить замеры (по умолчанию выключены). */
    private static int benchSet(final CommandContext<CommandSourceStack> ctx, final boolean on)
    {
        BenchTracker.setEnabled(on);
        return bench(ctx);
    }

    /** /craftersahead config crafter <здание> on|off — разрешить/запретить заказывать у этого ремесленника. */
    private static int crafterSet(final CommandContext<CommandSourceStack> ctx, final String id, final boolean allowed)
    {
        final ForgeConfigSpec.BooleanValue value = Config.CRAFTERS.get(id);
        if (value == null)
        {
            ctx.getSource().sendFailure(t("no_such_crafter", id, String.join(", ", Config.CRAFTERS.keySet())));
            return 0;
        }
        return configSetBool(ctx, value, allowed);
    }

    /** /craftersahead config mines on|off — то же, что configSet, для включателей. */
    private static int configSetBool(final CommandContext<CommandSourceStack> ctx, final ForgeConfigSpec.BooleanValue value, final boolean newValue)
    {
        if (!Config.SPEC.isLoaded())
        {
            ctx.getSource().sendFailure(t("config_not_loaded"));
            return 0;
        }
        value.set(newValue);
        value.save();
        return configShow(ctx);
    }

    /** /craftersahead debug on|off — подробный лог [trace] о каждом нашем запросе (в logs/latest.log). */
    private static int debugSet(final CommandContext<CommandSourceStack> ctx, final boolean enabled)
    {
        RequestTrace.setDebug(enabled);
        ctx.getSource().sendSystemMessage(t("debug", onOff(enabled)));
        return 1;
    }

    private static int show(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack source = ctx.getSource();
        final Vec3 p = source.getPosition();
        final BlockPos pos = BlockPos.containing(p);

        // 1. Находим колонию, в которой стоит игрок
        final IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(source.getLevel(), pos);
        if (colony == null)
        {
            source.sendFailure(t("not_in_colony"));
            return 0;
        }

        int buildersWithOrder = 0;

        // 2. Перебираем все здания колонии и оставляем только строителей
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (!(building instanceof AbstractBuildingStructureBuilder builder) || !builder.hasWorkOrder())
            {
                continue;
            }
            buildersWithOrder++;

            // getBuildingDisplayName() отдаёт ключ перевода, поэтому оборачиваем в translatable
            source.sendSystemMessage(t("builder_header", Component.translatable(builder.getBuildingDisplayName()),
                                       builder.getPosition().toShortString(), builder.getWorkOrder().getDisplayName()));

            // 3. Выводим список нужных ресурсов
            if (builder.getNeededResources().isEmpty())
            {
                source.sendSystemMessage(t("show.not_counted"));
                continue;
            }
            for (final BuildingBuilderResource res : builder.getNeededResources().values())
            {
                final MutableComponent line = Component.literal("  " + res.getAmount() + " × ").append(res.getItemStack().getHoverName());
                final IBuilding crafter = ColonyCrafters.findCrafter(colony, res.getItemStack(), false);
                if (crafter != null)
                {
                    line.append(Component.literal(" §e← ")).append(Component.translatable(crafter.getBuildingDisplayName()));
                    if (Config.isBlacklisted(res.getItemStack()) || ColonyCrafters.usesBlacklistedIngredient(crafter, res.getItemStack()))
                    {
                        line.append(t("show.blacklisted"));
                    }
                    else
                    {
                        final ItemStack scarce = ColonyCrafters.findReserveViolation(colony, crafter, res.getItemStack(), res.getAmount());
                        if (scarce != null)
                        {
                            line.append(t("show.low_stock", scarce.getHoverName(), Config.reserve()));
                        }
                    }
                }
                source.sendSystemMessage(line);
            }
        }

        if (buildersWithOrder == 0)
        {
            source.sendSystemMessage(t("no_orders"));
        }
        return buildersWithOrder;
    }

    /**
     * /craftersahead request — создаёт ОДИН запрос «на опережение» от имени строителя
     * (вручную, без проверки занятости ремесленника). Логика — в AheadRequester.
     */
    private static int request(final CommandContext<CommandSourceStack> ctx)
    {
        final CommandSourceStack source = ctx.getSource();
        final IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(source.getLevel(), BlockPos.containing(source.getPosition()));
        if (colony == null)
        {
            source.sendFailure(t("not_in_colony"));
            return 0;
        }

        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (!(building instanceof AbstractBuildingStructureBuilder builder) || !builder.hasWorkOrder())
            {
                continue;
            }
            final AheadRequester.Created created = AheadRequester.tryRequest(colony, builder, false);
            if (created != null)
            {
                // crafter == null — доставка заранее: запрос выполнит склад
                source.sendSystemMessage(t("request.created", created.count(), created.stack().getHoverName(),
                                           created.crafter() == null
                                             ? t("request.warehouse")
                                             : Component.translatable(created.crafter().getBuildingDisplayName())));
                return 1;
            }
        }

        source.sendSystemMessage(t("request.nothing"));
        return 0;
    }

    /** /craftersahead request <предмет> [кол-во] — тестовый запрос от ближайшего строителя со стройкой (для проверки таймаута). */
    private static int requestCustom(final CommandContext<CommandSourceStack> ctx, final ResourceLocation id, final int count)
    {
        final CommandSourceStack source = ctx.getSource();
        final BlockPos here = BlockPos.containing(source.getPosition());
        final IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(source.getLevel(), here);
        if (colony == null)
        {
            source.sendFailure(t("not_in_colony"));
            return 0;
        }
        final var item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null || item == net.minecraft.world.item.Items.AIR)
        {
            source.sendFailure(t("no_such_item", id.toString()));
            return 0;
        }
        AbstractBuildingStructureBuilder nearest = null;
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (building instanceof AbstractBuildingStructureBuilder builder && builder.hasWorkOrder() && AheadRequester.isEligible(builder)
                  &&(nearest == null || builder.getPosition().distSqr(here) < nearest.getPosition().distSqr(here)))
            {
                nearest = builder;
            }
        }
        if (nearest == null)
        {
            source.sendFailure(t("request.no_builder"));
            return 0;
        }
        final ItemStack stack = new ItemStack(item);
        if (!AheadRequester.requestCustom(colony, nearest, stack, count))
        {
            source.sendFailure(t("request.failed"));
            return 0;
        }
        source.sendSystemMessage(t("request.test", count, stack.getHoverName(), nearest.getPosition().toShortString(),
                                   Config.REQUEST_TIMEOUT_MINUTES.get()));
        return 1;
    }

    /** /craftersahead auto — показать статус автоматики. */
    private static int autoStatus(final CommandContext<CommandSourceStack> ctx)
    {
        ctx.getSource().sendSystemMessage(t("auto.status", onOff(AheadRequester.isAutoEnabled()), OurRequests.countActive(),
                                                              Config.checkIntervalTicks() / 20, RequestTrace.isDebug() ? t("auto.trace") : ""));
        return 1;
    }

    /** /craftersahead auto on|off */
    private static int autoSet(final CommandContext<CommandSourceStack> ctx, final boolean enabled)
    {
        AheadRequester.setAutoEnabled(enabled);
        return autoStatus(ctx);
    }
}
