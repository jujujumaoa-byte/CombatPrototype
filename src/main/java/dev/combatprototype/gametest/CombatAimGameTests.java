package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.aim.AimGeometry;
import dev.combatprototype.aim.AimedActions;
import dev.combatprototype.aim.CombatAim;
import dev.combatprototype.aim.TargetLock;
import dev.combatprototype.attack.ChargedAttackReleasedEvent;
import dev.combatprototype.attack.SwordSlashHandler;
import dev.combatprototype.defense.DomainSkills;
import dev.combatprototype.defense.SusanooManager;
import dev.combatprototype.network.ChargeInputPayload;
import dev.combatprototype.network.CombatAimInputPayload;
import dev.combatprototype.network.DerivedSkillInputPayload;
import dev.combatprototype.network.SlashAimPayload;
import dev.combatprototype.network.TargetLockInputPayload;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class CombatAimGameTests {
    private static final String ARENA = "stage_two_arena";

    private static AimGeometry.View shoulder(StageSevenGrabGameTests.Fixture f, Vec3 offset) {
        Vec3 eye = f.player.getEyePosition();
        Vec3 point = f.target.getBoundingBox().getCenter().add(0, .4, 0);
        return AimGeometry.View.from(point.subtract(eye.add(offset)), offset);
    }

    private static void send(ServerPlayer p, AimGeometry.View view, long sequence, CustomPacketPayload input) {
        AimedActions.receive(p, new CombatAimInputPayload(sequence, p.level().dimension().location(), p.getId(), view, input), System.nanoTime());
    }

    @GameTest(template = ARENA, batch = "v014_aim_ordinary", timeoutTicks = 36)
    public static void offsetCameraAimsOrdinaryPunchWithoutTurningPlayer(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        p.setYRot(180);
        var view = shoulder(f, new Vec3(2, 0, -2));
        h.assertTrue(Math.abs(view.yaw()) > 20, "Fixture did not offset the camera enough to require convergence from the eye");
        send(p, view, 1, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
        send(p, view, 2, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1));
        f.after(7, () -> {
            h.assertTrue(f.target.getHealth() < 100, "The crosshair aim was lost during ordinary attack windup");
            h.assertTrue(Math.abs(Mth.wrapDegrees(p.getYRot() - 180)) < .01, "Aimed attack changed the player's physical yaw");
            f.target.invulnerableTime = 0;
            f.target.setHealth(100);
            send(p, view, 1, new ChargeInputPayload(2, ChargeInputPayload.START, -1));
            send(p, view, 2, new ChargeInputPayload(2, ChargeInputPayload.RELEASE, f.target.getId()));
        });
        f.after(15, () -> { try {
            h.assertTrue(f.target.getHealth() == 100, "A stale viewport packet initiated an attack with a new inner token");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v014_aim_wall", timeoutTicks = 25)
    public static void shoulderViewCannotLockOrPunchAroundSolidWall(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var wall = BlockPos.containing(p.position().add(0, 0, 1));
        h.getLevel().setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
        var view = shoulder(f, new Vec3(3, 0, 0));
        var camera = AimGeometry.cameraOrigin(p, view);
        h.assertTrue(camera != null && AimGeometry.crosshair(p, camera, view.look()).entity() == f.target,
                "Fixture must expose the target from the shoulder while blocking the player eye");
        TargetLock.handle(p, new TargetLockInputPayload(1, p.level().dimension().location(), p.getId(), f.target.getId(),
                f.target.getUUID(), view));
        h.assertTrue(TargetLock.target(p) == null, "Server allowed a new lock from behind a solid wall");
        send(p, view, 1, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
        send(p, view, 2, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, f.target.getId()));
        f.after(8, () -> { try {
            h.assertTrue(f.target.getHealth() == 100, "Ordinary melee bypassed the wall from the offset camera");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v014_aim_garden", timeoutTicks = 36)
    public static void boundBackDoublePressUsesViewportWhileBodyFacesBackward(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        var channel = NextSkillGameTests.derivedChannel(p);
        int x = p.chunkPosition().x, z = p.chunkPosition().z;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) h.getLevel().getChunk(x + dx, z + dz);
        f.startTimeStop();
        p.setYRot(180);
        var view = shoulder(f, new Vec3(1, 0, -2));
        byte back = DerivedSkillInputPayload.BACK;
        send(p, view, 1, new DerivedSkillInputPayload(1, back, DerivedSkillInputPayload.PRESS));
        send(p, view, 2, new DerivedSkillInputPayload(1, back, DerivedSkillInputPayload.RELEASE));
        send(p, view, 3, new DerivedSkillInputPayload(2, back, DerivedSkillInputPayload.PRESS));
        h.assertTrue(DomainSkills.isCasting(p), "Back double press searched along body yaw");
        f.after(17, () -> { try {
            h.assertTrue(DomainSkills.hidden(p) && f.target.getTarget() != null && DomainSkills.isGardenWarden(f.target.getTarget()),
                    "The aimed Garden did not actually activate on the original contestant");
            h.succeed();
        } finally { f.close(); channel.finishAndReleaseAll(); } });
    }

    @GameTest(template = ARENA, batch = "v014_aim_susanoo", timeoutTicks = 20)
    public static void swordDoublePressUsesViewportAndAlignsGrip(GameTestHelper h) {
        try (var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE)) {
            var p = f.player;
            var channel = NextSkillGameTests.derivedChannel(p);
            try {
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                f.startTimeStop();
                p.setYRot(180);
                var view = shoulder(f, new Vec3(1, 0, -2));
                send(p, view, 1, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
                send(p, view, 2, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, -1));
                send(p, view, 3, new ChargeInputPayload(2, ChargeInputPayload.START, -1));
                h.assertTrue(SusanooManager.isActorActive(p) && f.target.getHealth() == 88, "Susanoo did not select the target under the viewport");
                h.assertTrue(f.target.getZ() > p.getZ() + 3.7 && Math.abs(f.target.getX() - p.getX()) < .35,
                        "Susanoo pulled behind the player instead of using the accepted attack facing");
                h.succeed();
            } finally { channel.finishAndReleaseAll(); }
        }
    }

    @GameTest(template = ARENA, batch = "v014_lock_range", timeoutTicks = 40)
    public static void lockingAnOpponentDoesNotExtendOrdinaryAttackReach(GameTestHelper h) {
        var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE);
        var p = f.player;
        f.target.setPos(p.position().add(0, 0, 8));
        var view = shoulder(f, new Vec3(1, 0, -2));
        var dimension = p.level().dimension().location();
        TargetLock.handle(p, new TargetLockInputPayload(1, dimension, p.getId(), f.target.getId(), f.target.getUUID(), view));
        h.assertTrue(TargetLock.target(p) == f.target, "Visible lock candidate rejected");
        send(p, view, 1, new ChargeInputPayload(1, ChargeInputPayload.START, -1));
        send(p, view, 2, new ChargeInputPayload(1, ChargeInputPayload.RELEASE, f.target.getId()));
        f.after(8, () -> { try {
            h.assertTrue(f.target.getHealth() == 100 && TargetLock.target(p) == f.target, "Locked target extended ordinary damage reach");
            TargetLock.handle(p, new TargetLockInputPayload(2, dimension, p.getId(), -1, null, null));
            TargetLock.handle(p, new TargetLockInputPayload(1, dimension, p.getId(), f.target.getId(), f.target.getUUID(), view));
            h.assertTrue(TargetLock.target(p) == null, "A stale request restored a cleared lock");
            h.succeed();
        } finally { f.close(); } });
    }

    @GameTest(template = ARENA, batch = "v014_aim_slash", timeoutTicks = 22)
    public static void viewportSlashKeepsWallExceptionAndCumulativeYawBudget(GameTestHelper h) {
        try (var f = new StageSevenGrabGameTests.Fixture(h, EntityType.ZOMBIE)) {
            var p = f.player;
            p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            p.setYRot(180);
            var wall = BlockPos.containing(p.position().add(0, 0, 1));
            h.getLevel().setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            h.getLevel().setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            var view = new AimGeometry.View(0, 0, 0, 0, 0);
            CombatAim.run(p, CombatAim.resolve(p, view, null), () -> SwordSlashHandler.released(new ChargedAttackReleasedEvent(p, ChargeKind.SWORD, 120, 1)));
            h.assertTrue(SwordSlashHandler.isSlashing(p) && f.target.getHealth() < 100, "Aimed sword slash lost the original wall exception");
            p.setYRot(110);
            h.assertTrue(p.getYRot() == 110 && SwordSlashHandler.consumedDegrees(p) == 0, "Physical yaw spent the camera swing budget");
            send(p, new AimGeometry.View(30, 0, 0, 0, 0), 1, new SlashAimPayload(1, 1, 0, 0));
            send(p, new AimGeometry.View(-30, 0, 0, 0, 0), 2, new SlashAimPayload(1, 2, 0, 0));
            h.assertTrue(Math.abs(SwordSlashHandler.consumedDegrees(p) - 45) < .001 && p.getYRot() == 110,
                    "Camera sweep failed to clamp cumulative yaw including reversal");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "v014_pvp_lock", timeoutTicks = 38)
    public static void playerLockObeysServerPvpAndVisibility(GameTestHelper h) {
        var p = StageFiveEvasionGameTests.player(h);
        var other = StageFiveEvasionGameTests.player(h);
        other.setNoGravity(true);
        other.moveTo(p.position().add(0, 0, 4));
        h.getLevel().addNewPlayer(other);
        var dimension = p.level().dimension().location();
        var view = new AimGeometry.View(0, 0, 0, 0, 0);
        boolean pvp = p.server.isPvpAllowed();
        try {
            p.server.setPvpAllowed(false);
            TargetLock.handle(p, new TargetLockInputPayload(1, dimension, p.getId(), other.getId(), other.getUUID(), view));
            h.assertTrue(TargetLock.target(p) == null, "Disabled server PvP accepted a player lock");
            p.server.setPvpAllowed(true);
            h.runAfterDelay(3, () -> {
                other.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 100));
                TargetLock.handle(p, new TargetLockInputPayload(2, dimension, p.getId(), other.getId(), other.getUUID(), view));
            });
            h.runAfterDelay(6, () -> {
                if (TargetLock.target(p) != null) { clean(p, other, pvp); h.fail("Invisible player accepted a target lock"); }
                other.removeEffect(MobEffects.INVISIBILITY);
                TargetLock.handle(p, new TargetLockInputPayload(3, dimension, p.getId(), other.getId(), other.getUUID(), view));
            });
            h.runAfterDelay(8, () -> { try {
                h.assertTrue(TargetLock.target(p) == other, "Visible legal PvP opponent could not be locked");
                h.succeed();
            } finally { clean(p, other, pvp); } });
        } catch (RuntimeException | Error e) { clean(p, other, pvp); throw e; }
    }

    private static void clean(ServerPlayer p, ServerPlayer other, boolean pvp) {
        p.server.setPvpAllowed(pvp);
        StageFiveEvasionGameTests.cleanup(other);
        StageFiveEvasionGameTests.cleanup(p);
    }

    private CombatAimGameTests() {}
}
