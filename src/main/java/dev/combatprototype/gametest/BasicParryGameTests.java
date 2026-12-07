package dev.combatprototype.gametest;

import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.AxeDefense;
import dev.combatprototype.defense.BasicParryResolvedEvent;
import dev.combatprototype.defense.CombatStatus;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.AxeDefenseInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.rating.RatingProgression;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.threat.ThreatEvent;
import dev.combatprototype.threat.ThreatEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;

@GameTestHolder("combatprototype_05")
public final class BasicParryGameTests {
    @GameTestGenerator
    public static List<TestFunction> ticket05() {
        return List.of(
                test("score_0_at_final_window_tick", helper -> scoreCase(helper, 0, 500, 5)),
                test("score_350_on_first_tick", helper -> scoreCase(helper, 350, 500, 0)),
                test("score_400_on_second_tick", helper -> scoreCase(helper, 400, 550, 1)),
                test("score_499_on_first_tick", helper -> scoreCase(helper, 499, 649, 0)),
                test("failure_and_invalid_contacts", BasicParryGameTests::failureAndInvalidContacts),
                test("ordinary_phase_expires_at_60", BasicParryGameTests::phaseExpiry),
                test("native_arrow_has_no_dodge_proof", BasicParryGameTests::arrowContact),
                test("rating_transition_keeps_open_window_and_balance", BasicParryGameTests::ratingTransition),
                test("phase_input_and_session_cleanup", BasicParryGameTests::activeCancel),
                test("red_eye_evidence_requires_exact_committed_contact", BasicParryGameTests::redEyeEvidence));
    }

    private static TestFunction test(String name, Consumer<GameTestHelper> action) {
        return new TestFunction("ticket_05", "basicparrygametests." + name, "combatprototype_05:stage_two_arena", 80, 0, true, action);
    }

    private static void scoreCase(GameTestHelper helper, int seed, int expected, int offset) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        var enemy = fixture.mob(0, 0, 1.5);
        Runnable start = () -> {
            StageEightPunchGameTests.near(helper, ServerRating.score(player), seed, "Seed rating");
            press(player, 1);
            Runnable impact = () -> {
                try (fixture) {
                    assertSuccess(helper, player, enemy, expected);
                    helper.succeed();
                }
            };
            if (offset == 0) impact.run();
            else helper.runAfterDelay(offset, impact);
        };
        if (seed == 0) start.run();
        else {
            ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
            if (seed == 499) helper.runAfterDelay(11, () -> {
                var commitment = ServerRating.tryCommit(player, PerfectCounterattack.nextActionId(),
                        RatingRank.Permission.ENHANCED_COUNTER, 1, true);
                helper.assertTrue(ServerRating.settle(player, commitment, RatingProgression.Settlement.CONSUMED), "Seed cost not settled");
                helper.runAfterDelay(11, start);
            });
            else {
                ServerRating.healthLost(player, player.damageSources().mobAttack(enemy), seed == 350 ? 31 : 16, 100);
                helper.runAfterDelay(11, start);
            }
        }
    }

    private static void failureAndInvalidContacts(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        var enemy = fixture.mob(0, 0, 1.5);
        var scoreboard = helper.getLevel().getScoreboard();
        var team = scoreboard.addPlayerTeam("ticket05_friendly");
        var friendly = fixture.mob(0, 0, -1.5);
        scoreboard.addPlayerToTeam(player.getScoreboardName(), team);
        scoreboard.addPlayerToTeam(friendly.getScoreboardName(), team);
        try {
            ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player), -1));
            press(player, 1);
            helper.assertTrue(!ParryManager.basicStartupProtects(player, player.damageSources().fall()), "Bad epoch or replay opened protection");
            press(player, 2);
            helper.assertTrue(!player.hurt(player.damageSources().fall(), 5), "Startup did not cover falling");
            helper.assertTrue(!player.hurt(player.damageSources().mobAttack(friendly), 5), "Startup did not cover allied damage");
            helper.assertTrue(!player.hurt(player.damageSources().playerAttack(player), 5), "Startup did not cover self damage");
            helper.assertTrue(!ParryManager.isOrdinaryPhased(player) && ServerRating.score(player) == 0, "Invalid hit awarded phase or rating");
        } finally {
            scoreboard.removePlayerTeam(team);
        }
        helper.runAfterDelay(1, () -> helper.assertTrue(!player.hurt(player.damageSources().onFire(), 5)
                && !ParryManager.isOrdinaryPhased(player), "Second startup tick failed or awarded ongoing fire damage"));
        helper.runAfterDelay(2, () -> helper.assertTrue(player.hurt(player.damageSources().fall(), 5), "Startup reached the exclusive end"));
        helper.runAfterDelay(6, () -> {
            player.invulnerableTime = 0;
            helper.assertTrue(player.hurt(player.damageSources().mobAttack(enemy), 6), "Expired window caught real melee");
            helper.assertTrue(ParryManager.ordinaryBalance(player) == 14 && ServerRating.score(player) == 0, "Failure cooldown did not start at press");
        });
        helper.runAfterDelay(19, () -> {
            press(player, 3);
            helper.assertTrue(ParryManager.ordinaryBalance(player) == 1 && !ParryManager.basicStartupProtects(player, player.damageSources().fall()),
                    "New press at T+19 bypassed cooldown");
        });
        helper.runAfterDelay(20, () -> {
            try (fixture) {
                ParryManager.handle(player, new ParryInputPayload(4, ParryInputPayload.COOLDOWN_PRESS, ParryManager.clock(player)));
                assertSuccess(helper, player, enemy, 500);
                helper.succeed();
            }
        });
    }

    private static void phaseExpiry(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        var enemy = fixture.mob(0, 0, 1.5);
        press(player, 1);
        assertSuccess(helper, player, enemy, 500);
        helper.runAfterDelay(59, () -> helper.assertTrue(ParryManager.isOrdinaryPhased(player)
                && !player.hurt(player.damageSources().mobAttack(enemy), 5), "Ordinary phase ended before its final tick"));
        helper.runAfterDelay(60, () -> {
            try (fixture) {
                helper.assertTrue(!ParryManager.isOrdinaryPhased(player) && ParryManager.ordinaryBalance(player) == 0, "Phase expired with recovery cooldown");
                helper.assertTrue(player.hurt(player.damageSources().mobAttack(enemy), 5), "Phase still protected at its exclusive end");
                helper.succeed();
            }
        });
    }

    private static void arrowContact(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var arrow = new Arrow(EntityType.ARROW, helper.getLevel());
        try {
            var player = fixture.player;
            helper.getLevel().addNewPlayer(player);
            var owner = fixture.mob(EntityType.SKELETON, -3, 0, 6);
            arrow.setOwner(owner);
            arrow.setNoGravity(true);
            arrow.setBaseDamage(2);
            arrow.setPos(player.position().add(0, 1, 5));
            arrow.setDeltaMovement(0, 0, -2);
            var evidence = new ArrayList<BasicParryResolvedEvent.Evidence>();
            Consumer<BasicParryResolvedEvent> listener = event -> { if (event.player() == player) evidence.add(event.evidence()); };
            press(player, 1);
            arrow.tick();
            helper.runAfterDelay(1, () -> {
                NeoForge.EVENT_BUS.addListener(listener);
                try (fixture) {
                    arrow.setDeltaMovement(0, 0, -5);
                    arrow.tick();
                    helper.assertTrue(evidence.size() == 1 && evidence.getFirst() instanceof BasicParryResolvedEvent.Hit hit
                            && hit.nativeThreat() != null && hit.directEntity().equals(arrow.getUUID()), "Native arrow did not produce exactly one keyed hit");
                    var ledger = ThreatEvents.ledger(player.server);
                    helper.assertTrue(ledger.previewBest(player.getUUID(), player.level().dimension(), ParryManager.clock(player)).isEmpty(),
                            "Basic parry produced 23a dodge proof");
                    StageEightPunchGameTests.near(helper, player.getHealth(), 100, "Arrow lost health through parry");
                    StageEightPunchGameTests.near(helper, ServerRating.score(player), 500, "Native arrow reward");
                    helper.succeed();
                } finally {
                    NeoForge.EVENT_BUS.unregister(listener);
                    arrow.discard();
                }
            });
        } catch (RuntimeException | Error failure) {
            fixture.close();
            arrow.discard();
            throw failure;
        }
    }

    private static void ratingTransition(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var player = fixture.player;
        var enemy = fixture.mob(0, 0, 1.5);
        ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
        ServerRating.healthLost(player, player.damageSources().mobAttack(enemy), 16, 100);
        helper.runAfterDelay(11, () -> {
            helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.C, "Expected settled C rank");
            ServerRating.basicParry(player, PerfectCounterattack.nextActionId());
            ServerRating.redeemDodge(player, PerfectCounterattack.nextActionId(), 100, false);
            helper.runAfterDelay(8, () -> {
                helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.C, "C settled before legal start");
                press(player, 1);
            });
            helper.runAfterDelay(11, () -> {
                try (fixture) {
                    helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.B, "Expected B before contact");
                    assertSuccess(helper, player, enemy, 700);
                    helper.succeed();
                }
            });
        });
    }

    private static void activeCancel(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 1.5);
            press(player, 1);
            assertSuccess(helper, player, enemy, 500);
            helper.assertTrue(NeoForge.EVENT_BUS.post(new AttackEntityEvent(player, enemy)).isCanceled(), "Phase allowed standard attack");
            helper.assertTrue(NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(player, InteractionHand.MAIN_HAND)).isCanceled(),
                    "Phase allowed ordinary item interaction");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            AxeDefense.handle(player, new AxeDefenseInputPayload(2, AxeDefenseInputPayload.PRESS));
            helper.assertTrue(!ParryManager.isOrdinaryPhased(player) && ParryManager.ordinaryBalance(player) == 0, "Axe-use cancel failed or charged cooldown");
            helper.assertTrue(!NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(player, InteractionHand.MAIN_HAND)).isCanceled(),
                    "Item restriction remained after cancel");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            var shieldPress = new ParryInputPayload(3, ParryInputPayload.PRESS, ParryManager.clock(player));
            boolean oldPriority = CombatConfig.SHIELD_PRIORITY.get();
            try {
                CombatConfig.SHIELD_PRIORITY.set(true);
                helper.assertTrue(!ServerInputArbiter.parry(player, shieldPress), "Ticket 01 shield priority was bypassed");
            } finally {
                CombatConfig.SHIELD_PRIORITY.set(oldPriority);
            }
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            press(player, 4);
            assertSuccess(helper, player, enemy, 650);
            press(player, 5);
            helper.assertTrue(!ParryManager.isOrdinaryPhased(player) && ParryManager.ordinaryBalance(player) == 0, "Right-click did not cancel at zero cost");
            press(player, 6);
            assertSuccess(helper, player, enemy, 650);
            ParryManager.cancel(player);
            helper.assertTrue(!ParryManager.isOrdinaryPhased(player) && !CombatStatus.blocksActions(player), "Session end left ordinary phase active");
            helper.succeed();
        }
    }

    private static void redEyeEvidence(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 1.5);
            var ledger = ThreatEvents.ledger(player.server);
            var confrontation = UUID.randomUUID();
            var evidence = new ArrayList<BasicParryResolvedEvent.Evidence>();
            Consumer<BasicParryResolvedEvent> listener = event -> { if (event.player() == player) evidence.add(event.evidence()); };
            NeoForge.EVENT_BUS.addListener(listener);
            try {
                press(player, 1);
                long now = ParryManager.clock(player);
                var source = new ThreatEvent.Source(BasicParryResolvedEvent.RED_EYE_ADAPTER, enemy.getUUID(), enemy.getUUID(), player.level().dimension());
                var key = ledger.candidate(source, player.getUUID(), now);
                helper.assertTrue(!ParryManager.interceptRedEyeControl(player, enemy, confrontation, key), "Uncommitted red-eye intent awarded proof");
                helper.assertTrue(ledger.commit(key, now, now, new ThreatEvent.Reach(player.getBoundingBox()), ThreatEvent.Relationship.HOSTILE),
                        "Could not set up committed control contact");
                helper.assertTrue(ParryManager.interceptRedEyeControl(player, enemy, confrontation, key), "Committed red-eye control was not defused");
                helper.assertTrue(evidence.equals(List.of(new BasicParryResolvedEvent.RedEyeControl(key, enemy.getUUID(), confrontation))),
                        "Incorrect binding evidence");
                press(player, 2);
                press(player, 3);
                helper.assertTrue(!ParryManager.interceptRedEyeControl(player, enemy, confrontation, key), "Same attack bound more than once");
            } finally {
                NeoForge.EVENT_BUS.unregister(listener);
            }
            helper.succeed();
        }
    }

    private static void assertSuccess(GameTestHelper helper, ServerPlayer player, LivingEntity enemy, int expected) {
        float health = player.getHealth();
        player.invulnerableTime = 0;
        helper.assertTrue(!player.hurt(player.damageSources().mobAttack(enemy), 5), "Real hostile contact did not parry");
        StageEightPunchGameTests.near(helper, player.getHealth(), health, "Blocked contact still changed health");
        StageEightPunchGameTests.near(helper, ServerRating.score(player), expected, "Basic parry score");
        helper.assertTrue(ParryManager.isOrdinaryPhased(player) && !CombatStatus.isPhased(player)
                && !ParryManager.derivedStarted(player, UUID.randomUUID()) && ParryManager.ordinaryBalance(player) == 0,
                "Basic success leaked legacy phase or added cooldown");
    }

    private static void press(ServerPlayer player, long token) {
        ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player)));
    }
}
