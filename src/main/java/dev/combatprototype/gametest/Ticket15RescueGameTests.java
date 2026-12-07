package dev.combatprototype.gametest;

import static dev.combatprototype.attack.ForcedHealthDamage.Reason.SUPER_BODYSLAM;
import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.after;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.succeed;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.attack.CombatDamageSources;
import dev.combatprototype.attack.CombatHitScope;
import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.playerrage.PlayerRage;
import dev.combatprototype.playerrage.PlayerRageLedger.AttackKind;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingUseTotemEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_15")
@PrefixGameTestTemplate(false)
public final class Ticket15RescueGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";
    private static final String BATCH = "ticket_15_rescue";

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void totemFirstCapsOrdinaryFullWithoutEmergency(GameTestHelper helper) {
        withPriority(helper, false, fixture -> {
            var enemy = fixture.mob(0, 0, 2);
            seed(fixture, fixture.player, enemy, 8);
            giveTotem(fixture.player);
            hurt(helper, fixture.player, fixture.player.damageSources().mobAttack(enemy), 100);
            near(helper, fixture.player.getHealth(), 1, "Vanilla totem restored health");
            helper.assertTrue(fixture.player.getOffhandItem().isEmpty(), "Default priority did not consume the totem");
            near(helper, PlayerRage.rage(fixture.player), 160, "Rescued ordinary damage rejects full rage");
            helper.assertTrue(PlayerRage.takeCandidate(fixture.player).isEmpty() && EmergencyHealth.cooldownReady(fixture.player),
                    "A successful totem granted or committed an emergency");
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void canceledTotemAllowsOneLethalEmergency(GameTestHelper helper) {
        withPriority(helper, false, fixture -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            seed(fixture, player, enemy, 8);
            giveTotem(player);
            var source = player.damageSources().mobAttack(enemy);
            int[] totemEvents = {0};
            int[] deathEvents = {0};
            Consumer<LivingUseTotemEvent> cancel = event -> {
                if (event.getEntity() == player) {
                    totemEvents[0]++;
                    event.setCanceled(true);
                }
            };
            Consumer<LivingDeathEvent> death = event -> {
                if (event.getEntity() == player && event.getSource() == source) deathEvents[0]++;
            };
            NeoForge.EVENT_BUS.addListener(cancel);
            NeoForge.EVENT_BUS.addListener(death);
            try {
                hurt(helper, player, source, 100);
                assertEmergency(helper, player);
                helper.assertTrue(totemEvents[0] == 1 && deathEvents[0] == 1, "Resolution repeated or skipped an external hook");
                helper.assertTrue(player.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "Canceled totem was consumed");
            } finally {
                NeoForge.EVENT_BUS.unregister(cancel);
                NeoForge.EVENT_BUS.unregister(death);
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void reversePriorityKeepsTotemOnCommittedEmergency(GameTestHelper helper) {
        withPriority(helper, true, fixture -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            seed(fixture, player, enemy, 8);
            giveTotem(player);
            int[] external = {0};
            Consumer<LivingUseTotemEvent> totem = event -> { if (event.getEntity() == player) external[0]++; };
            Consumer<LivingDeathEvent> death = event -> { if (event.getEntity() == player) external[0]++; };
            NeoForge.EVENT_BUS.addListener(totem);
            NeoForge.EVENT_BUS.addListener(death);
            try {
                hurt(helper, player, player.damageSources().mobAttack(enemy), 100);
                assertEmergency(helper, player);
                helper.assertTrue(external[0] == 0 && player.getOffhandItem().is(Items.TOTEM_OF_UNDYING),
                        "Committed reverse-priority rescue still ran external death protection");
            } finally {
                NeoForge.EVENT_BUS.unregister(totem);
                NeoForge.EVENT_BUS.unregister(death);
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void failedReverseProbeDoesNotChangeOrdinaryDamageOrRepetition(GameTestHelper helper) {
        withPriority(helper, true, fixture -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
            for (double expected : new double[]{110, 192.5}) {
                player.removeAllEffects();
                player.setAbsorptionAmount(0);
                player.setHealth(8);
                giveTotem(player);
                hurt(helper, player, player.damageSources().mobAttack(enemy), 100);
                near(helper, PlayerRage.rage(player), expected, "Failed preflight changed ordinary settlement");
                helper.assertTrue(player.getOffhandItem().isEmpty() && EmergencyHealth.cooldownReady(player),
                        "Failed preflight spent emergency or skipped fallback");
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void compatibleDeathProtectionUsesSampledLossAndSuppressesEmergency(GameTestHelper helper) {
        withPriority(helper, false, fixture -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            seed(fixture, player, enemy, 2);
            var source = player.damageSources().mobAttack(enemy);
            Consumer<LivingDeathEvent> restore = event -> {
                if (event.getEntity() == player && event.getSource() == source) {
                    player.setHealth(20);
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, restore);
            try {
                hurt(helper, player, source, 100);
                near(helper, player.getHealth(), 20, "Compatibility handler owns the rescue");
                near(helper, PlayerRage.rage(player), 158, "Ordinary multiplier uses the damage sample, not the recovery");
                helper.assertTrue(EmergencyHealth.cooldownReady(player), "Compatibility handler was followed by emergency");
            } finally {
                NeoForge.EVENT_BUS.unregister(restore);
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void postDamageRecoveryWithoutDeathUsesOrdinarySample(GameTestHelper helper) {
        withPriority(helper, false, fixture -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            seed(fixture, player, enemy, 2);
            var source = player.damageSources().mobAttack(enemy);
            Consumer<LivingDamageEvent.Post> restore = event -> {
                if (event.getEntity() == player && event.getSource() == source) player.setHealth(20);
            };
            NeoForge.EVENT_BUS.addListener(restore);
            try {
                hurt(helper, player, source, 100);
                near(helper, player.getHealth(), 20, "Post-damage recovery survived");
                near(helper, PlayerRage.rage(player), 158, "Post-damage recovery must settle the actual loss once");
                helper.assertTrue(EmergencyHealth.cooldownReady(player), "Post-damage recovery triggered emergency");
            } finally {
                NeoForge.EVENT_BUS.unregister(restore);
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void sameTickPendingNonlethalCanResolveAuthenticatedLethalHit(GameTestHelper helper) {
        withPriority(helper, false, fixture -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            nonlethalFrustrations(helper, player, enemy);
            near(helper, PlayerRage.rage(player), 200, "Nonlethal candidate did not cross on this tick");
            hurt(helper, player, player.damageSources().mobAttack(enemy), 100);
            assertEmergency(helper, player);
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_15_nonlethal", timeoutTicks = 205)
    public static void serverTickStartsNonlethalEmergencyAndCooldownOutlastsExpiry(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        after(helper, fixture, 1, () -> {
            var player = fixture.player;
            var enemy = fixture.mob(0, 0, 2);
            nonlethalFrustrations(helper, player, enemy);
            near(helper, PlayerRage.rage(player), 200, "The nonlethal crossing did not queue");
            helper.assertTrue(!TimeStopManager.hasEmergencySession(player) && EmergencyHealth.cooldownReady(player),
                    "The emergency started before the server tick could claim it");

            after(helper, fixture, 1, () -> {
                var stop = TimeStopManager.snapshot(player);
                helper.assertTrue(TimeStopManager.hasEmergencySession(player) && stop != null && stop.remainingTicks() == 179
                                && EntityFreezeManager.hasSource(enemy, stop.source()),
                        "The server tick did not start the full nonlethal emergency");
                helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.SSS,
                        "The emergency did not grant immediate SSS permissions");
                near(helper, ServerRating.score(player), 1500, "Immediate emergency score");
                near(helper, PlayerRage.rage(player), 0, "The automatic trigger did not spend rage");
                near(helper, EmergencyHealth.remainingCooldown(player), 5999, "Initial independent cooldown");
                near(helper, player.getHealth(), 2, "The nonlethal trigger changed HP");
                player.heal(4);
                near(helper, player.getHealth(), 6, "Nonlethal healing should apply immediately");

                int remaining = stop.remainingTicks();
                after(helper, fixture, remaining - 1, () -> {
                    var lastTick = TimeStopManager.snapshot(player);
                    helper.assertTrue(lastTick != null && lastTick.source().equals(stop.source()) && lastTick.remainingTicks() == 1,
                            "The emergency ended early or changed its freeze source");
                });
                after(helper, fixture, remaining + 1, () -> {
                    helper.assertTrue(!TimeStopManager.hasEmergencySession(player) && !TimeStopManager.hasOwnedSession(player)
                                    && !EntityFreezeManager.hasSource(enemy, stop.source()),
                            "The server failed to expire the emergency and release its freeze source");
                    helper.assertTrue(ServerRating.snapshot(player).effectiveRank() == RatingRank.NONE,
                            "Expiry did not immediately restore unrated permissions");
                    near(helper, ServerRating.score(player), 0, "Score after expiry");
                    near(helper, player.getHealth(), 6, "Expiry changed the already applied healing");
                    near(helper, EmergencyHealth.remainingCooldown(player), 5819, "Expiry changed the independent cooldown");
                });
                after(helper, fixture, remaining + 11, () -> {
                    int cooldown = EmergencyHealth.remainingCooldown(player);
                    nonlethalFrustrations(helper, player, enemy);
                    near(helper, player.getHealth(), 2, "The repeat damage did not reach low HP");
                    near(helper, PlayerRage.rage(player), 0, "Frustration during cooldown gained rage");
                    after(helper, fixture, 1, () -> {
                        helper.assertTrue(!TimeStopManager.hasEmergencySession(player) && !EmergencyHealth.cooldownReady(player),
                                "Frustration during cooldown reopened the emergency or cleared the cooldown");
                        near(helper, PlayerRage.rage(player), 0, "The next server tick credited cooldown frustration");
                        near(helper, EmergencyHealth.remainingCooldown(player), cooldown - 1, "Frustration changed the cooldown deadline");
                        succeed(helper, fixture);
                    });
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH)
    public static void excludedAndUncapturedDeathsCannotRescue(GameTestHelper helper) {
        withPriority(helper, true, fixture -> {
            var enemy = fixture.mob(0, 0, 2);
            var server = fixture.player.server;
            boolean pvp = server.isPvpAllowed();
            boolean ragePvp = CombatConfig.PLAYER_RAGE_PVP.get();
            server.setPvpAllowed(true);
            CombatConfig.PLAYER_RAGE_PVP.set(false);
            try {
                for (int path = 0; path < 5; path++) {
                    var player = StageFiveEvasionGameTests.player(helper);
                    player.setPos(fixture.at);
                    try {
                        seed(fixture, player, enemy, 8);
                        switch (path) {
                            case 0 -> hurt(helper, player, player.damageSources().generic(), 100);
                            case 1 -> hurt(helper, player, player.damageSources().source(DamageTypes.GENERIC_KILL, enemy), 100);
                            case 2 -> hurt(helper, player, player.damageSources().playerAttack(player), 100);
                            case 3 -> {
                                player.setHealth(0);
                                player.die(player.damageSources().mobAttack(enemy));
                            }
                            case 4 -> hurt(helper, player, player.damageSources().playerAttack(fixture.player), 100);
                            default -> throw new AssertionError(path);
                        }
                        near(helper, player.getHealth(), 0, "Excluded path crossed death protection: " + path);
                        helper.assertTrue(EmergencyHealth.cooldownReady(player), "Excluded path committed emergency: " + path);
                    } finally {
                        StageFiveEvasionGameTests.cleanup(player);
                    }
                }
            } finally {
                CombatConfig.PLAYER_RAGE_PVP.set(ragePvp);
                server.setPvpAllowed(pvp);
            }
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = BATCH, timeoutTicks = 65)
    public static void authorizedDirectComplementSharesNativeDamageCause(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        var attacker = fixture.player;
        ServerRating.basicParry(attacker, PerfectCounterattack.nextActionId());
        for (int tick = 11; tick <= 33; tick += 11) {
            helper.runAfterDelay(tick, () -> ServerRating.redeemDodge(attacker, PerfectCounterattack.nextActionId(), 200, true));
        }
        helper.runAfterDelay(44, () -> {
            try (fixture) {
                var victim = StageFiveEvasionGameTests.player(helper);
                var enemy = fixture.mob(0, 0, 4);
                victim.setPos(fixture.at.add(0, 0, 2));
                boolean pvp = attacker.server.isPvpAllowed();
                boolean ragePvp = CombatConfig.PLAYER_RAGE_PVP.get();
                boolean rageFirst = CombatConfig.EMERGENCY_RAGE_FIRST.get();
                attacker.server.setPvpAllowed(true);
                CombatConfig.PLAYER_RAGE_PVP.set(true);
                CombatConfig.EMERGENCY_RAGE_FIRST.set(false);
                try {
                    seed(fixture, victim, enemy, 8);
                    var execution = AbilityTransactions.commit(AbilityRequest.direct(attacker, Ability.BODYSLAM, true));
                    helper.assertTrue(execution != null, "Attacker could not commit the direct damage ability");
                    var source = CombatDamageSources.bodyslam(attacker);
                    try (var hit = CombatHitScope.open(victim, source, true)) {
                        var permit = ForcedHealthDamage.prepare(SUPER_BODYSLAM, execution, attacker, victim, source, hit);
                        helper.assertTrue(permit != null, "PvP direct permit was rejected");
                        victim.invulnerableTime = 0;
                        helper.assertTrue(hit.hurtSkill(victim, permit.limitNative(1)), "Native component was rejected");
                        near(helper, victim.getHealth(), 7, "Native component sampled actual HP loss");
                        near(helper, PlayerRage.rage(victim), 128, "Native component prematurely spent the compound cause");
                        helper.assertTrue(permit.finish(100) && !permit.finish(100), "Direct complement did not settle exactly once");
                        assertEmergency(helper, victim);
                    } finally {
                        AbilityTransactions.finish(execution);
                    }
                } finally {
                    CombatConfig.EMERGENCY_RAGE_FIRST.set(rageFirst);
                    CombatConfig.PLAYER_RAGE_PVP.set(ragePvp);
                    attacker.server.setPvpAllowed(pvp);
                    StageFiveEvasionGameTests.cleanup(victim);
                }
                helper.succeed();
            }
        });
    }

    private static void withPriority(GameTestHelper helper, boolean rageFirst, Consumer<StageEightPunchGameTests.Fixture> test) {
        boolean previous = CombatConfig.EMERGENCY_RAGE_FIRST.get();
        CombatConfig.EMERGENCY_RAGE_FIRST.set(rageFirst);
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            test.accept(fixture);
            helper.succeed();
        } finally {
            CombatConfig.EMERGENCY_RAGE_FIRST.set(previous);
        }
    }

    private static void seed(StageEightPunchGameTests.Fixture fixture, ServerPlayer player, Mob enemy, float health) {
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
        player.setHealth(20);
        hurt(fixture.h, player, player.damageSources().mobAttack(enemy), 18);
        miss(player, enemy);
        near(fixture.h, PlayerRage.rage(player), 128, "Lethal eligibility fixture");
        player.setHealth(health);
    }

    private static void nonlethalFrustrations(GameTestHelper helper, ServerPlayer player, Mob enemy) {
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
        for (int hit = 0; hit < 2; hit++) {
            player.setHealth(20);
            hurt(helper, player, player.damageSources().mobAttack(enemy), 18);
        }
        miss(player, enemy);
    }

    private static void miss(ServerPlayer player, Mob target) {
        PlayerRage.commit(player, AttackKind.ADVANCED, List.of(new CombatTargets.Target(target, target))).finish(true);
    }

    private static void hurt(GameTestHelper helper, ServerPlayer player, DamageSource source, float amount) {
        player.invulnerableTime = 0;
        helper.assertTrue(player.hurt(source, amount), "Fixture damage was rejected: " + source.getMsgId());
    }

    private static void giveTotem(ServerPlayer player) {
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
    }

    private static void assertEmergency(GameTestHelper helper, ServerPlayer player) {
        near(helper, player.getHealth(), 1, "Emergency restored and locked real HP");
        near(helper, PlayerRage.rage(player), 0, "Emergency spent rage");
        near(helper, ServerRating.score(player), 1500, "Emergency granted immediate temporary SSS");
        helper.assertTrue(player.isAlive() && !EmergencyHealth.cooldownReady(player), "Emergency or independent cooldown failed to commit");
    }

    private Ticket15RescueGameTests() {}
}
