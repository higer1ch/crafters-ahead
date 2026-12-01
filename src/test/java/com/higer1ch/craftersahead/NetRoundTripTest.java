package com.higer1ch.craftersahead;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.function.BiConsumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Пакеты Forge 1.20.1 кодируются вручную (в 1.21.1 это делали кодеки NeoForge): что записали — то и прочитали,
 * и в буфере ничего не осталось. Только пакеты без предметов и текстов — им не нужна загруженная игра.
 */
class NetRoundTripTest
{
    private static <T> T roundTrip(final T msg, final BiConsumer<T, FriendlyByteBuf> encode, final Function<FriendlyByteBuf, T> decode)
    {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        encode.accept(msg, buf);
        final T read = decode.apply(buf);
        assertEquals(0, buf.readableBytes(), "decode must read exactly what encode wrote");
        return read;
    }

    @Test
    void whyRequest()
    {
        for (final boolean fromHut : new boolean[] {true, false})
        {
            final var msg = new WhyPayloads.Request(fromHut);
            assertEquals(msg, roundTrip(msg, WhyPayloads.Request::encode, WhyPayloads.Request::decode));
        }
    }

    @Test
    void setAuto()
    {
        for (final boolean on : new boolean[] {true, false})
        {
            final var msg = new WhyPayloads.SetAuto(on);
            assertEquals(msg, roundTrip(msg, WhyPayloads.SetAuto::encode, WhyPayloads.SetAuto::decode));
        }
    }

    @Test
    void blacklist()
    {
        final var add = new WhyPayloads.Blacklist(true, "");
        assertEquals(add, roundTrip(add, WhyPayloads.Blacklist::encode, WhyPayloads.Blacklist::decode));
        final var remove = new WhyPayloads.Blacklist(false, "#forge:gems");
        assertEquals(remove, roundTrip(remove, WhyPayloads.Blacklist::encode, WhyPayloads.Blacklist::decode));
    }

    @Test
    void blacklistEntryTooLongIsRejected()
    {
        // Лимит 256 символов одинаковый при записи и чтении: длиннее записать нельзя
        final var tooLong = new WhyPayloads.Blacklist(false, "x".repeat(257));
        assertThrows(RuntimeException.class, () -> tooLong.encode(new FriendlyByteBuf(Unpooled.buffer())));
    }

    @Test
    void settingsRequest()
    {
        final var msg = new SettingsPayloads.Request();
        assertEquals(msg, roundTrip(msg, SettingsPayloads.Request::encode, SettingsPayloads.Request::decode));
    }

    @Test
    void settingsSet()
    {
        for (final var msg : new SettingsPayloads.Set[] {
            new SettingsPayloads.Set("interval", 30),
            new SettingsPayloads.Set("crafter.sawmill", 0),
            new SettingsPayloads.Set("reserve", 10000),
            new SettingsPayloads.Set("max", -5)})
        {
            assertEquals(msg, roundTrip(msg, SettingsPayloads.Set::encode, SettingsPayloads.Set::decode));
        }
    }
}
