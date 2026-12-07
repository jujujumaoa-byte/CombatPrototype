package dev.combatprototype.gametest;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction.Phase;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.PhaseDashManager;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class AbilityTransaction09GameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "ticket_09";

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void directJabExecutesAndChargesItsOwnPriceOnAWhiff(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            for (int y = 1; y < 4; y++) {
                helper.getLevel().setBlockAndUpdate(helper.absolutePos(new BlockPos(8, y, 5)), Blocks.STONE.defaultBlockState());
            }
            var enemy = fixture.mob(0, 0, 3.5);
            var position = player.position();
            helper.assertTrue(AbilityTransactions.commit(AbilityRequest.direct(player, Ability.PHASE_JAB, false)) == null
                    && !PhaseDashManager.isActorActive(player) && player.position().equals(position), "Cooldown rejection produced a side effect");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Cooldown rejection balance");
            helper.assertTrue(PhaseDashManager.startDirect(player), "Confirmed direct jab did not start");
            helper.assertTrue(player.getZ() > position.z && !PhaseDashManager.isActorActive(player), "Wall did not end the direct jab");
            StageEightPunchGameTests.near(helper, enemy.getHealth(), 100, "Direct jab whiff target health");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 625, "Direct jab own price");
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void derivedAndWorldCallbacksSettleOnceWithNativeHealthLoss(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var request = AbilityRequest.direct(player, Ability.PERFECT_PHASE, true);
            var primary = AbilityTransactions.commit(request);
            helper.assertTrue(primary != null, "Phase did not commit");
            var derived = AbilityTransactions.commit(AbilityRequest.derived(player, Ability.PHASE_JAB, primary, true));
            helper.assertTrue(derived != null, "First derived ability did not commit");
            helper.assertTrue(AbilityTransactions.commit(AbilityRequest.derived(player, Ability.SMALL_SUSANOO, primary, true)) == null,
                    "Second derived ability committed");
            var enemy = fixture.mob(0, 0, 2);
            float health = player.getHealth();
            helper.assertTrue(player.hurt(player.damageSources().mobAttack(enemy), 20) && player.getHealth() == health - 20,
                    "Native health loss did not occur");
            StageEightPunchGameTests.near(helper, primary.transaction().validHurtPenalty(), 100, "Deferred hostile hurt");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Balance during transaction");
            helper.assertTrue(AbilityTransactions.finish(primary) && primary.transaction().phase() == Phase.WAITING_FOR_DERIVED,
                    "Primary close ended the derived execution");
            helper.assertTrue(AbilityTransactions.finish(derived) && !AbilityTransactions.finish(primary)
                            && !AbilityTransactions.finish(derived) && primary.transaction().phase() == Phase.SETTLED,
                    "Duplicate callbacks changed finalization");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 175, "Max fee plus hurt once");
            helper.assertTrue(AbilityTransactions.commit(request) == null, "Old input request replayed");
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void technicalFailureCleansUpBeforeUnlockingAndChargesOnlyAfterBenefit(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var aborted = new AtomicInteger();
            var pure = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.VOID_DOMAIN, true));
            helper.assertTrue(pure != null, "Initial domain did not commit");
            AbilityTransactions.onAbort(pure, () -> {
                aborted.incrementAndGet();
                throw new IllegalStateException("expected ticket 09 cleanup failure");
            });
            helper.assertTrue(AbilityTransactions.fail(pure) && pure.transaction().phase() == Phase.SETTLED,
                    "Technical failure left a rating lock after cleanup threw");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Pure failure balance");

            var used = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.VOID_DOMAIN, true));
            helper.assertTrue(used != null, "Prior failure prevented the next commitment");
            AbilityTransactions.onAbort(used, aborted::incrementAndGet);
            AbilityTransactions.benefit(used);
            helper.assertTrue(!AbilityTransactions.finish(pure) && AbilityTransactions.fail(used) && aborted.get() == 2,
                    "An old callback affected the next execution or cleanup repeated");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 125, "Failure after benefit balance");
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void dimensionChangeChargesAndDeathClearsTheNewOwnedTransaction(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var aborted = new AtomicInteger();
            var changed = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.PHASE_JAB, true));
            helper.assertTrue(changed != null, "Initial jab did not commit");
            AbilityTransactions.onAbort(changed, aborted::incrementAndGet);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(player, Level.OVERWORLD, Level.NETHER));
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 625, "Dimension close fee");
            helper.assertTrue(aborted.get() == 1 && changed.transaction().phase() == Phase.SETTLED,
                    "Dimension change retained the old owner");

            var next = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.PHASE_JAB, true));
            helper.assertTrue(next != null, "Followup did not independently qualify in the rating transition");
            AbilityTransactions.onAbort(next, aborted::incrementAndGet);
            player.hurt(player.damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(!player.isAlive(), "Bypass damage did not commit the native death");
            helper.assertTrue(aborted.get() == 2 && next.transaction().phase() == Phase.SETTLED
                    && !AbilityTransactions.finish(changed) && !AbilityTransactions.finish(next), "Death did not clean up exactly once");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 0, "Death reset score");
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void logoutCleansOwnedExecutionsBeforeRemovingTheRatingEntry(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var phase = AbilityTransactions.commit(AbilityRequest.direct(player, Ability.PERFECT_PHASE, true));
            helper.assertTrue(phase != null, "Phase did not commit");
            var derived = AbilityTransactions.commit(AbilityRequest.derived(player, Ability.PHASE_JAB, phase, true));
            helper.assertTrue(derived != null, "Derived jab did not commit");
            var aborted = new AtomicInteger();
            AbilityTransactions.onAbort(phase, aborted::incrementAndGet);
            AbilityTransactions.onAbort(derived, aborted::incrementAndGet);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            helper.assertTrue(aborted.get() == 2 && phase.transaction().phase() == Phase.SETTLED
                    && !AbilityTransactions.finish(derived), "Logout retained owned executions or their callbacks");
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 0, "Detached rating entry");
        });
    }

    private static void withRankA(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        helper.runAfterDelay(11, () -> {
            ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 200, true);
            helper.runAfterDelay(11, () -> {
                try (fixture) {
                    helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.A, "Expected settled A rating");
                    StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Seed rating");
                    test.accept(fixture);
                    helper.succeed();
                }
            });
        });
    }
}
