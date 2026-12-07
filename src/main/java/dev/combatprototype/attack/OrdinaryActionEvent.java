package dev.combatprototype.attack;

import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.rage.MonsterRage;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.common.NeoForge;

public abstract class OrdinaryActionEvent extends Event {
    static final int SWORD_COMPAT_STAGGER_TICKS = 4;

    public enum Route { FIST, CHARGED_FIST, SWORD_COMPAT, CHARGED_SWORD_COMPAT }
    public record Action(ServerPlayer player, long attackId, long inputToken, Route route, PunchPrototype punch,
                         double baseScore, double baseRage, boolean ratingBoosted) {
        public Action(ServerPlayer player, long attackId, long inputToken, Route route, PunchPrototype punch,
                      double baseScore, double baseRage) {
            this(player, attackId, inputToken, route, punch, baseScore, baseRage, false);
        }
    }

    public final Action action;

    private OrdinaryActionEvent(Action action) { this.action = action; }

    public static final class Committed extends OrdinaryActionEvent {
        Committed(Action action) { super(action); }
    }

    public static final class Finished extends OrdinaryActionEvent {
        public final boolean effective;
        private Finished(Action action, boolean effective) { super(action); this.effective = effective; }
    }

    public static final class Resolved extends OrdinaryActionEvent {
        public final UUID target;
        public final int phase;
        public final boolean effective;
        public final OrdinaryDamage.Receipt receipt;
        public final long reinforcementId;

        private Resolved(Action action, UUID target, int phase, boolean effective, OrdinaryDamage.Receipt receipt,
                         long reinforcementId) {
            super(action);
            this.target = target;
            this.phase = phase;
            this.effective = effective;
            this.receipt = receipt;
            this.reinforcementId = reinforcementId;
        }
    }

    static void publish(Action action, OrdinaryDamage.Receipt receipt) {
        if (receipt.attackId() != action.attackId() || receipt.duplicate()) return;
        CombatDiagnostics.log("ordinary contact attack={} target={} phase={} attempted={} accepted={} effective={} health={} absorption={}",
                receipt.attackId(), receipt.coreId(), receipt.phase(), receipt.attempted(), receipt.accepted(), receipt.effective(),
                receipt.effectiveHealthLoss(), receipt.absorption());
        NeoForge.EVENT_BUS.post(new Resolved(action, receipt.coreId(), receipt.phase(), receipt.effective(), receipt,
                receipt.reinforcementId()));
    }

    static boolean permitsPressure(ServerPlayer player) {
        return !CombatStatus.hasActionSession(player) && !TimeStopManager.hasOwnedSession(player);
    }

    static void applyPressure(Action action, CombatTargets.Target target, OrdinaryDamage.Receipt receipt,
                              int baseStaggerTicks) {
        if (!receipt.effective() || receipt.attackId() != action.attackId()
                || !receipt.coreId().equals(target.core().getUUID())) return;
        applyPressure(action, target.struck(), target.core(), baseStaggerTicks);
    }

    /** Used after the action's native damage has been confirmed. */
    static void applyPressure(Action action, Entity struck, LivingEntity core, int baseStaggerTicks) {
        ServerPlayer player = action.player();
        if (!permitsPressure(player) || !CombatTargets.legal(player, struck, core)) return;
        MonsterRage.Move move = switch (action.route()) {
            case SWORD_COMPAT, CHARGED_SWORD_COMPAT -> MonsterRage.Move.SWORD_SWEEP;
            case CHARGED_FIST -> MonsterRage.Move.FULL_CHARGED_FIST;
            case FIST -> switch (action.punch()) {
                case NEUTRAL -> MonsterRage.Move.NEUTRAL_FIST;
                case FORWARD -> MonsterRage.Move.FORWARD_FIST;
                case LEFT, RIGHT -> MonsterRage.Move.SIDE_FIST;
                case BACK -> MonsterRage.Move.BACK_FIST;
                case SPRINT -> MonsterRage.Move.SPRINT_FIST;
                case CHARGED -> null;
            };
        };
        if (move == null) return;
        int ticks = action.route() == Route.CHARGED_FIST
                ? MonsterRage.press(action, core, move, baseStaggerTicks, action.baseRage())
                : MonsterRage.press(action, core, move, baseStaggerTicks);
        if (ticks > 0) MonsterRage.applyOrdinaryStagger(core, ticks);
    }

    static void legacyResult(Action action, UUID target, int phase, boolean effective, long reinforcementId) {
        NeoForge.EVENT_BUS.post(new Resolved(action, target, phase, effective, null, reinforcementId));
    }

    static void finished(Action action, boolean effective) {
        NeoForge.EVENT_BUS.post(new Finished(action, effective));
    }
}
