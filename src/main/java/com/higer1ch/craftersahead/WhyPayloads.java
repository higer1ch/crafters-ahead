package com.higer1ch.craftersahead;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Пакеты для окна «Заказы наперёд»: клиент просит данные ({@link Request}), сервер отвечает ({@link Data}).
 * Данные — то же, что пишет в чат команда /craftersahead why, только по строкам.
 */
public final class WhyPayloads
{
    private WhyPayloads() {}

    /**
     * Клиент → сервер: «пришли, что сейчас происходит у строителей моей колонии».
     * fromHut — открыто кнопкой в хижине строителя (там планшет не нужен), иначе — клавишей.
     */
    public record Request(boolean fromHut) implements CustomPacketPayload
    {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "why_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC =
            ByteBufCodecs.BOOL.map(Request::new, Request::fromHut).cast();

        @Override
        public Type<Request> type()
        {
            return TYPE;
        }
    }

    /** Клиент → сервер: кнопка «Вкл./Выкл.» автоматики в окне. Сервер сам проверяет, что игрок — оператор. */
    public record SetAuto(boolean enabled) implements CustomPacketPayload
    {
        public static final Type<SetAuto> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "set_auto"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SetAuto> CODEC =
            ByteBufCodecs.BOOL.map(SetAuto::new, SetAuto::enabled).cast();

        @Override
        public Type<SetAuto> type()
        {
            return TYPE;
        }
    }

    /**
     * Клиент → сервер: изменить «Исключения» (чёрный список). add — добавить предмет из главной руки
     * (что в руке, сервер смотрит сам, entry не используется), иначе — убрать запись entry.
     * Сервер сам проверяет, что игрок — оператор.
     */
    public record Blacklist(boolean add, String entry) implements CustomPacketPayload
    {
        public static final Type<Blacklist> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "blacklist"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Blacklist> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, Blacklist::add,
            ByteBufCodecs.stringUtf8(256), Blacklist::entry,
            Blacklist::new);

        @Override
        public Type<Blacklist> type()
        {
            return TYPE;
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
        public static final StreamCodec<RegistryFriendlyByteBuf, Row> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, r -> r.kind().ordinal(),
            ItemStack.OPTIONAL_STREAM_CODEC, Row::stack,
            ByteBufCodecs.VAR_INT, Row::amount,
            ComponentSerialization.TRUSTED_STREAM_CODEC, Row::text,
            (kind, stack, amount, text) -> new Row(Kind.values()[kind], stack, amount, text));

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
        implements CustomPacketPayload
    {
        public static final Type<Data> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "why_data"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Data> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, Data::autoEnabled,
            ByteBufCodecs.BOOL, Data::canEdit,
            Row.CODEC.apply(ByteBufCodecs.list()), Data::rows,
            Row.CODEC.apply(ByteBufCodecs.list()), Data::orders,
            Row.CODEC.apply(ByteBufCodecs.list()), Data::blacklist,
            Data::new);

        @Override
        public Type<Data> type()
        {
            return TYPE;
        }
    }
}
