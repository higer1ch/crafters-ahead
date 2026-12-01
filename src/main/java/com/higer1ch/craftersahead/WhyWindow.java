package com.higer1ch.craftersahead;

import com.ldtteam.blockui.Loader;
import com.ldtteam.blockui.Pane;
import com.ldtteam.blockui.controls.Button;
import com.ldtteam.blockui.controls.ButtonImage;
import com.ldtteam.blockui.controls.ItemIcon;
import com.ldtteam.blockui.controls.Text;
import com.ldtteam.blockui.views.BOWindow;
import com.ldtteam.blockui.views.Box;
import com.ldtteam.blockui.views.ScrollingList;
import com.ldtteam.blockui.views.View;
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

    /** Вкладка — кнопка MineColonies builder_button_medium, суженная до 72 px (вырезана середина, рамка цела). */
    private static final ResourceLocation TAB = ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/tab.png");
    /** Неактивная вкладка: то же, светлая и серая кнопки пополам (серая целиком слишком тёмная на бумаге). */
    private static final ResourceLocation TAB_INACTIVE = ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/tab_inactive.png");

    private static final int TAB_BUILDS = 0;
    private static final int TAB_ORDERS = 1;
    private static final int TAB_BLACKLIST = 2;

    /** Открытая вкладка (TAB_BUILDS / TAB_ORDERS / TAB_BLACKLIST). Помним до выхода из игры. */
    private static int tab = TAB_BUILDS;

    /** Строка-кнопка «+ Добавить предмет из руки» вверху «Исключений» (только оператору). */
    private static final WhyPayloads.Row ADD_ROW =
        new WhyPayloads.Row(WhyPayloads.Kind.ADD, net.minecraft.world.item.ItemStack.EMPTY, 0, Component.empty());

    /** Последние данные с сервера (после кнопки автоматики приходят новые — см. {@link #update}). */
    private WhyPayloads.Data data;
    /** Строки открытой вкладки. */
    private List<WhyPayloads.Row> rows;
    /** Строки, которые сейчас видны (без предметов свёрнутых строителей). */
    private final List<WhyPayloads.Row> visible = new ArrayList<>();
    private final ScrollingList list;
    private final ButtonImage tabBuilds;
    private final ButtonImage tabOrders;
    private final ButtonImage tabBlacklist;
    private final Text auto;
    private final ButtonImage autoToggle;
    private final Pane autoRibbon;
    /** Страница заказов (всё, кроме фона) и страница «Настройки» (подгружается при первом открытии). */
    private final Pane mainPage;
    private Pane settingsRoot;
    private SettingsPage settingsPage;

    public WhyWindow(final WhyPayloads.Data data)
    {
        super(LAYOUT);
        mainPage = findPaneByID("main_page");
        final Text title = findPaneOfTypeByID("title", Text.class);
        if (title != null)
        {
            title.setText(Component.translatable("craftersahead.gui.why.title"));
        }
        final ButtonImage settings = findPaneOfTypeByID("settings", ButtonImage.class);
        if (settings != null)
        {
            settings.setImageHighlight(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "textures/gui/icon_settings_highlight.png"));
            // Без подсказки: она оставалась висеть поверх страницы настроек после переключения
            settings.setHandler(b -> PacketDistributor.sendToServer(new SettingsPayloads.Request()));
        }
        tabBuilds = findPaneOfTypeByID("tab_builds", ButtonImage.class);
        tabOrders = findPaneOfTypeByID("tab_orders", ButtonImage.class);
        tabBlacklist = findPaneOfTypeByID("tab_blacklist", ButtonImage.class);
        if (tabBuilds != null)
        {
            tabBuilds.setText(Component.translatable("craftersahead.gui.why.tab_builds"));
            tabBuilds.setHandler(b -> switchTab(TAB_BUILDS));
        }
        if (tabOrders != null)
        {
            tabOrders.setHandler(b -> switchTab(TAB_ORDERS));
        }
        if (tabBlacklist != null)
        {
            tabBlacklist.setHandler(b -> switchTab(TAB_BLACKLIST));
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
     * Сервер прислал настройки — показать страницу «Настройки» вместо заказов (или обновить её, если уже открыта).
     * Окно при этом не закрывается, поэтому ничего не мигает.
     */
    void showSettings(final SettingsPayloads.Data settings)
    {
        if (settingsPage == null)
        {
            // Не прямо в окно: если родитель — само окно, BlockUI кладёт элементы settings.xml прямо в него
            // и возвращает само окно, и спрятать страницу целиком потом нельзя. Поэтому — в свой контейнер на весь лист
            final View holder = new View();
            holder.setSize(getWidth(), getHeight());
            holder.setPosition(0, 0);
            addChild(holder);
            settingsRoot = Loader.createFromXMLFile(SettingsPage.LAYOUT, holder);
            settingsPage = new SettingsPage(settingsRoot, settings, this::showOrders);
        }
        else
        {
            settingsPage.update(settings);
        }
        settingsRoot.setVisible(true);
        if (mainPage != null)
        {
            mainPage.setVisible(false);
        }
    }

    /** Каждый тик: страница настроек показывает объяснение настройки, если курсор задержался на её подписи. */
    @Override
    public void onUpdate()
    {
        super.onUpdate();
        if (settingsPage != null && settingsRoot != null && settingsRoot.isVisible())
        {
            settingsPage.tick();
        }
    }

    /** Стрелка «назад» в настройках: вернуть страницу заказов и попросить свежие данные (настройки могли их изменить). */
    private void showOrders()
    {
        if (settingsRoot != null)
        {
            settingsRoot.setVisible(false);
        }
        if (settingsPage != null)
        {
            settingsPage.hideTooltip();
        }
        if (mainPage != null)
        {
            mainPage.setVisible(true);
        }
        PacketDistributor.sendToServer(new WhyPayloads.Request(true));
    }

    /**
     * Показать новые данные в уже открытом окне — без закрытия и открытия заново (иначе окно мигает).
     * Вкладка, свёрнутые строители и прокрутка остаются.
     */
    void update(final WhyPayloads.Data newData)
    {
        this.data = newData;
        this.rows = rowsFor(tab);
        if (tabOrders != null)
        {
            final long orderCount = newData.orders().stream().filter(r -> r.kind() == WhyPayloads.Kind.ITEM).count();
            tabOrders.setText(Component.translatable("craftersahead.gui.why.tab_orders", orderCount));
        }
        if (tabBlacklist != null)
        {
            final long entries = newData.blacklist().stream().filter(r -> r.kind() == WhyPayloads.Kind.ENTRY).count();
            tabBlacklist.setText(Component.translatable("craftersahead.gui.why.tab_blacklist", entries));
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

    private List<WhyPayloads.Row> rowsFor(final int which)
    {
        return switch (which)
        {
            case TAB_ORDERS -> data.orders();
            case TAB_BLACKLIST -> data.blacklist();
            default -> data.rows();
        };
    }

    private void switchTab(final int which)
    {
        if (tab == which)
        {
            return;
        }
        tab = which;
        rows = rowsFor(which);
        styleTabs();
        rebuildVisible();
        list.refreshElementPanes();
        list.setScrollY(0);
    }

    /** Открытая вкладка — светлая кнопка с синим текстом, другая — приглушённая с тёмно-серым. */
    private void styleTabs()
    {
        styleTab(tabBuilds, tab == TAB_BUILDS);
        styleTab(tabOrders, tab == TAB_ORDERS);
        styleTab(tabBlacklist, tab == TAB_BLACKLIST);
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
        if (tab == TAB_BLACKLIST && data.canEdit())
        {
            visible.add(ADD_ROW);
        }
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
        return tab + "|" + header.text().getString();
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
        final Button remove = rowPane.findPaneOfTypeByID("remove", Button.class);

        if (toggle == null || note == null || icon == null || name == null || verdict == null || remove == null)
        {
            return; // разметка (why.xml) не совпала с кодом — лучше пустая строка, чем падение
        }

        final WhyPayloads.Kind kind = row.kind();

        // Лёгкое разделение: бледная тонкая рамка у предметов и пояснений, у плашек строителей — без рамки
        if (rowPane instanceof Box box)
        {
            box.setLineWidth(kind == WhyPayloads.Kind.BUILDER || kind == WhyPayloads.Kind.ADD ? 0 : 1);
            box.setColor(0xDA, 0xCD, 0xAF);
        }

        final boolean itemLike = kind == WhyPayloads.Kind.ITEM || kind == WhyPayloads.Kind.ENTRY;
        toggle.setVisible(kind == WhyPayloads.Kind.BUILDER || kind == WhyPayloads.Kind.ADD);
        note.setVisible(kind == WhyPayloads.Kind.NOTE);
        icon.setVisible(itemLike);
        name.setVisible(itemLike);
        verdict.setVisible(itemLike);
        remove.setVisible(kind == WhyPayloads.Kind.ENTRY && data.canEdit());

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
            case ADD ->
            {
                // Та же плашка, что у строителя, но действие: добавить в «Исключения» предмет из главной руки
                toggle.setText(Component.translatable("craftersahead.gui.blacklist.add"));
                toggle.setColors(0xFF2F6F1F, 0xFF1F3F9F, 0xFF7F7F7F);
                toggle.setHandler(b -> PacketDistributor.sendToServer(new WhyPayloads.Blacklist(true, "")));
            }
            case ENTRY ->
            {
                // text — сама запись: "minecraft:diamond" или тег "#c:gems"
                final String entry = row.text().getString();
                final boolean isTag = entry.startsWith("#");
                icon.setItem(row.stack());
                name.setText(isTag || row.stack().isEmpty() ? Component.literal(entry) : row.stack().getHoverName().copy());
                verdict.setText(isTag
                    ? onPaper(Component.translatable("craftersahead.gui.blacklist.tag"))
                    : Component.literal("§8" + entry));
                remove.setText(Component.literal("✕"));
                remove.setColors(0xFFAA0000, 0xFFFF3333, 0xFF7F7F7F);
                remove.setHandler(b -> PacketDistributor.sendToServer(new WhyPayloads.Blacklist(false, entry)));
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
