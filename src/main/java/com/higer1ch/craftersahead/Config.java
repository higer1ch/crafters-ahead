package com.higer1ch.craftersahead;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Настройки мода. Тип SERVER — в Forge 1.20.1 файл лежит в папке мира: saves/<мир>/serverconfig/craftersahead-server.toml
 * (на выделенном сервере — world/serverconfig/). Создаётся сам при первом запуске мира, менять можно в любом
 * текстовом редакторе (при закрытой игре).
 */
public final class Config
{
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.BooleanValue AUTO_ENABLED = BUILDER
      .comment("Is automation enabled (same as /craftersahead auto on|off; the command also updates this file)")
      .define("autoEnabled", true);

    public static final ForgeConfigSpec.BooleanValue INCLUDE_MINES = BUILDER
      .comment("Also pre-order for mines (fences, planks, cobblestone for tunnels).",
        "Off by default: a mine can take crafters away from builders. Command: /craftersahead config mines on|off")
      .define("includeMines", false);

    public static final ForgeConfigSpec.BooleanValue WINDOW_NEEDS_CLIPBOARD = BUILDER
      .comment("The \"Crafting ahead\" window key (J) works only with a MineColonies clipboard in the inventory",
        "(or in creative). The button in the builder's hut always works.")
      .define("windowNeedsClipboard", true);

    public static final ForgeConfigSpec.IntValue CHECK_INTERVAL_SECONDS = BUILDER
      .comment("How often (in seconds) the mod checks builders and creates requests")
      .defineInRange("checkIntervalSeconds", 30, 5, 600);

    public static final ForgeConfigSpec.IntValue REREQUEST_COOLDOWN_SECONDS = BUILDER
      .comment("Re-request cooldown: the same item is requested for the same builder at most once per this many seconds")
      .defineInRange("rerequestCooldownSeconds", 300, 0, 3600);

    public static final ForgeConfigSpec.IntValue REQUEST_TIMEOUT_MINUTES = BUILDER
      .comment("If our request stays unfinished longer than this many minutes (e.g. the crafter lacks ingredients),",
        "the mod cancels it so it doesn't block the builder's limit. 0 = never cancel")
      .defineInRange("requestTimeoutMinutes", 20, 0, 600);

    public static final ForgeConfigSpec.IntValue MAX_ACTIVE_PER_BUILDER = BUILDER
      .comment("How many unfinished requests from this mod a single builder may have at once")
      .defineInRange("maxActivePerBuilder", 1, 1, 10);

    public static final ForgeConfigSpec.IntValue RESERVE = BUILDER
      .comment("Reserve of gathered ingredients in storage. If no one in the colony can craft an ingredient",
               "(shroomlight, diamonds, ender pearls...), the mod won't use the last this many in warehouses. 0 = off.")
      .defineInRange("reserve", 64, 0, 10000);

    public static final ForgeConfigSpec.BooleanValue PRE_DELIVERY = BUILDER
      .comment("Pre-delivery: couriers bring the builder's gathered materials (cobblestone, logs, dirt... that no one crafts)",
        "from the warehouse before the builder asks for them. Command: /craftersahead config delivery on|off")
      .define("preDelivery", true);

    public static final ForgeConfigSpec.IntValue FREE_SLOT_RESERVE = BUILDER
      .comment("The mod never fills the builder's racks: this many slots in the hut and its racks always stay free.",
        "Applies to everything the mod orders, crafted or delivered.")
      .defineInRange("freeSlotReserve", 2, 0, 54);

    public static final ForgeConfigSpec.IntValue COURIER_BUSY_TASKS = BUILDER
      .comment("Pre-delivery waits while every courier already has at least this many deliveries queued",
        "(routine pickups from huts are not counted), so it never holds up urgent deliveries.",
        "Orders to crafters are not affected.")
      .defineInRange("courierBusyTasks", 2, 1, 50);

    /** Редкие предметы по умолчанию: их мод сам не заказывает и не тратит как ингредиенты. */
    public static final List<String> DEFAULT_BLACKLIST = List.of(
      "minecraft:diamond", "minecraft:diamond_block",
      "minecraft:emerald", "minecraft:emerald_block",
      "minecraft:netherite_ingot", "minecraft:netherite_scrap", "minecraft:netherite_block", "minecraft:ancient_debris",
      "minecraft:nether_star", "minecraft:beacon",
      "minecraft:shroomlight", "minecraft:end_rod", "minecraft:dragon_breath",
      "minecraft:heart_of_the_sea", "minecraft:totem_of_undying", "minecraft:enchanted_golden_apple");

    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> BLACKLIST = BUILDER
      .comment("Items the mod never requests and never uses as recipe ingredients.",
               "Format: \"minecraft:diamond\" or tag \"#c:gems\". Change: /craftersahead blacklist add|remove <item>")
      .defineListAllowEmpty(List.of("blacklist"), () -> DEFAULT_BLACKLIST, o -> o instanceof String s && !s.isBlank());

    /**
     * У каких ремесленников мод может заказывать. Здания MineColonies по группам (секции в файле и в экране настроек).
     * По умолчанию разрешены все. Ключ — id здания MineColonies (minecolonies:<id>).
     */
    public static final Map<String, List<String>> CRAFTER_GROUPS = new LinkedHashMap<>();
    static
    {
        CRAFTER_GROUPS.put("wood", List.of("sawmill", "lumberjack", "fletcher"));
        CRAFTER_GROUPS.put("stone", List.of("stonemason", "stonesmeltery", "crusher", "sifter", "concretemixer"));
        CRAFTER_GROUPS.put("metal", List.of("blacksmith", "smeltery", "glassblower", "mechanic"));
        CRAFTER_GROUPS.put("food", List.of("baker", "cook", "kitchen", "farmer", "plantation"));
        CRAFTER_GROUPS.put("other", List.of("dyer", "enchanter", "alchemist", "netherworker", "graveyard"));
    }

    /** id здания → «можно заказывать у него». */
    public static final Map<String, ForgeConfigSpec.BooleanValue> CRAFTERS = new LinkedHashMap<>();

    static
    {
        BUILDER.comment("Which crafters the mod may pre-order from. true = allowed, false = not allowed",
          "(e.g. so the forester isn't distracted from chopping by stripping logs). Command: /craftersahead config crafter <building> on|off")
          .push("crafters");
        for (final Map.Entry<String, List<String>> group : CRAFTER_GROUPS.entrySet())
        {
            BUILDER.push(group.getKey());
            for (final String id : group.getValue())
            {
                CRAFTERS.put(id, BUILDER.define(id, true));
            }
            BUILDER.pop();
        }
        BUILDER.pop();
    }

    /** Можно ли заказывать у здания с таким id (minecolonies:<id> → <id>). Неизвестные здания (из аддонов) — можно. */
    public static boolean crafterAllowed(final String id)
    {
        final ForgeConfigSpec.BooleanValue value = CRAFTERS.get(id);
        return value == null || !SPEC.isLoaded() || value.get();
    }

    public static final ForgeConfigSpec SPEC = BUILDER.build();

    public static int reserve()
    {
        return SPEC.isLoaded() ? RESERVE.get() : 64;
    }

    public static boolean preDelivery()
    {
        return !SPEC.isLoaded() || PRE_DELIVERY.get();
    }

    public static int freeSlotReserve()
    {
        return SPEC.isLoaded() ? FREE_SLOT_RESERVE.get() : 2;
    }

    public static int courierBusyTasks()
    {
        return SPEC.isLoaded() ? COURIER_BUSY_TASKS.get() : 2;
    }

    public static List<? extends String> blacklist()
    {
        return SPEC.isLoaded() ? BLACKLIST.get() : DEFAULT_BLACKLIST;
    }

    /** Есть ли предмет в чёрном списке (по id или по тегу «#...»). */
    public static boolean isBlacklisted(final ItemStack stack)
    {
        if (stack.isEmpty())
        {
            return false;
        }
        final String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        for (final String entry : blacklist())
        {
            if (entry.startsWith("#"))
            {
                final ResourceLocation tag = ResourceLocation.tryParse(entry.substring(1));
                if (tag != null && stack.is(TagKey.create(Registries.ITEM, tag)))
                {
                    return true;
                }
            }
            else if (entry.equals(id))
            {
                return true;
            }
        }
        return false;
    }

    private Config() {}

    /** Настройки читаются только после загрузки мира — до этого возвращаем значения по умолчанию. */
    public static boolean autoEnabled()
    {
        return !SPEC.isLoaded() || AUTO_ENABLED.get();
    }

    public static boolean windowNeedsClipboard()
    {
        return !SPEC.isLoaded() || WINDOW_NEEDS_CLIPBOARD.get();
    }

    public static boolean includeMines()
    {
        return SPEC.isLoaded() && INCLUDE_MINES.get();
    }

    public static int checkIntervalTicks()
    {
        return (SPEC.isLoaded() ? CHECK_INTERVAL_SECONDS.get() : 30) * 20;
    }

    public static long rerequestCooldownTicks()
    {
        return (SPEC.isLoaded() ? REREQUEST_COOLDOWN_SECONDS.get() : 300) * 20L;
    }

    /** 0 — таймаут выключен. */
    public static long requestTimeoutTicks()
    {
        return (SPEC.isLoaded() ? REQUEST_TIMEOUT_MINUTES.get() : 20) * 60L * 20L;
    }

    public static int maxActivePerBuilder()
    {
        return SPEC.isLoaded() ? MAX_ACTIVE_PER_BUILDER.get() : 1;
    }
}
