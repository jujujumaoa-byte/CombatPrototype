package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.attack.BlackFlashReward;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.charge.ChargeManager;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.defense.EvasiveEffects;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.ParryManager;
import dev.combatprototype.defense.ParryOutcome;
import dev.combatprototype.defense.ParryTimeline;
import dev.combatprototype.defense.PerfectDodgePunch;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.defense.TimeStopManager;
import dev.combatprototype.defense.TimeStopOrdinaryAttack;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.ParryInputPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class V013ExperienceGameTests {
    private static final String ARENA = "stage_two_arena";

    @GameTest(template = ARENA, batch = "v0135_failed_grab", timeoutTicks = 42)
    public static void v0135FailedEmptyHandPairLeavesNoOrdinaryFallback(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        // In the ordinary volume, but outside the narrow double-press grab ray.
        f.target.setPos(f.target.position().add(1.1, 0, 0));
        f.startTimeStop();
        f.doubleTap();
        h.assertTrue(TimeStopManager.isOwnerActive(f.player), "Failed pair ended time stop");
        h.assertTrue(!TimeStopOrdinaryAttack.isWaiting(f.player), "Failed pair left an ordinary attack pending");
        f.after(19, () -> {
            near(h, f.target.getHealth(), 100, "Failed pair applied the ordinary hit early");
            h.assertTrue(f.attackEvents == 0, "Early attack dispatched the permission event");
        });
        f.after(21, () -> { try {
            near(h, f.target.getHealth(), 100, "Failed pair dealt damage after the ordinary attack deadline");
            h.assertTrue(f.attackEvents == 0 && f.events.isEmpty(), "Failed pair dispatched an attack permission or grab event");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v0135_late_release", timeoutTicks = 48)
    public static void v0135DelayStartsAtTheReleaseAndDuplicatePacketsDoNotRestartIt(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        f.startTimeStop();
        f.input(1, ChargeInputPayload.START);
        f.after(9, () -> f.input(1, ChargeInputPayload.RELEASE));
        f.after(17, () -> f.input(1, ChargeInputPayload.RELEASE));
        f.after(28, () -> near(h, f.target.getHealth(), 100, "Deadline ran from press or used the duplicate release"));
        f.after(30, () -> { try {
            h.assertTrue(f.target.getHealth() < 100 && f.attackEvents == 1, "Original release did not settle once");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v0135_native_item", timeoutTicks = 48)
    public static void v0135NativeItemClickDefersDamageAndSwingAndStopEndDropsIt(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var player = f.player;
        f.startTimeStop();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        player.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(f.target, false));
        player.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
        h.assertTrue(!player.swinging && f.attackEvents == 0 && TimeStopOrdinaryAttack.isWaiting(player),
                "Native attack leaked swing or performed a hit immediately");
        f.after(19, () -> near(h, f.target.getHealth(), 100, "Native item hit early"));
        f.after(21, () -> {
            h.assertTrue(f.target.getHealth() < 100 && f.attackEvents == 1, "Native fallback did not deal one hit");
            f.input(1, ChargeInputPayload.START);
            f.input(1, ChargeInputPayload.RELEASE);
            h.assertTrue(TimeStopOrdinaryAttack.isWaiting(player), "Modified client route did not buffer a non-charge item");
            ParryManager.cancel(player);
            h.assertTrue(!TimeStopOrdinaryAttack.isWaiting(player), "Stop end did not clear a queued native attack");
        });
        f.after(43, () -> { try {
            h.assertTrue(f.attackEvents == 1, "Ended time stop let a native attack escape");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v0135_susanoo_veto", timeoutTicks = 41)
    public static void v0135VetoedSwordGrabKeepsTimeStopWithoutOrdinaryFallback(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var player = f.player;
        var channel = NextSkillGameTests.derivedChannel(player);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        f.target.setNoGravity(false);
        f.startTimeStop();
        Consumer<EntityTeleportEvent> veto = event -> {
            if (event.getEntity() == f.target) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(veto);
        try { f.doubleTap(); }
        finally { NeoForge.EVENT_BUS.unregister(veto); }
        h.assertTrue(TimeStopManager.isOwnerActive(player) && EntityFreezeManager.isFrozen(f.target)
                && !f.target.isNoGravity() && !SusanooManager.isActorActive(player) && SlashCooldown.remaining(player) == 0,
                "Vetoed grab thawed the target or consumed its original state");
        h.assertTrue(f.attackEvents == 1, "Vetoed grab did not check target permission exactly once");
        h.assertTrue(!TimeStopOrdinaryAttack.isWaiting(player), "Vetoed grab left an ordinary sword attack pending");
        f.after(19, () -> near(h, f.target.getHealth(), 100, "Vetoed grab executed the ordinary sword early"));
        f.after(21, () -> { try {
            near(h, f.target.getHealth(), 100, "Vetoed grab dealt damage after the ordinary attack deadline");
            h.assertTrue(f.attackEvents == 1 && !TimeStopOrdinaryAttack.isWaiting(player),
                    "Vetoed grab replayed the ordinary sword attack");
            h.succeed();
        } finally { f.close(); channel.finishAndReleaseAll(); } });
    }

    @GameTest(template = ARENA, batch = "v0135_phase_collision", timeoutTicks = 24)
    public static void v0135PhaseSkipsPushAndRealProjectilesButKeepsSolidBlocks(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            var player = f.player;
            h.getLevel().addNewPlayer(player);
            h.assertTrue(h.getLevel().getEntity(player.getId()) == player, "Player must be indexed for real projectile rays");
            var mob = f.mob(.48, 0, 0);
            var rearTarget = f.mob(0, 0, 2);
            var phase = EvasiveEffects.start(player, ParryOutcome.PHASE);
            h.assertTrue(phase != null && !player.isPushable() && !player.canBeHitByProjectile(), "Phase collision filters were not active");
            player.push(mob);
            mob.push(player);
            near(h, player.getDeltaMovement().length(), 0, "Phased player was pushed");
            near(h, mob.getDeltaMovement().length(), 0, "Phased player pushed a mob");
            float health = player.getHealth();
            for (var type : List.of(EntityType.ARROW, EntityType.TRIDENT)) {
                rearTarget.invulnerableTime = 0;
                float before = rearTarget.getHealth();
                var arrow = fireThroughPlayer(h, player, mob, type.create(h.getLevel()));
                h.assertTrue(rearTarget.getHealth() < before && player.getHealth() == health
                        && player.getDeltaMovement().lengthSqr() == 0, "Projectile " + type + " did not pass through to the target behind: "
                        + rearTarget.getHealth() + " / " + before + "; player " + player.getHealth() + " / " + health);
                arrow.discard();
            }
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(8, y, 5), Blocks.STONE);
            player.move(MoverType.SELF, new Vec3(0, 0, 3));
            h.assertTrue(player.getBoundingBox().maxZ <= h.absolutePos(new BlockPos(8, 1, 5)).getZ() + 1.0E-6,
                    "Phase crossed a real wall");
            phase.stop();
            player.setPos(f.at);
            h.assertTrue(player.isPushable() && player.canBeHitByProjectile(), "Cancellation failed to restore vanilla eligibility");
            mob.push(player);
            h.assertTrue(player.getDeltaMovement().horizontalDistanceSqr() > 0, "Ordinary pushing did not recover");
            for (var type : List.of(EntityType.ARROW, EntityType.TRIDENT)) {
                player.invulnerableTime = 0;
                float before = player.getHealth();
                var arrow = fireThroughPlayer(h, player, mob, type.create(h.getLevel()));
                h.assertTrue(player.getHealth() < before, "Restored player failed to take the actual projectile hit");
                arrow.discard();
            }
            h.succeed();
        }
    }

    private static AbstractArrow fireThroughPlayer(GameTestHelper h, ServerPlayer player, net.minecraft.world.entity.LivingEntity owner, AbstractArrow arrow) {
        arrow.setOwner(owner);
        arrow.setPos(player.getX(), player.getY() + 1.2, player.getZ() - 1.2);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(0, 0, 3.6);
        h.getLevel().addFreshEntity(arrow);
        arrow.tick();
        return arrow;
    }

    @GameTest(template = ARENA, batch = "v0135_gravity_unload", timeoutTicks = 32)
    public static void v0135SusanooRestoresGravityOnUnloadDeathAndEquipmentInterrupt(GameTestHelper h) {
        try (var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE)) {
            var channel = NextSkillGameTests.derivedChannel(f.player);
            try {
            var player = f.player;
            var level = h.getLevel();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var sword = player.getMainHandItem();
            f.target.setNoGravity(false);
            f.startTimeStop();
            f.doubleTap();
            h.assertTrue(SusanooManager.isActorActive(player) && f.target.isNoGravity(), "The first held body was not suspended");
            f.target.setRemoved(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(!SusanooManager.isActorActive(player) && !f.target.isNoGravity() && !StunManager.hasControlLease(f.target),
                    "Unload retained gravity or control ownership");

            var replacement = EntityType.ZOMBIE.create(level);
            replacement.setUUID(f.target.getUUID());
            replacement.setPos(player.position().add(0, 0, 2));
            replacement.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(100);
            replacement.setHealth(100);
            replacement.setNoAi(true);
            h.assertTrue(level.addFreshEntity(replacement), "Reloaded test body could not reuse the target UUID");
            try {
                startSwordHold(player, 3);
                h.assertTrue(SusanooManager.isActorActive(player) && replacement.isNoGravity(), "Unloaded grab polluted the next hold");
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                SusanooManager.tick(new net.neoforged.neoforge.event.tick.ServerTickEvent.Post(() -> true, level.getServer()));
                h.assertTrue(!SusanooManager.isActorActive(player) && !replacement.isNoGravity(), "Equipment interruption leaked gravity");

                player.setItemInHand(InteractionHand.MAIN_HAND, sword);
                replacement.setPos(player.position().add(0, 0, 2));
                replacement.setNoGravity(true);
                replacement.invulnerableTime = 0;
                startSwordHold(player, 5);
                h.assertTrue(SusanooManager.isActorActive(player)
                        && replacement.saveWithoutId(new net.minecraft.nbt.CompoundTag()).getBoolean("NoGravity"),
                        "Native no-gravity was lost while saving a grabbed entity");
                replacement.kill();
                h.assertTrue(!SusanooManager.isActorActive(player) && replacement.isNoGravity(), "Death failed to release the hold's exact gravity state");
                h.succeed();
            } finally { replacement.discard(); }
            } finally { channel.finishAndReleaseAll(); }
        }
    }

    private static void startSwordHold(ServerPlayer player, long token) {
        var stop = TimeStopManager.start(player);
        if (stop == null) throw new IllegalStateException("Could not start test time stop");
        long now = System.nanoTime();
        ChargeManager.handle(player, new ChargeInputPayload(token, ChargeInputPayload.START, -1), now);
        ChargeManager.handle(player, new ChargeInputPayload(token, ChargeInputPayload.RELEASE, -1), now + 1);
        ChargeManager.handle(player, new ChargeInputPayload(token + 1, ChargeInputPayload.START, -1), now + 2);
        ChargeManager.handle(player, new ChargeInputPayload(token + 1, ChargeInputPayload.RELEASE, -1), now + 3);
    }

    @GameTest(template = ARENA, batch = "v0135_retreat_directions", timeoutTicks = 21)
    public static void v0135RetreatUsesNormalizedInputAndRecentServerMovement(GameTestHelper h) {
        try (var f = new StageEightPunchGameTests.Fixture(h)) {
            for (var input : List.of(new Vec3(0, 0, 1), new Vec3(0, 0, -1), new Vec3(1, 0, 0),
                    new Vec3(-1, 0, 0), new Vec3(1, 0, 1), Vec3.ZERO)) {
                var player = StageFiveEvasionGameTests.player(h);
                try {
                    player.setPos(f.at.add(0, 0, 3));
                    h.getLevel().addNewPlayer(player);
                    moveInput(player, input);
                    // A view change can follow the movement packet without setting a new movement direction.
                    player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Rot(180, 0, true));
                    var before = player.position();
                    var effect = EvasiveEffects.start(player, ParryOutcome.DODGE);
                    var expected = input.equals(Vec3.ZERO) ? new Vec3(0, 0, 3) : input.normalize().scale(3);
                    near(h, player.position().distanceTo(before.add(expected)), 0, "Incorrect direction or range for " + input);
                    effect.stop();
                } finally { StageFiveEvasionGameTests.cleanup(player); }
            }
            h.succeed();
        }
    }

    private static void moveInput(ServerPlayer player, Vec3 input) {
        var target = player.position().add(input.scale(.08));
        player.connection.resetPosition();
        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(target.x, target.y, target.z, true));
    }

    @GameTest(template = ARENA, batch = "v0135_retreat_attacker", timeoutTicks = 38)
    public static void v0135ThirdTierStunsOnlyTheTriggerAndKeepsTenTickImmunity(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        h.getLevel().addNewPlayer(player);
        var attacker = f.mob(2, 0, -2);
        var bystander = f.mob(2, 0, 0);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test/v0135_parry/" + player.getUUID());
        ParryEffects.register(id, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer p, ParryOutcome outcome) { return p == player; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer p, ParryOutcome outcome) { return EvasiveEffects.start(p, outcome); }
        });
        ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player), 0, 1, 0));
        h.runAfterDelay(14, () -> {
            try {
                moveInput(player, new Vec3(-1, 0, 0));
                Vec3 before = player.position();
                player.invulnerableTime = 0;
                float health = player.getHealth();
                player.hurt(player.damageSources().mobAttack(attacker), 5);
                near(h, player.getHealth(), health, "Trigger should have been parried");
                near(h, player.getX() - before.x, -3, "Live parry ignored current movement");
                near(h, player.getZ() - before.z, 0, "Movement at parry press incorrectly took precedence");
                h.assertTrue(StunManager.remainingTicks(attacker) == 10 && !StunManager.isStunned(bystander),
                        "Wrong stun duration or nearby target was stunned");
            } finally { ParryEffects.unregister(id); }
        });
        h.runAfterDelay(23, () -> h.assertTrue(EvasiveEffects.isDodging(player), "Dodge immunity ended before tick 10"));
        h.runAfterDelay(25, () -> { try {
            h.assertTrue(!EvasiveEffects.isDodging(player) && !StunManager.isStunned(attacker), "Dodge or stun survived its deadline");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v0135_retreat_stop", timeoutTicks = 35)
    public static void v0135StandingAtImpactDoesNotReuseMovementFromParryPress(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var player = f.player;
        h.getLevel().addNewPlayer(player);
        var attacker = f.mob(2, 0, -2);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "test/v0135_stale_motion/" + player.getUUID());
        ParryEffects.register(id, new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer p, ParryOutcome outcome) { return p == player; }
            @Override public ParryEffects.RunningEffect start(ServerPlayer p, ParryOutcome outcome) { return EvasiveEffects.start(p, outcome); }
        });
        moveInput(player, new Vec3(1, 0, 0));
        ParryManager.handle(player, new ParryInputPayload(1, ParryInputPayload.PRESS, ParryManager.clock(player), 0, 0, 1));
        h.runAfterDelay(14, () -> {
            try {
                Vec3 before = player.position();
                player.invulnerableTime = 0;
                player.hurt(player.damageSources().mobAttack(attacker), 5);
                near(h, player.getX() - before.x, 0, "Retreat reused old sideways movement");
                near(h, player.getZ() - before.z, -3, "Stationary retreat did not go backwards");
                h.succeed();
            } finally { ParryEffects.unregister(id); f.close(); }
        });
    }

    @GameTest(template = ARENA, batch = "v0135_reward_punch", timeoutTicks = 36)
    public static void v0135PerfectDodgeRewardSurvivesCancelAndBaseDamageIgnoresBlackFlash(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var attacker = f.mob(2, 0, -2);
        var target = f.mob(0, 0, 2);
        // Establish a real existing black-flash buff before the dodge. Use a separate temporary target.
        var flashTarget = f.mob(0, 0, 1.4);
        target.setPos(target.position().add(6, 0, 0));
        f.flash();
        flashTarget.discard();
        h.assertTrue(BlackFlashReward.remaining(p) > 0, "Black-flash bonus fixture missing");
        p.setHealth(55);
        reward(f, attacker);
        target.setPos(p.position().add(0, 0, 1.5)); // This case concerns the reward, not passing this punch target.
        h.assertTrue(PerfectDodgePunch.remaining(p) == 80, "Reward is not exactly 80 ticks");
        var events = new ArrayList<ChargedAttackReleasedEvent>();
        Consumer<ChargedAttackReleasedEvent> listener = e -> { if (e.player() == p) events.add(e); };
        NeoForge.EVENT_BUS.addListener(listener);
        h.runAfterDelay(3, () -> {
            input(p, 1, ChargeInputPayload.START);
            input(p, 1, ChargeInputPayload.CANCEL);
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            input(p, 2, ChargeInputPayload.START);
            input(p, 2, ChargeInputPayload.CANCEL);
            p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            h.assertTrue(PerfectDodgePunch.remaining(p) == 77 && events.isEmpty(), "Charge/cancel or equipment consumed the reward");
            input(p, 3, ChargeInputPayload.START);
            input(p, 3, ChargeInputPayload.RELEASE);
            h.assertTrue(PerfectDodgePunch.remaining(p) == 77, "Release consumed it before actual attack");
        });
        h.runAfterDelay(8, () -> { try {
            h.assertTrue(events.size() == 1 && events.getFirst().source() == ChargedAttackReleasedEvent.Source.PERFECT_DODGE
                    && events.getFirst().chargedTicks() == ChargeManager.threshold(dev.combatprototype.state.ChargeKind.PUNCH)
                    && !events.getFirst().blackFlash() && PerfectDodgePunch.remaining(p) == 0, "Rewarded strike emitted wrong source or count");
            // Preserve the already existing perfect-counterattack bonus while excluding all black-flash bonuses.
            near(h, target.getHealth(), 100 - dev.combatprototype.config.CombatConfig.PUNCH_DAMAGE.get()
                    - dev.combatprototype.config.CombatConfig.PERFECT_BONUS_DAMAGE.get(), "Rewarded punch damage");
            near(h, p.getHealth(), 55, "Rewarded punch healed like black flash");
            h.assertTrue(StunManager.isStunned(target) && target.getDeltaMovement().horizontalDistanceSqr() > 0, "Charged punch lost stun or knockback");
            h.succeed();
        } finally { NeoForge.EVENT_BUS.unregister(listener); f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v0135_reward_expiry", timeoutTicks = 105)
    public static void v0135PerfectDodgeRewardExpiresAndTapIsOrdinaryAgain(GameTestHelper h) {
        var f = new StageEightPunchGameTests.Fixture(h);
        var p = f.player;
        var attacker = f.mob(2, 0, -2);
        reward(f, attacker);
        var target = f.mob(0, 0, 2.5); // Same post-dodge reach as the former half-block step.
        h.runAfterDelay(79, () -> h.assertTrue(PerfectDodgePunch.remaining(p) == 1, "Reward expired before tick 80"));
        h.runAfterDelay(80, () -> {
            h.assertTrue(PerfectDodgePunch.remaining(p) == 0, "Reward persisted at tick 80");
            input(p, 1, ChargeInputPayload.START);
            input(p, 1, ChargeInputPayload.RELEASE);
        });
        h.runAfterDelay(86, () -> { try {
            h.assertTrue(target.getHealth() < 100 && target.getHealth() > 98, "Expired reward changed ordinary punch damage");
            h.succeed();
        } finally { f.close(); } });
    }

    private static void reward(StageEightPunchGameTests.Fixture f, net.minecraft.world.entity.LivingEntity attacker) {
        var p = f.player;
        long now = ParryManager.clock(p);
        var timeline = ParryManager.timeline(p);
        timeline.pressAt(1, now - 31, now);
        timeline.advance(now);
        ParryManager.handle(p, new ParryInputPayload(2, ParryInputPayload.COOLDOWN_PRESS, now, 0, 1, 0));
        p.invulnerableTime = 0;
        f.h.assertTrue(!p.hurt(p.damageSources().mobAttack(attacker), 5), "Did not intercept a real hit during micro dodge");
    }

    private static void input(ServerPlayer p, long token, byte action) {
        ChargeManager.handle(p, new ChargeInputPayload(token, action, -1));
    }

    private static void near(GameTestHelper h, double actual, double expected, String message) {
        StageEightPunchGameTests.near(h, actual, expected, message);
    }

    private V013ExperienceGameTests() {}
}
