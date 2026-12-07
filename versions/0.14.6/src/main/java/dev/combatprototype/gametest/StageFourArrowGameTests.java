package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Executes the real arrow impact method; hit geometry/flight is outside these caller-rollback tests. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFourArrowGameTests {
    private static final class TestArrow extends Arrow {
        TestArrow(Level level) {
            super(EntityType.ARROW, level);
            setDeltaMovement(0, 0, 2);
            setBaseDamage(2);
            setRemainingFireTicks(100);
        }
        void hit(Entity target) { onHitEntity(new EntityHitResult(target)); }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void parriedArrowCannotRestoreTheTargetsPreviousBurning(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            TestArrow arrow = new TestArrow(h.getLevel());
            try {
                f.player.setRemainingFireTicks(80);
                f.press(1);
                arrow.hit(f.player);
                h.assertTrue(f.provider.starts == 1, "Arrow impact never really activated the fixture provider");
                h.assertTrue(Math.abs(f.player.getHealth() - 100) < 1.0E-3, "Parried arrow consumed health");
                h.assertTrue(!f.player.isOnFire() && f.player.getRemainingFireTicks() <= 0,
                        "Arrow's rejected-hurt branch restored the burning cleared by parry");
                h.succeed();
            } finally { arrow.discard(); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void vanillaInvulnerabilityStillRestoresPreviousFireWithoutSuccessfulParry(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            TestArrow arrow = new TestArrow(h.getLevel());
            try {
                f.player.setRemainingFireTicks(80);
                f.player.setInvulnerable(true);
                f.press(1);
                arrow.hit(f.player);
                h.assertTrue(f.provider.starts == 0, "Vanilla-rejected arrow falsely triggered a parry");
                h.assertTrue(Math.abs(f.player.getHealth() - 100) < 1.0E-3, "Invulnerable fixture lost health");
                h.assertTrue(f.player.getRemainingFireTicks() == 80, "Non-parried arrow's normal fire rollback was modified");
                h.succeed();
            } finally { f.player.setInvulnerable(false); arrow.discard(); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void arrowWithoutProviderKeepsNormalHealthLossAndIgnition(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, false)) {
            TestArrow arrow = new TestArrow(h.getLevel());
            try {
                f.player.setRemainingFireTicks(80);
                f.press(1);
                arrow.hit(f.player);
                h.assertTrue(f.player.getHealth() < 100, "Missing provider granted immunity against a real arrow hit");
                h.assertTrue(f.player.getRemainingFireTicks() == 100, "Normal flaming-arrow ignition changed without a parry");
                h.succeed();
            } finally { arrow.discard(); }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 20)
    public static void parriedArrowDoesNotClearNewFireFromAnUnrelatedNestedAttack(GameTestHelper h) {
        try (var f = new StageFourParryGameTests.Fixture(h, true)) {
            TestArrow arrow = new TestArrow(h.getLevel());
            int[] nested = {0};
            Consumer<LivingDamageEvent.Pre> anotherAttack = event -> {
                if (event.getEntity() == f.player && event.getSource().is(DamageTypes.ARROW)) {
                    nested[0]++;
                    f.player.invulnerableTime = 0;
                    f.player.hurt(f.player.damageSources().inFire(), 1);
                    f.player.setRemainingFireTicks(120);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, anotherAttack);
            try {
                f.player.setRemainingFireTicks(80);
                f.press(1);
                arrow.hit(f.player);
                h.assertTrue(nested[0] == 1 && f.provider.starts == 1, "Expected one real parry and one distinct nested attack");
                h.assertTrue(f.player.getHealth() < 100, "Fixture effect suppressed a distinct nested damage attempt");
                h.assertTrue(f.player.getRemainingFireTicks() == 120, "Arrow cleanup erased or rolled back the new nested attack's fire");
                h.succeed();
            } finally { NeoForge.EVENT_BUS.unregister(anotherAttack); arrow.discard(); }
        }
    }
    private StageFourArrowGameTests() {}
}
