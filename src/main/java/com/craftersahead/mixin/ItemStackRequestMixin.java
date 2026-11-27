package com.craftersahead.mixin;

import com.craftersahead.OurTokensPayload;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.core.colony.requestsystem.requests.StandardRequests;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Метка «»» у наших заказов: MineColonies везде (журнал колонии, окна зданий, подробности запроса,
 * подсказки на карте) показывает запрос предмета через getShortDisplayString — дописываем метку в начало.
 * Сам запрос и предмет не меняются, на выполнение это не влияет.
 */
@Mixin(value = StandardRequests.ItemStackRequest.class, remap = false)
public abstract class ItemStackRequestMixin
{
    @Inject(method = "getShortDisplayString", at = @At("RETURN"), cancellable = true)
    private void craftersahead$label(final CallbackInfoReturnable<Component> cir)
    {
        if (OurTokensPayload.isOurs(((IRequest<?>) (Object) this).getId()))
        {
            // Метка в НАЧАЛЕ: в журнале строки узкие и обрезаются, метка в конце не видна (проверено 26.11)
            cir.setReturnValue(Component.empty()
                                 .append(Component.translatable("craftersahead.label.ahead"))
                                 .append(" ")
                                 .append(cir.getReturnValue()));
        }
    }
}
