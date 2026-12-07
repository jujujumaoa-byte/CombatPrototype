package dev.combatprototype.gametest;

import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.network.DerivedSkillInputPayload.ATTACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.BACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.CANCEL;
import static dev.combatprototype.network.DerivedSkillInputPayload.DIRECT_ATTACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.DIRECT_BACK;
import static dev.combatprototype.network.DerivedSkillInputPayload.MODIFIER;
import static dev.combatprototype.network.DerivedSkillInputPayload.PRESS;
import static dev.combatprototype.network.DerivedSkillInputPayload.RELEASE;

import dev.combatprototype.attack.PveDamage;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.finisher.FinisherManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.CombatNetworking;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket10ExecutorGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "ticket_10_executors";

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 140)
    public static void directVoidControlsOnlyLegalTargetsAndOwnsAnIndependent900TickCooldown(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var victim = fixture.mob(0, 0, 3);
            var invulnerable = (WitherBoss) fixture.mob(EntityType.WITHER, 1, 0, 4);
            invulnerable.setInvulnerableTicks(200);
            long cooldownStartsAt = ParryManager.clock(player) + DomainSkills.VOID_WINDUP + DomainSkills.VOID_STUN;
            edge(player, MODIFIER, PRESS, 1);
            doubleTap(player, DIRECT_BACK, 2);
            helper.assertTrue(DomainSkills.isCasting(player) && DomainSkills.voidCooldown(player) == 0,
                    "Direct Void did not start its four-tick windup");
            edge(player, DIRECT_BACK, RELEASE, 3);
            edge(player, MODIFIER, RELEASE, 1);
            helper.runAfterDelay(6, () -> {
                helper.assertTrue(StunManager.isStunned(victim) && !StunManager.isStunned(invulnerable),
                        "Void missed an ordinary victim or controlled an invulnerable Wither phase");
                near(helper, victim.getHealth(), 100, "Void controls without damage");
                near(helper, DomainSkills.voidCooldown(player), 0, "Void cooldown during expansion");
                near(helper, DomainSkills.gardenCooldown(player), 0, "Garden cooldown after Void");
                near(helper, ServerRating.score(player), 875, "Void balance while control is running");
            });
            helper.runAfterDelay(108, () -> {
                try (fixture) {
                    helper.assertTrue(!StunManager.isStunned(victim), "Void left its control lease behind");
                    near(helper, DomainSkills.voidCooldown(player), cooldownStartsAt + 900 - ParryManager.clock(player),
                            "Independent Void cooldown from effect end");
                    near(helper, ServerRating.score(player), 125, "Direct Void fee");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 140)
    public static void phaseVoidClosesWithTheHigherFeeAfterActiveCancellation(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var victim = fixture.mob(0, 0, 3);
            parry(helper, player, 1);
            doubleTap(player, BACK, 2);
            helper.assertTrue(!DomainSkills.isCasting(player), "Void bypassed perfect-phase startup");
            edge(player, BACK, RELEASE, 3);
            helper.runAfterDelay(4, () -> {
                doubleTap(player, BACK, 4);
                helper.assertTrue(DomainSkills.isCasting(player), "Ready perfect phase did not open its Void entrance");
                edge(player, BACK, RELEASE, 5);
                helper.runAfterDelay(6, () -> {
                    helper.assertTrue(StunManager.isStunned(victim), "Derived Void did not apply its control");
                    parry(helper, player, 6);
                    helper.assertTrue(!EvasiveEffects.isPhased(player), "Right-click did not retire the phase generation");
                    near(helper, ServerRating.score(player), 875, "A running derived control retains the transaction");
                });
                helper.runAfterDelay(108, () -> {
                    try (fixture) {
                        near(helper, ServerRating.score(player), 125, "Phase plus Void charges the higher fee once");
                        helper.succeed();
                    }
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 70)
    public static void directSusanooMissIsFreeAndChildReleaseStaysInItsOwnedGrab(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            edge(player, MODIFIER, PRESS, 1);
            edge(player, DIRECT_ATTACK, PRESS, 2);
            edge(player, DIRECT_ATTACK, RELEASE, 2);
            helper.assertTrue(!SusanooManager.isActorActive(player), "Susanoo grabbed without a target");
            near(helper, ServerRating.score(player), 875, "Rejected Susanoo miss");

            var victim = fixture.mob(0, 0, 3);
            victim.setNoGravity(false);
            var stats = PveDamage.snapshot(player);
            edge(player, DIRECT_ATTACK, PRESS, 3);
            helper.assertTrue(SusanooManager.isActorActive(player) && victim.isNoGravity() && StunManager.isStunned(victim),
                    "Direct Susanoo did not acquire the target");
            near(helper, victim.getHealth(), 100 - stats.grip(), "Susanoo first native hit");
            edge(player, DIRECT_ATTACK, RELEASE, 3);
            edge(player, MODIFIER, RELEASE, 1);
            edge(player, ATTACK, PRESS, 4);
            helper.runAfterDelay(30, () -> {
                try (fixture) {
                    helper.assertTrue(!SusanooManager.isActorActive(player) && !victim.isNoGravity() && !StunManager.isStunned(victim),
                            "Held fireball did not complete and release the target");
                    near(helper, victim.getHealth(), 100 - stats.grip() - stats.sword(1.5), "Owned fireball native hit");
                    near(helper, ServerRating.score(player), 425, "Susanoo and fireball share one fee");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 50)
    public static void phaseSusanooCancelsItsExactGrabAndPaysOnlyTheHigherFee(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            var victim = fixture.mob(0, 0, 3);
            victim.setNoGravity(false);
            parry(helper, player, 1);
            helper.runAfterDelay(4, () -> {
                try (fixture) {
                    doubleTap(player, ATTACK, 2);
                    helper.assertTrue(!EvasiveEffects.isPhased(player) && SusanooManager.isActorActive(player)
                                    && victim.isNoGravity() && StunManager.isStunned(victim),
                            "State Susanoo did not exit phase and take control of its target");
                    edge(player, ATTACK, CANCEL, 2);
                    helper.assertTrue(SusanooManager.isActorActive(player), "First tap cancelled the second tap's grab");
                    edge(player, ATTACK, CANCEL, 3);
                    helper.assertTrue(!SusanooManager.isActorActive(player) && !victim.isNoGravity()
                            && !StunManager.isStunned(victim), "Owned cancel did not release Susanoo's control");
                    near(helper, ServerRating.score(player), 275, "Phase plus Susanoo charges the higher fee once");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 70)
    public static void phaseJabOwnsTheOldReleasedDoubleTapAndUsesTheHigherPhaseFee(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var victim = fixture.mob(0, 0, 2);
            parry(helper, player, 1);
            helper.runAfterDelay(4, () -> {
                try (fixture) {
                    float damage = PveDamage.snapshot(player).thrust();
                    doubleTap(player, ATTACK, 2);
                    helper.assertTrue(!EvasiveEffects.isPhased(player) && !PhaseDashManager.isActorActive(player),
                            "Jab did not exit the source and stop at its first target");
                    near(helper, victim.getHealth(), 100 - damage, "Phase jab native hit");
                    near(helper, ServerRating.score(player), 275, "Phase plus jab charges only the phase fee");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 75)
    public static void phaseSwordDanceDamagesAtTheReleasedBackEntranceAndLeavesOneDerivedSlot(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            sword(player);
            var victim = fixture.mob(0, 0, 3);
            parry(helper, player, 1);
            helper.runAfterDelay(4, () -> {
                float expected = 100 - PveDamage.snapshot(player).sword(4);
                doubleTap(player, BACK, 2);
                helper.assertTrue(FinisherManager.isActorActive(player) && EvasiveEffects.isPhased(player),
                        "State sword double back did not begin the small dance");
                edge(player, BACK, RELEASE, 3);
                helper.runAfterDelay(27, () -> near(helper, victim.getHealth(), 100, "Dance damage before the final native hit"));
                helper.runAfterDelay(37, () -> {
                    try (fixture) {
                        near(helper, victim.getHealth(), expected, "Small sword dance aggregate hit");
                        helper.assertTrue(!FinisherManager.isActorActive(player) && EvasiveEffects.isPhased(player),
                                "Small dance did not finish independently of phase");
                        doubleTap(player, ATTACK, 4);
                        helper.assertTrue(!SusanooManager.isActorActive(player), "A completed dance did not consume the only derived slot");
                        parry(helper, player, 6);
                        near(helper, ServerRating.score(player), 275, "Phase plus dance charges the higher fee once");
                        helper.succeed();
                    }
                });
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void directSwordDanceCancelsThroughItsOwnInputBoundary(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            try (fixture) {
                var player = fixture.player;
                sword(player);
                var victim = fixture.mob(0, 0, 3);
                edge(player, MODIFIER, PRESS, 3);
                doubleTap(player, DIRECT_BACK, 4);
                helper.assertTrue(FinisherManager.isActorActive(player) && StunManager.isStunned(victim),
                        "Direct sword dance did not start with a target");
                edge(player, DIRECT_BACK, RELEASE, 5);
                edge(player, MODIFIER, RELEASE, 3);
                FinisherManager.cancelRoutedInputThrough(player, 4);
                helper.assertTrue(FinisherManager.isActorActive(player), "An earlier input boundary cancelled a later cast");
                FinisherManager.cancelRoutedInputThrough(player, 5);
                helper.assertTrue(!FinisherManager.isActorActive(player) && !StunManager.isStunned(victim),
                        "Owned input boundary did not release sword-dance control");
                near(helper, victim.getHealth(), 100, "Cancelled dance must never apply its timed hit");
                near(helper, ServerRating.score(player), 375, "Committed direct sword dance fee");
                helper.succeed();
            }
        });
    }

    private static void withRankA(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        helper.runAfterDelay(11, () -> {
            ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 200, true);
            helper.runAfterDelay(11, () -> {
                helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.A, "Expected settled rank A");
                test.accept(fixture);
            });
        });
    }

    private static void sword(ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
    }

    private static void parry(GameTestHelper helper, ServerPlayer player, long token) {
        var input = new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player));
        helper.assertTrue(ServerInputArbiter.parry(player, input), "Right-click was not accepted by the server arbiter");
        ParryManager.handle(player, input);
    }

    private static void doubleTap(ServerPlayer player, byte binding, long first) {
        edge(player, binding, PRESS, first);
        edge(player, binding, RELEASE, first);
        edge(player, binding, PRESS, first + 1);
    }

    private static void edge(ServerPlayer player, byte binding, byte action, long token) {
        CombatNetworking.receiveDerived(player, new DerivedSkillInputPayload(token, binding, action), System.nanoTime());
    }
}
