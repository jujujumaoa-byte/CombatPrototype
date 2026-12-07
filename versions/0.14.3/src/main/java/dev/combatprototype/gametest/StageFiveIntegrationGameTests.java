package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.KnockbackWallCollision;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.BuiltinDefenseEffects;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.network.ParryInputPayload;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual effect providers and real player damage/teleport/packet paths, with only outbound transport stubbed. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveIntegrationGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final class Fixture implements AutoCloseable {
        final ServerPlayer player;
        final ResourceLocation provider;
        Fixture(GameTestHelper h) {
            player = StageFiveEvasionGameTests.player(h);
            provider = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "gametest/real_effect/" + player.getUUID());
            ParryEffects.register(provider, new ParryEffects.Provider() {
                @Override public boolean supports(ServerPlayer p, ParryOutcome outcome) { return p == player; }
                @Override public ParryEffects.RunningEffect start(ServerPlayer p, ParryOutcome outcome) {
                    return BuiltinDefenseEffects.activate(p, outcome);
                }
            });
        }
        void press(long token) {
            ParryManager.handle(player, new ParryInputPayload(token, ParryInputPayload.PRESS, ParryManager.clock(player)));
        }
        @Override public void close() {
            EntityFreezeManager.clear(player);
            StageFiveEvasionGameTests.cleanup(player);
            ParryEffects.unregister(provider);
        }
    }
    private static void near(GameTestHelper h, double actual, double expected, String message) {
        h.assertTrue(Math.abs(actual - expected) < 1.0E-4, message + ": " + actual + " expected " + expected);
    }

    @GameTest(template = ARENA, timeoutTicks = 70)
    public static void realPhaseParryRemainsImmuneThenRightPressStartsCooldownWithoutReopening(GameTestHelper h) {
        Fixture f = new Fixture(h); f.press(1);
        h.runAfterDelay(5, () -> {
            try {
                h.assertTrue(!f.player.hurt(f.player.damageSources().magic(), 5), "Successful actual phase parry returned hurt");
                h.assertTrue(EvasiveEffects.isPhased(f.player), "Phase provider did not activate");
                near(h, f.player.getHealth(), 100, "Initial phase parry lost health");
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.ACTIVE, "Phase was not committed");
                f.player.invulnerableTime = 0;
                f.player.hurt(f.player.damageSources().fall(), 20);
                near(h, f.player.getHealth(), 100, "Active phase failed to protect fall damage");
                f.player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
                f.press(2);
                h.assertTrue(!EvasiveEffects.isPhased(f.player), "Independent cancel press failed with a tool in hand");
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.COOLDOWN, "Cancel press reopened a window");
                h.assertTrue(ParryManager.timeline(f.player).cooldownRemaining(ParryManager.clock(f.player)) == 150, "Success cooldown did not begin at actual stop");
                f.press(2);
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.COOLDOWN, "Replay reopened phase");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 40)
    public static void lateTierActuallyDodgesAndCooldownBeginsOnlyAtTenTickEnd(GameTestHelper h) {
        Fixture f = new Fixture(h); Vec3 before = f.player.position(); f.press(1);
        h.runAfterDelay(14, () -> {
            try {
                f.player.hurt(f.player.damageSources().magic(), 5);
                h.assertTrue(EvasiveEffects.isDodging(f.player), "Late tier did not start real dodge");
                near(h, f.player.getZ(), before.z - 3, "Parry did not execute actual safe teleport");
                near(h, f.player.getHealth(), 100, "Dodge's activating hit was not canceled");
                h.assertTrue(ParryManager.timeline(f.player).state() == ParryTimeline.State.ACTIVE, "Dodge prematurely started cooldown");
            } catch (RuntimeException | Error e) { f.close(); throw e; }
        });
        h.runAfterDelay(23, () -> {
            try { h.assertTrue(EvasiveEffects.isDodging(f.player), "Dodge ended before ten ticks"); }
            catch (RuntimeException | Error e) { f.close(); throw e; }
        });
        h.runAfterDelay(24, () -> {
            try {
                h.assertTrue(!EvasiveEffects.isDodging(f.player), "Dodge exceeded ten ticks");
            } catch (RuntimeException | Error e) { f.close(); throw e; }
        });
        h.runAfterDelay(25, () -> {
            try {
                var timeline = ParryManager.timeline(f.player);
                h.assertTrue(timeline.state() == ParryTimeline.State.COOLDOWN, "Actual natural dodge end did not enter cooldown");
                h.assertTrue(timeline.cooldownRemaining(ParryManager.clock(f.player)) == 99, "Cooldown began before or after the actual ten-tick end");
                h.succeed();
            } finally { f.close(); }
        });
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void fallAtFirstTierStartsRealDodgeWithoutFreezingTheWorld(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            Vec3 before = f.player.position(); f.press(1);
            f.player.hurt(f.player.damageSources().fall(), 20);
            h.assertTrue(EvasiveEffects.isDodging(f.player) && !TimeStopManager.isOwnerActive(f.player), "Fall wrongly started time stop");
            near(h, f.player.getZ(), before.z - 3, "Fall parry did not move backwards");
            near(h, f.player.getHealth(), 100, "Fall parry lost health");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_integration_immunity", timeoutTicks = 20)
    public static void ownForcedHealthDamageRespectsRealSkillImmunityAndFrozenAttackerGate(GameTestHelper h) {
        try (Fixture target = new Fixture(h); Fixture attacker = new Fixture(h)) {
            var phase = EvasiveEffects.start(target.player, ParryOutcome.PHASE);
            h.assertTrue(!ForcedHealthDamage.apply(attacker.player, ForcedHealthDamage.resolve(target.player), 100), "Direct health write bypassed phase");
            near(h, target.player.getHealth(), 100, "Phase target health changed"); phase.stop();
            var time = TimeStopManager.start(target.player);
            h.assertTrue(time != null, "Time stop failed");
            h.assertTrue(!target.player.hurt(target.player.damageSources().fellOutOfWorld(), 100), "Time stop failed its full void immunity");
            near(h, target.player.getHealth(), 100, "Time stop owner lost void health");
            h.assertTrue(!ForcedHealthDamage.apply(attacker.player, ForcedHealthDamage.resolve(target.player), 100), "Frozen attacker or time-stop immunity was bypassed");
            time.stop();
            var attackingPhase = EvasiveEffects.start(attacker.player, ParryOutcome.PHASE);
            h.assertTrue(!ForcedHealthDamage.apply(attacker.player, ForcedHealthDamage.resolve(target.player), 5), "Phased attacker bypassed action restriction");
            attackingPhase.stop();
            UUID source = UUID.randomUUID(); EntityFreezeManager.addSource(attacker.player, source);
            h.assertTrue(!ForcedHealthDamage.apply(attacker.player, ForcedHealthDamage.resolve(target.player), 5), "Frozen attacker bypassed action restriction");
            EntityFreezeManager.removeSource(attacker.player, source);
            h.assertTrue(ForcedHealthDamage.apply(attacker.player, ForcedHealthDamage.resolve(target.player), 5), "Thaw retained attack restriction");
            near(h, target.player.getHealth(), 95, "Thawed legal direct health attack failed");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 20)
    public static void frozenPlayerMovementPacketCannotMoveOrTurnButThawKeepsConnection(GameTestHelper h) {
        try (Fixture f = new Fixture(h)) {
            UUID source = UUID.randomUUID(); Vec3 anchor = f.player.position();
            EntityFreezeManager.addSource(f.player, source);
            f.player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(anchor.x + 3, anchor.y + 1, anchor.z + 2, 75, 30, true));
            near(h, f.player.position().distanceTo(anchor), 0, "Frozen movement packet changed position");
            near(h, f.player.getYRot(), 0, "Frozen movement packet changed yaw");
            EntityFreezeManager.removeSource(f.player, source);
            h.assertTrue(f.player.connection != null && !EntityFreezeManager.isFrozen(f.player), "Thaw destroyed connection or retained freeze");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, timeoutTicks = 80)
    public static void punchWallProvenanceSurvivesMoreThanFortyFrozenWorldTicks(GameTestHelper h) {
        Fixture f = new Fixture(h);
        Cow cow = new Cow(EntityType.COW, h.getLevel()); cow.setNoAi(true); cow.setNoGravity(true);
        Vec3 start = h.absoluteVec(new Vec3(8.5, 1, 8.5)); cow.moveTo(start.x, start.y, start.z);
        h.getLevel().addFreshEntity(cow);
        for (int x = 7; x <= 9; x++) for (int y = 1; y <= 3; y++)
            h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, y, 11)), Blocks.STONE.defaultBlockState());
        cow.setDeltaMovement(0, 0, 1.5); KnockbackWallCollision.track(f.player, cow);
        UUID source = UUID.randomUUID(); EntityFreezeManager.addSource(cow, source);
        h.runAfterDelay(55, () -> {
            try {
                h.assertTrue(KnockbackWallCollision.isTracked(cow), "Freeze consumed punch-attributed flight lifetime");
                near(h, cow.position().distanceTo(start), 0, "Frozen target moved");
                EntityFreezeManager.removeSource(cow, source);
                cow.move(MoverType.SELF, new Vec3(0, 0, 4));
                h.assertTrue(StunManager.isStunned(cow), "Resumed punch flight did not stun on actual wall collision");
                h.succeed();
            } finally { EntityFreezeManager.clear(cow); cow.discard(); f.close(); }
        });
    }
    private StageFiveIntegrationGameTests() {}
}
