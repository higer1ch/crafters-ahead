package com.higer1ch.craftersahead;

import com.ldtteam.blockui.Pane;
import com.ldtteam.blockui.controls.Button;
import com.ldtteam.blockui.controls.ButtonImage;
import com.ldtteam.blockui.controls.Text;
import com.ldtteam.blockui.controls.Tooltip;
import com.ldtteam.blockui.views.Box;
import com.ldtteam.blockui.views.ScrollingList;
import com.ldtteam.blockui.views.View;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Страница «Настройки» внутри окна «Заказы наперёд» ({@link WhyWindow}): те же настройки, что /craftersahead config.
 * Видят все, менять может оператор — у остальных нет кнопок, а сервер всё равно проверяет права сам.
 * Разметка — assets/craftersahead/gui/settings.xml; окно подгружает её к себе и показывает вместо списка заказов
 * (без закрытия и открытия окна — поэтому ничего не мигает). Только клиент.
 */
public final class SettingsPage
{
    static final ResourceLocation LAYOUT = ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "gui/settings.xml");

    /**
     * Группы, свёрнутые не так, как по умолчанию (помним до выхода из игры). По умолчанию «Общие» развёрнуты,
     * группы ремесленников свёрнуты — их 22, иначе общие настройки утонули бы в списке.
     */
    private static final Set<String> FLIPPED = new HashSet<>();

    private SettingsPayloads.Data data;
    /** Строки, которые сейчас видны (без содержимого свёрнутых групп). */
    private final List<SettingsPayloads.Entry> visible = new ArrayList<>();
    private final ScrollingList list;
    private final Text hint;

    // ---- Подсказка с объяснением настройки: появляется, если курсор задержался на подписи
    /** Через сколько тиков (20 в секунду) показать подсказку. */
    private static final int DESC_DELAY_TICKS = 10;
    /** Ширина подсказки: длинные объяснения переносятся на несколько строк. */
    private static final int DESC_WIDTH = 180;
    private final Tooltip tooltip;
    /** Какая настройка сейчас в какой строке списка (строки переиспользуются при прокрутке). */
    private final Map<Pane, SettingsPayloads.Entry> rows = new IdentityHashMap<>();
    private Pane hoveredRow;
    private int hoverTicks;

    /**
     * @param root корень подгруженной разметки settings.xml
     * @param back что делать по стрелке «назад» (окно показывает обратно список заказов)
     */
    SettingsPage(final Pane root, final SettingsPayloads.Data data, final Runnable back)
    {
        // Данные — до setDataProvider: список сразу спрашивает число строк
        this.data = data;
        final Text title = root.findPaneOfTypeByID("settings_title", Text.class);
        if (title != null)
        {
            title.setText(Component.translatable("craftersahead.gui.settings.title"));
        }
        final ButtonImage backButton = root.findPaneOfTypeByID("back", ButtonImage.class);
        if (backButton != null)
        {
            backButton.setImageHighlight(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/icon_back_highlight.png"));
            backButton.setHandler(b -> back.run());
        }
        hint = root.findPaneOfTypeByID("hint", Text.class);
        list = root.findPaneOfTypeByID("settings_rows", ScrollingList.class);
        if (list == null)
        {
            throw new IllegalStateException("settings.xml has no list with id \"settings_rows\"");
        }
        // Одна подсказка на всю страницу: показываем её сами, с задержкой (у подсказок BlockUI задержки нет)
        tooltip = new Tooltip();
        tooltip.setMaxWidth(DESC_WIDTH);
        tooltip.setVisible(false);
        if (root instanceof View view)
        {
            view.addChild(tooltip);
        }
        list.setDataProvider(new ScrollingList.DataProvider()
        {
            @Override
            public int getElementCount()
            {
                return visible.size();
            }

            @Override
            public void updateElement(final int index, final Pane rowPane)
            {
                fillRow(visible.get(index), rowPane);
            }
        });
        update(data);
    }

    /** Новые данные с сервера (после изменения настройки) — на месте, без переоткрытия; прокрутка остаётся. */
    void update(final SettingsPayloads.Data newData)
    {
        this.data = newData;
        rebuildVisible();
        if (hint != null)
        {
            hint.setText(Component.translatable(newData.canEdit()
                ? "craftersahead.gui.settings.hint_op" : "craftersahead.gui.settings.hint_read_only"));
        }
        list.refreshElementPanes();
    }

    private static boolean collapsed(final SettingsPayloads.Entry header)
    {
        final boolean byDefault = !"group.general".equals(header.key());
        return byDefault != FLIPPED.contains(header.key());
    }

    private void rebuildVisible()
    {
        visible.clear();
        boolean hide = false;
        for (final SettingsPayloads.Entry e : data.entries())
        {
            if (e.kind() == SettingsPayloads.Kind.HEADER)
            {
                hide = collapsed(e);
                visible.add(e);
            }
            else if (!hide)
            {
                visible.add(e);
            }
        }
    }

    private void toggleGroup(final SettingsPayloads.Entry header)
    {
        if (!FLIPPED.remove(header.key()))
        {
            FLIPPED.add(header.key());
        }
        rebuildVisible();
        list.refreshElementPanes();
    }

    /** Для свёрнутой группы: «(N)», а если в ней только переключатели — «(вкл/всего)», например ремесленники «(3/3)». */
    private String groupCount(final SettingsPayloads.Entry header)
    {
        int total = 0;
        int on = 0;
        boolean onlyToggles = true;
        boolean inside = false;
        for (final SettingsPayloads.Entry e : data.entries())
        {
            if (e.kind() == SettingsPayloads.Kind.HEADER)
            {
                if (inside)
                {
                    break;
                }
                inside = e == header;
            }
            else if (inside)
            {
                total++;
                onlyToggles &= e.kind() == SettingsPayloads.Kind.TOGGLE;
                on += e.kind() == SettingsPayloads.Kind.TOGGLE && e.value() != 0 ? 1 : 0;
            }
        }
        return onlyToggles ? " (" + on + "/" + total + ")" : " (" + total + ")";
    }

    private void fillRow(final SettingsPayloads.Entry entry, final Pane rowPane)
    {
        final Text label = rowPane.findPaneOfTypeByID("label", Text.class);
        final Button minus = rowPane.findPaneOfTypeByID("minus", Button.class);
        final Text value = rowPane.findPaneOfTypeByID("value", Text.class);
        final Button plus = rowPane.findPaneOfTypeByID("plus", Button.class);
        final Button toggle = rowPane.findPaneOfTypeByID("toggle", Button.class);
        final Button group = rowPane.findPaneOfTypeByID("group", Button.class);
        if (label == null || minus == null || value == null || plus == null || toggle == null || group == null)
        {
            return; // разметка не совпала с кодом — пустая строка лучше падения
        }
        final boolean edit = data.canEdit();
        final SettingsPayloads.Kind kind = entry.kind();
        rows.put(rowPane, entry);

        // Тонкая бледная рамка у настроек, у заголовков групп — без рамки (как в «Заказах наперёд»)
        if (rowPane instanceof Box box)
        {
            box.setLineWidth(kind == SettingsPayloads.Kind.HEADER ? 0 : 1);
            box.setColor(0xDA, 0xCD, 0xAF);
        }

        // Заголовок группы — плашка-кнопка во всю ширину, как у строителя в «Заказах наперёд»
        label.setVisible(kind != SettingsPayloads.Kind.HEADER);
        group.setVisible(kind == SettingsPayloads.Kind.HEADER);
        label.setText(entry.label().copy());
        minus.setVisible(kind == SettingsPayloads.Kind.NUMBER && edit);
        plus.setVisible(kind == SettingsPayloads.Kind.NUMBER && edit);
        toggle.setVisible(kind == SettingsPayloads.Kind.TOGGLE && edit);
        value.setVisible(kind == SettingsPayloads.Kind.NUMBER || (kind == SettingsPayloads.Kind.TOGGLE && !edit));

        switch (kind)
        {
            case NUMBER ->
            {
                value.setText(numberText(entry));
                minus.setText(Component.literal("-"));
                plus.setText(Component.literal("+"));
                minus.setColors(0xFF4A3420, 0xFF1F3F9F, 0xFF7F7F7F);
                plus.setColors(0xFF4A3420, 0xFF1F3F9F, 0xFF7F7F7F);
                minus.setHandler(b -> change(entry, -1));
                plus.setHandler(b -> change(entry, 1));
            }
            case TOGGLE ->
            {
                final Component state = onOff(entry.value() != 0);
                value.setText(state);
                toggle.setText(state);
                toggle.setColors(0xFF000000, 0xFF1F3F9F, 0xFF7F7F7F);
                toggle.setHandler(b -> send(entry.key(), entry.value() != 0 ? 0 : 1));
            }
            case HEADER ->
            {
                final boolean folded = collapsed(entry);
                final Component text = Component.literal(folded ? " ▸ " : " ▾ ").append(entry.label());
                group.setText(folded ? text.copy().append(Component.literal(groupCount(entry))) : text);
                group.setColors(0xFF1F3F9F, 0xFF3F7F1F, 0xFF7F7F7F);
                group.setHandler(b -> toggleGroup(entry));
            }
        }
    }

    /**
     * Каждый тик, пока страница открыта (зовёт окно): если курсор полсекунды держится на подписи настройки —
     * показать объяснение, что она делает. Ушёл с подписи — спрятать.
     */
    void tick()
    {
        Pane over = null;
        for (final Map.Entry<Pane, SettingsPayloads.Entry> row : rows.entrySet())
        {
            final Pane label = row.getKey().findPaneByID("label");
            if (row.getValue().kind() != SettingsPayloads.Kind.HEADER && label != null && label.isVisible() && label.wasCursorInPane())
            {
                over = row.getKey();
                break;
            }
        }
        if (over != hoveredRow)
        {
            hoveredRow = over;
            hoverTicks = 0;
            tooltip.setVisible(false);
            return;
        }
        if (over == null || ++hoverTicks != DESC_DELAY_TICKS)
        {
            return;
        }
        final SettingsPayloads.Entry entry = rows.get(over);
        final Component desc = description(entry);
        if (desc != null)
        {
            tooltip.setText(desc);
            tooltip.setVisible(true);
        }
    }

    /** Страница спрятана (стрелка «назад») — подсказка не должна остаться висеть. */
    void hideTooltip()
    {
        hoveredRow = null;
        hoverTicks = 0;
        tooltip.setVisible(false);
    }

    /** Объяснение из lang-файла: craftersahead.gui.settings.desc.<ключ>; у ремесленников — одно общее. */
    private static Component description(final SettingsPayloads.Entry entry)
    {
        if (entry.key().startsWith("crafter."))
        {
            return Component.translatable("craftersahead.gui.settings.desc.crafter", entry.label());
        }
        final String key = "craftersahead.gui.settings.desc." + entry.key();
        return I18n.exists(key) ? Component.translatable(key) : null;
    }

    /** «−»/«+»: шаг настройки, с Shift — в 10 раз больше. Границы клиент тоже соблюдает, но решает сервер. */
    private void change(final SettingsPayloads.Entry entry, final int direction)
    {
        final int step = entry.step() * (Screen.hasShiftDown() ? 10 : 1);
        final int next = Math.max(entry.min(), Math.min(entry.max(), entry.value() + direction * step));
        if (next != entry.value())
        {
            send(entry.key(), next);
        }
    }

    private static void send(final String key, final int value)
    {
        PacketDistributor.sendToServer(new SettingsPayloads.Set(key, value));
    }

    /** «30 с», «20 мин»; у 0 бывает свой текст («никогда», «выкл») — ключ unit + ".zero". */
    private static Component numberText(final SettingsPayloads.Entry entry)
    {
        if (entry.value() == 0 && I18n.exists(entry.unit() + ".zero"))
        {
            return Component.translatable(entry.unit() + ".zero");
        }
        return Component.translatable(entry.unit(), entry.value());
    }

    private static Component onOff(final boolean on)
    {
        return Component.translatable(on ? "craftersahead.gui.settings.on" : "craftersahead.gui.settings.off");
    }
}
