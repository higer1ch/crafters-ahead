package com.higer1ch.craftersahead;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Пакеты для окна «Заказы наперёд»: клиент просит данные ({@link Request}), сервер отвечает ({@link Data}).
 * Данные — то же, что пишет в чат команда /craftersahead why, только по строкам.
 * Как пакеты ходят по сети — {@link Net}.
 */
public final class WhyPayloads
{
    private WhyPayloads() {}

    /**
     * Клиент → сервер: «пришли, что сейчас происходит у строителей моей колонии».
     * fromHut — открыто кнопкой в хижине строителя (там планшет не нужен), иначе — клавишей.
     */
    public record Request(boolean fromHut)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeBoolean(fromHut);
        }

        public static Request decode(final FriendlyByteBuf buf)
        {
            return new Request(buf.readBoolean());
        }
    }

    /** Клиент → сервер: кнопка «Вкл./Выкл.» автоматики в окне. Сервер сам проверяет, что игрок — оператор. */
    public record SetAuto(boolean enabled)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeBoolean(enabled);
        }

        public static SetAuto decode(final FriendlyByteBuf buf)
        {
            return new SetAuto(buf.readBoolean());
        }
    }

    /**
     * Клиент → сервер: изменить «Исключения» (чёрный список). add — добавить предмет из главной руки
     * (что в руке, сервер смотрит сам, entry не используется), иначе — убрать запись entry.
     * Сервер сам проверяет, что игрок — оператор.
     */
    public record Blacklist(boolean add, String entry)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeBoolean(add);
            buf.writeUtf(entry, 256);
        }

        public static Blacklist decode(final FriendlyByteBuf buf)
        {
            return new Blacklist(buf.readBoolean(), buf.readUtf(256));
        }
    }

    /** Вид строки в окне. */
    public enum Kind
    {
        /** Заголовок строителя: имя хижины и что строит. */
        BUILDER,
        /** Причина для всего строителя или общее сообщение (нет колонии, нет заказов…). */
        NOTE,
        /** Вердикт по одному предмету: иконка, количество, текст. */
        ITEM,
        /** Запись из «Исключений»: иконка (у тега — первый предмет тега или пусто), text — сама запись ("minecraft:diamond" / "#c:gems"). */
        ENTRY,
        /** Только на клиенте, с сервера не приходит: плашка-кнопка «+ Добавить предмет из руки». */
        ADD
    }

    /** Одна строка окна. stack и amount есть только у ITEM. */
    public record Row(Kind kind, ItemStack stack, int amount, Component text)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeVarInt(kind.ordinal());
            buf.writeItem(stack);
            buf.writeVarInt(amount);
            buf.writeComponent(text);
        }

        public static Row decode(final FriendlyByteBuf buf)
        {
            final int kind = buf.readVarInt();
            if (kind < 0 || kind >= Kind.values().length)
            {
                throw new IllegalArgumentException("Unknown row kind " + kind);
            }
            return new Row(Kind.values()[kind], buf.readItem(), buf.readVarInt(), buf.readComponent());
        }

        public static Row builder(final Component text)
        {
            return new Row(Kind.BUILDER, ItemStack.EMPTY, 0, text);
        }

        public static Row note(final Component text)
        {
            return new Row(Kind.NOTE, ItemStack.EMPTY, 0, text);
        }

        public static Row item(final ItemStack stack, final int amount, final Component text)
        {
            return new Row(Kind.ITEM, stack.copyWithCount(1), amount, text);
        }

        public static Row entry(final ItemStack stack, final String entry)
        {
            return new Row(Kind.ENTRY, stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1), 0, Component.literal(entry));
        }
    }

    /**
     * Сервер → клиент: включена ли автоматика и строки для двух вкладок окна.
     * rows — вкладка «Стройки» (как /craftersahead why), orders — вкладка «Заказано» (как /craftersahead list).
     * В orders количество активных заказов — число строк ITEM. canEdit — игрок оператор (видит кнопки настроек).
     * blacklist — вкладка «Исключения»: строки ENTRY (или одна NOTE, если список пуст).
     */
    public record Data(boolean autoEnabled, boolean canEdit, List<Row> rows, List<Row> orders, List<Row> blacklist)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeBoolean(autoEnabled);
            buf.writeBoolean(canEdit);
            buf.writeCollection(rows, (b, r) -> r.encode(b));
            buf.writeCollection(orders, (b, r) -> r.encode(b));
            buf.writeCollection(blacklist, (b, r) -> r.encode(b));
        }

        public static Data decode(final FriendlyByteBuf buf)
        {
            return new Data(buf.readBoolean(), buf.readBoolean(),
                buf.readList(Row::decode), buf.readList(Row::decode), buf.readList(Row::decode));
        }
    }
}
