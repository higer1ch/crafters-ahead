package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.buildings.modules.ICraftingBuildingModule;
import com.minecolonies.api.colony.buildings.workerbuildings.IWareHouse;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.requestable.Stack;
import com.minecolonies.api.colony.requestsystem.requestable.deliveryman.Delivery;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.crafting.IRecipeStorage;
import com.minecolonies.api.crafting.ItemStorage;
import com.minecolonies.api.util.ItemStackUtils;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import com.minecolonies.core.colony.jobs.AbstractJobCrafter;
import com.minecolonies.core.colony.jobs.JobDeliveryman;
import com.minecolonies.api.colony.jobs.IJob;
import com.minecolonies.api.colony.jobs.ModJobs;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Вопросы к колонии, которые задаёт логика заказов: кто умеет крафтить предмет, свободен ли ремесленник,
 * сколько предмета уже у строителя и на складах, не упрётся ли крафт в резерв или чёрный список.
 * Ничего не меняет.
 */
final class ColonyCrafters
{
    private ColonyCrafters() {}

    /*
     * Счёт предметов и свободных слотов делаем сами, через общее хранилище здания (капабилити ITEM_HANDLER:
     * блок хижины + все её стеллажи). Раньше брали InventoryUtils.getCountFromBuilding / countEmptySlotsInBuilding,
     * но в MineColonies 1.1.133x их убрали — так мод работает и со старыми, и с новыми версиями.
     */

    /** Общее хранилище здания (хижина + стеллажи) или null. */
    static IItemHandler storage(final IBuilding building)
    {
        return building.getCapability(ForgeCapabilities.ITEM_HANDLER, null).orElse(null);
    }

    /** Сколько предметов, подходящих под условие, лежит в хранилище. null — 0. */
    static int countIn(final IItemHandler handler, final Predicate<ItemStack> same)
    {
        if (handler == null)
        {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < handler.getSlots(); i++)
        {
            final ItemStack s = handler.getStackInSlot(i);
            if (!s.isEmpty() && same.test(s))
            {
                count += s.getCount();
            }
        }
        return count;
    }

    /** Сколько пустых слотов в хранилище. null — 0. */
    static int emptySlots(final IItemHandler handler)
    {
        if (handler == null)
        {
            return 0;
        }
        int free = 0;
        for (int i = 0; i < handler.getSlots(); i++)
        {
            if (handler.getStackInSlot(i).isEmpty())
            {
                free++;
            }
        }
        return free;
    }

    /** id здания MineColonies без «minecolonies:» (sawmill, lumberjack...) — как в настройках crafters. */
    static String buildingId(final IBuilding building)
    {
        return building.getBuildingType().getRegistryName().getPath();
    }

    /**
     * Ищет в колонии здание, ремесленник которого знает рецепт этого предмета.
     *
     * @param onlyFree true — подходит только здание, где ремесленники сейчас без задач крафта
     * @return здание или null
     */
    static IBuilding findCrafter(final IColony colony, final ItemStack stack, final boolean onlyFree)
    {
        return findCrafter(colony, stack, onlyFree, true);
    }

    /**
     * @param respectSettings true — пропускать ремесленников, отключённых в настройках (Config.CRAFTERS);
     *                        false — «умеет ли колония вообще» (для проверки редкости ингредиентов и why)
     */
    static IBuilding findCrafter(final IColony colony, final ItemStack stack, final boolean onlyFree, final boolean respectSettings)
    {
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (respectSettings && !Config.crafterAllowed(buildingId(building)))
            {
                continue;
            }
            // Хижина строителя и шахта умеют «крафтить» кое-что для себя (факелы и т.п.), но ремесленниками
            // для мода не являются: работника-ремесленника там нет, и why путал «нет работника» с «никто не умеет»
            if (building instanceof AbstractBuildingStructureBuilder)
            {
                continue;
            }
            // У здания может быть несколько модулей крафта (например, обычный крафт и печь)
            for (final ICraftingBuildingModule module : building.getModulesByType(ICraftingBuildingModule.class))
            {
                if (module.getFirstRecipe(stack) != null && (!onlyFree || isCrafterFree(building)))
                {
                    return building;
                }
            }
        }
        return null;
    }

    /**
     * Ремесленник «свободен», если в здании есть работник-ремесленник и у него нет задач, ГОТОВЫХ к крафту
     * (getTaskQueue — то, что видно в окне «Задачи»).
     * Задачи, принятые, но ждущие ингредиенты (getAssignedTasks), не мешают вообще: ремесленник берёт в работу ту,
     * у которой ингредиенты собрались. Тест 1 (26.11): 4 застрявшие задачи без камня блокировали каменщика,
     * хотя он стоял без дела. Наш собственный зависший запрос снимается таймаутом (Config.requestTimeoutMinutes).
     * Здание без работника считаем занятым — крафтить всё равно некому.
     */
    static boolean isCrafterFree(final IBuilding building)
    {
        boolean hasCrafter = false;
        for (final ICitizenData citizen : building.getAllAssignedCitizen())
        {
            if (citizen.getJob() instanceof AbstractJobCrafter<?, ?> job)
            {
                hasCrafter = true;
                if (!job.getTaskQueue().isEmpty())
                {
                    return false;
                }
            }
        }
        return hasCrafter;
    }

    /** Сколько таких предметов уже лежит у строителя (инвентарь жителя + хижина и все её стеллажи). */
    static int countAtBuilder(final ICitizenData worker, final IBuilding builder, final ItemStack stack)
    {
        // Сравниваем ровно так же, как будет сравнивать сам запрос (Stack.matches), — иначе MineColonies
        // может посчитать предмет «уже есть в хижине», а мы — нет, и запрос закроется сразу же
        final Stack probe = new Stack(stack, 1, 1);
        final Predicate<ItemStack> same = s -> !ItemStackUtils.isEmpty(s) && probe.matches(s);
        int count = countIn(worker.getInventory(), same);
        // Считаем по всем контейнерам здания (getContainers: блок хижины + стеллажи) — как сама MineColonies
        count += countIn(storage(builder), same);
        return count;
    }

    /**
     * Смешанная проверка «редкости» по складу. Ингредиент считается добываемым, если ни одно здание колонии
     * не умеет его крафтить (доски из брёвен — крафтятся, значит не редкие; грибосвет — только добывается).
     * Для добываемых: если после крафта на складах останется меньше Config.reserve() — заказывать нельзя.
     *
     * @param count сколько штук предмета хотим получить
     * @return ингредиент, который упирается в резерв (для сообщения), или null, если всё в порядке
     */
    static ItemStack findReserveViolation(final IColony colony, final IBuilding crafter, final ItemStack stack, final int count)
    {
        final int reserve = Config.reserve();
        if (reserve <= 0)
        {
            return null;
        }
        for (final ICraftingBuildingModule module : crafter.getModulesByType(ICraftingBuildingModule.class))
        {
            final IRecipeStorage recipe = module.getFirstRecipe(stack);
            if (recipe == null)
            {
                continue;
            }
            final int perCraft = Math.max(1, recipe.getPrimaryOutput().getCount());
            final int crafts = (count + perCraft - 1) / perCraft; // округление вверх
            for (final ItemStorage input : recipe.getCleanedInput())
            {
                final ItemStack ingredient = input.getItemStack();
                // Крафтится кем-то в колонии — не редкий, цепочку пусть строит MineColonies
                if (findCrafter(colony, ingredient, false, false) != null)
                {
                    continue;
                }
                final int needed = input.getAmount() * crafts;
                if (countInWarehouses(colony, input) - needed < reserve)
                {
                    return ingredient;
                }
            }
            return null; // проверяем тот же рецепт, который возьмёт ремесленник (первый подходящий)
        }
        return null;
    }

    /** Сколько такого предмета лежит на всех складах колонии. */
    /** Сколько такого предмета лежит на всех складах колонии (сравнение — как у запроса Stack). */
    static int countInWarehouses(final IColony colony, final ItemStack stack)
    {
        final Stack probe = new Stack(stack, 1, 1);
        final Predicate<ItemStack> same = s -> !ItemStackUtils.isEmpty(s) && probe.matches(s);
        int total = 0;
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (building instanceof IWareHouse)
            {
                total += countIn(storage(building), same);
            }
        }
        return total;
    }

    /**
     * Сколько слотов в хижине строителя и на её полках наш мод ещё может занять: свободные минус запас
     * (Config.freeSlotReserve) минус слоты под наши заказы, которые ещё не приехали. Правило пользователя:
     * мод никогда не забивает полки до конца.
     */
    static int slotBudget(final AbstractBuildingStructureBuilder builder, final List<IToken<?>> ours)
    {
        int inFlight = 0;
        for (final IToken<?> token : ours)
        {
            final OurRequests.Requested r = OurRequests.CREATED.get(token);
            if (r != null && !r.stack().isEmpty())
            {
                final int perSlot = Math.max(1, r.stack().getMaxStackSize());
                inFlight += (r.stack().getCount() + perSlot - 1) / perSlot;
            }
        }
        return emptySlots(storage(builder)) - Config.freeSlotReserve() - inFlight;
    }

    /**
     * Загрузка курьеров: сколько их и сколько доставок в очереди у самого свободного.
     *
     * @param couriers     курьеров в колонии
     * @param minDeliveries доставок (Delivery) у самого свободного; вывоз из хижин (Pickup) не считаем
     */
    record CourierLoad(int couriers, int minDeliveries)
    {
        /** Доставка заранее ждёт: курьеров нет или у каждого не меньше Config.courierBusyTasks() доставок. */
        boolean busy()
        {
            return couriers == 0 || minDeliveries >= Config.courierBusyTasks();
        }
    }

    /**
     * Приоритет самих доставок задаёт склад MineColonies, и аддон его не меняет — поэтому сдерживаем себя сами:
     * пока все курьеры заняты доставками, доставка заранее ждёт, срочное важнее.
     * <p>
     * Считаем только доставки: в очереди курьера лежит и плановый вывоз готового из хижин (Pickup), его почти
     * всегда пара штук — с ним порог срабатывал постоянно и доставка не начиналась (тест 01.12).
     */
    static CourierLoad courierLoad(final IColony colony)
    {
        int couriers = 0;
        int min = Integer.MAX_VALUE;
        for (final ICitizenData citizen : colony.getCitizenManager().getCitizens())
        {
            final IJob<?> job = citizen.getJob();
            if (!isCourier(job))
            {
                continue;
            }
            couriers++;
            int deliveries = 0;
            for (final IToken<?> token : taskQueue(job))
            {
                final IRequest<?> request = colony.getRequestManager().getRequestForToken(token);
                if (request != null && request.getRequest() instanceof Delivery)
                {
                    deliveries++;
                }
            }
            min = Math.min(min, deliveries);
        }
        return new CourierLoad(couriers, couriers == 0 ? 0 : min);
    }

    /**
     * Курьер ли это. По записи в реестре работ, а не по классу: другие аддоны подменяют класс работы курьера
     * (Colony Pathing Edition ставит свой NewJobDeliveryman, не наследник JobDeliveryman), но запись оставляют
     * стандартной — тест 01.12: по классу мод не нашёл ни одного из 12 курьеров.
     */
    private static boolean isCourier(final IJob<?> job)
    {
        return job != null && (job instanceof JobDeliveryman || job.getJobRegistryEntry() == ModJobs.delivery.get());
    }

    /**
     * Очередь задач курьера. У стандартного — напрямую; у подменённого другим аддоном — тот же публичный метод
     * getTaskQueue() через рефлексию (это класс того аддона, не MineColonies). Не вышло — пусто: курьер считается
     * свободным, доставку это не блокирует.
     */
    private static List<IToken<?>> taskQueue(final IJob<?> job)
    {
        if (job instanceof JobDeliveryman courier)
        {
            return courier.getTaskQueue();
        }
        try
        {
            final java.lang.reflect.Method method = job.getClass().getMethod("getTaskQueue");
            if (method.invoke(job) instanceof List<?> list)
            {
                final List<IToken<?>> tokens = new ArrayList<>();
                for (final Object o : list)
                {
                    if (o instanceof IToken<?> token)
                    {
                        tokens.add(token);
                    }
                }
                return tokens;
            }
        }
        catch (final ReflectiveOperationException | RuntimeException e)
        {
            CraftersAhead.LOGGER.debug("Could not read the task queue of courier job {}", job.getClass().getName(), e);
        }
        return List.of();
    }

    private static int countInWarehouses(final IColony colony, final ItemStorage item)
    {
        final Predicate<ItemStack> same = s -> ItemStackUtils.compareItemStacksIgnoreStackSize(s, item.getItemStack(),
          !item.ignoreDamageValue(), !item.ignoreNBT());
        int total = 0;
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (building instanceof IWareHouse)
            {
                total += countIn(storage(building), same);
            }
        }
        return total;
    }

    /** Нужен ли для крафта этого предмета в этом здании ингредиент из чёрного списка (например, грибосвет для Framed-блока). */
    static boolean usesBlacklistedIngredient(final IBuilding crafter, final ItemStack stack)
    {
        for (final ICraftingBuildingModule module : crafter.getModulesByType(ICraftingBuildingModule.class))
        {
            final IRecipeStorage recipe = module.getFirstRecipe(stack);
            if (recipe == null)
            {
                continue;
            }
            for (final ItemStorage input : recipe.getCleanedInput())
            {
                if (Config.isBlacklisted(input.getItemStack()))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /** Имя здания для сообщений (переведённое на сервере нельзя — отдаём ключ без префикса). */
    static String crafterName(final IBuilding building)
    {
        final String key = building.getBuildingDisplayName();
        return key.substring(key.lastIndexOf('.') + 1) + " " + building.getPosition().toShortString();
    }

    /** Для /craftersahead why: чем занят ремесленник (сколько задач в очереди) или что работника нет. */
    static Component crafterState(final IBuilding building)
    {
        int crafters = 0;
        int queued = 0;
        final List<Component> waiting = new ArrayList<>();
        for (final ICitizenData citizen : building.getAllAssignedCitizen())
        {
            if (citizen.getJob() instanceof AbstractJobCrafter<?, ?> job)
            {
                crafters++;
                queued += job.getTaskQueue().size();
                for (final IToken<?> token : job.getAssignedTasks())
                {
                    waiting.add(describeTask(building.getColony(), token));
                }
            }
        }
        if (crafters == 0)
        {
            return AheadRequester.w("crafter_no_worker", crafterName(building));
        }
        return AheadRequester.w("crafter_state", crafterName(building), queued, waiting.size(),
          waiting.isEmpty() ? "" : Component.literal(" [").append(ComponentUtils.formatList(waiting, Component.literal("; "))).append("]"));
    }

    /** Название задачи ремесленника и сколько у неё недособранных ингредиентов (дочерних запросов). */
    private static Component describeTask(final IColony colony, final IToken<?> token)
    {
        try
        {
            final IRequest<?> request = colony.getRequestManager().getRequestForToken(token);
            if (request == null)
            {
                return Component.literal("?");
            }
            return AheadRequester.w("task", request.getShortDisplayString(), request.getChildren().size());
        }
        catch (final Exception e)
        {
            return Component.literal("?");
        }
    }
}
