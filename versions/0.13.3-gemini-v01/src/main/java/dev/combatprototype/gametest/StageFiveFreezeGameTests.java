package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.ChargeControl;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.FreezeStatePayload;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Actual world entity dispatch and simulation bodies; never restores a saved health/NBT snapshot. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveFreezeGameTests {
    private static final String ARENA = "stage_two_arena";
    private static Vec3 at(GameTestHelper h) { return h.absoluteVec(new Vec3(8.5, 3, 8.5)); }
    private static final class CountingCow extends Cow {
        int autonomousSteps;
        int necessaryTicks;
        CountingCow(GameTestHelper h) {
            super(EntityType.COW, h.getLevel());
            setPos(at(h)); setNoGravity(true);
            // The damage test deliberately expects 20 -> 15 -> 10, while vanilla cows start at 10.
            getAttribute(Attributes.MAX_HEALTH).setBaseValue(20); setHealth(20);
        }
        @Override public void aiStep() { autonomousSteps++; super.aiStep(); }
        @Override public void tick() { necessaryTicks++; super.tick(); }
    }
    private static void ticks(GameTestHelper h, Entity entity, int count) {
        for (int i = 0; i < count; i++) h.getLevel().tickNonPassenger(entity);
    }
    private static void samePosition(GameTestHelper h, Entity entity, Vec3 anchor, String message) {
        h.assertTrue(entity.position().distanceToSqr(anchor) < 1.0E-12, message + ": " + entity.position() + " versus " + anchor);
    }
    private static void clear(Entity... entities) {
        for (Entity entity : entities) { EntityFreezeManager.clear(entity); entity.discard(); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void freezeSourcesAreIndependentAndResumeHeldMomentumOnlyAtLastRemoval(GameTestHelper h) {
        CountingCow cow = new CountingCow(h); UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        Vec3 velocity = new Vec3(0.4, 0.1, 0.2); cow.setDeltaMovement(velocity);
        Vec3 anchor = cow.position();
        try {
            h.assertTrue(EntityFreezeManager.addSource(cow, first), "First source failed");
            h.assertTrue(EntityFreezeManager.addSource(cow, second), "Second source failed");
            h.assertTrue(!EntityFreezeManager.addSource(cow, first), "Duplicate source added a reference");
            ticks(h, cow, 5);
            samePosition(h, cow, anchor, "Frozen living moved");
            h.assertTrue(cow.autonomousSteps == 0, "A virtual subclass aiStep ran while frozen");
            h.assertTrue(cow.getDeltaMovement().distanceToSqr(velocity) < 1.0E-12, "Held momentum was lost during freeze");
            EntityFreezeManager.removeSource(cow, first);
            h.assertTrue(EntityFreezeManager.isFrozen(cow) && EntityFreezeManager.hasSource(cow, second), "One source removed the other freeze");
            ticks(h, cow, 2); samePosition(h, cow, anchor, "One remaining source allowed motion");
            EntityFreezeManager.removeSource(cow, second);
            h.assertTrue(!EntityFreezeManager.isFrozen(cow), "Last source did not thaw");
            ticks(h, cow, 1);
            h.assertTrue(cow.autonomousSteps == 1 && cow.position().distanceToSqr(anchor) > 0.01, "Living simulation/momentum did not resume");
            h.succeed();
        } finally { clear(cow); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void frozenLivingStillTakesRepeatedDamageAndDiesWithoutRestoringHealth(GameTestHelper h) {
        CountingCow cow = new CountingCow(h); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(cow, source);
            h.assertTrue(cow.hurt(cow.damageSources().generic(), 5), "Frozen target rejected ordinary incoming damage");
            h.assertTrue(Math.abs(cow.getHealth() - 15) < 1.0E-4, "Incoming health loss incorrect");
            ticks(h, cow, 21);
            h.assertTrue(cow.hurt(cow.damageSources().generic(), 5), "Frozen hurt cooldown prevented all subsequent attacks");
            h.assertTrue(Math.abs(cow.getHealth() - 10) < 1.0E-4, "Second ordinary attack failed");
            cow.invulnerableTime = 0;
            cow.hurt(cow.damageSources().generic(), 20);
            h.assertTrue(cow.isDeadOrDying() && !EntityFreezeManager.isFrozen(cow), "Death retained freeze or health was restored");
            ticks(h, cow, 1);
            h.assertTrue(cow.deathTime > 0 && cow.getHealth() == 0, "Normal death ticking was blocked");
            h.succeed();
        } finally { clear(cow); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void frozenLivingEffectAndEntityClockPauseButKeepExternalVelocityWrites(GameTestHelper h) {
        CountingCow cow = new CountingCow(h); UUID source = UUID.randomUUID();
        cow.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100));
        cow.tickCount = 37; cow.setYRot(30); cow.setXRot(15);
        try {
            EntityFreezeManager.addSource(cow, source);
            ticks(h, cow, 8);
            h.assertTrue(cow.tickCount == 37 && cow.getEffect(MobEffects.MOVEMENT_SPEED).getDuration() == 100, "Entity/effect clock advanced");
            cow.move(MoverType.SELF, new Vec3(3, 2, 1));
            cow.setPos(cow.position().add(4, 0, 0)); cow.setYRot(120); cow.setXRot(-40);
            samePosition(h, cow, at(h), "Direct move/setPos bypassed freeze");
            h.assertTrue(cow.getYRot() == 30 && cow.getXRot() == 15, "Direction changed during freeze");
            Vec3 external = new Vec3(-0.8, 0.4, 0.1); cow.setDeltaMovement(external);
            EntityFreezeManager.clear(cow);
            h.assertTrue(cow.getDeltaMovement().distanceToSqr(external) < 1.0E-12, "Thaw overwrote a genuine external impulse with an old snapshot");
            ticks(h, cow, 1);
            h.assertTrue(cow.getEffect(MobEffects.MOVEMENT_SPEED).getDuration() == 99, "Effect did not resume after thaw");
            h.succeed();
        } finally { clear(cow); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void primedTntFuseAndPositionPauseThenResumeAtActualWorldTickBoundary(GameTestHelper h) {
        Vec3 at = at(h); PrimedTnt tnt = new PrimedTnt(h.getLevel(), at.x, at.y, at.z, null);
        tnt.setFuse(30); tnt.setDeltaMovement(0.3, 0.2, 0.1); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(tnt, source); ticks(h, tnt, 8);
            h.assertTrue(tnt.getFuse() == 30 && !tnt.isRemoved(), "TNT timer advanced/exploded while frozen");
            samePosition(h, tnt, at, "Frozen TNT moved");
            EntityFreezeManager.removeSource(tnt, source); ticks(h, tnt, 1);
            h.assertTrue(tnt.getFuse() == 29 && tnt.position().distanceToSqr(at) > 0.01, "TNT fuse/motion failed to resume");
            h.succeed();
        } finally { clear(tnt); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void arrowProjectileSimulationAndMomentumResumeWithoutTravelDuringFreeze(GameTestHelper h) {
        Arrow arrow = new Arrow(EntityType.ARROW, h.getLevel()); arrow.setPos(at(h)); arrow.setNoGravity(true);
        arrow.setDeltaMovement(0.4, 0, 0); Vec3 anchor = arrow.position(); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(arrow, source); ticks(h, arrow, 10);
            samePosition(h, arrow, anchor, "Arrow flew while frozen");
            h.assertTrue(arrow.tickCount == 0, "Arrow entity age advanced");
            EntityFreezeManager.removeSource(arrow, source); ticks(h, arrow, 1);
            h.assertTrue(arrow.position().distanceToSqr(anchor) > 0.05, "Arrow did not resume flight");
            h.succeed();
        } finally { clear(arrow); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void droppedItemAgeAndPickupDelayDoNotAdvanceWhileFrozen(GameTestHelper h) {
        Vec3 at = at(h); ItemEntity item = new ItemEntity(h.getLevel(), at.x, at.y, at.z, new ItemStack(Items.DIAMOND));
        item.setDeltaMovement(0.3, 0.2, 0.1); item.setPickUpDelay(30); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(item, source); ticks(h, item, 8);
            samePosition(h, item, at, "Item moved while frozen");
            CompoundTag state = item.saveWithoutId(new CompoundTag());
            h.assertTrue(item.getAge() == 0 && state.getShort("PickupDelay") == 30, "Item lifetime/pickup clock advanced");
            EntityFreezeManager.removeSource(item, source); ticks(h, item, 1);
            h.assertTrue(item.getAge() == 1, "Item lifetime did not resume");
            h.succeed();
        } finally { clear(item); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void experienceOrbAgeAndMotionPauseThenResume(GameTestHelper h) {
        Vec3 at = at(h); ExperienceOrb orb = new ExperienceOrb(h.getLevel(), at.x, at.y, at.z, 7);
        orb.setDeltaMovement(0.3, 0.2, 0.1); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(orb, source); ticks(h, orb, 8);
            samePosition(h, orb, at, "XP orb moved while frozen");
            h.assertTrue(orb.saveWithoutId(new CompoundTag()).getShort("Age") == 0, "XP lifetime advanced");
            EntityFreezeManager.removeSource(orb, source); ticks(h, orb, 1);
            h.assertTrue(orb.saveWithoutId(new CompoundTag()).getShort("Age") == 1, "XP lifetime did not resume");
            h.succeed();
        } finally { clear(orb); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void boatAndPassengerRemainAtTheirOwnFrozenAnchors(GameTestHelper h) {
        Vec3 at = at(h); Boat boat = new Boat(h.getLevel(), at.x, at.y, at.z);
        CountingCow passenger = new CountingCow(h);
        h.getLevel().addFreshEntity(boat); h.getLevel().addFreshEntity(passenger);
        passenger.startRiding(boat, true);
        ticks(h, boat, 1);
        Vec3 boatAnchor = boat.position(), passengerAnchor = passenger.position();
        int ticksBefore = passenger.necessaryTicks, autonomousBefore = passenger.autonomousSteps;
        boat.setDeltaMovement(0.5, 0, 0); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(boat, source); EntityFreezeManager.addSource(passenger, source);
            ticks(h, boat, 6);
            samePosition(h, boat, boatAnchor, "Frozen boat moved");
            samePosition(h, passenger, passengerAnchor, "Frozen passenger was repositioned");
            h.assertTrue(passenger.getVehicle() == boat, "Freeze destroyed vehicle ownership");
            h.assertTrue(passenger.necessaryTicks == ticksBefore + 6 && passenger.autonomousSteps == autonomousBefore,
                    "Actual passenger traversal did not keep necessary living ticks while pausing autonomy");
            EntityFreezeManager.removeSource(boat, source); EntityFreezeManager.removeSource(passenger, source);
            ticks(h, boat, 1);
            h.assertTrue(boat.position().distanceToSqr(boatAnchor) > 0.01, "Boat did not resume");
            h.succeed();
        } finally { passenger.stopRiding(); clear(passenger, boat); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void tntMinecartSubclassFuseDoesNotRunAfterPausedBaseVehicleTick(GameTestHelper h) {
        Vec3 at = at(h); MinecartTNT cart = new MinecartTNT(h.getLevel(), at.x, at.y, at.z); cart.primeFuse();
        int fuse = cart.getFuse(); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(cart, source); ticks(h, cart, 5);
            h.assertTrue(cart.getFuse() == fuse && !cart.isRemoved(), "TNT minecart subclass fuse escaped vehicle freeze");
            EntityFreezeManager.removeSource(cart, source); ticks(h, cart, 1);
            h.assertTrue(cart.getFuse() == fuse - 1, "TNT minecart fuse did not resume");
            h.succeed();
        } finally { clear(cart); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void ignitedCreeperSubclassFusePausesBeforeSuperclassLivingTick(GameTestHelper h) {
        Creeper creeper = new Creeper(EntityType.CREEPER, h.getLevel());
        creeper.setPos(at(h)); creeper.setNoGravity(true); creeper.ignite();
        ticks(h, creeper, 5); float before = creeper.getSwelling(1);
        UUID source = UUID.randomUUID();
        try {
            h.assertTrue(before > 0, "Ignited creeper fixture did not advance its fuse");
            EntityFreezeManager.addSource(creeper, source); ticks(h, creeper, 40);
            h.assertTrue(!creeper.isRemoved() && creeper.getSwelling(1) == before,
                    "Creeper subclass ignition advanced outside the paused living aiStep");
            EntityFreezeManager.removeSource(creeper, source); ticks(h, creeper, 1);
            h.assertTrue(creeper.getSwelling(1) > before, "Ignited creeper did not resume its fuse after thaw");
            h.succeed();
        } finally { clear(creeper); }
    }

    @GameTest(template = ARENA, timeoutTicks = 30)
    public static void stunCountdownPausesUnderFreezeAndContinuesAfterLastSource(GameTestHelper h) {
        CountingCow cow = new CountingCow(h); UUID source = UUID.randomUUID();
        StunManager.stun(cow, 60); EntityFreezeManager.addSource(cow, source);
        h.runAfterDelay(5, () -> {
            h.assertTrue(StunManager.remainingTicks(cow) == 60, "Independent stun countdown advanced during freeze");
            EntityFreezeManager.removeSource(cow, source);
        });
        h.runAfterDelay(8, () -> {
            try {
                int remaining = StunManager.remainingTicks(cow);
                h.assertTrue(remaining > 0 && remaining < 60, "Stun did not survive/resume after thaw");
                h.succeed();
            } finally { StunManager.cancel(cow); clear(cow); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void removalAndForeignSourceCannotReviveOldFrozenState(GameTestHelper h) {
        CountingCow cow = new CountingCow(h); UUID source = UUID.randomUUID();
        try {
            EntityFreezeManager.addSource(cow, source);
            h.assertTrue(!EntityFreezeManager.removeSource(cow, UUID.randomUUID()), "Unknown source removed freeze");
            cow.discard();
            h.assertTrue(!EntityFreezeManager.isFrozen(cow) && EntityFreezeManager.sources(cow).isEmpty(), "Removed entity retained freeze state");
            h.assertTrue(!EntityFreezeManager.addSource(cow, source), "Removed entity was re-frozen");
            h.succeed();
        } finally { clear(cow); }
    }

    private static ServerPlayer armedPlayer(GameTestHelper h) {
        ServerPlayer player = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "FreezeActionTest"));
        Vec3 pos = at(h); player.moveTo(pos.x, pos.y, pos.z, 30, 0);
        player.setGameMode(GameType.SURVIVAL); player.setShiftKeyDown(false);
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        return player;
    }
    private static void cleanupPlayer(ServerPlayer player) {
        EntityFreezeManager.clear(player); SwordSlashHandler.cancel(player); ChargeManager.cancel(player);
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player)); player.discard();
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void firstFreezeCancelsExistingChargeAndRemovesOwnedSpeedPenalty(GameTestHelper h) {
        ServerPlayer player = armedPlayer(h); UUID source = UUID.randomUUID();
        try {
            ChargeManager.handle(player, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
            h.assertTrue(ChargeManager.isCharging(player), "Charge fixture did not start");
            h.assertTrue(player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)
                    .getModifier(ChargeControl.SPEED_ID) != null, "Charge fixture did not own a speed modifier");
            EntityFreezeManager.addSource(player, source);
            h.assertTrue(!ChargeManager.isCharging(player), "First freeze retained a charge session");
            h.assertTrue(player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)
                    .getModifier(ChargeControl.SPEED_ID) == null, "Freeze retained the cancelled charge speed modifier");
            EntityFreezeManager.clear(player);
            h.assertTrue(!ChargeManager.isCharging(player), "Thaw resurrected a cancelled charge");
            h.succeed();
        } finally { cleanupPlayer(player); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void firstFreezeCancelsReleasedSlashBeforeEnforcingDirection(GameTestHelper h) {
        ServerPlayer player = armedPlayer(h); UUID source = UUID.randomUUID();
        try {
            h.assertTrue(SwordSlashHandler.start(player, 1), "Slash fixture did not start");
            float anchorYaw = player.getYRot();
            EntityFreezeManager.addSource(player, source);
            h.assertTrue(!SwordSlashHandler.isSlashing(player), "First freeze retained a live attack/yaw session");
            player.setYRot(anchorYaw + 90);
            h.assertTrue(player.getYRot() == anchorYaw, "Slash clamp overrode frozen direction");
            EntityFreezeManager.clear(player); player.setYRot(anchorYaw + 90);
            h.assertTrue(player.getYRot() == anchorYaw + 90, "A cancelled slash still restricted direction after thaw");
            h.succeed();
        } finally { cleanupPlayer(player); }
    }
    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void freezePayloadRoundTripsAuthoritativeClockAndBodyHeadAnchors(GameTestHelper h) {
        CountingCow cow = new CountingCow(h); UUID source = UUID.randomUUID();
        cow.tickCount = 37; cow.setYRot(30); cow.setXRot(15); cow.yBodyRot = 12; cow.yHeadRot = 34;
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            EntityFreezeManager.addSource(cow, source);
            Vec3 anchor = EntityFreezeManager.anchorPosition(cow);
            FreezeStatePayload payload = new FreezeStatePayload(cow.getId(), cow.getUUID(), cow.level().dimension().location(), true,
                    anchor.x, anchor.y, anchor.z, EntityFreezeManager.frozenYaw(cow), EntityFreezeManager.frozenPitch(cow),
                    EntityFreezeManager.frozenTickCount(cow), EntityFreezeManager.frozenBodyYaw(cow), EntityFreezeManager.frozenHeadYaw(cow));
            FreezeStatePayload.CODEC.encode(buffer, payload);
            h.assertTrue(payload.equals(FreezeStatePayload.CODEC.decode(buffer)), "Freeze payload lost identity, clock or body/head anchors");
            ticks(h, cow, 8);
            h.assertTrue(EntityFreezeManager.frozenTickCount(cow) == 37 && EntityFreezeManager.frozenBodyYaw(cow) == 12
                    && EntityFreezeManager.frozenHeadYaw(cow) == 34, "Periodic synchronization would replace first-source visual anchors");
            h.succeed();
        } finally { buffer.release(); clear(cow); }
    }
    private StageFiveFreezeGameTests() {}
}
