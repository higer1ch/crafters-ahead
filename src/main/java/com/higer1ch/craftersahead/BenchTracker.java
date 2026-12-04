package com.higer1ch.craftersahead;

import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.jobs.IJob;
import com.minecolonies.api.colony.workorders.IBuilderWorkOrder;
import com.minecolonies.api.entity.ai.ITickingStateAI;
import com.minecolonies.api.entity.ai.statemachine.states.AIWorkerState;
import com.minecolonies.api.entity.ai.statemachine.states.IState;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import com.minecolonies.core.colony.buildings.workerbuildings.BuildingMiner;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Замеры для сравнения «с модом / без мода» (/craftersahead bench).
 * Раз в секунду (20 тиков игрового времени) смотрит на каждого строителя: какая у него стройка и чем занят
 * сам строитель. Когда стройка сменилась или закончилась — пишет в лог строку [bench] с итогами:
 * сколько шла стройка и сколько из этого времени строитель ждал материалы (состояние NEEDS_ITEM).
 * Работает и при выключенной автоматике — иначе не с чем сравнивать.
 * <p>
 * По умолчанию выключен (обычным игрокам замеры не нужны, а строки в логе — шум): включается
 * командой /craftersahead bench on и живёт до выключения или перезапуска сервера.
 */
public final class BenchTracker
{
    private static final int SAMPLE_TICKS = 20;
    /** Больше законченных строек не храним — список не должен расти без конца. */
    private static final int MAX_FINISHED = 100;
    private static int counter = 0;
    private static boolean enabled = false;

    /** Текущая стройка строителя. */
    static final class Run
    {
        final BlockPos builder;
        final int workOrderId;
        final String name;
        final long startTick;
        final boolean autoAtStart;
        long lastTick;
        int samples;
        int waitingSamples;
        int idleSamples;
        int ourRequests;

        Run(final BlockPos builder, final int workOrderId, final String name, final long startTick)
        {
            this.builder = builder;
            this.workOrderId = workOrderId;
            this.name = name;
            this.startTick = startTick;
            this.lastTick = startTick;
            this.autoAtStart = Config.autoEnabled();
        }

        long ticks()
        {
            return lastTick - startTick;
        }

        String summary()
        {
            final double waitPct = samples == 0 ? 0 : 100.0 * waitingSamples / samples;
            return String.format("builder=%s wo=\"%s\" auto=%s ticks=%d minutes=%.1f waitNeedsItem=%d idle=%d samples=%d waitPct=%.1f ourRequests=%d",
              builder.toShortString().replace(" ", ""), name, autoAtStart ? "on" : "off", ticks(), ticks() / 1200.0,
              waitingSamples, idleSamples, samples, waitPct, ourRequests);
        }
    }

    private record Key(int colonyId, BlockPos pos) {}

    private static final Map<Key, Run> CURRENT = new HashMap<>();
    static final List<String> FINISHED = new ArrayList<>();

    private BenchTracker() {}

    static boolean isEnabled()
    {
        return enabled;
    }

    /** Выключение обрывает текущие замеры (их итог был бы неполным); законченные остаются до reset. */
    static void setEnabled(final boolean on)
    {
        enabled = on;
        if (!on)
        {
            CURRENT.clear();
        }
    }

    public static void tick()
    {
        if (!enabled || ++counter < SAMPLE_TICKS)
        {
            return;
        }
        counter = 0;
        for (final IColony colony : IColonyManager.getInstance().getAllColonies())
        {
            if (!colony.isActive())
            {
                continue;
            }
            final long now = colony.getWorld().getGameTime();
            for (final IBuilding building : colony.getServerBuildingManager().getBuildings().values())
            {
                if (building instanceof AbstractBuildingStructureBuilder builder && !(building instanceof BuildingMiner))
                {
                    sample(colony, builder, now);
                }
            }
        }
    }

    private static void sample(final IColony colony, final AbstractBuildingStructureBuilder builder, final long now)
    {
        final Key key = new Key(colony.getID(), builder.getPosition());
        final IBuilderWorkOrder wo = builder.hasWorkOrder() ? builder.getWorkOrder() : null;
        Run run = CURRENT.get(key);

        // Стройка закончилась или сменилась — итоги в лог
        if (run != null && (wo == null || wo.getID() != run.workOrderId))
        {
            finish(key, run);
            run = null;
        }
        if (wo == null)
        {
            return;
        }
        if (run == null)
        {
            run = new Run(builder.getPosition(), wo.getID(), wo.getDisplayName().getString() + " L" + wo.getTargetLevel(), now);
            CURRENT.put(key, run);
            CraftersAhead.LOGGER.info("[bench] start builder={} wo=\"{}\" auto={}", builder.getPosition().toShortString().replace(" ", ""),
              run.name, run.autoAtStart ? "on" : "off");
        }

        run.lastTick = now;
        run.samples++;
        final IState state = workerState(builder);
        if (state == AIWorkerState.NEEDS_ITEM)
        {
            run.waitingSamples++;
        }
        else if (state == AIWorkerState.IDLE)
        {
            run.idleSamples++;
        }
    }

    private static IState workerState(final AbstractBuildingStructureBuilder builder)
    {
        for (final ICitizenData citizen : builder.getAllAssignedCitizen())
        {
            final IJob<?> job = citizen.getJob();
            if (job != null && job.getWorkerAI() instanceof ITickingStateAI ai)
            {
                return ai.getState();
            }
        }
        return null;
    }

    private static void finish(final Key key, final Run run)
    {
        CURRENT.remove(key);
        final String line = run.summary();
        FINISHED.add(line);
        if (FINISHED.size() > MAX_FINISHED)
        {
            FINISHED.remove(0);
        }
        CraftersAhead.LOGGER.info("[bench] done {}", line);
    }

    /** Автоматика создала запрос этому строителю — посчитать в текущей стройке. */
    public static void onOurRequest(final IColony colony, final BlockPos builder)
    {
        final Run run = CURRENT.get(new Key(colony.getID(), builder));
        if (run != null)
        {
            run.ourRequests++;
        }
    }

    /** Для команды: текущие стройки. */
    static List<String> current()
    {
        final List<String> lines = new ArrayList<>();
        CURRENT.values().forEach(r -> lines.add(r.summary()));
        return lines;
    }

    static void reset()
    {
        CURRENT.clear();
        FINISHED.clear();
    }

    /**
     * Мир закрыт. Без этого замер переезжал в следующий мир: у копий одного шаблона та же колония и та же хижина,
     * и незаконченная стройка продолжалась там (bench-v06-on-4: 5289 замеров за 2498 с, 01.12).
     * Выключаем совсем — в новом мире замер включают заново командой bench on.
     */
    public static void onServerStopped()
    {
        enabled = false;
        counter = 0;
        reset();
    }
}
