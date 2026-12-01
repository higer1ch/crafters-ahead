package com.higer1ch.craftersahead;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Пакеты для окна «Настройки»: клиент просит список ({@link Request}), сервер отвечает ({@link Data}),
 * оператор меняет одну настройку ({@link Set}). Что за настройки и как их менять — решает сервер
 * ({@link SettingsNetwork}); клиент только рисует строки и шлёт «ключ + новое значение».
 * Как пакеты ходят по сети — {@link Net}.
 */
public final class SettingsPayloads
{
    private SettingsPayloads() {}

    /** Клиент → сервер: «пришли настройки». */
    public record Request()
    {
        public void encode(final FriendlyByteBuf buf) {}

        public static Request decode(final FriendlyByteBuf buf)
        {
            return new Request();
        }
    }

    /** Клиент → сервер: поставить настройке key значение value (у переключателя 0/1). Сервер проверяет права и границы. */
    public record Set(String key, int value)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeUtf(key, 64);
            buf.writeVarInt(value);
        }

        public static Set decode(final FriendlyByteBuf buf)
        {
            return new Set(buf.readUtf(64), buf.readVarInt());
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
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeVarInt(kind.ordinal());
            buf.writeUtf(key, 64);
            buf.writeComponent(label);
            buf.writeVarInt(value);
            buf.writeVarInt(min);
            buf.writeVarInt(max);
            buf.writeVarInt(step);
            buf.writeUtf(unit, 128);
        }

        public static Entry decode(final FriendlyByteBuf buf)
        {
            final int kind = buf.readVarInt();
            if (kind < 0 || kind >= Kind.values().length)
            {
                throw new IllegalArgumentException("Unknown settings row kind " + kind);
            }
            return new Entry(Kind.values()[kind], buf.readUtf(64), buf.readComponent(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(128));
        }
    }

    /** Сервер → клиент: можно ли менять (оператор) и все настройки по порядку. */
    public record Data(boolean canEdit, List<Entry> entries)
    {
        public void encode(final FriendlyByteBuf buf)
        {
            buf.writeBoolean(canEdit);
            buf.writeCollection(entries, (b, e) -> e.encode(b));
        }

        public static Data decode(final FriendlyByteBuf buf)
        {
            return new Data(buf.readBoolean(), buf.readList(Entry::decode));
        }
    }
}
