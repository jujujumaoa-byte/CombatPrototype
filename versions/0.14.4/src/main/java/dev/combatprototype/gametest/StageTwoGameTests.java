package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.attack.PunchHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.state.ChargeKind;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual collision/AI tests. No test writes horizontalCollision or forges a collision callback. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageTwoGameTests {
    private static final String ARENA = "stage_two_arena";

    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                helper.getLevel().setBlockAndUpdate(helper.absolutePos(new BlockPos(x, 0, z)), Blocks.GRASS_BLOCK.defaultBlockState());
            }
        }
    }

    private static void wall(GameTestHelper helper, int z) {
        for (int x = 6; x <= 10; x++) {
            for (int y = 1; y <= 5; y++) {
                helper.getLevel().setBlockAndUpdate(helper.absolutePos(new BlockPos(x, y, z)), Blocks.STONE.defaultBlockState());
            }
        }
    }

    private static ServerPlayer player(GameTestHelper helper, double z) {
        ServerPlayer player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "PunchTest"));
        Vec3 at = helper.absoluteVec(new Vec3(8.5, 1, z));
        player.moveTo(at.x, at.y, at.z, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        return player;
    }

    private static Zombie target(GameTestHelper helper, double x, double y, double z) {
        Zombie target = new Zombie(EntityType.ZOMBIE, helper.getLevel());
        target.setNoAi(true); // Synchronous damage/collision fixtures; physics tests below use ticking AI.
        prepare(target);
        Vec3 at = helper.absoluteVec(new Vec3(x, y, z));
        target.moveTo(at.x, at.y, at.z, 0, 0);
        target.setOnGround(y == 1);
        helper.getLevel().addFreshEntity(target);
        return target;
    }

    private static void prepare(Zombie target) {
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
        target.getAttribute(Attributes.ARMOR).setBaseValue(0);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
        target.setHealth(40);
        target.setPersistenceRequired();
        target.setDeltaMovement(Vec3.ZERO);
    }

    private static void cleanup(ServerPlayer player, LivingEntity... targets) {
        if (player != null) {
            ChargeManager.cancel(player);
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
        }
        for (LivingEntity target : targets) {
            StunManager.cancel(target);
            KnockbackWallCollision.clear(target);
            target.discard();
        }
    }

    private static void near(GameTestHelper helper, double actual, double expected, String context) {
        helper.assertTrue(Math.abs(actual - expected) < 0.00001, context + ": " + actual + " != " + expected);
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void chargedPunchDealsTenAndLaunchesWithoutImmediateStun(GameTestHelper helper) {
        floor(helper);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 4.5);
        try {
            float before = target.getHealth();
            NeoForge.EVENT_BUS.post(new ChargedAttackReleasedEvent(player, ChargeKind.PUNCH, CombatConfig.PUNCH_CHARGE_TICKS.get()));
            near(helper, before - target.getHealth(), 10, "Unarmored charged-punch damage");
            helper.assertTrue(target.getDeltaMovement().horizontalDistance() > 1, "Charged punch did not provide strong horizontal knockback");
            helper.assertTrue(KnockbackWallCollision.isTracked(target), "Successful punch launch was not tracked");
            helper.assertTrue(!StunManager.isStunned(target), "Punch applied stun before a real wall collision");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void manualGroupPunchHitsBothFrontBodies(GameTestHelper helper) {
        floor(helper);
        ServerPlayer player = player(helper, 2.5);
        Zombie nearest = target(helper, 8.5, 1, 4.0);
        Zombie behind = target(helper, 8.5, 1, 5.0);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Valid punch ray did not hit");
            near(helper, nearest.getHealth(), 30, "Nearest target health");
            near(helper, behind.getHealth(), 30, "V0.8 group punch failed to damage the second front body");
            helper.succeed();
        } finally {
            cleanup(player, nearest, behind);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void groupPunchVolumeContinuesThroughSolidWall(GameTestHelper helper) {
        floor(helper);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 5.0);
        wall(helper, 4);
        try {
            helper.assertTrue(PunchHandler.punch(player), "V0.8 volume was incorrectly truncated by a wall");
            near(helper, target.getHealth(), 30, "Wall truncated group punch damage");
            helper.assertTrue(!StunManager.isStunned(target), "Group punch gave instant stun without an actual wall impact");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void canceledFistKnockbackDoesNotOwnAnExternalWallCollision(GameTestHelper helper) {
        floor(helper);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 4.5);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        wall(helper, 6);
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent> cancel = e -> {
            if (e.getEntity() == target && e.getStrength() > 1) {
                target.setDeltaMovement(0, 0, 3);
                e.setCanceled(true);
            }
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(cancel);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Resistant target should still receive punch damage");
            near(helper, target.getHealth(), 30, "Knockback resistance incorrectly prevented damage");
            near(helper, target.getDeltaMovement().horizontalDistance(), 3, "A foreign velocity write was erased");
            helper.assertTrue(!KnockbackWallCollision.isTracked(target), "A canceled fist claimed the foreign impulse");
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(target.horizontalCollision, "Resistance test failed to create the unrelated physical collision");
            helper.assertTrue(!StunManager.isStunned(target), "The canceled punch awarded an unrelated wall stun");
            helper.succeed();
        } finally {
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(cancel);
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void trackedPhysicalSideWallImpactStunsExactlyOnce(GameTestHelper helper) {
        floor(helper);
        wall(helper, 6);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 4.5);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Punch setup did not hit");
            Vec3 launched = target.getDeltaMovement();
            target.move(MoverType.SELF, launched);
            helper.assertTrue(target.horizontalCollision, "Fixture did not physically collide with a side wall");
            near(helper, target.getHealth(), 25, "V0.7 10-point punch plus one ordinary 5-point wall bonus");
            helper.assertTrue(StunManager.isStunned(target), "Real tracked punch collision failed to stun");
            int duration = StunManager.remainingTicks(target);
            helper.assertTrue(duration == 40, "Wall stun did not use V0.7 fixed 40 ticks: " + duration);
            helper.assertTrue(!KnockbackWallCollision.isTracked(target), "Consumed wall impact remained armed");
            StunManager.cancel(target);
            target.setDeltaMovement(0, 0, 1);
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(!StunManager.isStunned(target), "The same punch caused a second wall stun");
            near(helper, target.getHealth(), 25, "The same flight awarded wall damage twice");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void trackedLandingAndNonCollidingGrassNeverStun(GameTestHelper helper) {
        floor(helper);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 4.5);
        helper.getLevel().setBlockAndUpdate(helper.absolutePos(new BlockPos(8, 1, 6)), Blocks.SHORT_GRASS.defaultBlockState());
        try {
            helper.assertTrue(PunchHandler.punch(player), "Punch setup did not hit");
            // Real vertical clipping against a floor, while moving horizontally through collision-free grass.
            target.setDeltaMovement(0, -1, 3);
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(target.verticalCollision, "Fixture did not actually land on the floor");
            helper.assertTrue(!target.horizontalCollision, "Short grass unexpectedly supplied a solid side collision");
            helper.assertTrue(!StunManager.isStunned(target), "A floor/grass contact incorrectly caused wall stun");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void slowingToLowSpeedBeforeWallCannotStun(GameTestHelper helper) {
        floor(helper);
        wall(helper, 6);
        ServerPlayer player = player(helper, 3.65);
        Zombie target = target(helper, 8.5, 1, 5.65);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Punch setup did not hit");
            helper.assertTrue(KnockbackWallCollision.isTracked(target), "High-speed launch was not tracked before deceleration");
            target.setDeltaMovement(0, 0, 0.1);
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(target.horizontalCollision, "Low-speed fixture did not touch the wall");
            helper.assertTrue(!StunManager.isStunned(target), "Slow contact reused the original launch speed for wall stun");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void stuckBlockMultiplierUsesActualCollisionSpeed(GameTestHelper helper) {
        floor(helper);
        wall(helper, 6);
        ServerPlayer player = player(helper, 3.69);
        Zombie target = target(helper, 8.5, 1, 5.69);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Punch setup did not hit");
            helper.assertTrue(KnockbackWallCollision.isTracked(target), "Initial high-speed launch was not tracked");
            Vec3 originalMovement = target.getDeltaMovement();
            helper.assertTrue(originalMovement.horizontalDistance() > 1, "Fixture did not start with high-speed movement");
            double beforeZ = target.getZ();
            // Entity.move applies this genuine vanilla stuck-speed multiplier before private collide().
            // Merely sampling the original move argument would incorrectly see a speed of about 3.
            target.makeStuckInBlock(Blocks.COBWEB.defaultBlockState(), new Vec3(0.01, 1, 0.01));
            target.move(MoverType.SELF, originalMovement);
            helper.assertTrue(target.horizontalCollision, "Reduced movement did not physically reach the nearby side wall");
            helper.assertTrue(target.getZ() - beforeZ > 0 && target.getZ() - beforeZ < 0.04,
                    "Vanilla stuck-speed multiplier was not exercised");
            helper.assertTrue(!StunManager.isStunned(target), "Stuck block's tiny actual impact reused pre-multiplier speed");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void actualExplosionKnockbackReplacesOldPunchAttribution(GameTestHelper helper) {
        floor(helper);
        wall(helper, 6);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 4.5);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Punch setup did not hit");
            helper.assertTrue(KnockbackWallCollision.isTracked(target), "Initial punch source was not tracked");
            // Exercise the real explosion damage/knockback pipeline without breaking arena blocks.
            helper.getLevel().explode(null, target.getX(), target.getY() + 0.5, target.getZ() - 1,
                    1.0F, Level.ExplosionInteraction.NONE);
            helper.assertTrue(target.isAlive(), "Small test explosion unexpectedly killed the target");
            helper.assertTrue(target.getDeltaMovement().z > 0, "Explosion fixture did not retain forward movement");
            helper.assertTrue(!KnockbackWallCollision.isTracked(target), "Explosion knockback retained the old punch source");
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(target.horizontalCollision, "Explosion-driven movement did not really hit the wall");
            helper.assertTrue(!StunManager.isStunned(target), "Explosion-driven wall contact was attributed to the old punch");
            helper.succeed();
        } finally {
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void entityCollisionNearWallDoesNotCountAsBlockContact(GameTestHelper helper) {
        floor(helper);
        wall(helper, 6);
        ServerPlayer player = player(helper, 2.5);
        Zombie target = target(helper, 8.5, 1, 4.5);
        Boat blocker = new Boat(EntityType.BOAT, helper.getLevel());
        double stoneFace = helper.absoluteVec(new Vec3(8.5, 1, 6)).z;
        Vec3 boatAt = helper.absoluteVec(new Vec3(8.5, 1, 6));
        // Deliberately embed the back of the hard entity collider in the wall. Its front face
        // stops the victim 0.01 blocks short: within a proximity probe, but not touching stone.
        blocker.setPos(boatAt.x, boatAt.y, stoneFace - 0.01 + blocker.getBoundingBox().getZsize() / 2.0);
        blocker.setNoGravity(true);
        helper.getLevel().addFreshEntity(blocker);
        target.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0);
        try {
            helper.assertTrue(PunchHandler.punch(player), "Punch setup did not hit");
            target.setDeltaMovement(0, 0, 3);
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(target.horizontalCollision, "Fixture did not physically collide with the hard entity");
            double gap = stoneFace - target.getBoundingBox().maxZ;
            helper.assertTrue(gap > 0.005 && gap < 0.015, "Hard collider did not stop just before stone; gap was " + gap);
            helper.assertTrue(!StunManager.isStunned(target), "A nearby wall probe mistook entity collision for actual block contact");
            helper.succeed();
        } finally {
            blocker.discard();
            cleanup(player, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void untrackedPhysicalWallCollisionNeverStuns(GameTestHelper helper) {
        floor(helper);
        wall(helper, 6);
        Zombie target = target(helper, 8.5, 1, 4.5);
        try {
            target.setDeltaMovement(0, 0, 3);
            target.move(MoverType.SELF, target.getDeltaMovement());
            helper.assertTrue(target.horizontalCollision, "Fixture did not really hit the wall");
            helper.assertTrue(!StunManager.isStunned(target), "A wall collision without a punch source applied stun");
            helper.succeed();
        } finally {
            cleanup(null, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void stunRefreshDoesNotAddDurationsOrChangeNoAiOwnership(GameTestHelper helper) {
        floor(helper);
        Zombie target = target(helper, 8.5, 1, 4.5);
        try {
            helper.assertTrue(target.isNoAi(), "Fixture's external NoAI flag was not set");
            StunManager.stun(target, 60);
            StunManager.stun(target, 80);
            helper.assertTrue(StunManager.remainingTicks(target) == 80, "Repeated stun added duration instead of refreshing");
            StunManager.stun(target, 20);
            helper.assertTrue(StunManager.remainingTicks(target) == 80, "Short refresh erased a stronger remaining stun");
            StunManager.cancel(target);
            helper.assertTrue(!StunManager.isStunned(target), "Explicit cancellation did not clear stun");
            helper.assertTrue(target.isNoAi(), "Stun cancellation clobbered a pre-existing external NoAI flag");
            helper.succeed();
        } finally {
            cleanup(null, target);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void stunnedTravelPreservesExternalPhysicsWithoutVoluntaryAcceleration(GameTestHelper helper) {
        floor(helper);
        Zombie baseline = target(helper, 4.5, 3, 4.5);
        Zombie stunned = target(helper, 10.5, 3, 4.5);
        try {
            baseline.setSpeed(0.5F);
            stunned.setSpeed(0.5F);
            StunManager.stun(stunned, 60);
            Vec3 external = new Vec3(0.3, 0.2, -0.1);
            baseline.setDeltaMovement(external);
            stunned.setDeltaMovement(external);
            baseline.travel(Vec3.ZERO);
            stunned.travel(new Vec3(1, 0, 1));
            near(helper, stunned.getDeltaMovement().x, baseline.getDeltaMovement().x, "Stun erased external X knockback or added walking");
            near(helper, stunned.getDeltaMovement().y, baseline.getDeltaMovement().y, "Stun changed gravity or external vertical impulse");
            near(helper, stunned.getDeltaMovement().z, baseline.getDeltaMovement().z, "Stun erased external Z knockback or added walking");
            helper.succeed();
        } finally {
            cleanup(null, baseline, stunned);
        }
    }

    public static final class CountingZombie extends Zombie {
        int customAiTicks;
        public CountingZombie(Level level) { super(EntityType.ZOMBIE, level); }
        @Override protected boolean isSunSensitive() { return false; }
        @Override protected void customServerAiStep() { customAiTicks++; super.customServerAiStep(); }
    }

    @GameTest(template = ARENA, timeoutTicks = 40)
    public static void stunStopsAiWhileGravityDamageAndRecoveryContinue(GameTestHelper helper) {
        floor(helper);
        CountingZombie target = new CountingZombie(helper.getLevel());
        prepare(target);
        Vec3 at = helper.absoluteVec(new Vec3(8.5, 4, 8.5));
        target.moveTo(at.x, at.y, at.z, 0, 0);
        helper.getLevel().addFreshEntity(target);
        helper.runAfterDelay(2, () -> {
            try {
                helper.assertTrue(target.customAiTicks > 0, "Normal mob AI fixture never ticked");
                int aiBefore = target.customAiTicks;
                StunManager.stun(target, 8);
                double yBefore = target.getY();
                float healthBefore = target.getHealth();
                helper.assertTrue(target.hurt(target.damageSources().generic(), 2), "Stunned entity rejected normal damage");
                near(helper, healthBefore - target.getHealth(), 2, "Stun changed unarmored incoming damage");
                helper.runAfterDelay(2, () -> {
                    try {
                        helper.assertTrue(StunManager.isStunned(target), "Stun expired before its game-tick duration");
                        helper.assertTrue(target.customAiTicks == aiBefore, "Mob autonomous AI continued during stun");
                        helper.assertTrue(target.getY() < yBefore, "Stun suspended normal gravity");
                        helper.assertTrue(!target.isNoAi(), "Stun replaced the mob's external NoAI state");
                    } catch (RuntimeException failure) {
                        cleanup(null, target);
                        throw failure;
                    }
                });
                helper.runAfterDelay(11, () -> {
                    try {
                        helper.assertTrue(!StunManager.isStunned(target), "Stun did not expire");
                        helper.assertTrue(target.customAiTicks > aiBefore, "Mob AI did not resume after stun");
                        helper.succeed();
                    } finally {
                        cleanup(null, target);
                    }
                });
            } catch (RuntimeException failure) {
                cleanup(null, target);
                throw failure;
            }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void stunnedMobCannotStartDirectMeleeAttack(GameTestHelper helper) {
        floor(helper);
        Zombie attacker = target(helper, 8.5, 1, 4.5);
        Zombie victim = target(helper, 8.5, 1, 5.5);
        try {
            StunManager.stun(attacker, 60);
            float before = victim.getHealth();
            helper.assertTrue(!attacker.doHurtTarget(victim), "Stunned mob started a direct melee attack");
            near(helper, victim.getHealth(), before, "Direct melee still damaged a victim during stun");
            helper.succeed();
        } finally {
            cleanup(null, attacker, victim);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 60)
    public static void ignitedCreeperFusePausesAndResumesWithStun(GameTestHelper helper) {
        floor(helper);
        Creeper creeper = new Creeper(EntityType.CREEPER, helper.getLevel());
        Vec3 at = helper.absoluteVec(new Vec3(8.5, 1, 8.5));
        creeper.moveTo(at.x, at.y, at.z, 0, 0);
        creeper.setPersistenceRequired();
        helper.getLevel().addFreshEntity(creeper);
        creeper.ignite();
        StunManager.stun(creeper, 40);
        helper.runAfterDelay(32, () -> {
            try {
                // Vanilla's ignited fuse reaches explosion in 30 ticks, outside Mob.serverAiStep.
                helper.assertTrue(creeper.isAlive() && !creeper.isRemoved(), "Ignited creeper exploded while stunned");
                helper.assertTrue(StunManager.isStunned(creeper), "Creeper fixture's stun expired too soon");
                near(helper, creeper.getSwelling(1.0F), 0, "Creeper fuse advanced while autonomous AI was stunned");
                StunManager.cancel(creeper);
                helper.runAfterDelay(5, () -> {
                    try {
                        helper.assertTrue(creeper.isAlive() && !creeper.isRemoved(), "Creeper exploded before its resumed fuse elapsed");
                        helper.assertTrue(creeper.getSwelling(1.0F) > 0, "Creeper fuse did not resume after stun ended");
                        helper.succeed();
                    } finally {
                        cleanup(null, creeper);
                    }
                });
            } catch (RuntimeException failure) {
                cleanup(null, creeper);
                throw failure;
            }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void stunnedEntityCanDieAndLeaveWithoutResidualControl(GameTestHelper helper) {
        floor(helper);
        Zombie dying = target(helper, 7.5, 1, 4.5);
        Zombie leaving = target(helper, 9.5, 1, 4.5);
        try {
            StunManager.stun(dying, 60);
            StunManager.stun(leaving, 60);
            dying.hurt(dying.damageSources().genericKill(), 1000);
            helper.assertTrue(dying.isDeadOrDying(), "Stun prevented lethal damage/death handling");
            helper.assertTrue(!StunManager.isStunned(dying), "Dead entity retained an active stun");
            leaving.discard();
            helper.assertTrue(!StunManager.isStunned(leaving), "Removed entity retained an active stun");
            helper.succeed();
        } finally {
            cleanup(null, dying, leaving);
        }
    }

    private StageTwoGameTests() {}
}
