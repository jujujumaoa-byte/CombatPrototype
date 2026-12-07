package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real override paths: neither ArmorStand.hurt's boolean nor a visual wobble proves health loss. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveArmorStandAttackGameTests {
    private static final String ARENA = "stage_two_arena";

    private static final class Scenario implements AutoCloseable {
        final StageFourParryGameTests.Fixture fixture;
        final ArmorStand stand;
        final ParryEffects.RunningEffect effect;
        Scenario(GameTestHelper h) {
            fixture = new StageFourParryGameTests.Fixture(h, false);
            Vec3 origin = h.absoluteVec(new Vec3(8.5, 1, 8.5));
            fixture.player.moveTo(origin.x, origin.y, origin.z, 0, 0);
            stand = new ArmorStand(EntityType.ARMOR_STAND, h.getLevel());
            stand.setNoGravity(true); stand.moveTo(origin.x + 2, origin.y, origin.z);
            h.getLevel().addFreshEntity(stand);
            effect = TimeStopManager.start(fixture.player);
            h.assertTrue(effect != null && EntityFreezeManager.isFrozen(stand), "Time stop did not capture real armor stand");
        }
        @Override public void close() {
            if (effect != null) effect.stop();
            stand.discard(); fixture.close();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_armorstand_wobble_break", timeoutTicks = 20)
    public static void survivalFirstWobbleDoesNotCountButSecondActualBreakDoes(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            s.stand.lastHit = h.getLevel().getGameTime() - 6;
            float health = s.stand.getHealth();
            DamageSource source = s.stand.damageSources().playerAttack(s.fixture.player);
            h.assertTrue(s.stand.hurt(source, 1), "Actual first wobble path did not return true");
            h.assertTrue(!s.stand.isRemoved() && s.stand.getHealth() == health, "Wobble fixture changed health/removal");
            h.assertTrue(s.effect.remainingTicks() > 10, "Harmless first wobble incorrectly started attack countdown");
            s.stand.hurt(source, 1);
            h.assertTrue(s.stand.isRemoved(), "Actual second armor stand hit did not break it");
            h.assertTrue(s.effect.remainingTicks() == 10, "Actual armor stand break did not start ten-tick countdown before removal");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_armorstand_burn_health", timeoutTicks = 20)
    public static void actualBurnHealthLossStartsCountdownEvenWhenHurtReturnsFalse(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            DamageSource source = s.stand.damageSources().source(DamageTypes.ON_FIRE, s.fixture.player);
            h.assertTrue(source.is(DamageTypeTags.BURNS_ARMOR_STANDS), "ON_FIRE fixture is not an armor stand burn");
            float before = s.stand.getHealth();
            h.assertTrue(!s.stand.hurt(source, 1), "Actual armor stand burn path should return false");
            h.assertTrue(!s.stand.isRemoved() && Math.abs(s.stand.getHealth() - (before - 4)) < 1.0E-5,
                    "Actual causeDamage health write did not happen");
            h.assertTrue(s.effect.remainingTicks() == 10, "Actual armor stand health loss did not start attack countdown");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_armorstand_burn_kill", timeoutTicks = 20)
    public static void lethalBurnCountsBeforeCauseDamageRemovesItsCapturedTarget(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            s.stand.setHealth(4);
            s.stand.hurt(s.stand.damageSources().source(DamageTypes.ON_FIRE, s.fixture.player), 1);
            h.assertTrue(s.stand.isRemoved(), "Lethal armor stand burn did not remove target");
            h.assertTrue(s.effect.remainingTicks() == 10, "Lethal causeDamage did not notify before captured target removal");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_armorstand_explosion", timeoutTicks = 20)
    public static void attributedExplosionBreakCountsAlthoughHurtReturnsFalse(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            DamageSource source = s.stand.damageSources().explosion(s.fixture.player, s.fixture.player);
            h.assertTrue(source.is(DamageTypeTags.IS_EXPLOSION), "Explosion fixture missing tag");
            h.assertTrue(!s.stand.hurt(source, 1) && s.stand.isRemoved(), "Armor stand explosion did not follow real false-return break path");
            h.assertTrue(s.effect.remainingTicks() == 10, "Owned explosion break did not start attack countdown");
            h.succeed();
        }
    }

    @GameTest(template = ARENA, batch = "stage5_armorstand_ignite_reject", timeoutTicks = 20)
    public static void ignitionAndRejectedDamageWithoutHealthLossDoNotCount(GameTestHelper h) {
        try (Scenario s = new Scenario(h)) {
            float before = s.stand.getHealth();
            DamageSource ignition = s.stand.damageSources().source(DamageTypes.IN_FIRE, s.fixture.player);
            h.assertTrue(ignition.is(DamageTypeTags.IGNITES_ARMOR_STANDS), "IN_FIRE fixture is not ignition");
            s.stand.hurt(ignition, 1);
            s.stand.hurt(s.stand.damageSources().source(DamageTypes.MAGIC, s.fixture.player), 20);
            h.assertTrue(s.stand.isOnFire() && !s.stand.isRemoved() && s.stand.getHealth() == before,
                    "Ignition/rejected damage fixture changed health or killed the stand");
            h.assertTrue(s.effect.remainingTicks() > 10, "Ignition or rejected damage without actual health loss started countdown");
            h.succeed();
        }
    }
    private StageFiveArmorStandAttackGameTests() {}
}
