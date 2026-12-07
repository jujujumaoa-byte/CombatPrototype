package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.BlackFlashReward;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.dimensioncut.DimensionCutSession.Branch;
import dev.combatprototype.ultimate.UltimateCooldown;
import dev.combatprototype.ultimate.UltimateCooldown.Kind;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class V0135RepairGameTests {
    private static final String ARENA = "stage_two_arena";

    @GameTest(template = ARENA, batch = "v0135_parry_first", timeoutTicks = 40)
    public static void firstWindowSwallowsChargeStartAndRejectsReplay(GameTestHelper h) { cancelParry(h, 1, 0); }
    @GameTest(template = ARENA, batch = "v0135_parry_middle", timeoutTicks = 40)
    public static void phaseBoundarySwallowsNativeEntityHit(GameTestHelper h) { cancelParry(h, 3, 1); }
    @GameTest(template = ARENA, batch = "v0135_parry_last", timeoutTicks = 50)
    public static void finalWindowTickSwallowsNativeMiningStart(GameTestHelper h) { cancelParry(h, 30, 2); }

    private static void cancelParry(GameTestHelper h, int age, int route) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        long opened = ParryManager.clock(p);
        var press = new ParryInputPayload(1, ParryInputPayload.PRESS, opened);
        ParryManager.handle(p, press);
        h.assertTrue(ParryManager.timeline(p).state() == ParryTimeline.State.WINDOW, "Right press did not open the window");
        f.after(age, () -> {
            if (route == 0) {
                f.input(7, ChargeInputPayload.START);
                f.input(7, ChargeInputPayload.RELEASE);
                f.input(7, ChargeInputPayload.START);
            } else if (route == 1) {
                p.attack(f.target);
            } else {
                var click = new PlayerInteractEvent.LeftClickBlock(p, h.absolutePos(new BlockPos(8, 0, 4)), Direction.UP,
                        PlayerInteractEvent.LeftClickBlock.Action.START);
                h.assertTrue(NeoForge.EVENT_BUS.post(click).isCanceled(), "Native mining was accepted on the cancellation press");
            }
            ParryManager.handle(p, new ParryInputPayload(1, ParryInputPayload.CANCEL, ParryManager.clock(p)));
            ParryManager.handle(p, press);
            h.assertTrue(f.target.getHealth() == 100 && !ChargeManager.isCharging(p) && !AttackWindup.pending(p), "Cancellation press caused an attack");
            h.assertTrue(ParryManager.timeline(p).state() == ParryTimeline.State.IDLE
                    && ParryManager.timeline(p).cooldownRemaining(ParryManager.clock(p)) == 0, "Old window or failure cooldown survived");
            p.invulnerableTime = 0;
            h.assertTrue(p.hurt(p.damageSources().magic(), 3) && !TimeStopManager.isOwnerActive(p), "Canceled window protected the player");
            f.input(8, ChargeInputPayload.START);
            h.assertTrue(ChargeManager.isCharging(p), "Fresh attack press was swallowed");
            f.input(8, ChargeInputPayload.RELEASE);
        });
        f.after(age + 5, () -> {
            try {
                h.assertTrue(f.target.getHealth() < 100, "Fresh attack after cancellation did not hit");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0135_cut39", timeoutTicks = 75)
    public static void dimensionCutEarlyReleaseAt39DoesNotPerform(GameTestHelper h) { cut(h, 39, Branch.NONE); }
    @GameTest(template = ARENA, batch = "v0135_cut40", timeoutTicks = 175)
    public static void dimensionCutAt40RunsOriginalPerfectPerformance(GameTestHelper h) { cut(h, 40, Branch.PERFECT); }
    @GameTest(template = ARENA, batch = "v0135_cut41", timeoutTicks = 95)
    public static void dimensionCutAt41RunsOriginalNormalPerformance(GameTestHelper h) { cut(h, 41, Branch.NORMAL); }

    private static void cut(GameTestHelper h, int chargeTicks, Branch branch) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var target = f.target;
        var p = f.player;
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(300);
        target.setHealth(300);
        f.startTimeStop();
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        p.setShiftKeyDown(true);
        h.assertTrue(DimensionCutManager.start(p, 1), "The real dimension-cut charge did not start");
        for (int t = 10; t < chargeTicks; t += 10) f.after(t, () -> DimensionCutManager.keepAlive(p, 1));
        int duration = branch == Branch.PERFECT ? 100 : 16;
        f.after(chargeTicks, () -> {
            boolean released = DimensionCutManager.release(p, 1);
            var state = DimensionCutManager.snapshot(p);
            if (branch == Branch.NONE) {
                try {
                    h.assertTrue(!released && state == null && target.getHealth() == 300
                            && TimeStopManager.isOwnerActive(p) && UltimateCooldown.remaining(p, Kind.DIMENSION_CUT) == 0,
                            "Early release performed, consumed the source or started the cooldown");
                    h.succeed();
                } finally { f.close(); }
                return;
            }
            h.assertTrue(released && state != null && state.branch() == branch, "Wrong branch at tick " + chargeTicks + ": " + state);
            h.assertTrue(UltimateCooldown.remaining(p, Kind.DIMENSION_CUT) == 3600 && UltimateCooldown.remaining(p, Kind.BODYSLAM) == 0,
                    "Dimension Cut did not start its own cooldown");
            h.assertTrue(state.firstFullTick() == state.started() + 40 && state.performanceStarted() - state.started() == chargeTicks
                    && state.performanceEnds() - state.performanceStarted() == duration, "Charge and performance clocks were mixed");
        });
        if (branch == Branch.NONE) return;
        f.after(chargeTicks + duration - 1, () -> h.assertTrue(target.getHealth() == 300, "Performance damaged a tick early"));
        f.after(chargeTicks + duration + 1, () -> {
            try {
                h.assertTrue(target.getHealth() == 300 - (branch==Branch.PERFECT?115.5f:69f), "Wrong settled damage: " + target.getHealth());
                var stop=TimeStopManager.snapshot(p);
                h.assertTrue(DimensionCutManager.snapshot(p) == null && stop!=null
                        && Math.abs(stop.remainingTicks()-(180-chargeTicks-duration-1))<=1,
                        "Early completion dropped or reset the original time-stop deadline: "+stop);
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0135_impulse_warden", timeoutTicks = 130)
    public static void partialSprintAndBoostedOrdinaryRespectWardenResistance(GameTestHelper h) { resistant(h, EntityType.WARDEN); }
    @GameTest(template = ARENA, batch = "v0135_impulse_golem", timeoutTicks = 130)
    public static void partialSprintAndBoostedOrdinaryRespectGolemResistance(GameTestHelper h) { resistant(h, EntityType.IRON_GOLEM); }

    private static void resistant(GameTestHelper h, EntityType<? extends Mob> type) {
        var f = new StageSevenGrabGameTests.Fixture(h, type);
        var p = f.player;
        var target = f.target;
        NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(p, ChargeKind.PUNCH, ChargeManager.threshold(ChargeKind.PUNCH), 90, true));
        h.assertTrue(BlackFlashReward.multiplier(p) > 1 && target.getDeltaMovement().horizontalDistance() > 0.01,
                "A real black flash failed to launch a resistant target or grant its reward");
        KnockbackWallCollision.clear(target);
        target.setDeltaMovement(Vec3.ZERO);
        target.invulnerableTime = 0;
        for (int t = 0; t < 25; t++) p.tick();
        float initial = target.getHealth();
        p.setSprinting(true);
        p.attack(target);
        h.assertTrue(target.getHealth() < initial && target.getDeltaMovement().horizontalDistanceSqr() < 1.0E-10,
                "Vanilla sprint fist bypassed the native resistance or lost damage");
        PerfectCounterattack.grant(p);
        f.input(1, ChargeInputPayload.START);
        h.assertTrue(ChargeManager.isCharging(p), "Partial fist did not start");
        f.after(10, () -> {
            target.invulnerableTime = 0;
            f.input(1, ChargeInputPayload.RELEASE);
        });
        f.after(15, () -> {
            h.assertTrue(target.getHealth() < initial - 3 && StunManager.isStunned(target), "Ordinary hit lost its damage or stun buff");
            h.assertTrue(target.getDeltaMovement().horizontalDistanceSqr() < 1.0E-10 && target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) == 1,
                    "Partial fist gained bypass from a damage or perfect counterattack buff");
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            PerfectCounterattack.grant(p);
            f.input(2, ChargeInputPayload.START);
            h.assertTrue(ChargeManager.isCharging(p), "Partial sword did not start");
        });
        final float[] before = {0};
        f.after(25, () -> {
            before[0] = target.getHealth();
            target.invulnerableTime = 0;
            StunManager.cancel(target);
            f.input(2, ChargeInputPayload.RELEASE);
        });
        f.after(32, () -> {
            try {
                h.assertTrue(target.getHealth() < before[0] && StunManager.isStunned(target), "Partial sword lost its damage or stun buff");
                h.assertTrue(target.getDeltaMovement().horizontalDistanceSqr() < 1.0E-10, "Partial sword bypassed resistance");
                h.succeed();
            } finally { f.close(); }
        });
    }
}
