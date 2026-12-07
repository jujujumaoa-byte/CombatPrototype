package dev.combatprototype.rating;

import com.mojang.logging.LogUtils;
import dev.combatprototype.network.CombatPresentation;
import dev.combatprototype.network.CombatPresentation.Cooldowns;
import dev.combatprototype.network.RatingPresentationPayload;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageLedger;
import java.util.Map;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import static dev.combatprototype.rating.RatingRules.UNITS_PER_POINT;

public final class RatingPresentation {
    private static final RatingRank[] RANKS = RatingRank.values();
    private static final int[] RANK_FLOORS = rankFloors();
    private static final RatingProgression EMPTY = new RatingProgression(0);
    private static final Map<ServerPlayer, Sent> LAST_SENT = new WeakHashMap<>();
    private static final Map<ServerPlayer, Spend> SPENDS = new WeakHashMap<>();
    private static final int FULL_SHARE = 1000;
    private static final int CRITICAL_FILL = 900;
    private static final int RESYNC_TICKS = 20;

    private record Sent(Frame frame, long tick) {}

    record Spend(long id, RatingRank rank, int fromUnits, int toUnits) {
        static final Spend NONE = new Spend(0, RatingRank.NONE, 0, 0);
    }

    record SpendShares(int before, int retained) {}

    private record Frame(ResourceLocation dimension, RatingRank rank, RatingRank projected, @Nullable RatingRank landing,
                         int fill, int projectedFill, long transitionUntil, long sssUntil, int rageBand,
                         Cooldowns cooldowns, long emergencyUntil, Spend spend, boolean critical) {
        boolean active(long now) {
            return rank != RatingRank.NONE || projected != RatingRank.NONE || fill != 0 || projectedFill != 0
                    || landing != null || transitionUntil > now || rageBand != 0 || emergencyUntil > now
                    || cooldowns.voidDomain() > now || cooldowns.garden() > now || cooldowns.ultimate() > now;
        }

        RatingPresentationPayload packet(long now) {
            var shares = spendShares(spend);
            return new RatingPresentationPayload(dimension, rank, projected, landing, fill, projectedFill,
                    remaining(transitionUntil, now), remaining(sssUntil, now), rageBand,
                    remaining(cooldowns.voidDomain(), now), remaining(cooldowns.garden(), now),
                    remaining(cooldowns.ultimate(), now), remaining(emergencyUntil, now),
                    spend.id(), shares.before(), shares.retained(), critical);
        }
    }

    public static void sync(ServerPlayer player) {
        try {
            sample(player);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to sample rating presentation for {}", player.getUUID(), failure);
        }
    }

    private static void sample(ServerPlayer player) {
        if (!CombatPresentation.supports(player, RatingPresentationPayload.TYPE)) return;
        var current = ServerRating.snapshot(player);
        boolean active = player.isAlive() && !player.isSpectator();
        long now = current.tick();
        var state = active ? current : EMPTY.snapshot(now);
        var rank = state.effectiveRank();
        var projected = state.projectedRank();
        int fill = fill(rank, state.settledUnits());
        int projectedFill = fill(projected, state.projectedUnits());
        var landing = active ? ServerRating.committedLanding(player) : null;
        long transitionUntil = state.transitionEndsAt();
        long sssUntil = rank == RatingRank.SSS && state.emergencyGeneration() == 0 ? state.sssDeadline() : 0;
        boolean critical = rank != RatingRank.SSS && rank == projected && transitionUntil <= now && fill >= CRITICAL_FILL;
        int rageBand = active && state.emergencyGeneration() == 0 && PlayerRage.available(player)
                ? rageBand(PlayerRage.rage(player)) : 0;
        var cooldowns = CombatPresentation.cooldowns(player);
        var currentCooldowns = new Cooldowns(future(cooldowns.voidDomain(), now),
                future(cooldowns.garden(), now), future(cooldowns.ultimate(), now));
        var frame = new Frame(player.level().dimension().location(), rank, projected, landing,
                fill, projectedFill, transitionUntil, sssUntil, rageBand, currentCooldowns,
                future(EmergencyHealth.cooldownDeadline(player), now),
                active ? SPENDS.getOrDefault(player, Spend.NONE) : Spend.NONE, critical);
        var sent = LAST_SENT.get(player);
        boolean due = sent == null || !frame.equals(sent.frame()) || frame.active(now) && now - sent.tick() >= RESYNC_TICKS;
        if (due && CombatPresentation.send(player, frame.packet(now))) LAST_SENT.put(player, new Sent(frame, now));
    }

    static void remove(ServerPlayer player) {
        LAST_SENT.remove(player);
        SPENDS.remove(player);
    }

    static void paid(ServerPlayer player, RatingProgression.Snapshot before, int cost) {
        if (cost <= 0 || before.emergencyGeneration() != 0) return;
        try {
            SPENDS.compute(player, (owner, previous) -> settledSpend(previous == null ? Spend.NONE : previous, before, cost));
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to record rating presentation for {}", player.getUUID(), failure);
        }
    }

    static Spend settledSpend(Spend previous, RatingProgression.Snapshot before, int cost) {
        if (cost <= 0 || before.emergencyGeneration() != 0) return previous;
        int beforeUnits = before.projectedUnits();
        int priceUnits = (int) Math.min(beforeUnits, (long) cost * UNITS_PER_POINT);
        return priceUnits == 0 ? previous : new Spend(previous.id() + 1, before.effectiveRank(),
                beforeUnits, beforeUnits - priceUnits);
    }

    static SpendShares spendShares(Spend spend) {
        int before = spend.fromUnits();
        int retained = spend.toUnits();
        if (retained >= before) return new SpendShares(0, 0);
        if (retained == 0) return new SpendShares(FULL_SHARE, 0);
        int share = Math.clamp(Math.round((double) FULL_SHARE * retained / before), 1, FULL_SHARE - 1);
        return new SpendShares(FULL_SHARE, share);
    }

    static int fill(RatingRank rank, int units) {
        int lower = floor(rank) * UNITS_PER_POINT;
        if (rank == RatingRank.SSS) return units >= lower ? 1000 : 0;
        int upper = RANK_FLOORS[rank.ordinal() + 1] * UNITS_PER_POINT;
        return Math.clamp((units - lower) * 1000 / (upper - lower), 0, 1000);
    }

    private static int floor(RatingRank rank) { return RANK_FLOORS[rank.ordinal()]; }

    private static int[] rankFloors() {
        var floors = new int[RANKS.length];
        var last = RatingRank.NONE;
        for (int score = 0; score <= RatingRules.MAX_SCORE; score++) {
            var rank = RatingRank.fromScore(score);
            if (rank != last) floors[rank.ordinal()] = score;
            last = rank;
        }
        return floors;
    }

    @Nullable static RatingRank landing(int units, int cost) {
        return cost <= 0 ? null : RatingRank.fromScore(Math.max(0, units / UNITS_PER_POINT - cost));
    }

    static int rageBand(double rage) {
        if (rage >= PlayerRageLedger.MAX_RAGE * 0.85) return 2;
        return rage >= PlayerRageLedger.MAX_RAGE * 0.70 ? 1 : 0;
    }

    private static int remaining(long deadline, long now) {
        return deadline <= now ? 0 : (int) Math.min(Integer.MAX_VALUE, deadline - now);
    }

    private static long future(long deadline, long now) { return deadline > now ? deadline : 0; }

    private RatingPresentation() {}
}
