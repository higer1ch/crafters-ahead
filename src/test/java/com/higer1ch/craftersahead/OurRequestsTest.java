package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.requestsystem.manager.IRequestManager;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.request.RequestState;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import com.minecolonies.api.colony.requestsystem.token.StandardToken;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Учёт наших заказов: сохранение в файл мира и чтение обратно, очистка закрытых запросов.
 * Сервера в тесте нет, поэтому OurRequestsData.markDirty() ничего не делает — это нормально.
 */
class OurRequestsTest
{
    private static final HolderLookup.Provider PROVIDER = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

    private static final OurRequests.BuilderKey B1 = new OurRequests.BuilderKey(1, new BlockPos(10, 64, -20));
    private static final OurRequests.BuilderKey B2 = new OurRequests.BuilderKey(2, new BlockPos(-300, -10, 5000));

    @BeforeEach
    @AfterEach
    void reset()
    {
        OurRequests.clearTracking();
        CANCELLED.clear();
    }

    /** Какие запросы заглушка менеджера запросов «отменила». */
    private static final List<IToken<?>> CANCELLED = new ArrayList<>();

    /** Сохранить всё, забыть и прочитать обратно — как при перезапуске мира. */
    private static void saveAndReload()
    {
        final ListTag saved = OurRequests.saveAll(PROVIDER);
        OurRequests.clearTracking();
        for (int i = 0; i < saved.size(); i++)
        {
            OurRequests.restore(saved.getCompound(i), PROVIDER);
        }
    }

    // ---------------------------------------------------------------- сохранение и загрузка

    @Test
    void roundTripKeepsEverything()
    {
        final StandardToken t1 = new StandardToken(UUID.randomUUID());
        final StandardToken t2 = new StandardToken(UUID.randomUUID());
        final StandardToken t3 = new StandardToken(UUID.randomUUID());
        final ItemStack named = new ItemStack(Items.STONE_BRICKS, 7);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Особые"));

        OurRequests.add(B1, t1, new ItemStack(Items.OAK_PLANKS, 32), 1000L);
        OurRequests.add(B1, t2, named, 2000L);
        OurRequests.add(B2, t3, new ItemStack(Items.GLASS, 1), 123_456_789_000L);

        saveAndReload();

        assertEquals(3, OurRequests.trackedCount());
        assertEquals(List.of(t1, t2), OurRequests.OUR_REQUESTS.get(B1));
        assertEquals(List.of(t3), OurRequests.OUR_REQUESTS.get(B2));

        assertRequested(t1, new ItemStack(Items.OAK_PLANKS, 32), 1000L);
        assertRequested(t2, named, 2000L);
        assertRequested(t3, new ItemStack(Items.GLASS, 1), 123_456_789_000L);
    }

    @Test
    void roundTripMoreThan99()
    {
        // Регресс 26.11: заказ на 134 ступеньки ронял сохранение мира (предмет в NBT — максимум 99 штук)
        final StandardToken t = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, t, new ItemStack(Items.STONE_BRICK_STAIRS, 134), 5L);
        assertDoesNotThrow(() -> OurRequests.saveAll(PROVIDER));
        saveAndReload();
        assertRequested(t, new ItemStack(Items.STONE_BRICK_STAIRS, 134), 5L);

        final StandardToken big = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, big, new ItemStack(Items.COBBLESTONE, 4096), 6L);
        saveAndReload();
        assertEquals(4096, OurRequests.CREATED.get(big).stack().getCount());
    }

    @Test
    void savingDoesNotChangeMemory()
    {
        final StandardToken t = new StandardToken(UUID.randomUUID());
        final ItemStack stack = new ItemStack(Items.TORCH, 150);
        OurRequests.add(B1, t, stack, 1L);
        OurRequests.saveAll(PROVIDER);
        assertEquals(150, OurRequests.CREATED.get(t).stack().getCount());
    }

    @Test
    void saveSkipsBrokenEntries()
    {
        // Токен без записи «что заказано»
        final StandardToken orphan = new StandardToken(UUID.randomUUID());
        OurRequests.OUR_REQUESTS.computeIfAbsent(B1, k -> new ArrayList<>()).add(orphan);
        // Токен не на UUID — его не восстановить
        final IToken<String> weird = () -> "not-a-uuid";
        OurRequests.add(B1, weird, new ItemStack(Items.STONE, 3), 1L);
        // Пустой предмет
        final StandardToken empty = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, empty, ItemStack.EMPTY, 1L);
        // И один нормальный
        final StandardToken ok = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, ok, new ItemStack(Items.STONE, 3), 1L);

        final ListTag saved = OurRequests.saveAll(PROVIDER);
        assertEquals(1, saved.size());
        assertEquals(ok.getIdentifier(), saved.getCompound(0).getUUID("id"));
    }

    @Test
    void restoreOldFormatWithoutCount()
    {
        // До 26.11 количество хранилось внутри самого предмета, отдельного "count" не было
        final UUID id = UUID.randomUUID();
        final CompoundTag tag = new CompoundTag();
        tag.putInt("colony", B1.colonyId());
        tag.putLong("pos", B1.pos().asLong());
        tag.putUUID("id", id);
        tag.putLong("time", 77L);
        tag.put("stack", new ItemStack(Items.BRICKS, 12).save(PROVIDER));

        OurRequests.restore(tag, PROVIDER);

        final StandardToken token = new StandardToken(id);
        assertEquals(List.of(token), OurRequests.OUR_REQUESTS.get(B1));
        assertRequested(token, new ItemStack(Items.BRICKS, 12), 77L);
    }

    @Test
    void restoreIgnoresTagWithoutId()
    {
        final CompoundTag tag = new CompoundTag();
        tag.putInt("colony", 1);
        tag.putLong("pos", 0L);
        tag.put("stack", new ItemStack(Items.BRICKS, 1).save(PROVIDER));
        tag.putInt("count", 5);
        OurRequests.restore(tag, PROVIDER);
        assertEquals(0, OurRequests.trackedCount());
        assertTrue(OurRequests.OUR_REQUESTS.isEmpty());
    }

    @Test
    void restoreIgnoresUnknownItem()
    {
        // Предмет из мода, которого больше нет в сборке
        final CompoundTag stack = new CompoundTag();
        stack.putString("id", "removedmod:thing");
        stack.putInt("count", 1);
        final CompoundTag tag = new CompoundTag();
        tag.putInt("colony", 1);
        tag.putLong("pos", 0L);
        tag.putUUID("id", UUID.randomUUID());
        tag.put("stack", stack);
        tag.putInt("count", 5);
        assertDoesNotThrow(() -> OurRequests.restore(tag, PROVIDER));
        assertEquals(0, OurRequests.trackedCount());
        assertTrue(OurRequests.OUR_REQUESTS.isEmpty());
    }

    // Запись с "count" 0 (испорченное сохранение) не должна восстанавливаться как активный заказ
    @Test
    void restoreIgnoresZeroCount()
    {
        // Испорченная запись: количество 0 — пустой заказ не должен занимать лимит строителя
        final CompoundTag tag = new CompoundTag();
        tag.putInt("colony", 1);
        tag.putLong("pos", 0L);
        tag.putUUID("id", UUID.randomUUID());
        tag.put("stack", new ItemStack(Items.BRICKS, 1).save(PROVIDER));
        tag.putInt("count", 0);
        OurRequests.restore(tag, PROVIDER);
        assertEquals(0, OurRequests.trackedCount(), "заказ с количеством 0 восстановлен как активный");
        assertTrue(OurRequests.OUR_REQUESTS.isEmpty());
    }

    @Test
    void clearTrackingForgetsEverything()
    {
        OurRequests.add(B1, new StandardToken(UUID.randomUUID()), new ItemStack(Items.STONE, 1), 1L);
        OurRequests.LAST_REQUESTED.computeIfAbsent(B1, k -> new ArrayList<>()).add(new OurRequests.Requested(new ItemStack(Items.STONE), 1L));
        OurRequests.LAST_SERVED.put(B1, 1L);
        OurRequests.clearTracking();
        assertTrue(OurRequests.OUR_REQUESTS.isEmpty());
        assertTrue(OurRequests.CREATED.isEmpty());
        assertTrue(OurRequests.LAST_REQUESTED.isEmpty());
        assertTrue(OurRequests.LAST_SERVED.isEmpty());
    }

    private static void assertRequested(final IToken<?> token, final ItemStack expected, final long time)
    {
        final OurRequests.Requested r = OurRequests.CREATED.get(token);
        assertNotNull(r, "нет записи для " + token.getIdentifier());
        assertTrue(ItemStack.isSameItemSameComponents(expected, r.stack()), "другой предмет: " + r.stack());
        assertEquals(expected.getCount(), r.stack().getCount());
        assertEquals(time, r.gameTime());
    }

    // ---------------------------------------------------------------- очистка закрытых запросов

    /** Колония-заглушка: менеджер запросов отдаёт состояния из карты; нет в карте — запроса нет. */
    private static IColony fakeColony(final Map<IToken<?>, RequestState> states, final Set<IToken<?>> throwing)
    {
        final IRequestManager manager = (IRequestManager) Proxy.newProxyInstance(OurRequestsTest.class.getClassLoader(),
          new Class<?>[] {IRequestManager.class}, (p, m, a) -> {
              if (m.getName().equals("getRequestForToken"))
              {
                  final IToken<?> token = (IToken<?>) a[0];
                  if (throwing.contains(token))
                  {
                      throw new IllegalArgumentException("unknown token");
                  }
                  final RequestState state = states.get(token);
                  return state == null ? null : fakeRequest(state);
              }
              if (m.getName().equals("updateRequestState"))
              {
                  CANCELLED.add((IToken<?>) a[0]);
                  assertEquals(RequestState.CANCELLED, a[1]);
                  return null;
              }
              throw new UnsupportedOperationException(m.getName());
          });
        return (IColony) Proxy.newProxyInstance(OurRequestsTest.class.getClassLoader(), new Class<?>[] {IColony.class}, (p, m, a) -> {
            if (m.getName().equals("getRequestManager"))
            {
                return manager;
            }
            if (m.getName().equals("getID"))
            {
                return B1.colonyId();
            }
            throw new UnsupportedOperationException(m.getName());
        });
    }

    private static IRequest<?> fakeRequest(final RequestState state)
    {
        return (IRequest<?>) Proxy.newProxyInstance(OurRequestsTest.class.getClassLoader(), new Class<?>[] {IRequest.class}, (p, m, a) -> {
            if (m.getName().equals("getState"))
            {
                return state;
            }
            throw new UnsupportedOperationException(m.getName());
        });
    }

    /** Состояния, в которых запрос ещё живой и должен занимать лимит строителя. */
    private static final Set<RequestState> ACTIVE = EnumSet.of(RequestState.CREATED, RequestState.REPORTED, RequestState.ASSIGNING,
      RequestState.ASSIGNED, RequestState.IN_PROGRESS, RequestState.RESOLVED, RequestState.FOLLOWUP_IN_PROGRESS);

    @ParameterizedTest
    @EnumSource(RequestState.class)
    void cleanupByState(final RequestState state)
    {
        final StandardToken t = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, t, new ItemStack(Items.STONE, 4), 1L);
        final Map<IToken<?>, RequestState> states = new HashMap<>();
        states.put(t, state);

        OurRequests.cleanup(fakeColony(states, Set.of()), OurRequests.OUR_REQUESTS.get(B1));

        final boolean kept = ACTIVE.contains(state);
        assertEquals(kept, OurRequests.OUR_REQUESTS.get(B1).contains(t), state + ": в списке строителя");
        assertEquals(kept, OurRequests.CREATED.containsKey(t), state + ": в учёте CREATED");
    }

    @Test
    void cleanupRemovesGoneAndUnknown()
    {
        final StandardToken alive = new StandardToken(UUID.randomUUID());
        final StandardToken gone = new StandardToken(UUID.randomUUID());
        final StandardToken broken = new StandardToken(UUID.randomUUID());
        final StandardToken done = new StandardToken(UUID.randomUUID());
        for (final StandardToken t : List.of(alive, gone, broken, done))
        {
            OurRequests.add(B1, t, new ItemStack(Items.STONE, 1), 1L);
        }
        final Map<IToken<?>, RequestState> states = new HashMap<>();
        states.put(alive, RequestState.IN_PROGRESS);
        states.put(done, RequestState.COMPLETED);

        OurRequests.cleanup(fakeColony(states, Set.of(broken)), OurRequests.OUR_REQUESTS.get(B1));

        assertEquals(List.of(alive), OurRequests.OUR_REQUESTS.get(B1));
        assertEquals(Set.of(alive), OurRequests.CREATED.keySet());
    }

    @Test
    void cleanupDoesNotTouchOtherBuilders()
    {
        final StandardToken mine = new StandardToken(UUID.randomUUID());
        final StandardToken other = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, mine, new ItemStack(Items.STONE, 1), 1L);
        OurRequests.add(B2, other, new ItemStack(Items.STONE, 1), 1L);

        // Ни один запрос не найден в менеджере — но чистим только список B1
        OurRequests.cleanup(fakeColony(Map.of(), Set.of()), OurRequests.OUR_REQUESTS.get(B1));

        assertTrue(OurRequests.OUR_REQUESTS.get(B1).isEmpty());
        assertEquals(List.of(other), OurRequests.OUR_REQUESTS.get(B2));
        assertTrue(OurRequests.CREATED.containsKey(other));
    }

    // ---------------------------------------------------------------- строители без стройки

    @Test
    void orphanRequestsAreCancelled()
    {
        // Стройку у B1 отменили: открытый заказ надо отменить, закрытый — просто забыть
        final StandardToken open = new StandardToken(UUID.randomUUID());
        final StandardToken done = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, open, new ItemStack(Items.STONE, 8), 1L);
        OurRequests.add(B1, done, new ItemStack(Items.STONE, 2), 1L);
        final Map<IToken<?>, RequestState> states = new HashMap<>();
        states.put(open, RequestState.IN_PROGRESS);
        states.put(done, RequestState.COMPLETED);

        OurRequests.cancelOrphans(fakeColony(states, Set.of()), Set.of());

        assertEquals(List.of(open), CANCELLED);
        assertFalse(OurRequests.OUR_REQUESTS.containsKey(B1));
        assertTrue(OurRequests.CREATED.isEmpty());
    }

    @Test
    void buildersWithBuildAreNotTouched()
    {
        final StandardToken t = new StandardToken(UUID.randomUUID());
        OurRequests.add(B1, t, new ItemStack(Items.STONE, 8), 1L);

        OurRequests.cancelOrphans(fakeColony(Map.of(t, RequestState.IN_PROGRESS), Set.of()), Set.of(B1.pos()));

        assertTrue(CANCELLED.isEmpty());
        assertEquals(List.of(t), OurRequests.OUR_REQUESTS.get(B1));
    }

    @Test
    void orphansOfOtherColoniesAreNotTouched()
    {
        // Заглушка — колония B1; у B2 другая колония, её строители в этом проходе не проверяются
        final StandardToken other = new StandardToken(UUID.randomUUID());
        OurRequests.add(B2, other, new ItemStack(Items.STONE, 8), 1L);

        OurRequests.cancelOrphans(fakeColony(Map.of(other, RequestState.IN_PROGRESS), Set.of()), Set.of());

        assertTrue(CANCELLED.isEmpty());
        assertEquals(List.of(other), OurRequests.OUR_REQUESTS.get(B2));
    }
}
