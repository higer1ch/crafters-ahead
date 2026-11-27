package com.craftersahead;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.NotNull;

/**
 * Наши заказы в сохранении мира (world/data/craftersahead.dat).
 * Без этого после перезапуска игры мод «забывал» свои заказы: лимит на строителя не соблюдался,
 * а таймаут старые заказы больше не снимал (тест 3, 26.11).
 * Сами данные живут в AheadRequester (OUR_REQUESTS / CREATED), этот класс только пишет и читает их.
 */
public class OurRequestsData extends SavedData
{
    private static final String NAME = CraftersAhead.MOD_ID;

    private static final Factory<OurRequestsData> FACTORY = new Factory<>(OurRequestsData::new, OurRequestsData::load, null);

    /** Текущий сервер (одиночный мир или выделенный) — чтобы помечать данные к сохранению. */
    private static MinecraftServer server;

    /** Мир запущен: подгрузить наши заказы из сохранения. */
    public static void onServerStarted(final MinecraftServer srv)
    {
        server = srv;
        AheadRequester.clearTracking();
        get(); // при первом обращении NeoForge читает файл и вызывает load()
        OurTokensPayload.broadcast();
        CraftersAhead.LOGGER.info("Crafters Ahead: loaded {} tracked requests from save", AheadRequester.trackedCount());
    }

    /** Мир закрыт: забыть всё, чтобы заказы одного мира не попали в другой. */
    public static void onServerStopped()
    {
        server = null;
        AheadRequester.clearTracking();
        OurTokensPayload.clear();
    }

    public static boolean hasServer()
    {
        return server != null;
    }

    /** Список наших заказов изменился — сохранить вместе с миром и обновить метки в журнале у игроков. */
    public static void markDirty()
    {
        final OurRequestsData data = get();
        if (data != null)
        {
            data.setDirty();
        }
        OurTokensPayload.broadcast();
    }

    private static OurRequestsData get()
    {
        if (server == null)
        {
            return null;
        }
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    private static OurRequestsData load(final CompoundTag tag, final HolderLookup.Provider provider)
    {
        final ListTag list = tag.getList("requests", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++)
        {
            AheadRequester.restore(list.getCompound(i), provider);
        }
        return new OurRequestsData();
    }

    @Override
    public @NotNull CompoundTag save(final @NotNull CompoundTag tag, final HolderLookup.@NotNull Provider provider)
    {
        tag.put("requests", AheadRequester.saveAll(provider));
        return tag;
    }
}
