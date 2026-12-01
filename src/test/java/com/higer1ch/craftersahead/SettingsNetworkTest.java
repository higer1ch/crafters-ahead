package com.higer1ch.craftersahead;

import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Числа в окне «Настройки»: границы кнопок должны совпадать с границами самого конфига
 * (и с командой /craftersahead config), иначе окно даст выставить то, что файл не примет, или наоборот.
 * Список NUMBERS приватный — читаем его через reflection, код мода не меняем.
 */
class SettingsNetworkTest
{
    /** Одна строка из SettingsNetwork.NUMBERS. */
    record Num(String key, ModConfigSpec.IntValue value, int min, int max, int step) {}

    static List<Num> numbers() throws ReflectiveOperationException
    {
        final Field f = SettingsNetwork.class.getDeclaredField("NUMBERS");
        f.setAccessible(true);
        final List<Num> out = new ArrayList<>();
        for (final Object o : (List<?>) f.get(null))
        {
            final RecordComponent[] c = o.getClass().getRecordComponents();
            final Object[] v = new Object[c.length];
            for (int i = 0; i < c.length; i++)
            {
                final Method m = c[i].getAccessor();
                m.setAccessible(true);
                v[i] = m.invoke(o);
            }
            out.add(new Num((String) v[0], (ModConfigSpec.IntValue) v[1], (int) v[2], (int) v[3], (int) v[4]));
        }
        return out;
    }

    @Test
    void allNumberSettingsPresent() throws ReflectiveOperationException
    {
        final Set<String> keys = new HashSet<>();
        for (final Num n : numbers())
        {
            assertTrue(keys.add(n.key()), "ключ дважды: " + n.key());
        }
        assertEquals(Set.of("interval", "max", "cooldown", "timeout", "reserve", "slots", "couriers"), keys);
    }

    @Test
    void windowBoundsMatchConfigBounds() throws ReflectiveOperationException
    {
        for (final Num n : numbers())
        {
            final ModConfigSpec.Range<Integer> r = n.value().getSpec().getRange();
            assertEquals(r.getMin(), n.min(), n.key() + ": нижняя граница окна != конфига");
            assertEquals(r.getMax(), n.max(), n.key() + ": верхняя граница окна != конфига");
        }
    }

    @Test
    void maximumReachableByButtons() throws ReflectiveOperationException
    {
        for (final Num n : numbers())
        {
            assertTrue(n.step() > 0, n.key());
            assertTrue(n.step() <= n.max() - n.min(), n.key() + ": шаг больше всего диапазона");
            assertEquals(0, (n.max() - n.min()) % n.step(), n.key() + ": кнопками не дойти ровно до максимума");
        }
    }

    @Test
    void defaultReachableByButtons() throws ReflectiveOperationException
    {
        // Значение по умолчанию можно вернуть кнопками +/- от минимума
        for (final Num n : numbers())
        {
            final int def = n.value().getDefault();
            assertTrue(def >= n.min() && def <= n.max(), n.key());
            assertEquals(0, (def - n.min()) % n.step(), n.key() + ": значение по умолчанию не на шаге кнопок");
        }
    }

    /** У каждой настройки окна есть объяснение для подсказки — на обоих языках (иначе подсказка молча не появится). */
    @Test
    void everySettingHasDescription() throws Exception
    {
        final List<String> keys = new ArrayList<>(List.of("auto", "mines", "delivery", "clipboard", "crafter"));
        for (final Num n : numbers())
        {
            keys.add(n.key());
        }
        for (final String lang : List.of("en_us", "ru_ru"))
        {
            try (var in = SettingsNetworkTest.class.getResourceAsStream("/assets/craftersahead/lang/" + lang + ".json"))
            {
                assertNotNull(in, lang + ".json не найден");
                final com.google.gson.JsonObject json = com.google.gson.JsonParser.parseReader(
                    new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                for (final String key : keys)
                {
                    final String full = "craftersahead.gui.settings.desc." + key;
                    assertTrue(json.has(full) && !json.get(full).getAsString().isBlank(), lang + ": нет объяснения " + full);
                }
            }
        }
    }
}
