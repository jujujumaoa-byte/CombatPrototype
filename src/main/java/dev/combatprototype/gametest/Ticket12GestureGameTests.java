package dev.combatprototype.gametest;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.attack.PveDamage;
import dev.combatprototype.attack.TimeStopGrabManager;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.defense.TimeStopOrdinaryAttack;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.InputContextInvalidationPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.network.PhaseDashInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.after;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.succeed;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.withS;
import static dev.combatprototype.network.DerivedSkillInputPayload.ATTACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.BACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.DIRECT_ATTACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.DIRECT_BACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.MODIFIER;
import static dev.combatprototype.network.DerivedSkillInputPayload.PRESS;
import static dev.combatprototype.network.DerivedSkillInputPayload.RELEASE;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket12GestureGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "ticket_12_gestures";
    private static final long MS = 1_000_000L;

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void capsReleasePurgesBackPairAndRejectsReplay(GameTestHelper helper) {
        withA(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            long receipt = System.nanoTime();
            double score = ServerRating.score(player);
            edge(player, 1, MODIFIER, PRESS, receipt);
            tap(player, 2, DIRECT_BACK, receipt + 10 * MS);
            helper.assertTrue(!DomainSkills.isCasting(player), "One Back tap started a cast");

            edge(player, 1, MODIFIER, RELEASE, receipt + 20 * MS);
            edge(player, 3, MODIFIER, PRESS, receipt + 30 * MS);
            tap(player, 2, DIRECT_BACK, receipt + 40 * MS);
            tap(player, 4, DIRECT_BACK, receipt + 60 * MS);
            helper.assertTrue(!DomainSkills.isCasting(player) && DomainSkills.voidCooldown(player) == 0,
                    "Back paired with a tap from the previous Caps hold or a replay");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), score, "Cleared back-pair score");

            tap(player, 5, DIRECT_BACK, receipt + 100 * MS);
            helper.assertTrue(DomainSkills.isCasting(player), "A fresh press-release-press did not start Void");
            after(helper, fixture, 6, () -> {
                helper.assertTrue(StunManager.isStunned(target) && DomainSkills.voidCooldown(player) == 0,
                        "The fresh pair did not reach Void expansion");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void directAttackRequiresHeldCapsAndRoutesToGrab(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            long receipt = System.nanoTime();
            tap(player, 1, DIRECT_ATTACK, receipt);
            helper.assertTrue(!TimeStopGrabManager.isActorActive(player) && !StunManager.isStunned(target),
                    "Direct Attack started the grab without a modifier press");

            edge(player, 2, MODIFIER, PRESS, receipt + 10 * MS);
            tap(player, 3, DIRECT_ATTACK, receipt + 20 * MS);
            helper.assertTrue(TimeStopGrabManager.isActorActive(player) && StunManager.isStunned(target)
                            && !ChargeManager.isCharging(player) && TimeStopManager.snapshot(player) == null,
                    "Caps Attack did not route exclusively to the direct triple grab");
            succeed(helper, fixture);
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void legacyPhaseAttackPairDispatchesJab(GameTestHelper helper) {
        assertPhaseJabPair(helper, false);
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void oldPhaseDashPacketsDispatchJab(GameTestHelper helper) {
        assertPhaseJabPair(helper, true);
    }

    private static void assertPhaseJabPair(GameTestHelper helper, boolean legacyPacket) {
        withA(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 2);
            ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player)));
            after(helper, fixture, 4, () -> {
                var phase = EvasiveEffects.snapshot(player);
                var parent = phase == null ? null : EvasiveEffects.phaseExecution(player, phase.source());
                helper.assertTrue(parent != null, "Expected a ready rated phase");
                float damage = PveDamage.snapshot(player).thrust();
                long receipt = System.nanoTime();
                phaseAttackTap(player, 2, receipt, legacyPacket);
                helper.assertTrue(EvasiveEffects.isPhased(player) && parent.transaction().derived() == null,
                        "The first attack consumed the phase or its derived slot");
                StageEightPunchGameTests.near(helper, target.getHealth(), 100, "Damage from the first phase tap");

                phaseAttackTap(player, 3, receipt + 30 * MS, legacyPacket);
                var jab = parent.transaction().derived();
                helper.assertTrue(!EvasiveEffects.isPhased(player) && jab != null && jab.ability() == Ability.PHASE_JAB,
                        "The released attack pair did not commit a jab in the phase transaction");
                StageEightPunchGameTests.near(helper, target.getHealth(), 100 - damage, "Jab damage");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 65)
    public static void rejectedTimeStopAttackPairDoesNotDeliverDeferredFirstHit(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            var stop = BuiltinDefenseEffects.activateRated(player, ParryOutcome.TIME_STOP);
            var source = TimeStopManager.sourceId(player);
            var parent = TimeStopManager.execution(player, source);
            helper.assertTrue(stop != null && parent != null, "Expected a real rated time stop");

            long receipt = System.nanoTime();
            chargeTap(player, 1, target.getId(), receipt);
            helper.assertTrue(TimeStopOrdinaryAttack.isWaiting(player), "The first short press did not defer its ordinary attack");
            StageEightPunchGameTests.near(helper, target.getHealth(), 100, "Damage from the first time-stop tap");

            var vetoed = new AtomicInteger();
            Consumer<AttackEntityEvent> veto = event -> {
                if (event.getEntity() != player || event.getTarget() != target) return;
                vetoed.incrementAndGet();
                event.setCanceled(true);
            };
            NeoForge.EVENT_BUS.addListener(veto);
            try { chargeTap(player, 2, target.getId(), receipt + 40 * MS); }
            finally { NeoForge.EVENT_BUS.unregister(veto); }
            helper.assertTrue(vetoed.get() == 1, "The recognized pair did not reach the grab permission check exactly once");
            helper.assertTrue(source.equals(TimeStopManager.sourceId(player)) && parent.transaction().derived() == null
                            && !TimeStopGrabManager.isActorActive(player) && !TimeStopOrdinaryAttack.isWaiting(player),
                    "The vetoed grab altered the source or left the first ordinary attack pending");

            after(helper, fixture, 22, () -> {
                StageEightPunchGameTests.near(helper, target.getHealth(), 100, "Damage after the ordinary attack deadline");
                succeed(helper, fixture);
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void legacyBackRequiresLiveSourceAndFreshContext(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            fixture.mob(0, 0, 3);
            long receipt = System.nanoTime();
            tap(player, 1, BACK, receipt);
            tap(player, 2, BACK, receipt + 20 * MS);
            helper.assertTrue(!DomainSkills.isCasting(player), "Legacy Back cast without a defense source");

            var stop = BuiltinDefenseEffects.activateRated(player, ParryOutcome.TIME_STOP);
            helper.assertTrue(stop != null && TimeStopManager.sourceId(player) != null, "Expected a real rated time stop");
            try {
                tap(player, 3, BACK, receipt + 40 * MS);
                helper.assertTrue(!DomainSkills.isCasting(player), "One in-state Back tap started Garden");
                ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(4, true));
                tap(player, 5, BACK, receipt + 60 * MS);
                helper.assertTrue(!DomainSkills.isCasting(player), "Blocked input context accepted a Back tap");
                ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(6, false));
                tap(player, 5, BACK, receipt + 80 * MS);
                tap(player, 7, BACK, receipt + 100 * MS);
                helper.assertTrue(!DomainSkills.isCasting(player), "Restored context reused a pre-boundary or blocked tap");

                tap(player, 8, BACK, receipt + 130 * MS);
                helper.assertTrue(DomainSkills.isCasting(player), "Fresh legacy Back pair did not start Garden without Caps");
            } finally {
                stop.stop();
            }
            succeed(helper, fixture);
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void timeStopSwordDoubleBackStartsAndCancelsLargeDance(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var target = fixture.mob(0, 0, 3);
            var stop = BuiltinDefenseEffects.activateRated(player, ParryOutcome.TIME_STOP);
            var source = TimeStopManager.sourceId(player);
            var parent = TimeStopManager.execution(player, source);
            helper.assertTrue(stop != null && parent != null, "Expected a real rated time stop");
            try {
                long receipt = System.nanoTime();
                tap(player, 1, BACK, receipt);
                helper.assertTrue(!FinisherManager.isActorActive(player) && parent.transaction().derived() == null,
                        "One Back tap started a sword dance");

                tap(player, 2, BACK, receipt + 30 * MS);
                var dance = parent.transaction().derived();
                helper.assertTrue(FinisherManager.isActorActive(player) && dance != null && dance.ability() == Ability.LARGE_SWORD_DANCE
                                && source.equals(TimeStopManager.sourceId(player)),
                        "The Back pair did not start large sword dance in the owning time stop");

                ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(1, true));
                helper.assertTrue(FinisherManager.isActorActive(player), "An earlier input boundary cancelled the dance");
                ServerInputArbiter.updateClientContext(player, new InputContextInvalidationPayload(2, true));
                helper.assertTrue(!FinisherManager.isActorActive(player) && source.equals(TimeStopManager.sourceId(player)),
                        "The owning input boundary failed to cancel just the dance");
                StageEightPunchGameTests.near(helper, target.getHealth(), 100, "Cancelled dance damage");
            } finally {
                stop.stop();
            }
            succeed(helper, fixture);
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void pendingBackDoesNotRetargetWhenSBecomesEffective(GameTestHelper helper) {
        withA(helper, fixture -> {
            var player = fixture.player;
            fixture.mob(0, 0, 3);
            redeem(player, 100);
            after(helper, fixture, 8, () -> {
                var pending = ServerRating.snapshot(player);
                helper.assertTrue(pending.effectiveRank() == RatingRank.A && pending.projectedRank() == RatingRank.S,
                        "The first tap must see A while S is pending");
                long receipt = System.nanoTime();
                edge(player, 1, MODIFIER, PRESS, receipt);
                tap(player, 2, DIRECT_BACK, receipt + 10 * MS);
                helper.assertTrue(!DomainSkills.isCasting(player), "The first tap started a cast during the rank transition");

                after(helper, fixture, 3, () -> {
                    helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.S,
                            "The second tap must see effective S");
                    double score = ServerRating.score(player);
                    tap(player, 3, DIRECT_BACK, receipt + 160 * MS);
                    helper.assertTrue(!DomainSkills.isCasting(player), "The old A pair executed as Void or retargeted to Garden");
                    StageEightPunchGameTests.near(helper, ServerRating.score(player), score, "Rejected rank-crossing pair score");

                    edge(player, 1, MODIFIER, RELEASE, receipt + 170 * MS);
                    edge(player, 4, MODIFIER, PRESS, receipt + 180 * MS);
                    tap(player, 5, DIRECT_BACK, receipt + 190 * MS);
                    helper.assertTrue(!DomainSkills.isCasting(player), "Fresh S pair cast on the first tap");
                    tap(player, 6, DIRECT_BACK, receipt + 220 * MS);
                    helper.assertTrue(DomainSkills.isCasting(player), "A fresh S pair did not start Garden");
                    succeed(helper, fixture);
                });
            });
        });
    }

    private static void withA(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        after(helper, fixture, 11, () -> redeem(player, 200));
        after(helper, fixture, 22, () -> {
            helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.A, "Expected effective A rank");
            test.accept(fixture);
        });
    }

    private static void redeem(ServerPlayer player, int ticks) {
        ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), ticks, true);
    }

    private static void tap(ServerPlayer player, long sequence, byte binding, long receipt) {
        edge(player, sequence, binding, PRESS, receipt);
        edge(player, sequence, binding, RELEASE, receipt + MS);
    }

    private static void phaseAttackTap(ServerPlayer player, long sequence, long receipt, boolean legacyPacket) {
        if (!legacyPacket) {
            tap(player, sequence, ATTACK, receipt);
            return;
        }
        long tick = ParryManager.clock(player);
        CombatNetworking.receivePhaseDash(player, new PhaseDashInputPayload(sequence, PhaseDashInputPayload.PRESS, 0, tick), receipt);
        CombatNetworking.receivePhaseDash(player, new PhaseDashInputPayload(sequence, PhaseDashInputPayload.RELEASE, 0, tick), receipt + MS);
    }

    private static void chargeTap(ServerPlayer player, long sequence, int target, long receipt) {
        CombatNetworking.receiveCharge(player, new ChargeInputPayload(sequence, ChargeInputPayload.START, -1, 0, 0), receipt);
        CombatNetworking.receiveCharge(player, new ChargeInputPayload(sequence, ChargeInputPayload.RELEASE, target, MS, 0), receipt + MS);
    }

    private static void edge(ServerPlayer player, long sequence, byte binding, byte action, long receivedNanos) {
        CombatNetworking.receiveDerived(player, new DerivedSkillInputPayload(sequence, binding, action), receivedNanos);
    }

    private Ticket12GestureGameTests() {}
}
