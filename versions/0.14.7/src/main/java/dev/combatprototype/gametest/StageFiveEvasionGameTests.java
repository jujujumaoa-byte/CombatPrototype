package dev.combatprototype.gametest;

import com.mojang.authlib.GameProfile;
import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.SafeDodge;
import dev.combatprototype.network.ChargeInputPayload;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real collision shapes and real teleport implementation; only packet transmission is stubbed. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveEvasionGameTests {
    private static final String ARENA = "stage_two_arena";
    static ServerPlayer player(GameTestHelper helper) {
        var profile = new GameProfile(UUID.randomUUID(), "EvadeRealTest");
        ServerPlayer player = new ServerPlayer(helper.getLevel().getServer(), helper.getLevel(), profile, ClientInformation.createDefault());
        // Unlike FakePlayerNetHandler, this transport retains the actual teleport/position logic.
        new ServerGamePacketListenerImpl(helper.getLevel().getServer(), new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        Vec3 at = helper.absoluteVec(new Vec3(8.5, 1, 8.5));
        player.moveTo(at.x, at.y, at.z, 0, 0);
        player.setGameMode(GameType.SURVIVAL);
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        player.setHealth(100);
        for (int i = 0; i < 61; i++) player.tick();
        player.invulnerableTime = 0;
        return player;
    }
    static void cleanup(ServerPlayer player) {
        EvasiveEffects.cancel(player); ParryManager.cancel(player);
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
        player.discard();
    }
    private static void floor(GameTestHelper h) {
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
            h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState());
    }
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-4, message + ": " + actual + " expected " + expected);
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void realDodgeMovesThreeBackwardsKeepsHeightAndPitch(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); Vec3 before = p.position(); p.setXRot(85);
        try {
            var effect = EvasiveEffects.start(p, ParryOutcome.DODGE);
            h.assertTrue(effect != null && effect.isActive() && EvasiveEffects.isDodging(p), "Dodge did not become active");
            near(h, p.getZ(), before.z - 3, "Stationary dodge did not move backwards three");
            near(h, p.getX(), before.x, "Dodge drifted sideways"); near(h, p.getY(), before.y, "Pitch changed dodge height");
            near(h, p.getXRot(), 85, "Dodge changed pitch");
            h.assertTrue(h.getLevel().noCollision(p, p.getBoundingBox()), "Dodge ended inside collision");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void wallStopsWholePlayerBoxWithoutCrossingIt(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); double startZ = p.getZ();
        for (int x = 7; x <= 9; x++) for (int y = 1; y <= 4; y++)
            h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, y, 5)), Blocks.STONE.defaultBlockState());
        try {
            EvasiveEffects.start(p, ParryOutcome.DODGE);
            double wallFront = h.absolutePos(new BlockPos(8, 1, 6)).getZ();
            h.assertTrue(p.getBoundingBox().minZ >= wallFront && p.getZ() < startZ - 1,
                    "Dodge crossed the wall or did not approach the safe wall side");
            h.assertTrue(h.getLevel().noCollision(p, p.getBoundingBox()), "Stopped box intersects wall");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void diagonalSweepCannotTunnelThroughCornerEvenWhenDestinationIsClear(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); p.setYRot(45); Vec3 before = p.position();
        for (int y = 1; y <= 3; y++) h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(10, y, 6)), Blocks.STONE.defaultBlockState());
        try {
            Vec3 wanted = before.add(Math.sqrt(12.5), 0, -Math.sqrt(12.5));
            h.assertTrue(h.getLevel().noCollision(p, p.getBoundingBox().move(wanted.subtract(before))), "Fixture endpoint is not clear");
            EvasiveEffects.start(p, ParryOutcome.DODGE);
            Vec3 movement = p.position().subtract(before);
            h.assertTrue(movement.horizontalDistance() > 1 && movement.horizontalDistance() < 2,
                    "Diagonal dodge skipped the intervening corner");
            near(h, movement.x, -movement.z, "Collision caused sideways sliding instead of straight backwards movement");
            h.assertTrue(h.getLevel().noCollision(p, p.getBoundingBox()), "Corner stop is not safe");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void solidBoatStopsDodgeButFloorDoesNot(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h);
        Boat boat = new Boat(EntityType.BOAT, h.getLevel());
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 5.5)); boat.moveTo(at.x, at.y, at.z);
        h.getLevel().addFreshEntity(boat);
        try {
            double before = p.getZ(); EvasiveEffects.start(p, ParryOutcome.DODGE);
            h.assertTrue(p.getZ() < before - 1 && p.getBoundingBox().minZ >= boat.getBoundingBox().maxZ,
                    "Solid entity collision was ignored");
            h.succeed();
        } finally { boat.discard(); cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void worldBorderClipsBeforeThePlayerBoxCrosses(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); p.setYRot(90); Vec3 before = p.position();
        var border = h.getLevel().getWorldBorder(); double oldSize = border.getSize(), oldX = border.getCenterX(), oldZ = border.getCenterZ();
        try {
            border.setCenter(before.x, before.z); border.setSize(4);
            EvasiveEffects.start(p, ParryOutcome.DODGE);
            h.assertTrue(p.getBoundingBox().maxX <= border.getMaxX(), "Player box crossed the border");
            h.assertTrue(p.getX() > before.x + 1 && p.getX() < before.x + 2, "Border did not clip the three-block dodge");
            h.succeed();
        } finally { border.setCenter(oldX, oldZ); border.setSize(oldSize); cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void unLoadedStartDoesNotRequestChunksOrTeleport(GameTestHelper h) {
        ServerPlayer p = player(h);
        BlockPos far = new BlockPos(h.absolutePos(BlockPos.ZERO).getX() + 160000, 100, h.absolutePos(BlockPos.ZERO).getZ() + 160000);
        try {
            h.assertTrue(!h.getLevel().hasChunkAt(far), "Unloaded fixture unexpectedly loaded");
            p.moveTo(far.getX() + 0.5, far.getY(), far.getZ() + 0.5, 0, 0);
            Vec3 before = p.position(); Vec3 destination = SafeDodge.destination(p, 5);
            h.assertTrue(destination.equals(before) && !h.getLevel().hasChunkAt(far), "Dodge loaded an absent chunk");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void blockedAtContactStillGetsDodgeWindowWithoutUnsafeMovement(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h);
        for (int y = 1; y <= 3; y++) h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(8, y, 7)), Blocks.STONE.defaultBlockState());
        p.setPos(p.getX(), p.getY(), h.absolutePos(new BlockPos(8, 1, 8)).getZ() + p.getBbWidth() / 2.0);
        Vec3 before = p.position();
        try {
            var handle = EvasiveEffects.start(p, ParryOutcome.DODGE);
            h.assertTrue(handle != null && handle.isActive(), "Zero-distance safe dodge lost its immunity window");
            h.assertTrue(p.position().distanceTo(before) < 1.0E-4, "Contact dodge crossed wall");
            h.succeed();
        } finally { cleanup(p); }
    }

    public static final class DismountVeto {
        private final ServerPlayer player;
        DismountVeto(ServerPlayer player) { this.player = player; }
        @SubscribeEvent public void dismount(EntityMountEvent event) {
            if (event.isDismounting() && event.getEntityMounting() == player) event.setCanceled(true);
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void deniedDismountRetainsImmunityWithoutTeleportingAnAttachedPassenger(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); Boat boat = new Boat(EntityType.BOAT, h.getLevel());
        Vec3 at = p.position(); boat.moveTo(at.x, at.y, at.z);
        h.getLevel().addFreshEntity(boat);
        DismountVeto veto = new DismountVeto(p);
        try {
            h.assertTrue(p.startRiding(boat, true) && p.isPassenger(), "Mounted dodge fixture failed");
            Vec3 before = p.position(); NeoForge.EVENT_BUS.register(veto);
            var handle = EvasiveEffects.start(p, ParryOutcome.DODGE);
            h.assertTrue(handle != null && handle.isActive() && EvasiveEffects.isDodging(p), "Dismount veto lost the dodge window");
            h.assertTrue(p.isPassenger() && p.position().equals(before), "Dodge moved an attached passenger despite the dismount veto");
            h.assertTrue(!EvasiveEffects.isInternalMovement(p), "Internal teleport scope leaked after dodge start");
            h.succeed();
        } finally { NeoForge.EVENT_BUS.unregister(veto); p.stopRiding(); boat.discard(); cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void phaseKeepsBlockCollisionAndDoesNotAlterPersistentFlags(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); Vec3 before = p.position(); boolean priorInvulnerable = p.isInvulnerable();
        try {
            var handle = EvasiveEffects.start(p, ParryOutcome.PHASE);
            h.assertTrue(handle != null && EvasiveEffects.isPhased(p), "Phase did not activate");
            h.assertTrue(!p.noPhysics && p.isInvulnerable() == priorInvulnerable && p.position().equals(before), "Phase changed physical/persistent flags");
            h.assertTrue(h.getLevel().noCollision(p, p.getBoundingBox()), "Phase box is unexpectedly colliding");
            handle.stop(); handle.stop();
            h.assertTrue(!EvasiveEffects.isPhased(p) && !handle.isActive(), "Phase cleanup was not idempotent");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void phaseCancelsChargeAndUseBlocksActionsButAllowsWalking(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h);
        BlockPos block = h.absolutePos(new BlockPos(7, 1, 8));
        h.getLevel().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        try {
            ChargeManager.handle(p, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
            h.assertTrue(ChargeManager.isCharging(p), "Charge fixture did not start");
            p.startUsingItem(InteractionHand.OFF_HAND);
            h.assertTrue(p.isUsingItem(), "Item-use fixture did not start");
            var handle = EvasiveEffects.start(p, ParryOutcome.PHASE);
            h.assertTrue(handle != null && !ChargeManager.isCharging(p) && !p.isUsingItem(), "Phase retained charge or item use");
            ChargeManager.handle(p, new ChargeInputPayload(2, ChargeInputPayload.START, -1));
            h.assertTrue(!ChargeManager.isCharging(p) && !SwordSlashHandler.start(p, 3), "Phase allowed a new charged attack");
            p.startUsingItem(InteractionHand.OFF_HAND);
            h.assertTrue(!p.isUsingItem(), "Phase allowed item use to restart");
            // A pickaxe normally has vanilla controls, so denial must come from phase rather than sword mining rules.
            p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
            h.assertTrue(NeoForge.EVENT_BUS.post(new AttackEntityEvent(p, p)).isCanceled(), "Phase allowed a standard attack");
            h.assertTrue(NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(p, InteractionHand.MAIN_HAND)).isCanceled(), "Phase allowed ordinary item interaction");
            h.assertTrue(NeoForge.EVENT_BUS.post(new PlayerInteractEvent.LeftClickBlock(p, block, Direction.UP, PlayerInteractEvent.LeftClickBlock.Action.START)).isCanceled(), "Phase allowed mining input");
            h.assertTrue(NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(h.getLevel(), block, Blocks.STONE.defaultBlockState(), p)).isCanceled(), "Phase allowed actual block-break event");
            h.assertTrue(!p.gameMode.destroyBlock(block) && h.getLevel().getBlockState(block).is(Blocks.STONE), "Phase allowed server-side block removal");
            Vec3 before = p.position(); p.move(MoverType.SELF, new Vec3(0.25, 0, 0));
            near(h, p.getX(), before.x + 0.25, "Phase blocked normal horizontal movement");
            handle.stop();
            h.assertTrue(!NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(p, InteractionHand.MAIN_HAND)).isCanceled(), "Phase interaction gate survived effect end");
            h.assertTrue(p.gameMode.destroyBlock(block), "Ordinary tool block removal did not recover after phase");
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void phaseImmediatelyCancelsAnAlreadyReleasedSlash(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h);
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        try {
            h.assertTrue(SwordSlashHandler.start(p, 1) && SwordSlashHandler.isSlashing(p), "Slash fixture did not start");
            var handle = EvasiveEffects.start(p, ParryOutcome.PHASE);
            h.assertTrue(handle != null && !SwordSlashHandler.isSlashing(p), "Phase retained an already active slash sweep");
            h.succeed();
        } finally { SwordSlashHandler.cancel(p); cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void oldPlayerInstanceCannotClearReplacementEvasionWithSameUuid(GameTestHelper h) {
        floor(h); ServerPlayer old = player(h), replacement = player(h);
        replacement.setUUID(old.getUUID());
        try {
            var first = EvasiveEffects.start(old, ParryOutcome.PHASE);
            var second = EvasiveEffects.start(replacement, ParryOutcome.PHASE);
            h.assertTrue(first != null && second != null && !first.isActive() && second.isActive(), "Replacement did not own its distinct effect");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(old));
            EvasiveEffects.cancel(old);
            h.assertTrue(second.isActive() && EvasiveEffects.isPhased(replacement), "Stale player cleanup removed replacement state");
            h.assertTrue(!EvasiveEffects.immuneTo(old, old.damageSources().magic()), "Old entity inherited replacement immunity");
            h.succeed();
        } finally { cleanup(old); cleanup(replacement); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void phaseAndDodgeImmunityIncludesFallAndLavaButVoidIsConfigurable(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); var oldPhase = CombatConfig.PHASE_IMMUNE_VOID.get(); var oldDodge = CombatConfig.DODGE_IMMUNE_VOID.get();
        try {
            for (ParryOutcome outcome : new ParryOutcome[]{ParryOutcome.PHASE, ParryOutcome.DODGE}) {
                var handle = EvasiveEffects.start(p, outcome);
                h.assertTrue(handle != null && EvasiveEffects.immuneTo(p, p.damageSources().fall())
                        && EvasiveEffects.immuneTo(p, p.damageSources().lava()) && EvasiveEffects.immuneTo(p, p.damageSources().magic()),
                        "Trigger exclusion was incorrectly reused as immunity exclusion");
                h.assertTrue(!EvasiveEffects.immuneTo(p, p.damageSources().fellOutOfWorld()), "Default void immunity changed");
                if (outcome == ParryOutcome.PHASE) CombatConfig.PHASE_IMMUNE_VOID.set(true); else CombatConfig.DODGE_IMMUNE_VOID.set(true);
                h.assertTrue(EvasiveEffects.immuneTo(p, p.damageSources().fellOutOfWorld()), "Void configuration was ignored");
                handle.stop();
            }
            h.succeed();
        } finally { CombatConfig.PHASE_IMMUNE_VOID.set(oldPhase); CombatConfig.DODGE_IMMUNE_VOID.set(oldDodge); cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void actualDamageAndAbsorptionAreProtectedOnlyDuringEvasion(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h);
        try {
            p.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(20);
            for (ParryOutcome outcome : new ParryOutcome[]{ParryOutcome.PHASE, ParryOutcome.DODGE}) {
                p.setHealth(100); p.setAbsorptionAmount(10);
                var handle = EvasiveEffects.start(p, outcome);
                h.assertTrue(handle != null && handle.isActive(), "Actual immunity fixture did not start");
                for (var source : new net.minecraft.world.damagesource.DamageSource[]{p.damageSources().magic(), p.damageSources().fall(), p.damageSources().lava()}) {
                    p.invulnerableTime = 0;
                    h.assertTrue(!p.hurt(source, 5), "Active evasion accepted standard hurt");
                    near(h, p.getHealth(), 100, "Active evasion lost health");
                    near(h, p.getAbsorptionAmount(), 10, "Active evasion consumed absorption");
                }
                p.invulnerableTime = 0; p.setAbsorptionAmount(0);
                p.hurt(p.damageSources().fellOutOfWorld(), 5);
                near(h, p.getHealth(), 95, "Default void exception was not applied to actual hurt");
                handle.stop(); p.invulnerableTime = 0;
                p.hurt(p.damageSources().magic(), 5);
                near(h, p.getHealth(), 90, "Immunity survived actual effect end");
            }
            h.succeed();
        } finally { cleanup(p); }
    }

    @GameTest(template = ARENA, timeoutTicks = 80)
    public static void phaseExpiresAtExactlySixtyGameTicks(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); var handle = EvasiveEffects.start(p, ParryOutcome.PHASE);
        h.assertTrue(handle != null && handle.remainingTicks() == 60, "Initial phase duration wrong");
        h.runAfterDelay(59, () -> h.assertTrue(handle.isActive() && handle.remainingTicks() == 1, "Phase ended before tick60"));
        h.runAfterDelay(60, () -> {
            try { h.assertTrue(!handle.isActive() && !EvasiveEffects.isPhased(p), "Phase survived tick60"); h.succeed(); }
            finally { cleanup(p); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 30)
    public static void dodgeExpiresAtExactlyTenGameTicks(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h); var handle = EvasiveEffects.start(p, ParryOutcome.DODGE);
        h.assertTrue(handle != null && handle.remainingTicks() == 10, "Initial dodge duration wrong");
        h.runAfterDelay(9, () -> h.assertTrue(handle.isActive() && handle.remainingTicks() == 1, "Dodge ended before tick10"));
        h.runAfterDelay(10, () -> {
            try { h.assertTrue(!handle.isActive() && !EvasiveEffects.isDodging(p), "Dodge survived tick10"); h.succeed(); }
            finally { cleanup(p); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void logoutClearsRealEvasionAndOrdinaryDamageReturns(GameTestHelper h) {
        floor(h); ServerPlayer p = player(h);
        try {
            var handle = EvasiveEffects.start(p, ParryOutcome.PHASE);
            h.assertTrue(handle != null && EvasiveEffects.immuneTo(p, p.damageSources().magic()), "Phase fixture did not activate");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(p));
            h.assertTrue(!handle.isActive() && !EvasiveEffects.isPhased(p) && !EvasiveEffects.immuneTo(p, p.damageSources().magic()), "Logout retained evasion immunity");
            p.invulnerableTime = 0; p.hurt(p.damageSources().magic(), 5);
            near(h, p.getHealth(), 95, "Ordinary damage did not return after cleanup");
            h.succeed();
        } finally { cleanup(p); }
    }
    private StageFiveEvasionGameTests() {}
}
