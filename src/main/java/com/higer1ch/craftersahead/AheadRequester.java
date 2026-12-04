package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.requestable.IDeliverable;
import com.minecolonies.api.colony.requestsystem.requestable.Stack;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.util.ItemStackUtils;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import com.minecolonies.core.colony.buildings.utils.BuildingBuilderResource;
import com.minecolonies.core.colony.buildings.workerbuildings.BuildingMiner;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Общая логика «запросов на опережение»: и для команды /craftersahead request, и для автоматики по таймеру.
 * Запросы создаются от имени строителя — обычные запросы MineColonies, их выполняет ремесленник, а везёт курьер.
 * <p>
 * Учёт своих заказов — в {@link OurRequests}, вопросы к колонии (кто крафтит, запасы, резерв) — в {@link ColonyCrafters},
 * диагностический лог — в {@link RequestTrace}. Здесь — только решение, что заказать, и таймер.
 */
public final class AheadRequester
{
    // Интервал проверки, защита от повторов и лимит запросов — в настройках (Config.java)

    private static int tickCounter = 0;

    /** Что получилось при попытке создать запрос (для сообщения в чат / лог). */
    public record Created(ItemStack stack, int count, IBuilding crafter) {}

    private AheadRequester() {}

    // ---------------------------------------------------------------- автоматика

    public static boolean isAutoEnabled()
    {
        return Config.autoEnabled();
    }

    /** Включить/выключить автоматику и сохранить это в файл настроек мира. */
    public static void setAutoEnabled(final boolean enabled)
    {
        if (Config.SPEC.isLoaded())
        {
            Config.AUTO_ENABLED.set(enabled);
            Config.AUTO_ENABLED.save();
        }
    }

    /** Вызывается NeoForge каждый серверный тик (20 раз в секунду). Работаем раз в Config.checkIntervalTicks(). */
    public static void onServerTick(final ServerTickEvent.Post event)
    {
        if (brokenByUpdate)
        {
            return;
        }
        try
        {
            tick();
        }
        catch (final LinkageError e)
        {
            // Мод опирается на внутренние классы MineColonies (core.*). Если обновление MineColonies их поменяло,
            // Java бросает LinkageError (NoSuchMethodError, NoClassDefFoundError…) — без этого упал бы весь сервер.
            // Выключаемся до перезапуска сервера (настройку auto в файле не трогаем) и пишем в лог один раз.
            brokenByUpdate = true;
            CraftersAhead.LOGGER.error("Crafters Ahead turned itself off until the server restarts: MineColonies probably changed "
                + "in a way this version doesn't support. Please report it at https://github.com/higer1ch/crafters-ahead/issues", e);
        }
        catch (final RuntimeException e)
        {
            // Любая другая ошибка в тике иначе уронила бы весь сервер. Разовая — пишем в лог и пробуем в следующий тик
            // (не чаще раза в минуту, чтобы повторяющаяся ошибка не забила лог)
            final long now = System.currentTimeMillis();
            if (now - lastTickErrorLog > 60_000)
            {
                lastTickErrorLog = now;
                CraftersAhead.LOGGER.error("Crafters Ahead: error in the server tick, skipped", e);
            }
        }
    }

    /** Когда последний раз писали в лог ошибку тика (см. onServerTick). */
    private static long lastTickErrorLog;

    /** true — словили LinkageError (см. onServerTick), автоматика выключена до перезапуска сервера. */
    private static boolean brokenByUpdate = false;

    private static void tick()
    {
        // Замеры для сравнения «с модом / без мода» (только если включены командой bench on)
        try
        {
            BenchTracker.tick();
        }
        catch (final Exception e)
        {
            CraftersAhead.LOGGER.error("Crafters Ahead: benchmark tracking error", e);
        }

        // Диагностика (только если включена): раз в секунду записываем, что происходит с нашими запросами
        RequestTrace.tick();

        if (!Config.autoEnabled() || ++tickCounter < Config.checkIntervalTicks())
        {
            return;
        }
        tickCounter = 0;

        for (final IColony colony : IColonyManager.getInstance().getAllColonies())
        {
            // Неактивная колония (никого рядом, чанки выгружены) — не трогаем
            if (!colony.isActive())
            {
                continue;
            }
            final List<AbstractBuildingStructureBuilder> builders = new ArrayList<>();
            for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
            {
                if (building instanceof AbstractBuildingStructureBuilder builder && builder.hasWorkOrder())
                {
                    builders.add(builder);
                }
            }
            // Наши заказы строителям, у которых стройки больше нет, — отменить (иначе их никто не проверяет)
            try
            {
                OurRequests.cancelOrphans(colony, builders.stream().map(IBuilding::getPosition).collect(Collectors.toSet()));
            }
            catch (final Exception e)
            {
                CraftersAhead.LOGGER.error("Crafters Ahead: error while cancelling requests of builders without a build", e);
            }
            if (builders.isEmpty())
            {
                continue;
            }
            // Порядок: сначала стройка, что выше в списке заказов ратуши (там больше priority — так сортирует
            // сама MineColonies, IWorkOrder.WORK_ORDER_COMPARATOR). При равном — «кто дольше ждал, тот первый»:
            // свободного ремесленника получает строитель, которому мы дольше всех ничего не заказывали
            // (раньше был круг со сдвигом — лотерея: в тесте 5 «нарута» 4 раза подряд остался без ремесленника).
            builders.sort(Comparator.comparingInt(AheadRequester::workOrderPriority).reversed()
              .thenComparingLong(b -> OurRequests.LAST_SERVED.getOrDefault(new OurRequests.BuilderKey(colony.getID(), b.getPosition()), Long.MIN_VALUE)));

            for (final AbstractBuildingStructureBuilder builder : builders)
            {
                try
                {
                    final Created created = tryRequest(colony, builder, true);
                    if (created != null)
                    {
                        OurRequests.LAST_SERVED.put(new OurRequests.BuilderKey(colony.getID(), builder.getPosition()), colony.getWorld().getGameTime());
                        BenchTracker.onOurRequest(colony, builder.getPosition());
                        CraftersAhead.LOGGER.info("[auto] colony '{}' (#{}), builder {}: requested {} x {} ({})",
                          colony.getName(), colony.getID(), builder.getPosition().toShortString(),
                          created.count(), created.stack().getHoverName().getString(),
                          created.crafter() == null ? "pre-delivery from the warehouse" : "crafter: " + created.crafter().getBuildingDisplayName());
                    }
                }
                catch (final Exception e)
                {
                    // Ошибка в одном строителе не должна ломать весь сервер
                    CraftersAhead.LOGGER.error("Crafters Ahead: error while processing builder {}", builder.getPosition(), e);
                }
            }
        }
    }

    /** Приоритет текущего заказа строителя в ратуше (0, если заказа нет). */
    private static int workOrderPriority(final AbstractBuildingStructureBuilder builder)
    {
        return builder.hasWorkOrder() && builder.getWorkOrder() != null ? builder.getWorkOrder().getPriority() : 0;
    }

    // ---------------------------------------------------------------- общая логика

    /**
     * Пытается создать ОДИН запрос от имени строителя.
     *
     * @param onlyFreeCrafter true — только если ремесленник сейчас ничего не крафтит (автоматика);
     *                        false — как в ручной команде, занятость не важна
     * @return что запрошено, или null, если запрашивать нечего
     */
    public static Created tryRequest(final IColony colony, final AbstractBuildingStructureBuilder builder, final boolean onlyFreeCrafter)
    {
        return evaluate(colony, builder, onlyFreeCrafter, null);
    }

    /** Куда команда /craftersahead why пишет объяснения. */
    public interface Reporter
    {
        /** Причина на уровне всего строителя (нет жителя, лимит запросов…). */
        void builder(Component reason);

        /** Вердикт по одному предмету из списка ресурсов. */
        void item(ItemStack stack, int amount, Component verdict);
    }

    /** Вердикт для /craftersahead why из lang-файла: ключ craftersahead.why.<key>. */
    static MutableComponent w(final String key, final Object... args)
    {
        return Component.translatable("craftersahead.why." + key, args);
    }

    /** /craftersahead why: объяснить по каждому предмету, почему автоматика его сейчас (не) заказала бы. Ничего не создаёт. */
    public static void explain(final IColony colony, final AbstractBuildingStructureBuilder builder, final Reporter reporter)
    {
        evaluate(colony, builder, true, reporter);
    }

    /**
     * Общая логика. reporter == null — обычный режим: создать первый подходящий запрос и вернуть его.
     * reporter != null — «сухой прогон»: ничего не создаём, а пишем вердикт по каждому предмету.
     */
    private static Created evaluate(final IColony colony, final AbstractBuildingStructureBuilder builder, final boolean onlyFreeCrafter,
      final Reporter reporter)
    {
        final boolean dry = reporter != null;

        // Шахта устроена как хижина строителя (у неё тоже есть список ресурсов), но заказы для неё — по настройке
        if (!isEligible(builder))
        {
            if (dry)
            {
                reporter.builder(w("mine"));
            }
            return null;
        }

        // Строитель — первый житель, назначенный в эту хижину
        final ICitizenData worker = builder.getAllAssignedCitizen().stream().findFirst().orElse(null);
        if (worker == null)
        {
            if (dry)
            {
                reporter.builder(w("no_worker"));
            }
            return null;
        }

        // Лимит наших активных запросов на строителя
        final OurRequests.BuilderKey key = new OurRequests.BuilderKey(colony.getID(), builder.getPosition());
        final List<IToken<?>> ours = OurRequests.OUR_REQUESTS.computeIfAbsent(key, k -> new ArrayList<>());
        OurRequests.cleanup(colony, ours);
        if (!dry)
        {
            OurRequests.cancelTimedOut(colony, key, ours);
        }
        // Заказы ремесленникам и доставки со склада считаем раздельно: доставка не должна занимать место крафта
        // (иначе 116 брёвен со склада держат единственный слот, и крафт стартует позже)
        final int deliveries = OurRequests.countDeliveries(colony, ours);
        final int crafts = ours.size() - deliveries;
        final boolean craftLimit = crafts >= Config.maxActivePerBuilder();
        final boolean deliveryLimit = deliveries >= Config.maxActivePerBuilder();
        if (craftLimit && (deliveryLimit || !Config.preDelivery()))
        {
            if (dry)
            {
                reporter.builder(w("limit", crafts, Config.maxActivePerBuilder()));
            }
            else
            {
                return null;
            }
        }
        // Доставку создаём, только если в этом проходе не нашлось ничего для ремесленников
        ItemStack deliveryStack = null;
        int deliveryCount = 0;
        if (dry && builder.getNeededResources().isEmpty())
        {
            reporter.builder(w("empty"));
        }

        final long now = colony.getWorld().getGameTime();
        final List<OurRequests.Requested> recent = OurRequests.LAST_REQUESTED.computeIfAbsent(key, k -> new ArrayList<>());
        final long cooldown = Config.rerequestCooldownTicks();
        recent.removeIf(r -> now - r.gameTime() >= cooldown);

        // Сколько слотов на полках строителя мы ещё можем занять (с запасом и с учётом едущих заказов)
        final int slotBudget = ColonyCrafters.slotBudget(builder, ours);
        // Загрузка курьеров — считаем, только если дойдёт до доставки заранее
        ColonyCrafters.CourierLoad couriers = null;

        for (final BuildingBuilderResource res : builder.getNeededResources().values())
        {
            final ItemStack stack = res.getItemStack();
            final Predicate<IRequest<?>> sameItem = r -> r.getRequest() instanceof IDeliverable d && d.matches(stack);

            // Дубль не нужен, если на этот предмет уже есть запрос строителя (его собственный или наш):
            // открытый ИЛИ уже выполненный, но ещё не разобранный строителем — сам строитель MineColonies
            // проверяет именно оба списка (AbstractEntityAIStructure)
            if (!builder.getOpenRequestsOfCitizenOrBuilding(worker.getId(), sameItem).isEmpty())
            {
                if (dry) reporter.item(stack, res.getAmount(), w("open"));
                continue;
            }
            if (!builder.getCompletedRequestsOfCitizenOrBuilding(worker, sameItem).isEmpty())
            {
                if (dry) reporter.item(stack, res.getAmount(), w("completed"));
                continue;
            }

            // Страховка: автоматика недавно уже заказывала этот предмет этому строителю
            if (onlyFreeCrafter && recent.stream().anyMatch(r -> ItemStack.isSameItemSameComponents(r.stack(), stack)))
            {
                if (dry) reporter.item(stack, res.getAmount(), w("cooldown", cooldown / 20));
                continue;
            }

            // Редкие предметы (чёрный список) не заказываем — ни сами, ни если они уходят на ингредиенты
            if (Config.isBlacklisted(stack))
            {
                if (dry) reporter.item(stack, res.getAmount(), w("blacklisted"));
                continue;
            }

            final IBuilding anyCrafter = ColonyCrafters.findCrafter(colony, stack, false);
            if (anyCrafter == null)
            {
                final IBuilding disabled = ColonyCrafters.findCrafter(colony, stack, false, false);
                if (disabled != null || !Config.preDelivery())
                {
                    // Ремесленник есть, но выключен в настройках — со склада тоже не везём: это решение игрока
                    if (dry)
                    {
                        reporter.item(stack, res.getAmount(), disabled != null
                          ? w("crafter_disabled", ColonyCrafters.buildingId(disabled), ColonyCrafters.buildingId(disabled))
                          : w("no_crafter"));
                    }
                    continue;
                }

                // ---- Доставка заранее: никто не крафтит (булыжник, брёвна, земля) — везём со склада.
                // Склад в MineColonies выполняет запрос раньше ремесленника (приоритет резолвера склада выше),
                // так что это тот же самый наш запрос, только выполнит его склад, а привезёт курьер.
                final int missing = res.getAmount() - ColonyCrafters.countAtBuilder(worker, builder, stack);
                if (missing <= 0)
                {
                    if (dry) reporter.item(stack, res.getAmount(), w("at_builder"));
                    continue;
                }
                // Резерв, как для ингредиентов: последние Config.reserve() штук добываемого на складе не трогаем
                final int inStock = ColonyCrafters.countInWarehouses(colony, stack) - Config.reserve();
                if (inStock <= 0)
                {
                    if (dry) reporter.item(stack, res.getAmount(), w("no_stock", Config.reserve()));
                    continue;
                }
                if (couriers == null)
                {
                    couriers = ColonyCrafters.courierLoad(colony);
                }
                if (couriers.busy())
                {
                    if (dry)
                    {
                        reporter.item(stack, res.getAmount(), couriers.couriers() == 0
                          ? w("no_couriers")
                          : w("couriers_busy", couriers.minDeliveries(), Config.courierBusyTasks()));
                    }
                    continue;
                }
                final int fits = Math.max(0, slotBudget) * Math.max(1, stack.getMaxStackSize());
                if (fits <= 0)
                {
                    if (dry) reporter.item(stack, res.getAmount(), w("no_space", Config.freeSlotReserve()));
                    continue;
                }
                final int count = Math.min(missing, Math.min(inStock, fits));
                if (dry)
                {
                    reporter.item(stack, res.getAmount(), w("would_deliver", count,
                                                            deliveryLimit ? w("would_order_limit") : ""));
                    continue;
                }
                if (!deliveryLimit && deliveryStack == null)
                {
                    deliveryStack = stack;
                    deliveryCount = count;
                }
                continue;
            }
            if (craftLimit && !dry)
            {
                continue;
            }
            final IBuilding crafter = onlyFreeCrafter ? ColonyCrafters.findCrafter(colony, stack, true) : anyCrafter;
            if (crafter == null)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("busy", ColonyCrafters.crafterState(anyCrafter)));
                continue;
            }
            if (ColonyCrafters.usesBlacklistedIngredient(crafter, stack))
            {
                if (dry) reporter.item(stack, res.getAmount(), w("blacklisted_ingredient"));
                continue;
            }

            // Сколько реально не хватает: нужно минус то, что уже лежит у строителя в инвентаре и в сундуке хижины
            final int missing = res.getAmount() - ColonyCrafters.countAtBuilder(worker, builder, stack);
            if (missing <= 0)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("at_builder"));
                continue;
            }

            // Резерв: не тратим последние запасы добываемых (некрафтящихся) ингредиентов со склада
            final ItemStack scarce = ColonyCrafters.findReserveViolation(colony, crafter, stack, missing);
            if (scarce != null)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("low_stock", scarce.getHoverName(), Config.reserve()));
                continue;
            }
            // Заказываем всё недостающее одним запросом — сам строитель MineColonies делает так же
            // (AbstractEntityAIStructure: new Stack(stack, getTotalAmount(stack), 1)), курьер везёт в несколько заходов.
            // Но не больше, чем влезет на полки строителя с запасом: скрафченное тоже приезжает к нему
            final int fits = Math.max(0, slotBudget) * Math.max(1, stack.getMaxStackSize());
            if (fits <= 0)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("no_space", Config.freeSlotReserve()));
                continue;
            }
            final int count = Math.min(missing, fits);

            if (dry)
            {
                reporter.item(stack, res.getAmount(), w("would_order", count, ColonyCrafters.crafterName(crafter),
                                                        craftLimit ? w("would_order_limit") : ""));
                continue;
            }

            order(colony, worker, key, stack, count, now);
            if (onlyFreeCrafter)
            {
                recent.add(new OurRequests.Requested(stack.copy(), now));
            }
            return new Created(stack, count, crafter);
        }
        if (deliveryStack != null)
        {
            order(colony, worker, key, deliveryStack, deliveryCount, now);
            if (onlyFreeCrafter)
            {
                recent.add(new OurRequests.Requested(deliveryStack.copy(), now));
            }
            return new Created(deliveryStack, deliveryCount, null);
        }
        return null;
    }

    /**
     * Создать наш запрос от имени строителя и записать его в учёт.
     * <p>
     * Async: строитель не будет стоять и ждать этот запрос, продолжит работать.
     * minCount = count: запрос считается выполненным, только когда есть ВСЁ количество. С minCount = 1 MineColonies
     * (BuildingRequestResolver) сразу закрывала запрос, если в хижине строителя лежал хотя бы 1 такой предмет, — и
     * ремесленник ничего не крафтил. Склад тоже берётся за запрос, только если у него есть всё количество.
     * canBeResolvedByBuilding = false: запасы хижины мы уже вычли сами (countAtBuilder). Иначе BuildingRequestResolver
     * видел в хижине предметы, которые уже учтены, и закрывал запрос второй раз.
     */
    private static void order(final IColony colony, final ICitizenData worker, final OurRequests.BuilderKey key,
      final ItemStack stack, final int count, final long now)
    {
        final IToken<?> token = worker.createRequestAsync(
          new Stack(stack, true, true, ItemStackUtils.EMPTY, count, count, false));
        if (token != null)
        {
            OurRequests.add(key, token, stack.copyWithCount(count), now);
            RequestTrace.onCreated(colony, token, count, stack);
        }
    }

    /** Работает ли мод с этим зданием: строитель — всегда, шахта — только если включено в настройках. */
    public static boolean isEligible(final IBuilding building)
    {
        return !(building instanceof BuildingMiner) || Config.includeMines();
    }

    /**
     * /craftersahead request <предмет> [кол-во]: тестовый запрос на ЛЮБОЙ предмет от имени строителя, без всех проверок.
     * Учитывается как наш (лимит, таймаут, [trace]) — нужен, чтобы проверить таймаут на заведомо невыполнимом заказе.
     */
    public static boolean requestCustom(final IColony colony, final AbstractBuildingStructureBuilder builder, final ItemStack stack, final int count)
    {
        final ICitizenData worker = builder.getAllAssignedCitizen().stream().findFirst().orElse(null);
        if (worker == null)
        {
            return false;
        }
        final IToken<?> token = worker.createRequestAsync(
          new Stack(stack, true, true, ItemStackUtils.EMPTY, count, count, false));
        if (token == null)
        {
            return false;
        }
        OurRequests.add(new OurRequests.BuilderKey(colony.getID(), builder.getPosition()), token,
          stack.copyWithCount(count), colony.getWorld().getGameTime());
        CraftersAhead.LOGGER.info("[manual] builder {}: test request {} - {} x {}", builder.getPosition().toShortString(),
          RequestTrace.shortId(token), count, stack.getHoverName().getString());
        RequestTrace.onCreated(colony, token, count, stack);
        return true;
    }
}
