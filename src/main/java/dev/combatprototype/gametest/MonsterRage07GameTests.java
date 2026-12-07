package dev.combatprototype.gametest;

import dev.combatprototype.attack.AttackWindup;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.OrdinaryDamage;
import dev.combatprototype.attack.OrdinaryMelee;
import dev.combatprototype.attack.PunchPrototype;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.rage.MonsterRage;
import dev.combatprototype.state.ChargeKind;
import dev.combatprototype.threat.VanillaMeleeThreats;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("combatprototype_23a")
@PrefixGameTestTemplate(false)
public final class MonsterRage07GameTests {
    private static final String ARENA = "stage_two_arena";
    private static final String BATCH = "ticket_07";

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 35)
    public static void physicalFistAndBothSwordTapEntriesShareRage(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        guard(fixture, () -> {
            var target = anchoredZombie(fixture);
            helper.assertTrue(AttackWindup.prototype(fixture.player, 1, target.getId(), ChargeKind.PUNCH, 0,
                    null, null, false), "Neutral fist did not start");
            helper.runAfterDelay(10, () -> guard(fixture, () -> {
                helper.assertTrue(target.getHealth() < 100, "Neutral prototype fist did not land");
                rage(helper, target, 20);
                fixture.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                ready(fixture);
                helper.assertTrue(AttackWindup.prototype(fixture.player, 2, target.getId(), ChargeKind.SWORD, 0,
                        null, null, false), "Sword-compat windup did not start");
                helper.runAfterDelay(13, () -> {
                    try (fixture) {
                        rage(helper, target, 40);
                        ready(fixture);
                        hit(fixture, target);
                        rage(helper, target, 64);
                        helper.assertTrue(StunManager.remainingTicks(target) == 3,
                                "Sword tap did not use its 4T baseline scaled from the post-credit ratio");
                        helper.succeed();
                    }
                });
            }));
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 25)
    public static void partialSwordSweepContinuesTapStreakAndUsesOrdinaryStagger(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        guard(fixture, () -> {
            var target = anchoredZombie(fixture);
            fixture.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            ready(fixture);
            hit(fixture, target);
            rage(helper, target, 20);
            target.invulnerableTime = 0;
            float before = target.getHealth();
            var release = new ChargedAttackReleasedEvent(fixture.player, ChargeKind.SWORD,
                    ChargeManager.threshold(ChargeKind.SWORD) - 1, 2);
            helper.assertTrue(AttackWindup.prototype(fixture.player, 2, target.getId(), ChargeKind.SWORD, 0,
                    null, release, false), "Partial sword windup did not start");
            helper.runAfterDelay(7, () -> guard(fixture, () -> {
                helper.assertTrue(target.getHealth() < before, "Partial sword sweep did not land");
                rage(helper, target, 44);
                helper.assertTrue(StunManager.hasControlLease(target) && StunManager.remainingTicks(target) <= 3,
                        "Partial sweep did not use the tap's 4T baseline scaled at 44 rage");
                helper.runAfterDelay(3, () -> {
                    try (fixture) {
                        rage(helper, target, 44);
                        helper.assertTrue(!StunManager.isStunned(target), "Ordinary sweep hold outlasted the scaled duration");
                        helper.succeed();
                    }
                });
            }));
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 12)
    public static void rejectedPartialAndFullSwordDoNotAddOrdinaryPressure(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var target = anchoredZombie(fixture);
            fixture.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            helper.assertTrue(target.hurt(target.damageSources().generic(), 80), "Native cooldown fixture did not take damage");
            target.setHealth(100);
            int full = ChargeManager.threshold(ChargeKind.SWORD);
            NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(fixture.player, ChargeKind.SWORD, full - 1, 1));
            helper.assertTrue(target.getHealth() == 100 && target.isAlive(), "Partial sword bypassed native cooldown");
            rage(helper, target, 0);
            helper.assertTrue(!StunManager.isStunned(target), "Rejected partial sword applied an ordinary hold");

            target.discard();
            SwordSlashHandler.cancel(fixture.player);
            SlashCooldown.reset(fixture.player);
            var fullTarget = anchoredZombie(fixture);
            NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(fixture.player, ChargeKind.SWORD, full, 2));
            helper.assertTrue(fullTarget.getHealth() < 100 && fullTarget.isAlive(), "Full sword did not land");
            rage(helper, fullTarget, 0);
            helper.assertTrue(!StunManager.hasControlLease(fullTarget)
                    && StunManager.remainingTicks(fullTarget) == CombatConfig.SLASH_STUN_TICKS.get(),
                    "Full sword lost its separate special stun");
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 35)
    public static void partialAndFullPhysicalChargeShareRepeatWithoutFullOrdinaryHold(GameTestHelper helper) {
        var fixture = new StageEightPunchGameTests.Fixture(helper);
        guard(fixture, () -> {
            var target = anchoredZombie(fixture);
            var partial = PunchPrototype.charge(30);
            helper.assertTrue(AttackWindup.prototype(fixture.player, 1, target.getId(), ChargeKind.PUNCH, 0,
                    partial, null, false), "Partial charge did not start");
            helper.runAfterDelay(15, () -> guard(fixture, () -> {
                rage(helper, target, partial.rage());
                ready(fixture);
                float beforeFull = target.getHealth();
                var full = PunchPrototype.charge(PunchPrototype.FULL_TICKS);
                helper.assertTrue(AttackWindup.prototype(fixture.player, 2, target.getId(), ChargeKind.PUNCH, 0,
                        full, null, false), "Full charge did not start");
                helper.runAfterDelay(5, () -> {
                    try (fixture) {
                        helper.assertTrue(target.getHealth() < beforeFull, "Full charge did not land");
                        rage(helper, target, partial.rage() + 45 * 1.2);
                        helper.assertTrue(!StunManager.hasControlLease(target), "Full charge acquired an ordinary hold");
                        helper.succeed();
                    }
                });
            }));
        });
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 12)
    public static void rejectedAndEnvironmentalDamageAndNativeBossDoNotGainRage(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var target = anchoredZombie(fixture);
            target.setInvulnerable(true);
            helper.assertTrue(!swing(fixture, target).effective(), "Invulnerable native hit produced effective evidence");
            rage(helper, target, 0);
            helper.assertTrue(!StunManager.hasControlLease(target), "Rejected hit acquired a hold");
            target.setInvulnerable(false);
            helper.assertTrue(target.hurt(target.damageSources().generic(), 4), "Environmental damage was not effective");
            rage(helper, target, 0);
            helper.assertTrue(!StunManager.hasControlLease(target), "Environmental damage acquired a hold");
            target.discard();

            var boss = fixture.mob(EntityType.WITHER, 0, 0, 1.5);
            helper.assertTrue(boss.getType().is(Tags.EntityTypes.BOSSES), "Wither did not have the Boss tag");
            fixture.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            ready(fixture);
            hit(fixture, boss);
            helper.assertTrue(MonsterRage.snapshot(boss) == null && !StunManager.isStunned(boss),
                    "Ordinary sword overrode the Boss's native control boundary");
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 12)
    public static void timeStopOwnerAndCachedSwingDoNotCreditButFrozenVictimCan(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var target = anchoredZombie(fixture);
            var freeze = UUID.randomUUID();
            helper.assertTrue(EntityFreezeManager.addSource(target, freeze), "Could not freeze the target fixture");
            try {
                var stop = TimeStopManager.start(fixture.player);
                helper.assertTrue(stop != null && TimeStopManager.hasOwnedSession(fixture.player), "Time stop did not start");
                try {
                    hit(fixture, target);
                    rage(helper, target, 0);
                } finally {
                    stop.stop();
                }
                ready(fixture);
                float beforeCached = target.getHealth();
                AttackWindup.executeOrdinary(fixture.player, target.getId());
                helper.assertTrue(target.getHealth() < beforeCached, "Cached route did not deal native damage");
                rage(helper, target, 0);
                helper.assertTrue(!StunManager.hasControlLease(target), "Advanced/cached swing acquired an ordinary hold");
                ready(fixture);
                helper.assertTrue(EntityFreezeManager.isFrozen(target), "Target was no longer frozen");
                hit(fixture, target);
                rage(helper, target, 20);
                helper.assertTrue(StunManager.remainingTicks(target) == 4, "Native fallback fist did not use neutral stagger");
            } finally {
                EntityFreezeManager.removeSource(target, freeze);
            }
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 12)
    public static void golemWindupResistsLightFistButIdleHeavyTakesScaledStagger(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var golem = (IronGolem) fixture.mob(EntityType.IRON_GOLEM, 0, 0, 1.5);
            golem.setNoAi(false);
            golem.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            golem.setTarget(fixture.player);
            var goal = new MeleeAttackGoal(golem, 1, true);
            helper.assertTrue(VanillaMeleeThreats.startWindup(goal, golem, fixture.player), "Native golem windup did not start");
            try {
                hit(fixture, golem);
                helper.assertTrue(VanillaMeleeThreats.holdingPosition(goal, golem) && golem.getAttackAnimationTick() > 0
                        && !StunManager.isStunned(golem), "Light fist interrupted a committed native golem attack");
            } finally {
                VanillaMeleeThreats.stopGoal(goal, golem);
            }
            golem.discard();
            var idle = fixture.mob(EntityType.IRON_GOLEM, 0, 0, 1.5);
            ready(fixture);
            hit(fixture, idle);
            rage(helper, idle, 20);
            helper.assertTrue(StunManager.remainingTicks(idle) == 2, "Idle heavy golem did not take the rounded 0.6x hold");
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 12)
    public static void legacyFullChargeCreditsOnceWithoutAnOrdinaryHold(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var target = anchoredZombie(fixture);
            int full = ChargeManager.threshold(ChargeKind.PUNCH);
            NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(fixture.player, ChargeKind.PUNCH, full, 1, false));
            helper.assertTrue(target.getHealth() < 100, "Server-confirmed legacy full charge did not land");
            rage(helper, target, 45);
            helper.assertTrue(!StunManager.hasControlLease(target), "Legacy full charge acquired an ordinary hold");
            helper.succeed();
        }
    }

    @GameTest(template = ARENA, batch = BATCH, timeoutTicks = 12)
    public static void twoAttackersShareTheBalanceAndWarningClearsOnlyOrdinaryHold(GameTestHelper helper) {
        try (var fixture = new StageEightPunchGameTests.Fixture(helper)) {
            var target = anchoredZombie(fixture);
            var second = StageFiveEvasionGameTests.player(helper);
            try {
                second.moveTo(fixture.at.x, fixture.at.y, fixture.at.z, 0, 0);
                second.setOnGround(true);
                hit(fixture, target);
                float beforeSecond = target.getHealth();
                OrdinaryMelee.resolve(second);
                helper.assertTrue(target.getHealth() < beforeSecond, "Second attacker's native punch did not land");
                rage(helper, target, 40);
                helper.assertTrue(MonsterRage.snapshot(target).repeatingPlayers() == 2,
                        "The rage core did not retain separate repeat histories");
                helper.assertTrue(StunManager.remainingTicks(target) == 4, "Expected the ordinary hold before warning");
                try (var other = StunManager.holdFor(target, 2)) {
                    helper.assertTrue(MonsterRage.setPressureGate(target, MonsterRage.PressureGate.WARNING_LOCK),
                            "Could not close the ordinary pressure gate");
                    helper.assertTrue(other != null && other.remainingTicks() == 2 && StunManager.remainingTicks(target) == 2,
                            "Warning did not clear only the ordinary lease");
                }
                helper.assertTrue(!StunManager.isStunned(target), "An ordinary hold survived the warning lock");
                helper.succeed();
            } finally {
                StageFiveEvasionGameTests.cleanup(second);
            }
        }
    }

    private static LivingEntity anchoredZombie(StageEightPunchGameTests.Fixture fixture) {
        var target = fixture.mob(0, 0, 1.5);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        return target;
    }

    private static void ready(StageEightPunchGameTests.Fixture fixture) {
        for (int tick = 0; tick < 25; tick++) fixture.player.doTick();
        fixture.player.setPos(fixture.at);
        fixture.player.setDeltaMovement(Vec3.ZERO);
        fixture.player.setOnGround(true);
        fixture.player.fallDistance = 0;
    }

    private static OrdinaryDamage.Receipt swing(StageEightPunchGameTests.Fixture fixture, LivingEntity target) {
        var receipts = new ArrayList<OrdinaryDamage.Receipt>();
        fixture.h.assertTrue(OrdinaryMelee.resolve(fixture.player, receipts::add) == OrdinaryMelee.Contact.CONTACT,
                "Native ordinary swing found no contact");
        fixture.h.assertTrue(receipts.size() == 1 && receipts.getFirst().coreId().equals(target.getUUID()),
                "Native swing did not settle exactly one receipt for the target");
        return receipts.getFirst();
    }

    private static void hit(StageEightPunchGameTests.Fixture fixture, LivingEntity target) {
        fixture.h.assertTrue(swing(fixture, target).effective(), "Native ordinary hit was not effective");
    }

    private static void rage(GameTestHelper helper, LivingEntity target, double expected) {
        var snapshot = MonsterRage.snapshot(target);
        helper.assertTrue(snapshot != null, "Expected an eligible rage target: " + target.getType());
        StageEightPunchGameTests.near(helper, snapshot.rage(), expected, "Monster rage");
    }

    private static void guard(StageEightPunchGameTests.Fixture fixture, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException | Error failure) {
            fixture.close();
            throw failure;
        }
    }
}
