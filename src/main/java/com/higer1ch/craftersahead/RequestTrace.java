package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.requestsystem.request.IRequest;
import com.minecolonies.api.colony.requestsystem.token.IToken;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Диагностика (/craftersahead debug on|off): подробный лог [trace] о каждом нашем запросе —
 * когда создан, как меняется его состояние и кто его выполняет, чем закончился.
 * Выключена по умолчанию — лог шумный.
 */
final class RequestTrace
{
    private RequestTrace() {}

    /** Как часто проверять состояние наших запросов (20 тиков = 1 секунда). */
    private static final int INTERVAL_TICKS = 20;
    private static int counter = 0;

    private static boolean debug = false;

    /** Последнее увиденное «состояние / кто выполняет» для каждого нашего запроса. */
    private static final Map<IToken<?>, String> LAST_SEEN = new HashMap<>();

    static boolean isDebug()
    {
        return debug;
    }

    static void setDebug(final boolean enabled)
    {
        debug = enabled;
        if (!enabled)
        {
            LAST_SEEN.clear();
        }
    }

    static void clear()
    {
        LAST_SEEN.clear();
    }

    static void forget(final IToken<?> token)
    {
        LAST_SEEN.remove(token);
    }

    /** Каждый серверный тик: раз в секунду, если включено, пишем изменения состояний наших запросов. */
    static void tick()
    {
        if (debug && ++counter >= INTERVAL_TICKS)
        {
            counter = 0;
            traceOurRequests();
        }
    }

    /** Сразу после создания запроса: в каком он состоянии и кто его взял. */
    static void onCreated(final IColony colony, final IToken<?> token, final int count, final ItemStack stack)
    {
        if (!debug)
        {
            return;
        }
        final String state = describe(colony, token);
        LAST_SEEN.put(token, state);
        CraftersAhead.LOGGER.info("[trace] request {} created ({} x {}): {}", shortId(token), count,
          stack.getHoverName().getString(), state);
    }

    /** Наш запрос закрылся (выполнен, отменён или пропал из менеджера запросов). */
    static void onClosed(final IToken<?> token, final IRequest<?> request)
    {
        final String lastSeen = LAST_SEEN.remove(token);
        if (debug)
        {
            CraftersAhead.LOGGER.info("[trace] request {} closed: {} (last seen: {})", shortId(token),
              request == null ? "gone from request manager" : request.getState(), lastSeen);
        }
    }

    /** Описание запроса для лога: состояние + какой резолвер (кто) его выполняет. */
    private static String describe(final IColony colony, final IToken<?> token)
    {
        final IRequest<?> request;
        try
        {
            request = colony.getRequestManager().getRequestForToken(token);
        }
        catch (final Exception e)
        {
            return "not in request manager";
        }
        if (request == null)
        {
            return "not in request manager";
        }
        String resolver;
        try
        {
            final Object r = colony.getRequestManager().getResolverForRequest(token);
            resolver = r == null ? "nobody" : r.getClass().getSimpleName();
        }
        catch (final Exception e)
        {
            resolver = "nobody";
        }
        return request.getState() + " / " + resolver + " / children " + request.getChildren().size();
    }

    /** Пишет в лог каждое изменение состояния наших запросов. */
    private static void traceOurRequests()
    {
        for (final Map.Entry<OurRequests.BuilderKey, List<IToken<?>>> e : OurRequests.OUR_REQUESTS.entrySet())
        {
            final IColony colony = IColonyManager.getInstance().getAllColonies().stream()
              .filter(c -> c.getID() == e.getKey().colonyId()).findFirst().orElse(null);
            if (colony == null || e.getValue().isEmpty())
            {
                continue;
            }
            for (final IToken<?> token : e.getValue())
            {
                final String now = describe(colony, token);
                final String before = LAST_SEEN.put(token, now);
                if (!now.equals(before))
                {
                    CraftersAhead.LOGGER.info("[trace] request {}: {}", shortId(token), now);
                }
            }
        }
    }

    static String shortId(final IToken<?> token)
    {
        final String s = String.valueOf(token.getIdentifier());
        return s.length() > 8 ? s.substring(0, 8) : s;
    }
}
