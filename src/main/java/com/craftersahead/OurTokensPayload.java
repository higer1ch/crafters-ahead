package com.craftersahead;

import com.minecolonies.api.colony.requestsystem.token.IToken;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Список номеров наших заказов: сервер → игра игрока.
 * Нужен для метки «[заранее]» в журнале запросов MineColonies (ItemStackRequestMixin): окна MineColonies
 * рисуются у игрока, а какие заказы наши — знает только сервер.
 */
public record OurTokensPayload(List<UUID> ids) implements CustomPacketPayload
{
    public static final Type<OurTokensPayload> TYPE =
      new Type<>(ResourceLocation.fromNamespaceAndPath(CraftersAhead.MOD_ID, "our_tokens"));

    public static final StreamCodec<ByteBuf, OurTokensPayload> STREAM_CODEC =
      UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list()).map(OurTokensPayload::new, OurTokensPayload::ids);

    /** Номера наших заказов, которые видит эта сторона (у игрока — присланные сервером, на сервере — свои). */
    private static volatile Set<UUID> known = Set.of();

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type()
    {
        return TYPE;
    }

    /** Наш ли это заказ — для метки в журнале. */
    public static boolean isOurs(final IToken<?> token)
    {
        return token != null && token.getIdentifier() instanceof UUID id && known.contains(id);
    }

    public static void register(final RegisterPayloadHandlersEvent event)
    {
        event.registrar("1").playToClient(TYPE, STREAM_CODEC, (payload, context) -> known = Set.copyOf(payload.ids()));
    }

    /** Список наших заказов изменился — обновить у себя и разослать всем игрокам. */
    public static void broadcast()
    {
        final OurTokensPayload payload = new OurTokensPayload(AheadRequester.trackedIds());
        known = Set.copyOf(payload.ids());
        if (OurRequestsData.hasServer())
        {
            PacketDistributor.sendToAllPlayers(payload);
        }
    }

    /** Игрок зашёл — отправить ему текущий список. */
    public static void sendTo(final ServerPlayer player)
    {
        PacketDistributor.sendToPlayer(player, new OurTokensPayload(AheadRequester.trackedIds()));
    }

    /** Мир закрыт. */
    public static void clear()
    {
        known = Set.of();
    }
}
