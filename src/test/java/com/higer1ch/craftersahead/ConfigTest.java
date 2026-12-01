package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.buildings.ModBuildings;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Настройки до загрузки мира: файл config ещё не прочитан, геттеры Config должны отдавать
 * те же значения, что записаны «по умолчанию» в самом файле настроек. Плюс границы и проверки значений.
 */
class ConfigTest
{
    @BeforeAll
    static void specNotLoaded()
    {
        // В JUnit сервер не стартует, серверный конфиг не грузится — на этом построены тесты ниже
        assertFalse(Config.SPEC.isLoaded(), "В тестах серверный конфиг не должен быть загружен");
    }

    @Test
    void fallbackNumbersMatchFileDefaults()
    {
        assertEquals(Config.CHECK_INTERVAL_SECONDS.getDefault() * 20, Config.checkIntervalTicks());
        assertEquals(Config.REREQUEST_COOLDOWN_SECONDS.getDefault() * 20L, Config.rerequestCooldownTicks());
        assertEquals(Config.REQUEST_TIMEOUT_MINUTES.getDefault() * 60L * 20L, Config.requestTimeoutTicks());
        assertEquals(Config.MAX_ACTIVE_PER_BUILDER.getDefault(), Config.maxActivePerBuilder());
        assertEquals(Config.RESERVE.getDefault(), Config.reserve());
        assertEquals(Config.FREE_SLOT_RESERVE.getDefault(), Config.freeSlotReserve());
        assertEquals(Config.COURIER_BUSY_TASKS.getDefault(), Config.courierBusyTasks());
        assertEquals(Config.PRE_DELIVERY.getDefault(), Config.preDelivery());
    }

    @Test
    void preDeliveryDefaults()
    {
        // Правило пользователя: полки строителя не забиваются — по умолчанию 2 слота всегда свободны
        assertEquals(2, Config.freeSlotReserve());
        assertEquals(2, Config.courierBusyTasks());
        assertTrue(Config.preDelivery());
    }

    @Test
    void fallbackNumbersInTicks()
    {
        // 30 с, 5 мин, 20 мин в тиках (20 тиков = 1 с)
        assertEquals(600, Config.checkIntervalTicks());
        assertEquals(6000L, Config.rerequestCooldownTicks());
        assertEquals(24000L, Config.requestTimeoutTicks());
        assertEquals(1, Config.maxActivePerBuilder());
        assertEquals(64, Config.reserve());
    }

    @Test
    void fallbackTogglesMatchFileDefaults()
    {
        assertEquals(Config.AUTO_ENABLED.getDefault(), Config.autoEnabled());
        assertEquals(Config.INCLUDE_MINES.getDefault(), Config.includeMines());
        assertEquals(Config.WINDOW_NEEDS_CLIPBOARD.getDefault(), Config.windowNeedsClipboard());
        assertEquals(Config.DEFAULT_BLACKLIST, Config.blacklist());
        assertTrue(AheadRequester.isAutoEnabled());
    }

    @Test
    void maxTimeoutDoesNotOverflow()
    {
        // 600 мин — верх диапазона; в тиках 720000, считается в long без переполнения
        final ModConfigSpec.Range<Integer> r = Config.REQUEST_TIMEOUT_MINUTES.getSpec().getRange();
        assertEquals(720_000L, r.getMax() * 60L * 20L);
    }

    @Test
    void numberRanges()
    {
        assertRange(Config.CHECK_INTERVAL_SECONDS, 5, 600);
        assertRange(Config.REREQUEST_COOLDOWN_SECONDS, 0, 3600);
        assertRange(Config.REQUEST_TIMEOUT_MINUTES, 0, 600);
        assertRange(Config.MAX_ACTIVE_PER_BUILDER, 1, 10);
        assertRange(Config.RESERVE, 0, 10000);
    }

    private static void assertRange(final ModConfigSpec.IntValue v, final int min, final int max)
    {
        final ModConfigSpec.Range<Integer> r = v.getSpec().getRange();
        assertEquals(min, r.getMin(), v.getPath() + " min");
        assertEquals(max, r.getMax(), v.getPath() + " max");
        final int def = v.getDefault();
        assertTrue(def >= min && def <= max, v.getPath() + ": значение по умолчанию вне диапазона");
    }

    @Test
    void outOfRangeValueRejectedBySpec()
    {
        // Если в файле руками написать чушь, NeoForge должен её отбросить
        final ModConfigSpec.ValueSpec spec = Config.MAX_ACTIVE_PER_BUILDER.getSpec();
        assertFalse(spec.test(0));
        assertFalse(spec.test(11));
        assertTrue(spec.test(1));
        assertTrue(spec.test(10));
        final ModConfigSpec.ValueSpec interval = Config.CHECK_INTERVAL_SECONDS.getSpec();
        assertFalse(interval.test(4));
        assertFalse(interval.test(601));
    }

    @Test
    void blacklistDefaults()
    {
        assertTrue(Config.isBlacklisted(new ItemStack(Items.DIAMOND)));
        assertTrue(Config.isBlacklisted(new ItemStack(Items.SHROOMLIGHT, 10)));
        assertTrue(Config.isBlacklisted(new ItemStack(Items.NETHER_STAR)));
        assertFalse(Config.isBlacklisted(new ItemStack(Items.OAK_PLANKS)));
        assertFalse(Config.isBlacklisted(new ItemStack(Items.COBBLESTONE)));
        assertFalse(Config.isBlacklisted(ItemStack.EMPTY));
    }

    @Test
    void blacklistValidatorRejectsBlankEntries()
    {
        final ModConfigSpec.ValueSpec spec = Config.BLACKLIST.getSpec();
        assertTrue(spec.test(List.of("minecraft:diamond", "#c:gems")));
        assertTrue(spec.test(List.of()));
        assertFalse(spec.test(List.of("minecraft:diamond", "  ")));
    }

    @Test
    void defaultBlacklistIdsAreRealItems()
    {
        for (final String id : Config.DEFAULT_BLACKLIST)
        {
            final ResourceLocation rl = ResourceLocation.tryParse(id);
            assertNotNull(rl, id);
            assertTrue(BuiltInRegistries.ITEM.containsKey(rl), "нет такого предмета: " + id);
        }
    }

    @Test
    void crafterGroupsAndSwitchesMatch()
    {
        final Set<String> fromGroups = new HashSet<>();
        for (final Map.Entry<String, List<String>> g : Config.CRAFTER_GROUPS.entrySet())
        {
            for (final String id : g.getValue())
            {
                assertTrue(fromGroups.add(id), "ремесленник в двух группах: " + id);
            }
        }
        assertEquals(fromGroups, Config.CRAFTERS.keySet());
    }

    @Test
    void crafterIdsExistInMineColonies() throws IllegalAccessException
    {
        final Set<String> known = new HashSet<>();
        for (final Field f : ModBuildings.class.getFields())
        {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == String.class && f.getName().endsWith("_ID"))
            {
                known.add((String) f.get(null));
            }
        }
        assertFalse(known.isEmpty());
        for (final String id : Config.CRAFTERS.keySet())
        {
            assertTrue(known.contains(id), "в MineColonies нет здания с id " + id);
        }
    }

    @Test
    void crafterAllowedBeforeLoadAndForUnknown()
    {
        // До загрузки конфига — все разрешены; неизвестное здание (аддон) — тоже разрешено
        for (final String id : Config.CRAFTERS.keySet())
        {
            assertTrue(Config.crafterAllowed(id), id);
        }
        assertTrue(Config.crafterAllowed("some_addon_building"));
    }
}
