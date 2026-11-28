package com.higer1ch.craftersahead;

import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Только для клиента (игры с окном): кнопка «Настройки» у мода в меню «Моды».
 * Отдельный класс — чтобы на выделенном сервере, где нет экранов, он вообще не загружался.
 */
public final class CraftersAheadClient
{
    private CraftersAheadClient() {}

    public static void init(final ModContainer modContainer)
    {
        // Встроенный экран настроек NeoForge: сам строит переключатели и поля по Config.SPEC.
        // Серверные настройки (наши) доступны в нём, когда открыт одиночный мир (Esc → Моды → Crafters Ahead → Настройки).
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
