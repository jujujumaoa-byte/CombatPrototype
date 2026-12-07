package dev.combatprototype.gametest;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class Ticket10PhaseGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "ticket_10_phase";

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 170)
    public static void perfectPhaseHasFourProtectedStartupTicksAndOneHundredTwentyPhaseTicks(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 2);
            var projectile = EntityType.ARROW.create(helper.getLevel());
            helper.assertTrue(projectile != null, "Could not create a test projectile");
            helper.assertTrue(use(player, 1, ParryInputPayload.PRESS), "Use press did not reach the parry manager");
            helper.assertTrue(EvasiveEffects.isPerfectPhased(player) && !EvasiveEffects.perfectPhaseReady(player)
                            && EvasiveEffects.snapshot(player) == null,
                    "Protected startup did not begin on receipt or exposed a derived slot immediately");
            helper.assertTrue(!player.hurt(player.damageSources().mobAttack(target), 5), "Startup allowed incoming damage");
            var startupImpact = new ProjectileImpactEvent(projectile, new EntityHitResult(player));
            EvasiveEffects.phaseImpact(startupImpact);
            helper.assertTrue(player.isPushable() && player.canBeHitByProjectile() && !startupImpact.isCanceled(),
                    "Startup removed entity or projectile collision");
            assertOrdinaryActionsBlocked(helper, player);
            StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Startup balance");

            helper.runAfterDelay(3, () -> helper.assertTrue(EvasiveEffects.isPerfectPhased(player)
                    && EvasiveEffects.snapshot(player) == null, "Fourth startup tick exposed a derived slot"));
            helper.runAfterDelay(4, () -> {
                var phase = EvasiveEffects.snapshot(player);
                helper.assertTrue(EvasiveEffects.perfectPhaseReady(player) && phase != null && phase.remainingTicks() == 120,
                        "Phase did not start at T4 for 120T");
                var execution = EvasiveEffects.phaseExecution(player, phase.source());
                helper.assertTrue(execution != null && execution.ability() == Ability.PERFECT_PHASE,
                        "Mature phase lacked its source generation");
                var phaseImpact = new ProjectileImpactEvent(projectile, new EntityHitResult(player));
                EvasiveEffects.phaseImpact(phaseImpact);
                helper.assertTrue(!player.isPushable() && !player.canBeHitByProjectile() && phaseImpact.isCanceled(),
                        "Phase did not bypass entity or projectile collision");
                assertOrdinaryActionsBlocked(helper, player);
            });
            helper.runAfterDelay(123, () -> {
                var phase = EvasiveEffects.snapshot(player);
                helper.assertTrue(phase != null && phase.remainingTicks() == 1
                        && !player.hurt(player.damageSources().mobAttack(target), 5), "Last phase tick lacked protection");
            });
            helper.runAfterDelay(124, () -> {
                helper.assertTrue(!EvasiveEffects.isPerfectPhased(player)
                        && EvasiveEffects.snapshot(player) == null, "Phase survived its T124 deadline");
                helper.assertTrue(!NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(player, InteractionHand.MAIN_HAND)).isCanceled(),
                        "Expired phase still blocked use");
            });
            helper.runAfterDelay(125, () -> {
                try (fixture) {
                    StageEightPunchGameTests.near(helper, ServerRating.score(player), 275, "Expiry fee");
                    helper.assertTrue(ParryManager.ordinaryBalance(player) == 0, "Perfect phase started an ordinary cooldown");
                    player.invulnerableTime = 0;
                    helper.assertTrue(player.hurt(player.damageSources().mobAttack(target), 5), "Expired phase still blocked damage");
                    helper.succeed();
                }
            });
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 45)
    public static void freshUseCancelsStartupAndSettlesOneFee(GameTestHelper helper) {
        withRankA(helper, fixture -> {
            try (fixture) {
                var player = fixture.player;
                helper.assertTrue(use(player, 1, ParryInputPayload.PRESS) && EvasiveEffects.isPerfectPhased(player), "Startup did not begin");
                helper.assertTrue(use(player, 1, ParryInputPayload.CANCEL) && EvasiveEffects.isPerfectPhased(player),
                        "Retracting the input canceled the committed phase");
                helper.assertTrue(!use(player, 1, ParryInputPayload.PRESS) && EvasiveEffects.isPerfectPhased(player),
                        "A duplicate use press canceled the phase");
                helper.assertTrue(use(player, 2, ParryInputPayload.PRESS) && !EvasiveEffects.isPerfectPhased(player),
                        "A fresh use press did not cancel startup");
                StageEightPunchGameTests.near(helper, ServerRating.score(player), 275, "Cancel fee");
                EvasiveEffects.cancel(player);
                ParryManager.cancel(player);
                StageEightPunchGameTests.near(helper, ServerRating.score(player), 275, "Repeated cleanup fee");
                helper.succeed();
            }
        });
    }

    private static boolean use(ServerPlayer player, long sequence, byte action) {
        var input = new ParryInputPayload(sequence, action, ParryManager.clock(player));
        if (!ServerInputArbiter.parry(player, input)) return false;
        ParryManager.handle(player, input);
        return true;
    }

    private static void assertOrdinaryActionsBlocked(GameTestHelper helper, ServerPlayer player) {
        helper.assertTrue(NeoForge.EVENT_BUS.post(new AttackEntityEvent(player, player)).isCanceled(),
                "Phase allowed a standard attack");
        helper.assertTrue(NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(player, InteractionHand.MAIN_HAND)).isCanceled(),
                "Phase allowed ordinary item use");
    }

    private static void withRankA(GameTestHelper helper, Consumer<StageEightPunchGameTests.Fixture> test) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        helper.runAfterDelay(11, () -> {
            ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 200, true);
            helper.runAfterDelay(11, () -> {
                helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.A, "Expected settled A rating");
                StageEightPunchGameTests.near(helper, ServerRating.score(player), 875, "Seed rating");
                test.accept(fixture);
            });
        });
    }

    private Ticket10PhaseGameTests() {}
}
