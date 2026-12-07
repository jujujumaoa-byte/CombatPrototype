package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.TimeStopManager;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real nonliving hurt/body mutations; each actual radius has its own independent test batch. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveNonLivingAttackGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final class Scenario implements AutoCloseable {
        final GameTestHelper h;
        final ServerPlayer owner;
        final List<Entity> targets = new ArrayList<>();
        ParryEffects.RunningEffect effect;
        Scenario(GameTestHelper h) {
            this.h = h;
            for (int x = 7; x <= 9; x++) for (int z = 7; z <= 9; z++)
                h.getLevel().setBlockAndUpdate(h.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState());
            owner = StageFiveEvasionGameTests.player(h);
        }
        Vec3 at() { return owner.position().add(4, 2, 0); }
        <T extends Entity> T add(T target) {
            h.assertTrue(h.getLevel().addFreshEntity(target), "Target did not join actual world");
            targets.add(target); return target;
        }
        ItemEntity item() {
            Vec3 p = at(); return add(new ItemEntity(h.getLevel(), p.x, p.y, p.z, new ItemStack(Items.DIAMOND)));
        }
        ExperienceOrb orb() {
            Vec3 p = at(); return add(new ExperienceOrb(h.getLevel(), p.x, p.y, p.z, 1));
        }
        EndCrystal crystal() {
            Vec3 p = at(); return add(new EndCrystal(h.getLevel(), p.x, p.y, p.z));
        }
        ItemFrame frame(boolean occupied) {
            ItemFrame frame = new ItemFrame(h.getLevel(), BlockPos.containing(at()), Direction.NORTH);
            if (occupied) frame.setItem(new ItemStack(Items.DIAMOND), false);
            return add(frame);
        }
        Painting painting() {
            Painting painting = new Painting(EntityType.PAINTING, h.getLevel()); painting.setPos(at());
            return add(painting);
        }
        void start(Entity target) {
            effect = TimeStopManager.start(owner);
            h.assertTrue(effect != null && effect.remainingTicks() == 180 && EntityFreezeManager.isFrozen(target), "Actual time-stop fixture failed");
        }
        @Override public void close() {
            if (effect != null) effect.stop();
            for (Entity target : targets) target.discard();
            StageFiveEvasionGameTests.cleanup(owner);
        }
    }
    private static int health(Entity entity) {
        CompoundTag data = new CompoundTag(); entity.saveWithoutId(data); return data.getShort("Health");
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_item_health", timeoutTicks = 20)
    public static void actualItemHealthLossCountsButZeroHurtWithNoChangeDoesNot(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            ItemEntity item = s.item(); s.start(item);
            h.assertTrue(item.hurt(s.owner.damageSources().playerAttack(s.owner), 0) && health(item) == 5 && s.effect.remainingTicks() == 180,
                    "Zero item hurt without any health change counted as an effective attack");
            h.assertTrue(item.hurt(s.owner.damageSources().playerAttack(s.owner), 1) && health(item) == 4 && !item.isRemoved()
                    && s.effect.remainingTicks() == 10, "Actual surviving item health loss did not start ten-tick ending");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_item_destroy", timeoutTicks = 20)
    public static void itemDestructionCountsBeforeRemovalButInvulnerableRejectionDoesNot(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            ItemEntity item = s.item(); s.start(item); item.setInvulnerable(true);
            h.assertTrue(!item.hurt(s.owner.damageSources().playerAttack(s.owner), 10) && s.effect.remainingTicks() == 180,
                    "Rejected item hurt started ending");
            item.setInvulnerable(false);
            h.assertTrue(item.hurt(s.owner.damageSources().playerAttack(s.owner), 10) && item.isRemoved() && s.effect.remainingTicks() == 10,
                    "Destroyed item was forgotten before its actual hit counted");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_orb_health", timeoutTicks = 20)
    public static void actualOrbHealthLossCountsButUnchangedZeroHurtDoesNot(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            ExperienceOrb orb = s.orb(); s.start(orb);
            h.assertTrue(orb.hurt(s.owner.damageSources().playerAttack(s.owner), 0) && health(orb) == 5 && s.effect.remainingTicks() == 180,
                    "Zero orb hurt without actual health loss counted");
            h.assertTrue(orb.hurt(s.owner.damageSources().playerAttack(s.owner), 1) && health(orb) == 4 && !orb.isRemoved()
                    && s.effect.remainingTicks() == 10, "Surviving orb health loss did not count");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_orb_destroy", timeoutTicks = 20)
    public static void lethalOrbHurtCountsBeforeDiscardClearsCapturedIdentity(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            ExperienceOrb orb = s.orb(); s.start(orb);
            h.assertTrue(orb.hurt(s.owner.damageSources().playerAttack(s.owner), 10) && orb.isRemoved() && s.effect.remainingTicks() == 10,
                    "Lethal orb hit did not start the ending timer before world removal");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_crystal_destroy", timeoutTicks = 20)
    public static void actualCrystalDestructionCountsEvenWithVanillaZeroAmount(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            EndCrystal crystal = s.crystal(); s.start(crystal); crystal.setInvulnerable(true);
            // Explosion-tagged source avoids creating an unrelated arena-destroying explosion in this fixture.
            var source = s.owner.damageSources().explosion(crystal, s.owner);
            h.assertTrue(!crystal.hurt(source, 1) && s.effect.remainingTicks() == 180, "Rejected crystal attack counted");
            crystal.setInvulnerable(false);
            h.assertTrue(crystal.hurt(source, 0) && crystal.isRemoved() && s.effect.remainingTicks() == 10,
                    "Actual crystal destruction was not counted before its removal callback");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_frame_content", timeoutTicks = 20)
    public static void removingRealFrameContentsCountsWhileTheFrameSurvives(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            ItemFrame frame = s.frame(true); s.start(frame);
            h.assertTrue(frame.hurt(s.owner.damageSources().playerAttack(s.owner), 0) && frame.getItem().isEmpty() && !frame.isRemoved()
                    && s.effect.remainingTicks() == 10, "Actual frame content removal was mistaken for an ineffective zero hit");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_frame_destroy", timeoutTicks = 20)
    public static void realEmptyFrameZeroAmountDestructionCounts(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            ItemFrame frame = s.frame(false); s.start(frame);
            h.assertTrue(frame.hurt(s.owner.damageSources().playerAttack(s.owner), 0) && frame.isRemoved() && s.effect.remainingTicks() == 10,
                    "Vanilla zero-amount empty-frame destruction did not count");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_painting_destroy", timeoutTicks = 20)
    public static void realPaintingZeroAmountDestructionCounts(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            Painting painting = s.painting(); s.start(painting);
            h.assertTrue(painting.hurt(s.owner.damageSources().playerAttack(s.owner), 0) && painting.isRemoved() && s.effect.remainingTicks() == 10,
                    "Vanilla zero-amount painting destruction did not count");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_nonliving_nonattack_remove", timeoutTicks = 20)
    public static void ordinaryDiscardOutsideHurtScopeDoesNotPretendAnEffectiveAttack(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            EndCrystal crystal = s.crystal(); s.start(crystal); crystal.discard();
            h.assertTrue(crystal.isRemoved() && s.effect.remainingTicks() == 180, "Administrative/unattributed removal counted as an attack");
            h.succeed();
        }
    }

    private StageFiveNonLivingAttackGameTests() {}
}
