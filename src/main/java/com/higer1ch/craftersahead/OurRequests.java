package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.request.RequestState;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.colony.requestsystem.token.StandardToken;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Учёт заказов, которые создал мод: какие запросы чьи, когда и что заказано, недавние заказы (кулдаун)
 * и очередь строителей. Сохранение в файл мира — через {@link OurRequestsData}.
 * Здесь же — очистка закрытых запросов и отмена зависших по таймауту.
 */
final class OurRequests
{
    private OurRequests() {}

    /** Строитель однозначно задаётся номером колонии и позицией хижины. */
    record BuilderKey(int colonyId, BlockPos pos) {}

    /** Что и когда заказано (игровое время). */
    record Requested(ItemStack stack, long gameTime) {}

    /** Токены запросов, которые создал наш мод, — по строителям. */
    static final Map<BuilderKey, List<IToken<?>>> OUR_REQUESTS = new HashMap<>();

    /** Что и когда заказал каждый наш запрос — для таймаута. */
    static final Map<IToken<?>, Requested> CREATED = new HashMap<>();

    /** Когда (игровое время) автоматика последний раз заказывала предмет — по строителям. */
    static final Map<BuilderKey, List<Requested>> LAST_REQUESTED = new HashMap<>();

    /** Когда строителю последний раз что-то заказали — для очереди «кто дольше ждал — тот первый». */
    static final Map<BuilderKey, Long> LAST_SERVED = new HashMap<>();

    /** Запомнить новый наш запрос. */
    static void add(final BuilderKey key, final IToken<?> token, final ItemStack stackWithCount, final long gameTime)
    {
        OUR_REQUESTS.computeIfAbsent(key, k -> new ArrayList<>()).add(token);
        CREATED.put(token, new Requested(stackWithCount, gameTime));
        OurRequestsData.markDirty();
    }

    // ---------------------------------------------------------------- сохранение (OurRequestsData)

    /** Забыть все наши заказы (смена мира). Кулдауны тоже: они в игровом времени конкретного мира. */
    static void clearTracking()
    {
        OUR_REQUESTS.clear();
        CREATED.clear();
        RequestTrace.clear();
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
        if (tag.contains("count"))
        {
            stack.setCount(tag.getInt("count"));
        }
        // Пустоту проверяем после setCount: запись с count 0 не должна стать активным заказом
        if (!tag.hasUUID("id") || stack.isEmpty())
        {
            return;
        }
        final IToken<?> token = new StandardToken(tag.getUUID("id"));
        final BuilderKey key = new BuilderKey(tag.getInt("colony"), BlockPos.of(tag.getLong("pos")));
        OUR_REQUESTS.computeIfAbsent(key, k -> new ArrayList<>()).add(token);
        CREATED.put(token, new Requested(stack, tag.getLong("time")));
    }

    // ---------------------------------------------------------------- для команд и окна

    /** Сколько сейчас всего наших незавершённых запросов (по всем колониям). */
    static int countActive()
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
    record OurEntry(BlockPos builder, ItemStack stack, int count, long ageTicks, IBuilding crafter) {}

    /** /craftersahead list: наши незавершённые заказы в этой колонии. Ничего не меняет. */
    static List<OurEntry> listOurs(final IColony colony)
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

    /**
     * Сколько из наших запросов — доставки со склада (предмет, который в колонии никто не умеет крафтить).
     * Признак тот же, по которому AheadRequester решает везти со склада, поэтому его не нужно сохранять отдельно.
     */
    static int countDeliveries(final IColony colony, final List<IToken<?>> tokens)
    {
        int n = 0;
        for (final IToken<?> token : tokens)
        {
            final Requested info = CREATED.get(token);
            if (info != null && ColonyCrafters.findCrafter(colony, info.stack(), false, false) == null)
            {
                n++;
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- очистка и таймаут

    /** Убирает из списка запросы, которые уже выполнены, отменены или пропали из менеджера запросов. */
    static void cleanup(final IColony colony, final List<IToken<?>> tokens)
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
                RequestTrace.onClosed(token, request);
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
    static void cancelTimedOut(final IColony colony, final BuilderKey key, final List<IToken<?>> tokens)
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
                CraftersAhead.LOGGER.warn("[auto] failed to cancel request {}: {}", RequestTrace.shortId(token), e.toString());
            }
            CraftersAhead.LOGGER.info("[auto] request {} ({} x {}) cancelled by timeout ({} min)", RequestTrace.shortId(token),
              info.stack().getCount(), info.stack().getHoverName().getString(), timeout / 1200);
            LAST_REQUESTED.computeIfAbsent(key, k -> new ArrayList<>()).add(new Requested(info.stack(), now));
            CREATED.remove(token);
            RequestTrace.forget(token);
            it.remove();
            OurRequestsData.markDirty();
        }
    }

    /**
     * Заказы строителей, у которых больше нет стройки (её отменили или она закончилась), или самой хижины уже нет.
     * Тик смотрит только строителей с заказом на стройку, поэтому такие заказы раньше не проверялись вовсе:
     * ни очистки, ни таймаута — висели вечно и держали ремесленника (BACKLOG, 02.12).
     * Закрытые просто забываем, открытые отменяем: строить их больше некуда.
     *
     * @param withWorkOrder позиции строителей этой колонии, у которых сейчас есть стройка
     */
    static void cancelOrphans(final IColony colony, final Set<BlockPos> withWorkOrder)
    {
        final Iterator<Map.Entry<BuilderKey, List<IToken<?>>>> entries = OUR_REQUESTS.entrySet().iterator();
        while (entries.hasNext())
        {
            final Map.Entry<BuilderKey, List<IToken<?>>> e = entries.next();
            if (e.getKey().colonyId() != colony.getID() || withWorkOrder.contains(e.getKey().pos()))
            {
                continue;
            }
            final List<IToken<?>> tokens = e.getValue();
            cleanup(colony, tokens);
            for (final IToken<?> token : tokens)
            {
                final Requested info = CREATED.remove(token);
                try
                {
                    colony.getRequestManager().updateRequestState(token, RequestState.CANCELLED);
                }
                catch (final Exception ex)
                {
                    CraftersAhead.LOGGER.warn("[auto] failed to cancel request {}: {}", RequestTrace.shortId(token), ex.toString());
                }
                CraftersAhead.LOGGER.info("[auto] request {} ({}) cancelled: builder {} has no build any more", RequestTrace.shortId(token),
                  info == null ? "?" : info.stack().getCount() + " x " + info.stack().getHoverName().getString(),
                  e.getKey().pos().toShortString());
                RequestTrace.forget(token);
            }
            if (!tokens.isEmpty())
            {
                OurRequestsData.markDirty();
            }
            entries.remove();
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
}
