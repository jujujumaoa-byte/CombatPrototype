package dev.combatprototype.visuals.client;
import dev.combatprototype.dimensioncut.DimensionCutSession;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Display-only N12 clock. Never releases an attack, schedules damage, or plays audio. */
final class DimensionCutVisualPolicy {
    static final String PREFIX = "anim_player_dimension_cut_";
    static final String PERFECT_FX = "fx_dimension_cut_perfect_lines_v001";
    static final String NORMAL_FX = "fx_dimension_cut_normal_lines_low_sparks_v001";
    static final int RESOLVE_GRACE_TICKS = 10;
    static final int PERFECT_TICKS = DimensionCutSession.PERFECT_PERFORMANCE_TICKS;
    static final int CHARGE_TICKS = DimensionCutSession.CHARGE_TICKS;
    static final double STILL_START = 80;
    static final double RECOVERY_HOLD = 4.0;
    static final double RECOVERY_TICKS = 24.0;
    enum Stage { CHARGE_START, CHARGE_PROGRESS, CHARGE_FULL, CHARGE_CANCEL, CUT_START, CUT_RESOLVE, CUT_END, CAMERA_STOP }
    enum Branch { NONE, NORMAL, PERFECT }
    record Key(UUID owner, UUID instance, long token) {}
    record Input(Key key, int sequence, Stage stage, Branch branch, int elapsed, int duration) {}
    record Sample(String animation, double seconds, String effect, double effectTick) {}
    private record Seen(Key key, int sequence, boolean closed) {}
    private final Map<UUID, Seen> seen = new HashMap<>();
    private Input active;
    private long began, received, fullAt = -1;
    private long resolvedAt = -1;

    Key key() { return active == null ? null : active.key; }

    boolean accept(Input input, long now) {
        if (input == null || input.key == null || input.key.owner == null || input.key.instance == null
                || input.key.instance.equals(new UUID(0, 0)) || input.key.token <= 0 || input.sequence <= 0
                || input.stage == null || input.branch == null || input.elapsed < 0 || now < 0) return false;
        boolean charge = input.stage.ordinal() <= Stage.CHARGE_CANCEL.ordinal();
        if (charge ? input.branch != Branch.NONE || input.duration != CHARGE_TICKS
                : input.branch == Branch.NONE || input.elapsed > input.duration
                    || (input.branch == Branch.PERFECT ? input.duration != PERFECT_TICKS : input.duration < 1 || input.duration > 100)) return false;
        Seen previous = seen.get(input.key.owner);
        boolean same = previous != null && previous.key.equals(input.key);
        if (previous != null && (same ? previous.closed || input.sequence <= previous.sequence
                : input.key.token <= previous.key.token)) return false;
        boolean start = input.stage == Stage.CHARGE_START && input.elapsed == 0 || input.stage == Stage.CUT_START;
        if (!same && !start || same && active == null) return false;
        if (active != null && active.key.equals(input.key) && !charging()
                && (charge || input.branch != active.branch)) return false;
        if (input.stage == Stage.CUT_RESOLVE && input.branch == Branch.PERFECT) {
            if (active == null || !active.key.equals(input.key) || charging()
                    || input.elapsed != input.duration) return false;
            resolvedAt = now;
        }
        boolean terminal = input.stage == Stage.CHARGE_CANCEL || input.stage == Stage.CUT_END
                || input.stage == Stage.CAMERA_STOP || input.stage == Stage.CUT_RESOLVE;
        if (terminal) {
            seen.put(input.key.owner, new Seen(input.key, input.sequence, true));
            if (active != null && active.key.equals(input.key)) active = null;
            return true;
        }
        if (input.stage == Stage.CUT_START && input.elapsed >= input.duration) return false;
        boolean transition = active == null || !active.key.equals(input.key) || charging() != charge;
        if (transition) {
            close();
            resolvedAt = -1;
            began = now - input.elapsed;
            fullAt = -1;
        } else if (charge) {
            if (input.elapsed < active.elapsed) return false;
            began = now - input.elapsed;
        } else {
            // A newer duplicate start may catch up, but cannot renew the hard deadline.
            began = Math.min(began, now - input.elapsed);
        }
        if (input.stage == Stage.CHARGE_FULL && fullAt < 0) fullAt = now;
        active = input;
        received = now;
        seen.put(input.key.owner, new Seen(input.key, input.sequence, false));
        return true;
    }

    private boolean charging() { return active != null && active.branch == Branch.NONE; }

    void tick(long now, boolean valid) {
        if (active == null) return;
        long age = now - began;
        long deadline = active.duration + (active.branch == Branch.PERFECT ? RESOLVE_GRACE_TICKS : 0);
        if (!valid || now < received || (charging() ? now - received >= 30 : age >= deadline)) close();
    }

    Sample sample(double now) {
        if (active == null) return null;
        double tick = Math.max(0, now - began);
        if (!charging()) {
            boolean perfect = active.branch == Branch.PERFECT;
            if (tick >= active.duration) {
                if (!perfect || tick >= active.duration + RESOLVE_GRACE_TICKS) return null;
                // Retain the completed marks while the authoritative resolution is in flight.
                tick = active.duration;
            }
            double authoredTick = perfect ? tick : tick * 16 / active.duration;
            return new Sample(PREFIX + (perfect ? "perfect50" : "normal16"), perfect ? 0 : authoredTick / 20,
                    perfect ? PERFECT_FX : NORMAL_FX, authoredTick);
        }
        if (fullAt >= 0) return new Sample(PREFIX + "charge_full", Math.min(6, Math.max(0, now - fullAt)) / 20, null, CHARGE_TICKS);
        double chargeTick = Math.min(CHARGE_TICKS, tick);
        return tick < 12 ? new Sample(PREFIX + "charge_start", tick / 20, null, chargeTick)
                : new Sample(PREFIX + "charge_loop", (tick - 12) % 24 / 20, null, chargeTick);
    }

    void close() {
        if (active != null) {
            Seen last = seen.get(active.key.owner);
            seen.put(active.key.owner, new Seen(active.key, last == null ? active.sequence : last.sequence, true));
        }
        active = null;
        fullAt = -1;
    }

    double recoveryAge(double now) {
        double age = now - resolvedAt;
        return resolvedAt >= 0 && age >= 0 && age < RECOVERY_TICKS ? age : -1;
    }

    static double recoveryStrength(double age) {
        return 1.0 - smooth(recoveryProgress(age));
    }

    static double recoveryProgress(double age) {
        return age < 0 ? 1.0 : Math.clamp((age - RECOVERY_HOLD) / (RECOVERY_TICKS - RECOVERY_HOLD), 0, 1);
    }

    // Reuse the authored orbit and its world-space cuts, with the close-up locked before the silence.
    static double trackTick(double tick) {
        if (tick <= 12) return tick * 16 / 12;
        if (tick <= 76.5) return 16 + (tick - 12) * 75.5 / 64.5;
        return Math.min(96, 91.5 + (tick - 76.5) * 4.5 / 1.5);
    }

    static double strikeTick(double track) {
        return track >= 97 ? 78 : 12 + (track - 16) * 64.5 / 75.5;
    }

    static double smooth(double value) {
        double x = Math.clamp(value, 0.0, 1.0);
        return x * x * (3 - 2 * x);
    }

    void clearRecovery() { resolvedAt = -1; }

    void disconnect() { close(); clearRecovery(); seen.clear(); }
}
