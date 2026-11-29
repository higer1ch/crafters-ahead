package com.higer1ch.craftersahead;

import com.ldtteam.blockui.Pane;
import com.ldtteam.blockui.controls.ItemIcon;
import com.ldtteam.blockui.controls.Text;
import com.ldtteam.blockui.views.BOWindow;
import com.ldtteam.blockui.views.Box;
import com.ldtteam.blockui.views.ScrollingList;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Окно «Почему» (BlockUI): по каждому строителю колонии — заказан ли каждый его предмет и почему.
 * Внешний вид — в assets/craftersahead/gui/why.xml, здесь только заполнение данными.
 * Только клиент.
 */
public final class WhyWindow extends BOWindow
{
    private static final ResourceLocation LAYOUT = ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "gui/why.xml");

    public WhyWindow(final WhyPayloads.Data data)
    {
        super(LAYOUT);
        findPaneOfTypeByID("auto", Text.class).setText(Component.translatable(
            data.autoEnabled() ? "craftersahead.gui.why.auto_on" : "craftersahead.gui.why.auto_off"));

        final List<WhyPayloads.Row> rows = data.rows();
        findPaneOfTypeByID("rows", ScrollingList.class).setDataProvider(new ScrollingList.DataProvider()
        {
            @Override
            public int getElementCount()
            {
                return rows.size();
            }

            @Override
            public void updateElement(final int index, final Pane rowPane)
            {
                fillRow(rows.get(index), rowPane);
            }
        });
    }

    /** Одна строка: у заголовка строителя — крупный текст, у предмета — иконка, «N × название» и вердикт. */
    private static void fillRow(final WhyPayloads.Row row, final Pane rowPane)
    {
        final Text header = rowPane.findPaneOfTypeByID("header", Text.class);
        final ItemIcon icon = rowPane.findPaneOfTypeByID("icon", ItemIcon.class);
        final Text name = rowPane.findPaneOfTypeByID("name", Text.class);
        final Text verdict = rowPane.findPaneOfTypeByID("verdict", Text.class);

        // Тонкая светло-коричневая рамка — под цвет бумаги (чёрная в XML смотрелась тяжело)
        if (rowPane instanceof Box box)
        {
            box.setColor(0xB4, 0xA0, 0x7C);
        }

        final boolean isItem = row.kind() == WhyPayloads.Kind.ITEM;
        header.setVisible(!isItem);
        icon.setVisible(isItem);
        name.setVisible(isItem);
        verdict.setVisible(isItem);

        if (isItem)
        {
            icon.setItem(row.stack());
            name.setText(Component.literal(row.amount() + " × ").append(row.stack().getHoverName()));
            verdict.setText(onPaper(row.text()));
        }
        else
        {
            header.setText(row.kind() == WhyPayloads.Kind.BUILDER ? row.text() : onPaper(row.text()));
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
