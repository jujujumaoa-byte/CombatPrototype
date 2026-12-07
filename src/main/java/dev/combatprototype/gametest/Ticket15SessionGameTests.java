package dev.combatprototype.gametest;

import dev.combatprototype.ability.Ability;
import dev.combatprototype.ability.AbilityRequest;
import dev.combatprototype.ability.AbilityTransaction;
import dev.combatprototype.ability.AbilityTransactions;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.DefenseProtection;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.PerfectCounterattack;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.dimensioncut.DimensionCutManager;
import dev.combatprototype.input.ServerInputArbiter;
import dev.combatprototype.network.ParryInputPayload;
import dev.combatprototype.playerrage.EmergencyHealth;
import dev.combatprototype.rating.RatingRank;
import dev.combatprototype.rating.ServerRating;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.combatprototype.gametest.StageEightPunchGameTests.near;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.after;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.succeed;
import static dev.combatprototype.gametest.Ticket11TimeStopGameTests.withS;
import static dev.combatprototype.gametest.Ticket12UltimateInputGameTests.edge;
import static dev.combatprototype.network.DerivedSkillInputPayload.COMPLETE;
import static dev.combatprototype.network.DerivedSkillInputPayload.PRESS;
import static dev.combatprototype.network.DerivedSkillInputPayload.RELEASE;
import static dev.combatprototype.network.DerivedSkillInputPayload.ULTIMATE_SNEAK;

@GameTestHolder("combatprototype_15")
@PrefixGameTestTemplate(false)
public final class Ticket15SessionGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String TEMPLATE_NAMESPACE = "combatprototype_23a";

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_15_handoff", timeoutTicks = 240)
    public static void lethalHandoffReplacesTheOldSourceAndRequiresNewCancelPress(GameTestHelper helper) {
        withS(helper, fixture -> {
            var player = fixture.player;
            var target = fixture.mob(0, 0, 3);
            press(helper, player, 1);
            var previous = TimeStopManager.snapshot(player);
            helper.assertTrue(previous != null && EntityFreezeManager.hasSource(target, previous.source()), "Missing old stop");
            var oldExecution = TimeStopManager.execution(player, previous.source());
            int handoffDelay = previous.remainingTicks() - 20;
            helper.assertTrue(handoffDelay > 0, "Old stop duration must exceed 20 ticks for the handoff fixture");
            after(helper, fixture, handoffDelay, () -> {
                var aboutToExpire = TimeStopManager.snapshot(player);
                helper.assertTrue(aboutToExpire != null && aboutToExpire.source().equals(previous.source())
                                && Math.abs(aboutToExpire.remainingTicks() - 20) <= 1,
                        "Expected the old source to have about one second left");
                player.setHealth(0);
                long generation = PerfectCounterattack.nextActionId();
                helper.assertTrue(TimeStopManager.startEmergency(player, generation, true), "Verified pre-death zero HP did not commit");
                var stop = TimeStopManager.snapshot(player);
                helper.assertTrue(stop != null && !stop.source().equals(previous.source()) && stop.remainingTicks() == 180
                                && !EntityFreezeManager.hasSource(target, previous.source()) && EntityFreezeManager.hasSource(target, stop.source()),
                        "Handoff did not replace world ownership for a full 180 ticks");
                helper.assertTrue(oldExecution.transaction().phase() == AbilityTransaction.Phase.SETTLED
                        && !AbilityTransactions.finish(oldExecution), "Old transaction retained a settlement callback");
                near(helper, player.getHealth(), 1, "Rescued HP");
                near(helper, ServerRating.score(player), 1500, "Immediate emergency score");
                helper.assertTrue(ServerRating.snapshot(player).sssDeadline() < 0 && ServerRating.snapshot(player).emergencyGeneration() == generation,
                        "Ordinary SSS timer or wrong generation");
                assertProtection(helper, player, true);
                player.heal(4);
                near(helper, player.getHealth(), 1, "Pending treatment changed locked health");
                TimeStopManager.effectiveAttack(player, target);
                press(helper, player, 2);
                after(helper, fixture, 11, () -> {
                    var remaining = TimeStopManager.snapshot(player);
                    helper.assertTrue(remaining != null && remaining.remainingTicks() >= 168, "A normal hit or startup press shortened the stop");
                    var replay = new ParryInputPayload(2, ParryInputPayload.PRESS, ParryManager.clock(player));
                    helper.assertTrue(!ServerInputArbiter.parry(player, replay), "Old cancel token replay was accepted");
                    press(helper, player, 3);
                    helper.assertTrue(TimeStopManager.snapshot(player) == null && !TimeStopManager.hasEmergencySession(player)
                            && !EntityFreezeManager.hasSource(target, stop.source()), "Fresh safe cancel did not release the session");
                    near(helper, player.getHealth(), 5, "Treatment not settled exactly once");
                    assertZero(helper, player);
                    assertProtection(helper, player, true);
                    after(helper, fixture, 11, () -> {
                        assertProtection(helper, player, false);
                        near(helper, player.getHealth(), 5, "Treatment replayed");
                        int cooldown = EmergencyHealth.remainingCooldown(player);
                        helper.assertTrue(cooldown > 0 && !TimeStopManager.startEmergency(player, PerfectCounterattack.nextActionId(), false)
                                        && !TimeStopManager.hasEmergencySession(player) && EmergencyHealth.remainingCooldown(player) == cooldown,
                                "A distinct generation reopened emergency or changed the independent cooldown");
                        succeed(helper, fixture);
                    });
                });
            });
        });
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_15_cleanup")
    public static void emergencyCleanupRespectsAllowlistAndOptOuts(GameTestHelper helper) {
        var previousEffects = CombatConfig.EMERGENCY_CLEAR_DEBUFFS.get();
        boolean previousFire = CombatConfig.EMERGENCY_CLEAR_FIRE.get();
        var defaults = CombatConfig.EMERGENCY_CLEAR_DEBUFFS.getDefault();
        var ordinary = List.of(MobEffects.MOVEMENT_SLOWDOWN, MobEffects.BLINDNESS, MobEffects.WEAKNESS);
        try {
            for (boolean lethal : new boolean[] {true, false}) {
                CombatConfig.EMERGENCY_CLEAR_DEBUFFS.set(lethal ? defaults
                        : defaults.stream().filter(id -> !id.equals("minecraft:poison")).toList());
                CombatConfig.EMERGENCY_CLEAR_FIRE.set(lethal);
                try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
                    var player = fixture.player;
                    for (var effect : ordinary) player.addEffect(new MobEffectInstance(effect, 100));
                    for (var effect : List.of(MobEffects.POISON, MobEffects.WITHER, MobEffects.REGENERATION, MobEffects.DARKNESS)) {
                        player.addEffect(new MobEffectInstance(effect, 100));
                    }
                    player.setRemainingFireTicks(100);
                    player.setHealth(lethal ? 0 : 6);
                    long generation = PerfectCounterattack.nextActionId();
                    Consumer<MobEffectEvent.Remove> protectWither = event -> {
                        if (event.getEntity() != player || !event.getEffect().equals(MobEffects.WITHER)) return;
                        helper.assertTrue(TimeStopManager.hasEmergencySession(player) && !EmergencyHealth.cooldownReady(player),
                                "Effect removal ran before emergency committed");
                        near(helper, player.getHealth(), lethal ? 1 : 6, "HP during effect removal");
                        if (!lethal) event.setCanceled(true);
                    };
                    NeoForge.EVENT_BUS.addListener(protectWither);
                    try {
                        helper.assertTrue(TimeStopManager.startEmergency(player, generation, lethal), "Emergency did not commit");
                        for (var effect : ordinary) {
                            helper.assertTrue(!player.hasEffect(effect), "Ordinary debuff survived: " + effect.getRegisteredName());
                        }
                        helper.assertTrue(player.hasEffect(MobEffects.POISON) == !lethal && player.isOnFire() == !lethal,
                                "Poison or fire did not follow the server setting");
                        helper.assertTrue(player.hasEffect(MobEffects.WITHER) == !lethal, "Native removal veto was ignored");
                        helper.assertTrue(player.hasEffect(MobEffects.REGENERATION) && player.hasEffect(MobEffects.DARKNESS),
                                "Cleanup removed regeneration or special control");
                    } finally {
                        NeoForge.EVENT_BUS.unregister(protectWither);
                    }
                }
            }
        } finally {
            CombatConfig.EMERGENCY_CLEAR_DEBUFFS.set(previousEffects);
            CombatConfig.EMERGENCY_CLEAR_FIRE.set(previousFire);
        }
        helper.succeed();
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_15_dimension_treatment")
    public static void dimensionRemovalSettlesTreatmentWithoutEndingProtection(GameTestHelper helper) {
        var level = helper.getLevel();
        for (var reason : List.of(RemovalReason.CHANGED_DIMENSION, RemovalReason.DISCARDED)) {
            try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
                var player = fixture.player;
                level.addNewPlayer(player);
                var target = fixture.mob(0, 0, 3);
                player.setHealth(0);
                helper.assertTrue(TimeStopManager.startEmergency(player, PerfectCounterattack.nextActionId(), true),
                        "Emergency did not commit");
                var stop = TimeStopManager.snapshot(player);
                helper.assertTrue(stop != null && EntityFreezeManager.hasSource(target, stop.source()), "Missing emergency freeze");
                player.heal(5);
                near(helper, player.getHealth(), 1, "Treatment escaped the live lock");
                int cooldown = EmergencyHealth.remainingCooldown(player);

                level.removePlayerImmediately(player, reason);
                helper.assertTrue(player.getRemovalReason() == reason && !player.isAlive(), "Expected real removal for " + reason);
                helper.assertTrue(!TimeStopManager.hasEmergencySession(player) && !EntityFreezeManager.hasSource(target, stop.source()),
                        "Tracking removal retained the emergency session or its freeze");
                helper.assertTrue(cooldown > 0 && EmergencyHealth.remainingCooldown(player) == cooldown,
                        "Tracking removal changed the independent cooldown");
                boolean transferring = reason == RemovalReason.CHANGED_DIMENSION;
                near(helper, player.getHealth(), transferring ? 6 : 1, "Treatment result during " + reason);
                if (transferring) {
                    player.revive();
                    helper.assertTrue(player.isAlive(), "Player did not survive the transfer removal");
                    assertZero(helper, player);
                    assertProtection(helper, player, false);
                    player.heal(2);
                    near(helper, player.getHealth(), 8, "Transfer left the health lock active");
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = ARENA, templateNamespace = TEMPLATE_NAMESPACE, batch = "ticket_15_detached", timeoutTicks = 185)
    public static void detachedUltimateKeepsTheExactEmergencyUntilFinalDamage(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        after(helper, fixture, 1, () -> {
            var player = fixture.player;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var target = fixture.mob(0, 0, 3);
            player.setHealth(0);
            long generation = PerfectCounterattack.nextActionId();
            helper.assertTrue(TimeStopManager.startEmergency(player, generation, true), "Emergency activation failed");
            var stop = TimeStopManager.snapshot(player);
            var primary = TimeStopManager.execution(player, stop.source());
            helper.assertTrue(AbilityTransactions.commit(AbilityRequest.derived(player, Ability.DIMENSION_CUT, primary, false)) == null,
                    "An unavailable ultimate took the slot");
            long pressed = System.nanoTime();
            edge(player, 1, ULTIMATE_SNEAK, PRESS, pressed);
            after(helper, fixture, 5, () -> {
                edge(player, 1, ULTIMATE_SNEAK, COMPLETE, pressed + 250_000_000L);
                edge(player, 1, ULTIMATE_SNEAK, RELEASE, pressed + 250_000_001L);
                var cut = DimensionCutManager.snapshot(player);
                helper.assertTrue(cut != null && primary.transaction().derived() != null
                        && primary.transaction().derived().ability() == Ability.DIMENSION_CUT, "Real ultimate did not own the emergency slot");
                helper.assertTrue(AbilityTransactions.commit(AbilityRequest.derived(player, Ability.LARGE_SWORD_DANCE, primary, true)) == null,
                        "A second high-tier ability claimed the same source");
                var destination = stop.center().add(stop.radius() + 2, 0, 0);
                EntityFreezeManager.withMovementAllowed(player, () -> player.setPos(destination));
                TimeStopManager.observe(player);
                helper.assertTrue(TimeStopManager.snapshot(player) == null && !EntityFreezeManager.hasSource(target, stop.source())
                        && primary.transaction().phase() == AbilityTransaction.Phase.WAITING_FOR_DERIVED,
                        "Range exit retained world freeze or dropped the committed ultimate");
                helper.assertTrue(ServerRating.snapshot(player).emergencyGeneration() == generation, "Range exit prematurely cleared the overlay");
                assertProtection(helper, player, true);
                player.heal(8);
                near(helper, player.getHealth(), 1, "Detached performance unlocked health");
                near(helper, UltimateCooldown.remainingShared(player), 0, "Range exit started the cooldown early");
                int length = (int) (cut.performanceEnds() - cut.performanceStarted());
                after(helper, fixture, length + 1, () -> {
                    helper.assertTrue(target.getHealth() < 100 && !DimensionCutManager.isActorActive(player), "Detached cut did not resolve real damage");
                    helper.assertTrue(UltimateCooldown.remainingShared(player) > 0 && !EmergencyHealth.cooldownReady(player),
                            "Ultimates or rescue did not retain their separate cooldowns");
                    near(helper, player.getHealth(), 9, "Finalized detached treatment");
                    assertZero(helper, player);
                    assertProtection(helper, player, true);
                    succeed(helper, fixture);
                });
            });
        });
    }

    private static void press(GameTestHelper helper, ServerPlayer player, long token) {
        var input = new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player));
        helper.assertTrue(ServerInputArbiter.parry(player, input), "Fresh parry press rejected by arbiter");
        ParryManager.handle(player, input);
    }

    private static void assertZero(GameTestHelper helper, ServerPlayer player) {
        var rating = ServerRating.snapshot(player);
        helper.assertTrue(rating.effectiveRank() == RatingRank.NONE && rating.emergencyGeneration() == 0,
                "Finalization did not immediately restore unrated permission");
        near(helper, ServerRating.score(player), 0, "Finalized rating");
    }

    private static void assertProtection(GameTestHelper helper, ServerPlayer player, boolean expected) {
        helper.assertTrue(DefenseProtection.immuneTo(player, player.damageSources().magic()) == expected,
                "Wrong emergency damage protection state");
        helper.assertTrue(!DefenseProtection.immuneTo(player, player.damageSources().genericKill()), "Emergency blocked an admin kill");
    }

    private Ticket15SessionGameTests() {}
}
