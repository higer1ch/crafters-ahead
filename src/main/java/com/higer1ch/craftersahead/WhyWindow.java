package com.higer1ch.craftersahead;

import com.ldtteam.blockui.Pane;
import com.ldtteam.blockui.controls.Button;
import com.ldtteam.blockui.controls.ButtonImage;
import com.ldtteam.blockui.controls.ItemIcon;
import com.ldtteam.blockui.controls.Text;
import com.ldtteam.blockui.views.BOWindow;
import com.ldtteam.blockui.views.Box;
import com.ldtteam.blockui.views.ScrollingList;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Окно «Заказы наперёд» (BlockUI): по каждому строителю колонии — заказан ли каждый его предмет и почему.
 * Кнопка «v» у строителя сворачивает его предметы. Внешний вид — в assets/craftersahead/gui/why.xml,
 * здесь только заполнение данными. Только клиент.
 */
public final class WhyWindow extends BOWindow
{
    private static final ResourceLocation LAYOUT = ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "gui/why.xml");

    /** Какие строители свёрнуты (вкладка + текст заголовка) — помним, пока игра запущена. */
    private static final Set<String> COLLAPSED = new HashSet<>();

    private static final ResourceLocation TAB = ResourceLocation.fromNamespaceAndPath("minecolonies", "textures/gui/builderhut/builder_button_medium.png");
    /** Неактивная вкладка: светлая и серая кнопки MineColonies пополам (серая целиком слишком тёмная на бумаге). */
    private static final ResourceLocation TAB_INACTIVE = ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/tab_inactive.png");

    /** Открытая вкладка: false — «Стройки», true — «Заказано». Помним до выхода из игры. */
    private static boolean ordersTab = false;

    /** Последние данные с сервера (после кнопки автоматики приходят новые — см. {@link #update}). */
    private WhyPayloads.Data data;
    /** Строки открытой вкладки. */
    private List<WhyPayloads.Row> rows;
    /** Строки, которые сейчас видны (без предметов свёрнутых строителей). */
    private final List<WhyPayloads.Row> visible = new ArrayList<>();
    private final ScrollingList list;
    private final ButtonImage tabBuilds;
    private final ButtonImage tabOrders;
    private final Text auto;
    private final ButtonImage autoToggle;
    private final Pane autoRibbon;

    public WhyWindow(final WhyPayloads.Data data)
    {
        super(LAYOUT);
        final Text title = findPaneOfTypeByID("title", Text.class);
        if (title != null)
        {
            title.setText(Component.translatable("craftersahead.gui.why.title"));
        }
        tabBuilds = findPaneOfTypeByID("tab_builds", ButtonImage.class);
        tabOrders = findPaneOfTypeByID("tab_orders", ButtonImage.class);
        if (tabBuilds != null)
        {
            tabBuilds.setText(Component.translatable("craftersahead.gui.why.tab_builds"));
            tabBuilds.setHandler(b -> switchTab(false));
        }
        if (tabOrders != null)
        {
            tabOrders.setHandler(b -> switchTab(true));
        }
        styleTabs();
        auto = findPaneOfTypeByID("auto", Text.class);
        autoToggle = findPaneOfTypeByID("auto_toggle", ButtonImage.class);
        autoRibbon = findPaneByID("auto_ribbon");
        if (autoToggle != null)
        {
            // Как заголовок окна — синим, при наведении темнее; слово «включена/выключена» всё равно зелёное/красное
            autoToggle.setColors(0xFF1F3F9F, 0xFF0A1A5A, 0xFF7F7F7F);
            autoToggle.setHandler(b -> PacketDistributor.sendToServer(new WhyPayloads.SetAuto(!this.data.autoEnabled())));
        }

        list = findPaneOfTypeByID("rows", ScrollingList.class);
        if (list == null)
        {
            throw new IllegalStateException("why.xml has no list with id \"rows\"");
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

    /**
     * Показать новые данные в уже открытом окне — без закрытия и открытия заново (иначе окно мигает).
     * Вкладка, свёрнутые строители и прокрутка остаются.
     */
    void update(final WhyPayloads.Data newData)
    {
        this.data = newData;
        this.rows = ordersTab ? newData.orders() : newData.rows();
        if (tabOrders != null)
        {
            final long orderCount = newData.orders().stream().filter(r -> r.kind() == WhyPayloads.Kind.ITEM).count();
            tabOrders.setText(Component.translatable("craftersahead.gui.why.tab_orders", orderCount));
        }
        // Строка автоматики: обычному игроку — текст, оператору — лента с кнопкой (клик переключает).
        // «включена» зелёным, «выключена» красным — цвет задан в lang-файле (§2 / §4)
        final boolean op = newData.canEdit() && autoToggle != null;
        if (autoRibbon != null)
        {
            autoRibbon.setVisible(op);
        }
        if (auto != null)
        {
            auto.setVisible(!op);
            auto.setText(Component.translatable(
                newData.autoEnabled() ? "craftersahead.gui.why.auto_on" : "craftersahead.gui.why.auto_off"));
        }
        if (autoToggle != null)
        {
            autoToggle.setVisible(op);
            autoToggle.setText(Component.translatable(
                newData.autoEnabled() ? "craftersahead.gui.why.auto_on" : "craftersahead.gui.why.auto_off_short"));
        }
        rebuildVisible();
        list.refreshElementPanes();
    }

    private void switchTab(final boolean orders)
    {
        if (ordersTab == orders)
        {
            return;
        }
        ordersTab = orders;
        rows = orders ? data.orders() : data.rows();
        styleTabs();
        rebuildVisible();
        list.refreshElementPanes();
        list.setScrollY(0);
    }

    /** Открытая вкладка — светлая кнопка с синим текстом, другая — приглушённая с тёмно-серым. */
    private void styleTabs()
    {
        styleTab(tabBuilds, !ordersTab);
        styleTab(tabOrders, ordersTab);
    }

    private static void styleTab(final ButtonImage tab, final boolean active)
    {
        if (tab == null)
        {
            return;
        }
        tab.setImage(active ? TAB : TAB_INACTIVE);
        tab.setImageHighlight(active ? TAB : TAB_INACTIVE);
        tab.setColors(active ? 0xFF1F3F9F : 0xFF4A4A4A, 0xFF3F7F1F, 0xFF7F7F7F);
    }

    /** Пересобрать видимые строки: у свёрнутого строителя оставить только его заголовок. */
    private void rebuildVisible()
    {
        visible.clear();
        boolean hide = false;
        for (final WhyPayloads.Row row : rows)
        {
            if (row.kind() == WhyPayloads.Kind.BUILDER)
            {
                hide = COLLAPSED.contains(key(row));
                visible.add(row);
            }
            else if (!hide)
            {
                visible.add(row);
            }
        }
    }

    private static String key(final WhyPayloads.Row header)
    {
        return (ordersTab ? "orders|" : "builds|") + header.text().getString();
    }

    /** Сколько строк (предметов и пояснений) у строителя под этим заголовком. */
    private int childCount(final WhyPayloads.Row header)
    {
        int count = 0;
        boolean inside = false;
        for (final WhyPayloads.Row row : rows)
        {
            if (row.kind() == WhyPayloads.Kind.BUILDER)
            {
                if (inside)
                {
                    break;
                }
                inside = row == header;
            }
            else if (inside && row.kind() == WhyPayloads.Kind.ITEM)
            {
                count++;
            }
        }
        return count;
    }

    private void toggle(final WhyPayloads.Row header)
    {
        if (!COLLAPSED.remove(key(header)))
        {
            COLLAPSED.add(key(header));
        }
        rebuildVisible();
        list.refreshElementPanes();
    }

    /** Одна строка: у строителя — кнопка «v»/«>» и заголовок, у предмета — иконка, «N × название» и вердикт. */
    private void fillRow(final WhyPayloads.Row row, final Pane rowPane)
    {
        final Button toggle = rowPane.findPaneOfTypeByID("toggle", Button.class);
        final Text note = rowPane.findPaneOfTypeByID("note", Text.class);
        final ItemIcon icon = rowPane.findPaneOfTypeByID("icon", ItemIcon.class);
        final Text name = rowPane.findPaneOfTypeByID("name", Text.class);
        final Text verdict = rowPane.findPaneOfTypeByID("verdict", Text.class);

        if (toggle == null || note == null || icon == null || name == null || verdict == null)
        {
            return; // разметка (why.xml) не совпала с кодом — лучше пустая строка, чем падение
        }

        final WhyPayloads.Kind kind = row.kind();

        // Лёгкое разделение: бледная тонкая рамка у предметов и пояснений, у плашек строителей — без рамки
        if (rowPane instanceof Box box)
        {
            box.setLineWidth(kind == WhyPayloads.Kind.BUILDER ? 0 : 1);
            box.setColor(0xDA, 0xCD, 0xAF);
        }

        toggle.setVisible(kind == WhyPayloads.Kind.BUILDER);
        note.setVisible(kind == WhyPayloads.Kind.NOTE);
        icon.setVisible(kind == WhyPayloads.Kind.ITEM);
        name.setVisible(kind == WhyPayloads.Kind.ITEM);
        verdict.setVisible(kind == WhyPayloads.Kind.ITEM);

        switch (kind)
        {
            case BUILDER ->
            {
                // Вся плашка — одна кнопка: «▾ имя» (развёрнут) или «▸ имя (N)» (свёрнут, N скрытых предметов)
                final boolean collapsed = COLLAPSED.contains(key(row));
                final Component label = Component.literal(collapsed ? " ▸ " : " ▾ ").append(row.text());
                toggle.setText(collapsed ? label.copy().append(Component.literal(" (" + childCount(row) + ")")) : label);
                toggle.setColors(0xFF1F3F9F, 0xFF3F7F1F, 0xFF7F7F7F);
                toggle.setHandler(b -> toggle(row));
            }
            case NOTE -> note.setText(onPaper(row.text()));
            case ITEM ->
            {
                icon.setItem(row.stack());
                name.setText(Component.literal(row.amount() + " × ").append(row.stack().getHoverName()));
                verdict.setText(onPaper(row.text()));
            }
        }
    }

    /**
     * Тексты вердиктов общие с командой /craftersahead why, и цвета в них подобраны для тёмного чата
     * (светло-серый, светло-зелёный…). На бумаге они бледные — меняем на тёмные варианты тех же цветов.
     */
    private static Component onPaper(final Component text)
    {
        final String s = text.getString()
            .replace("§7", "§8")  // серый → тёмно-серый
            .replace("§a", "§2")  // светло-зелёный → зелёный
            .replace("§e", "§6")  // жёлтый → оранжевый
            .replace("§b", "§3")  // голубой → бирюзовый
            .replace("§c", "§4")  // светло-красный → тёмно-красный
            .replace("§f", "§0"); // белый → чёрный
        return Component.literal(s.startsWith("§") ? s : "§8" + s);
    }
}
