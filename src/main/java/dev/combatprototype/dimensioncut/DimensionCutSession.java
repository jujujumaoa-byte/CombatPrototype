package dev.combatprototype.dimensioncut;

import dev.combatprototype.attack.BlackFlashWindow;
import dev.combatprototype.defense.TimeStopLifetime;
import dev.combatprototype.state.ChargeProgress;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Pure server timeline. Entity references and all side effects belong to the manager. */
public final class DimensionCutSession<T> {
    public static final int CHARGE_TICKS = 40;
    public static final int PERFECT_WINDOW_TICKS = 1;
    public static final int PERFECT_PERFORMANCE_TICKS = 100;

    public enum Stage { CHARGING, PERFORMING, RESOLVING, COMPLETE, CANCELLED }
    public enum Branch {
        NONE, NORMAL, PERFECT;
        public float damage(dev.combatprototype.attack.PveDamage.Snapshot stats) {
            return this==NONE?0:stats.sword(this==PERFECT?8:4)+stats.direct(this==PERFECT?1.5:1);
        }
    }

    private final ChargeProgress progress;
    private final int normalTicks;
    private final int perfectTicks;
    private long lastTick;
    private long performanceStarted = -1;
    private long performanceEnds = -1;
    private Stage stage = Stage.CHARGING;
    private Branch branch = Branch.NONE;
    private List<T> targets = List.of();
    private Set<UUID> audience = Set.of();

    public DimensionCutSession(long started, int normalTicks, int perfectTicks) {
        if (normalTicks <= 0 || normalTicks > TimeStopLifetime.MAX_PERFORMANCE_TICKS
                || perfectTicks <= 0 || perfectTicks > TimeStopLifetime.MAX_PERFORMANCE_TICKS)
            throw new IllegalArgumentException("Performance durations must be within 1..100 ticks");
        progress = new ChargeProgress(CHARGE_TICKS, started);
        lastTick = started;
        this.normalTicks = normalTicks;
        this.perfectTicks = perfectTicks;
    }

    public Stage stage() { return stage; }
    public Branch branch() { return branch; }
    public long firstFullTick() { return progress.fullAt(); }
    public long performanceStarted() { return performanceStarted; }
    public long performanceEnds() { return performanceEnds; }
    public int durationTicks() { return branch == Branch.PERFECT ? perfectTicks : normalTicks; }
    public List<T> targets() { return targets; }
    public Set<UUID> audience() { return audience; }
    public boolean performing() { return stage == Stage.PERFORMING || stage == Stage.RESOLVING; }

    /** Tick and keep-alive use the same progress object, preserving the very first full tick. */
    public boolean advance(long now, boolean timeStopValid) {
        if (stage == Stage.COMPLETE || stage == Stage.CANCELLED) return false;
        if (!timeStopValid || now < lastTick || performing() && now > performanceEnds) {
            cancel();
            return false;
        }
        lastTick = now;
        if (stage == Stage.CHARGING) progress.advance(now);
        return true;
    }

    public Branch release(long now, boolean timeStopValid, Collection<T> targets, Set<UUID> audience) {
        if (stage != Stage.CHARGING) return Branch.NONE;
        if (!advance(now, timeStopValid) || !progress.full()) {
            cancel();
            return Branch.NONE;
        }
        Branch selected = BlackFlashWindow.contains(progress.fullAt(), now, PERFECT_WINDOW_TICKS)
                ? Branch.PERFECT : Branch.NORMAL;
        return begin(now, selected, targets, audience);
    }

    public boolean beginPerfect(long now, Collection<T> targets, Set<UUID> audience) {
        return stage == Stage.CHARGING && advance(now, true) && begin(now, Branch.PERFECT, targets, audience) == Branch.PERFECT;
    }

    private Branch begin(long now, Branch selected, Collection<T> targets, Set<UUID> audience) {
        int duration = selected == Branch.PERFECT ? perfectTicks : normalTicks;
        if (now > Long.MAX_VALUE - duration) {
            cancel();
            return Branch.NONE;
        }
        this.targets = List.copyOf(targets);
        this.audience = selected == Branch.PERFECT ? Set.copyOf(audience) : Set.of();
        branch = selected;
        performanceStarted = now;
        performanceEnds = now + duration;
        stage = Stage.PERFORMING;
        return branch;
    }

    /** Consume before callbacks. Cancellation, reentrancy and exceptions cannot replay the damage. */
    public boolean resolve(long now, boolean timeStopValid, BooleanSupplier actorValid,
                           Predicate<T> targetValid, Consumer<T> damage) {
        if (stage != Stage.PERFORMING || !advance(now, timeStopValid) || now < performanceEnds) return false;
        stage = Stage.RESOLVING;
        try {
            for (T target : targets) {
                if (stage != Stage.RESOLVING || !actorValid.getAsBoolean()) return false;
                if (targetValid.test(target)) {
                    if (stage != Stage.RESOLVING || !actorValid.getAsBoolean()) return false;
                    damage.accept(target);
                }
            }
            if (stage != Stage.RESOLVING || !actorValid.getAsBoolean()) return false;
            stage = Stage.COMPLETE;
            return true;
        } finally {
            if (stage == Stage.RESOLVING) stage = Stage.CANCELLED;
            targets = List.of();
            audience = Set.of();
        }
    }

    public void cancel() {
        if (stage != Stage.COMPLETE) stage = Stage.CANCELLED;
        targets = List.of();
        audience = Set.of();
    }
}
