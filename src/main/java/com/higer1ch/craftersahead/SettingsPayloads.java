package com.higer1ch.craftersahead;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Пакеты для окна «Настройки»: клиент просит список ({@link Request}), сервер отвечает ({@link Data}),
 * оператор меняет одну настройку ({@link Set}). Что за настройки и как их менять — решает сервер
 * ({@link SettingsNetwork}); клиент только рисует строки и шлёт «ключ + новое значение».
 */
public final class SettingsPayloads
{
    private SettingsPayloads() {}

    /** Клиент → сервер: «пришли настройки». */
    public record Request() implements CustomPacketPayload
    {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "settings_request"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.unit(new Request());

        @Override
        public Type<Request> type()
        {
            return TYPE;
        }
    }

    /** Клиент → сервер: поставить настройке key значение value (у переключателя 0/1). Сервер проверяет права и границы. */
    public record Set(String key, int value) implements CustomPacketPayload
    {
        public static final Type<Set> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "settings_set"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Set> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(64), Set::key,
            ByteBufCodecs.VAR_INT, Set::value,
            Set::new);

        @Override
        public Type<Set> type()
        {
            return TYPE;
        }
    }

    /** Вид строки в окне настроек. */
    public enum Kind
    {
        /** Заголовок группы (например, «Ремесленники: дерево»). */
        HEADER,
        /** Число с кнопками «−» и «+». */
        NUMBER,
        /** Переключатель «вкл/выкл». */
        TOGGLE
    }

    /**
     * Одна строка. label — подпись, value — текущее значение (у переключателя 0/1), min/max/step — только у чисел,
     * unit — как показывать число («%s с», «%s мин»; у 0 может быть особый текст — см. окно).
     */
    public record Entry(Kind kind, String key, Component label, int value, int min, int max, int step, String unit)
    {
        public static final StreamCodec<RegistryFriendlyByteBuf, Entry> CODEC = new StreamCodec<>()
        {
            @Override
            public Entry decode(final RegistryFriendlyByteBuf buf)
            {
                return new Entry(Kind.values()[buf.readVarInt()], buf.readUtf(64),
                    ComponentSerialization.TRUSTED_STREAM_CODEC.decode(buf),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(128));
            }

            @Override
            public void encode(final RegistryFriendlyByteBuf buf, final Entry e)
            {
                buf.writeVarInt(e.kind().ordinal());
                buf.writeUtf(e.key(), 64);
                ComponentSerialization.TRUSTED_STREAM_CODEC.encode(buf, e.label());
                buf.writeVarInt(e.value());
                buf.writeVarInt(e.min());
                buf.writeVarInt(e.max());
                buf.writeVarInt(e.step());
                buf.writeUtf(e.unit(), 128);
            }
        };
    }

    /** Сервер → клиент: можно ли менять (оператор) и все настройки по порядку. */
    public record Data(boolean canEdit, List<Entry> entries) implements CustomPacketPayload
    {
        public static final Type<Data> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "settings_data"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Data> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, Data::canEdit,
            Entry.CODEC.apply(ByteBufCodecs.list()), Data::entries,
            Data::new);

        @Override
        public Type<Data> type()
        {
            return TYPE;
        }
    }
}
