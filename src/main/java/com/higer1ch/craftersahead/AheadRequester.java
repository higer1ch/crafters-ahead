package com.higer1ch.craftersahead;

import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.Component;
import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.buildings.modules.ICraftingBuildingModule;
import com.minecolonies.api.colony.buildings.workerbuildings.IWareHouse;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.request.RequestState;
import com.minecolonies.api.colony.requestsystem.requestable.IDeliverable;
import com.minecolonies.api.colony.requestsystem.requestable.Stack;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.crafting.IRecipeStorage;
import com.minecolonies.api.crafting.ItemStorage;
import com.minecolonies.api.util.InventoryUtils;
import com.minecolonies.api.util.ItemStackUtils;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import com.minecolonies.core.colony.buildings.workerbuildings.BuildingMiner;
import com.minecolonies.core.colony.buildings.utils.BuildingBuilderResource;
import com.minecolonies.core.colony.jobs.AbstractJobCrafter;
import com.minecolonies.api.colony.requestsystem.token.StandardToken;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import java.util.UUID;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Общая логика «запросов на опережение»: и для команды /craftersahead request, и для автоматики по таймеру.
 * Запросы создаются от имени строителя — обычные запросы MineColonies, их выполняет ремесленник, а везёт курьер.
 */
public final class AheadRequester
{
    // Интервал проверки, защита от повторов и лимит запросов — в настройках (Config.java)

    /** Когда (игровое время) автоматика последний раз заказывала предмет — по строителям. */
    private static final Map<BuilderKey, List<Requested>> LAST_REQUESTED = new HashMap<>();

    private record Requested(ItemStack stack, long gameTime) {}

    private static int tickCounter = 0;

    /** С какого строителя начинать обход в следующий раз (очередь по кругу). */
    private static final Map<BuilderKey, Long> LAST_SERVED = new HashMap<>();

    /** Подробный лог [trace] (команда /craftersahead debug on|off). Выключен по умолчанию — он шумный. */
    private static boolean debug = false;

    /** Диагностика: как часто проверять состояние наших запросов (20 тиков = 1 секунда). */
    private static final int TRACE_INTERVAL_TICKS = 20;
    private static int traceCounter = 0;

    /** Диагностика: последнее увиденное «состояние / кто выполняет» для каждого нашего запроса. */
    private static final Map<IToken<?>, String> LAST_SEEN = new HashMap<>();

    /** Строитель однозначно задаётся номером колонии и позицией хижины. */
    private record BuilderKey(int colonyId, BlockPos pos) {}

    /** Токены запросов, которые создал наш мод, — по строителям. Хранятся только в памяти. */
    private static final Map<BuilderKey, List<IToken<?>>> OUR_REQUESTS = new HashMap<>();

    /** Что и когда заказал каждый наш запрос — для таймаута. */
    private static final Map<IToken<?>, Requested> CREATED = new HashMap<>();

    /** Что получилось при попытке создать запрос (для сообщения в чат / лог). */
    public record Created(ItemStack stack, int count, IBuilding crafter) {}

    private AheadRequester() {}

    // ---------------------------------------------------------------- сохранение (OurRequestsData)

    /** Забыть все наши заказы (смена мира). Кулдауны тоже: они в игровом времени конкретного мира. */
    static void clearTracking()
    {
        OUR_REQUESTS.clear();
        CREATED.clear();
        LAST_SEEN.clear();
        LAST_REQUESTED.clear();
        LAST_SERVED.clear();
    }

    static int trackedCount()
    {
        return CREATED.size();
    }


    /** Все наши заказы — в NBT для файла мира. */
    static ListTag saveAll(final HolderLookup.Provider provider)
    {
        final ListTag list = new ListTag();
        for (final Map.Entry<BuilderKey, List<IToken<?>>> e : OUR_REQUESTS.entrySet())
        {
            for (final IToken<?> token : e.getValue())
            {
                final Requested info = CREATED.get(token);
                if (info == null || !(token.getIdentifier() instanceof UUID id) || info.stack().isEmpty())
                {
                    continue;
                }
                final CompoundTag tag = new CompoundTag();
                tag.putInt("colony", e.getKey().colonyId());
                tag.putLong("pos", e.getKey().pos().asLong());
                tag.putUUID("id", id);
                tag.putLong("time", info.gameTime());
                // Количество — отдельным числом: предмет в NBT нельзя записать больше 99 штук
                // (заказ на 134 ступеньки ронял сохранение мира, 26.11)
                tag.put("stack", info.stack().copyWithCount(1).save(provider));
                tag.putInt("count", info.stack().getCount());
                list.add(tag);
            }
        }
        return list;
    }

    /** Один заказ из файла мира — обратно в память. */
    static void restore(final CompoundTag tag, final HolderLookup.Provider provider)
    {
        final ItemStack stack = ItemStack.parseOptional(provider, tag.getCompound("stack"));
        if (!tag.hasUUID("id") || stack.isEmpty())
        {
            return;
        }
        if (tag.contains("count"))
        {
            stack.setCount(tag.getInt("count"));
        }
        final IToken<?> token = new StandardToken(tag.getUUID("id"));
        final BuilderKey key = new BuilderKey(tag.getInt("colony"), BlockPos.of(tag.getLong("pos")));
        OUR_REQUESTS.computeIfAbsent(key, k -> new ArrayList<>()).add(token);
        CREATED.put(token, new Requested(stack, tag.getLong("time")));
    }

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

    public static boolean isDebug()
    {
        return debug;
    }

    public static void setDebug(final boolean enabled)
    {
        debug = enabled;
        if (!enabled)
        {
            LAST_SEEN.clear();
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
    }

    /** true — словили LinkageError (см. onServerTick), автоматика выключена до перезапуска сервера. */
    private static boolean brokenByUpdate = false;

    private static void tick()
    {
        // Замеры для сравнения «с модом / без мода» — работают и при выключенной автоматике
        try
        {
            BenchTracker.tick();
        }
        catch (final Exception e)
        {
            CraftersAhead.LOGGER.error("Crafters Ahead: benchmark tracking error", e);
        }

        // Диагностика (только если включена): раз в секунду записываем, что происходит с нашими запросами
        if (debug && ++traceCounter >= TRACE_INTERVAL_TICKS)
        {
            traceCounter = 0;
            traceOurRequests();
        }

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
            // Строители с заказом. Обходим их по кругу, каждый раз начиная со следующего: иначе свободного
            // ремесленника всегда забирал бы тот, кто первый в списке, а последний мог ждать бесконечно
            final List<AbstractBuildingStructureBuilder> builders = new ArrayList<>();
            for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
            {
                if (building instanceof AbstractBuildingStructureBuilder builder && builder.hasWorkOrder())
                {
                    builders.add(builder);
                }
            }
            if (builders.isEmpty())
            {
                continue;
            }
            // Очередь «кто дольше ждал — тот первый»: свободного ремесленника получает строитель, которому мы
            // дольше всех ничего не заказывали. Раньше был круг со сдвигом каждые 30 с — по сути лотерея:
            // в тесте 5 строитель «нарута» 4 раза подряд не получил освободившегося ремесленника.
            builders.sort(Comparator.comparingLong(
              b -> LAST_SERVED.getOrDefault(new BuilderKey(colony.getID(), b.getPosition()), Long.MIN_VALUE)));

            for (final AbstractBuildingStructureBuilder builder : builders)
            {
                try
                {
                    final Created created = tryRequest(colony, builder, true);
                    if (created != null)
                    {
                        LAST_SERVED.put(new BuilderKey(colony.getID(), builder.getPosition()), colony.getWorld().getGameTime());
                        BenchTracker.onOurRequest(colony, builder.getPosition());
                        CraftersAhead.LOGGER.info("[auto] colony '{}' (#{}), builder {}: requested {} x {} (crafter: {})",
                          colony.getName(), colony.getID(), builder.getPosition().toShortString(),
                          created.count(), created.stack().getHoverName().getString(), created.crafter().getBuildingDisplayName());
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

    /** Сколько сейчас всего наших незавершённых запросов (по всем колониям). */
    public static int countActive()
    {
        int total = 0;
        for (final IColony colony : IColonyManager.getInstance().getAllColonies())
        {
            for (final Map.Entry<BuilderKey, List<IToken<?>>> e : OUR_REQUESTS.entrySet())
            {
                if (e.getKey().colonyId() == colony.getID())
                {
                    cleanup(colony, e.getValue());
                    total += e.getValue().size();
                }
            }
        }
        return total;
    }

    /** Одна строка для /craftersahead list: наш активный заказ. crafter == null — ещё никто не взял. */
    public record OurEntry(BlockPos builder, ItemStack stack, int count, long ageTicks, IBuilding crafter) {}

    /** /craftersahead list: наши незавершённые заказы в этой колонии. Ничего не меняет. */
    public static List<OurEntry> listOurs(final IColony colony)
    {
        final List<OurEntry> out = new ArrayList<>();
        final long now = colony.getWorld().getGameTime();
        for (final Map.Entry<BuilderKey, List<IToken<?>>> e : OUR_REQUESTS.entrySet())
        {
            if (e.getKey().colonyId() != colony.getID())
            {
                continue;
            }
            cleanup(colony, e.getValue());
            for (final IToken<?> token : e.getValue())
            {
                final Requested info = CREATED.get(token);
                if (info == null)
                {
                    continue;
                }
                IBuilding crafter = null;
                try
                {
                    final var resolver = colony.getRequestManager().getResolverForRequest(token);
                    if (resolver != null && resolver.getLocation() != null)
                    {
                        crafter = colony.getServerBuildingManager().getBuilding(resolver.getLocation().getInDimensionLocation());
                    }
                }
                catch (final Exception ignored)
                {
                    // запрос ещё не назначен — покажем без ремесленника
                }
                out.add(new OurEntry(e.getKey().pos(), info.stack(), info.stack().getCount(), now - info.gameTime(), crafter));
            }
        }
        out.sort(Comparator.comparingLong(OurEntry::ageTicks).reversed());
        return out;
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
    private static MutableComponent w(final String key, final Object... args)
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
        final BuilderKey key = new BuilderKey(colony.getID(), builder.getPosition());
        final List<IToken<?>> ours = OUR_REQUESTS.computeIfAbsent(key, k -> new ArrayList<>());
        cleanup(colony, ours);
        if (!dry)
        {
            cancelTimedOut(colony, key, ours);
        }
        if (ours.size() >= Config.maxActivePerBuilder())
        {
            if (dry)
            {
                reporter.builder(w("limit", ours.size(), Config.maxActivePerBuilder()));
            }
            else
            {
                return null;
            }
        }
        if (dry && builder.getNeededResources().isEmpty())
        {
            reporter.builder(w("empty"));
        }

        final long now = colony.getWorld().getGameTime();
        final List<Requested> recent = LAST_REQUESTED.computeIfAbsent(key, k -> new ArrayList<>());
        final long cooldown = Config.rerequestCooldownTicks();
        recent.removeIf(r -> now - r.gameTime() >= cooldown);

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

            final IBuilding anyCrafter = findCrafter(colony, stack, false);
            if (anyCrafter == null)
            {
                if (dry)
                {
                    final IBuilding disabled = findCrafter(colony, stack, false, false);
                    reporter.item(stack, res.getAmount(), disabled != null
                      ? w("crafter_disabled", buildingId(disabled), buildingId(disabled))
                      : w("no_crafter"));
                }
                continue;
            }
            final IBuilding crafter = onlyFreeCrafter ? findCrafter(colony, stack, true) : anyCrafter;
            if (crafter == null)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("busy", crafterState(anyCrafter)));
                continue;
            }
            if (usesBlacklistedIngredient(crafter, stack))
            {
                if (dry) reporter.item(stack, res.getAmount(), w("blacklisted_ingredient"));
                continue;
            }

            // Сколько реально не хватает: нужно минус то, что уже лежит у строителя в инвентаре и в сундуке хижины
            final int missing = res.getAmount() - countAtBuilder(worker, builder, stack);
            if (missing <= 0)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("at_builder"));
                continue;
            }

            // Резерв: не тратим последние запасы добываемых (некрафтящихся) ингредиентов со склада
            final ItemStack scarce = findReserveViolation(colony, crafter, stack, missing);
            if (scarce != null)
            {
                if (dry) reporter.item(stack, res.getAmount(), w("low_stock", scarce.getHoverName(), Config.reserve()));
                continue;
            }
            // Заказываем всё недостающее одним запросом — сам строитель MineColonies делает так же
            // (AbstractEntityAIStructure: new Stack(stack, getTotalAmount(stack), 1)), курьер везёт в несколько заходов
            final int count = missing;

            if (dry)
            {
                reporter.item(stack, res.getAmount(), w("would_order", count, crafterName(crafter),
                                                        ours.size() >= Config.maxActivePerBuilder() ? w("would_order_limit") : ""));
                continue;
            }

            // Async: строитель не будет стоять и ждать этот запрос, продолжит работать
            // minCount = count: запрос считается выполненным, только когда есть ВСЁ количество.
            // С minCount = 1 MineColonies (BuildingRequestResolver) сразу закрывала запрос, если в хижине
            // строителя лежал хотя бы 1 такой предмет, — и ремесленник ничего не крафтил.
            // canBeResolvedByBuilding = false: запасы хижины мы уже вычли сами (countAtBuilder). Иначе
            // BuildingRequestResolver видел в хижине предметы, которые уже учтены, и закрывал запрос второй раз.
            final IToken<?> token = worker.createRequestAsync(
              new Stack(stack, true, true, ItemStackUtils.EMPTY, count, count, false));
            if (token != null)
            {
                ours.add(token);
                CREATED.put(token, new Requested(stack.copyWithCount(count), now));
                OurRequestsData.markDirty();
                if (debug)
                {
                    // Сразу после создания: в каком состоянии запрос и кто его взял
                    final String state = describe(colony, token);
                    LAST_SEEN.put(token, state);
                    CraftersAhead.LOGGER.info("[trace] request {} created ({} x {}): {}", shortId(token), count,
                      stack.getHoverName().getString(), state);
                }
            }
            if (onlyFreeCrafter)
            {
                recent.add(new Requested(stack.copy(), now));
            }
            return new Created(stack, count, crafter);
        }
        return null;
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
        final BuilderKey key = new BuilderKey(colony.getID(), builder.getPosition());
        OUR_REQUESTS.computeIfAbsent(key, k -> new ArrayList<>()).add(token);
        CREATED.put(token, new Requested(stack.copyWithCount(count), colony.getWorld().getGameTime()));
        OurRequestsData.markDirty();
        CraftersAhead.LOGGER.info("[manual] builder {}: test request {} - {} x {}", builder.getPosition().toShortString(),
          shortId(token), count, stack.getHoverName().getString());
        if (debug)
        {
            final String state = describe(colony, token);
            LAST_SEEN.put(token, state);
            CraftersAhead.LOGGER.info("[trace] request {} created ({} x {}): {}", shortId(token), count, stack.getHoverName().getString(), state);
        }
        return true;
    }

    /** Описание запроса для лога: состояние + какой резолвер (кто) его выполняет. */
    private static String describe(final IColony colony, final IToken<?> token)
    {
        final IRequest<?> request;
        try
        {
            request = colony.getRequestManager().getRequestForToken(token);
        }
        catch (final Exception e)
        {
            return "not in request manager";
        }
        if (request == null)
        {
            return "not in request manager";
        }
        String resolver;
        try
        {
            final Object r = colony.getRequestManager().getResolverForRequest(token);
            resolver = r == null ? "nobody" : r.getClass().getSimpleName();
        }
        catch (final Exception e)
        {
            resolver = "nobody";
        }
        return request.getState() + " / " + resolver + " / children " + request.getChildren().size();
    }

    /** Диагностика: пишет в лог каждое изменение состояния наших запросов. */
    private static void traceOurRequests()
    {
        for (final Map.Entry<BuilderKey, List<IToken<?>>> e : OUR_REQUESTS.entrySet())
        {
            final IColony colony = IColonyManager.getInstance().getAllColonies().stream()
              .filter(c -> c.getID() == e.getKey().colonyId()).findFirst().orElse(null);
            if (colony == null || e.getValue().isEmpty())
            {
                continue;
            }
            for (final IToken<?> token : e.getValue())
            {
                final String now = describe(colony, token);
                final String before = LAST_SEEN.put(token, now);
                if (!now.equals(before))
                {
                    CraftersAhead.LOGGER.info("[trace] request {}: {}", shortId(token), now);
                }
            }
        }
    }

    private static String shortId(final IToken<?> token)
    {
        final String s = String.valueOf(token.getIdentifier());
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    /** Убирает из списка запросы, которые уже выполнены, отменены или пропали из менеджера запросов. */
    private static void cleanup(final IColony colony, final List<IToken<?>> tokens)
    {
        final Iterator<IToken<?>> it = tokens.iterator();
        while (it.hasNext())
        {
            final IToken<?> token = it.next();
            IRequest<?> request = null;
            try
            {
                request = colony.getRequestManager().getRequestForToken(token);
            }
            catch (final Exception ignored)
            {
                // нет такого запроса — значит, он уже закрыт
            }
            if (request == null || isFinished(request.getState()))
            {
                // В режиме debug пишем в лог, чем закончился наш запрос — доставлен он или отменён
                final String lastSeen = LAST_SEEN.remove(token);
                if (debug)
                {
                    CraftersAhead.LOGGER.info("[trace] request {} closed: {} (last seen: {})", shortId(token),
                      request == null ? "gone from request manager" : request.getState(), lastSeen);
                }
                CREATED.remove(token);
                it.remove();
                OurRequestsData.markDirty();
            }
        }
    }

    /**
     * Таймаут: наш запрос висит дольше Config.requestTimeoutMinutes (например, у ремесленника нет ингредиентов) —
     * отменяем, чтобы он не держал лимит строителя вечно. Предмет уходит на кулдаун с момента отмены,
     * иначе мод тут же заказал бы его снова.
     */
    private static void cancelTimedOut(final IColony colony, final BuilderKey key, final List<IToken<?>> tokens)
    {
        final long timeout = Config.requestTimeoutTicks();
        if (timeout <= 0)
        {
            return;
        }
        final long now = colony.getWorld().getGameTime();
        final Iterator<IToken<?>> it = tokens.iterator();
        while (it.hasNext())
        {
            final IToken<?> token = it.next();
            final Requested info = CREATED.get(token);
            if (info == null || now - info.gameTime() < timeout)
            {
                continue;
            }
            try
            {
                colony.getRequestManager().updateRequestState(token, RequestState.CANCELLED);
            }
            catch (final Exception e)
            {
                CraftersAhead.LOGGER.warn("[auto] failed to cancel request {}: {}", shortId(token), e.toString());
            }
            CraftersAhead.LOGGER.info("[auto] request {} ({} x {}) cancelled by timeout ({} min)", shortId(token),
              info.stack().getCount(), info.stack().getHoverName().getString(), timeout / 1200);
            LAST_REQUESTED.computeIfAbsent(key, k -> new ArrayList<>()).add(new Requested(info.stack(), now));
            CREATED.remove(token);
            LAST_SEEN.remove(token);
            it.remove();
            OurRequestsData.markDirty();
        }
    }

    private static boolean isFinished(final RequestState state)
    {
        return switch (state)
        {
            case COMPLETED, OVERRULED, CANCELLED, RECEIVED, FAILED, FINALIZING -> true;
            default -> false;
        };
    }

    /** Сколько таких предметов уже лежит у строителя (инвентарь жителя + хижина и все её стеллажи). */
    private static int countAtBuilder(final ICitizenData worker, final IBuilding builder, final ItemStack stack)
    {
        // Сравниваем ровно так же, как будет сравнивать сам запрос (Stack.matches), — иначе MineColonies
        // может посчитать предмет «уже есть в хижине», а мы — нет, и запрос закроется сразу же
        final Stack probe = new Stack(stack, 1, 1);
        final Predicate<ItemStack> same = s -> !ItemStackUtils.isEmpty(s) && probe.matches(s);
        int count = InventoryUtils.getItemCountInItemHandler(worker.getInventory(), same);
        // Считаем по всем контейнерам здания (getContainers: блок хижины + стеллажи) — как сама MineColonies
        count += InventoryUtils.getCountFromBuilding(builder, same);
        return count;
    }

    /**
     * Ищет в колонии здание, ремесленник которого знает рецепт этого предмета.
     *
     * @param onlyFree true — подходит только здание, где ремесленники сейчас без задач крафта
     * @return здание или null
     */
    public static IBuilding findCrafter(final IColony colony, final ItemStack stack, final boolean onlyFree)
    {
        return findCrafter(colony, stack, onlyFree, true);
    }

    /** id здания MineColonies без «minecolonies:» (sawmill, lumberjack...) — как в настройках crafters. */
    public static String buildingId(final IBuilding building)
    {
        return building.getBuildingType().getRegistryName().getPath();
    }

    /**
     * @param respectSettings true — пропускать ремесленников, отключённых в настройках (Config.CRAFTERS);
     *                        false — «умеет ли колония вообще» (для проверки редкости ингредиентов и why)
     */
    public static IBuilding findCrafter(final IColony colony, final ItemStack stack, final boolean onlyFree, final boolean respectSettings)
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
     * Смешанная проверка «редкости» по складу. Ингредиент считается добываемым, если ни одно здание колонии
     * не умеет его крафтить (доски из брёвен — крафтятся, значит не редкие; грибосвет — только добывается).
     * Для добываемых: если после крафта на складах останется меньше Config.reserve() — заказывать нельзя.
     *
     * @param count сколько штук предмета хотим получить
     * @return ингредиент, который упирается в резерв (для сообщения), или null, если всё в порядке
     */
    public static ItemStack findReserveViolation(final IColony colony, final IBuilding crafter, final ItemStack stack, final int count)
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
    private static int countInWarehouses(final IColony colony, final ItemStorage item)
    {
        final Predicate<ItemStack> same = s -> ItemStackUtils.compareItemStacksIgnoreStackSize(s, item.getItemStack(),
          !item.ignoreDamageValue(), !item.ignoreNBT());
        int total = 0;
        for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (building instanceof IWareHouse)
            {
                total += InventoryUtils.getCountFromBuilding(building, same);
            }
        }
        return total;
    }

    /** Имя здания для сообщений (переведённое на сервере нельзя — отдаём ключ без префикса). */
    private static String crafterName(final IBuilding building)
    {
        final String key = building.getBuildingDisplayName();
        return key.substring(key.lastIndexOf('.') + 1) + " " + building.getPosition().toShortString();
    }

    /** Для /craftersahead why: чем занят ремесленник (сколько задач в очереди) или что работника нет. */
    private static Component crafterState(final IBuilding building)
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
            return w("crafter_no_worker", crafterName(building));
        }
        return w("crafter_state", crafterName(building), queued, waiting.size(),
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
            return w("task", request.getShortDisplayString(), request.getChildren().size());
        }
        catch (final Exception e)
        {
            return Component.literal("?");
        }
    }

    /** Нужен ли для крафта этого предмета в этом здании ингредиент из чёрного списка (например, грибосвет для Framed-блока). */
    public static boolean usesBlacklistedIngredient(final IBuilding crafter, final ItemStack stack)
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

    /**
     * Ремесленник «свободен», если в здании есть работник-ремесленник и у него нет задач, ГОТОВЫХ к крафту
     * (getTaskQueue — то, что видно в окне «Задачи»).
     * Задачи, принятые, но ждущие ингредиенты (getAssignedTasks), не мешают вообще: ремесленник берёт в работу ту,
     * у которой ингредиенты собрались. Тест 1 (26.11): 4 застрявшие задачи без камня блокировали каменщика,
     * хотя он стоял без дела. Наш собственный зависший запрос снимается таймаутом (Config.requestTimeoutMinutes).
     * Здание без работника считаем занятым — крафтить всё равно некому.
     */
    public static boolean isCrafterFree(final IBuilding building)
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
}
