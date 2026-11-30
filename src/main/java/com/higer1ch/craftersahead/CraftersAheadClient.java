package com.higer1ch.craftersahead;

import com.ldtteam.blockui.BOScreen;
import com.ldtteam.blockui.PaneBuilders;
import com.ldtteam.blockui.controls.ButtonImage;
import com.minecolonies.core.client.gui.modules.building.WindowBuilderResModule;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.ScreenEvent;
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
 * Только для клиента (игры с окном): кнопка «Настройки» у мода в меню «Моды» и окно «Заказы наперёд».
 * Отдельный класс — чтобы на выделенном сервере, где нет экранов, он вообще не загружался.
 */
public final class CraftersAheadClient
{
    /** Клавиша окна «Заказы наперёд» (по умолчанию J, меняется в «Управление»). */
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
        NeoForge.EVENT_BUS.addListener(CraftersAheadClient::onScreenInit);
    }

    private static final String HUT_BUTTON_ID = "craftersahead_why";

    /** Кнопку уже не добавить (MineColonies или BlockUI изменились) — больше не пытаемся. */
    private static boolean hutButtonBroken;

    /**
     * Кнопка с молотком на вкладке «Ресурсы» хижины строителя — открывает то же окно, что клавиша.
     * Окно MineColonies не подменяем: кнопка добавляется в уже открытое окно кодом
     * (слева от описания; справа может стоять кнопка EMI из Colony EMI Bridge).
     * <p>
     * WindowBuilderResModule — внутренний класс MineColonies: если его переименуют, ошибка
     * (NoClassDefFoundError) случилась бы на любом открытом экране. Поэтому вся проверка — внутри защиты.
     */
    private static void onScreenInit(final ScreenEvent.Init.Post event)
    {
        if (hutButtonBroken || !(event.getScreen() instanceof BOScreen screen))
        {
            return;
        }
        try
        {
            if (!(screen.getWindow() instanceof WindowBuilderResModule window) || window.findPaneByID(HUT_BUTTON_ID) != null)
            {
                return;
            }
            final ButtonImage button = new ButtonImage();
            button.setID(HUT_BUTTON_ID);
            // Мини-кнопка MineColonies с иконкой молотка; при наведении — светлее
            button.setImage(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/button_why.png"));
            button.setImageHighlight(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/button_why_highlight.png"));
            button.setSize(14, 15);
            // Внутри листа (бумага — x 9..182, с рваным краем), слева от заголовка (он с x=30)
            button.setPosition(14, 11);
            button.setHandler(b -> PacketDistributor.sendToServer(new WhyPayloads.Request(true)));
            window.addChild(button);
            // Подсказку — только после добавления: BlockUI требует, чтобы у кнопки уже было окно
            PaneBuilders.singleLineTooltip(Component.translatable("craftersahead.gui.why.title"), button);
        }
        catch (final RuntimeException | LinkageError e)
        {
            // Не роняем окно хижины из-за кнопки: в худшем случае её просто не будет
            hutButtonBroken = true;
            CraftersAhead.LOGGER.warn("Could not add the Crafters Ahead button to the builder hut; the J key still works", e);
        }
    }

    /** Нажали клавишу в игре (не в чате и не в другом окне) — просим у сервера данные для окна. */
    private static void onClientTick(final ClientTickEvent.Post event)
    {
        while (OPEN_WHY.consumeClick())
        {
            final Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.screen == null)
            {
                PacketDistributor.sendToServer(new WhyPayloads.Request(false));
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
            // Окно уже открыто (например, нажали кнопку автоматики) — обновляем на месте, чтобы не мигало
            if (Minecraft.getInstance().screen instanceof BOScreen screen && screen.getWindow() instanceof WhyWindow window)
            {
                window.update(data);
                return;
            }
            new WhyWindow(data).open();
        }
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not open the Crafters Ahead window", e);
        }
    }

    /** Сервер прислал настройки — показать их страницей в открытом окне «Заказы наперёд» (их просят только оттуда). */
    static void openSettings(final SettingsPayloads.Data data)
    {
        try
        {
            if (Minecraft.getInstance().screen instanceof BOScreen screen && screen.getWindow() instanceof WhyWindow window)
            {
                window.showSettings(data);
            }
        }
        catch (final RuntimeException | LinkageError e)
        {
            CraftersAhead.LOGGER.error("Could not open the Crafters Ahead settings window", e);
        }
    }
}
