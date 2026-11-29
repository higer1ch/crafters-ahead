package com.higer1ch.craftersahead;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Только для клиента (игры с окном): кнопка «Настройки» у мода в меню «Моды» и окно «Почему».
 * Отдельный класс — чтобы на выделенном сервере, где нет экранов, он вообще не загружался.
 */
public final class CraftersAheadClient
{
    /** Клавиша окна «Почему» (по умолчанию J, меняется в «Управление»). */
    private static final KeyMapping OPEN_WHY = new KeyMapping("key.craftersahead.why",
        InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, "key.categories.craftersahead");

    private CraftersAheadClient() {}

    public static void init(final ModContainer modContainer, final IEventBus modEventBus)
    {
        // Встроенный экран настроек NeoForge: сам строит переключатели и поля по Config.SPEC.
        // Серверные настройки (наши) доступны в нём, когда открыт одиночный мир (Esc → Моды → Crafters Ahead → Настройки).
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);

        modEventBus.addListener((RegisterKeyMappingsEvent event) -> event.register(OPEN_WHY));
        NeoForge.EVENT_BUS.addListener(CraftersAheadClient::onClientTick);
    }

    /** Нажали клавишу в игре (не в чате и не в другом окне) — просим у сервера данные для окна. */
    private static void onClientTick(final ClientTickEvent.Post event)
    {
        while (OPEN_WHY.consumeClick())
        {
            final Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.screen == null)
            {
                PacketDistributor.sendToServer(new WhyPayloads.Request());
            }
        }
    }

    /** Сервер прислал данные — открыть окно. */
    static void openWhy(final WhyPayloads.Data data)
    {
        // Ошибка в обработчике пакета выкидывает игрока из мира — окно того не стоит:
        // в худшем случае оно просто не откроется, а причина будет в логе
        try
        {
            new WhyWindow(data).open();
        }
        catch (final RuntimeException e)
        {
            CraftersAhead.LOGGER.error("Could not open the Crafters Ahead window", e);
        }
    }
}
