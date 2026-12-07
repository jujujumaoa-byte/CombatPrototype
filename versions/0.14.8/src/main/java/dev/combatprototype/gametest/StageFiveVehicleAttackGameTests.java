package dev.combatprototype.gametest;

import dev.combatprototype.CombatMod;
import dev.combatprototype.control.EntityFreezeManager;
import dev.combatprototype.defense.ParryEffects;
import dev.combatprototype.defense.TimeStopManager;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Separate time-stop batches prevent the accepted sphere from freezing neighbouring fixtures. */
@GameTestHolder(CombatMod.ID)
@PrefixGameTestTemplate(false)
public final class StageFiveVehicleAttackGameTests {
    private static final String ARENA = "stage_two_arena";
    private static final class Fixture implements AutoCloseable {
        final StageFourParryGameTests.Fixture owner;
        final VehicleEntity vehicle;
        final ParryEffects.RunningEffect effect;
        Fixture(GameTestHelper h, boolean minecart) {
            this(h, minecart, false);
        }
        Fixture(GameTestHelper h, boolean minecart, boolean creative) {
            owner = new StageFourParryGameTests.Fixture(h, false);
            if (creative) owner.player.setGameMode(GameType.CREATIVE);
            vehicle = minecart ? new Minecart(EntityType.MINECART, h.getLevel()) : new Boat(EntityType.BOAT, h.getLevel());
            vehicle.moveTo(owner.player.getX() + 3, owner.player.getY(), owner.player.getZ());
            h.getLevel().addFreshEntity(vehicle);
            effect = TimeStopManager.start(owner.player);
            h.assertTrue(effect != null && EntityFreezeManager.isFrozen(vehicle), "Real time stop did not capture vehicle fixture");
        }
        @Override public void close() {
            if (effect != null) effect.stop();
            vehicle.discard(); owner.close();
        }
    }

    private static void validVehicleDamage(GameTestHelper h, boolean minecart, boolean lethal) {
        Fixture f = new Fixture(h, minecart);
        try {
            h.assertTrue(f.vehicle.hurt(f.owner.player.damageSources().playerAttack(f.owner.player), lethal ? 5 : 1),
                    "Vehicle rejected the real fixture attack");
            h.assertTrue(f.effect.remainingTicks() == 10, "Actual vehicle damage did not start the ten-tick ending");
            h.assertTrue(lethal ? f.vehicle.isRemoved() : !f.vehicle.isRemoved() && f.vehicle.getDamage() == 10,
                    "Fixture did not perform the expected vehicle damage or destruction");
            h.runAfterDelay(9, () -> {
                try { h.assertTrue(f.effect.isActive(), "Vehicle attack ended time stop before ten ticks"); }
                catch (RuntimeException | Error error) { f.close(); throw error; }
            });
            h.runAfterDelay(10, () -> {
                try {
                    h.assertTrue(!f.effect.isActive(), "Vehicle attack failed to end time stop at tick10");
                    h.succeed();
                } finally { f.close(); }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }

    @GameTest(template = ARENA, batch = "stage5_vehicle_boat_damage", timeoutTicks = 30)
    public static void actualBoatDamageStartsTheTenTickEnding(GameTestHelper h) { validVehicleDamage(h, false, false); }
    @GameTest(template = ARENA, batch = "stage5_vehicle_minecart_damage", timeoutTicks = 30)
    public static void actualMinecartDamageStartsTheTenTickEnding(GameTestHelper h) { validVehicleDamage(h, true, false); }
    @GameTest(template = ARENA, batch = "stage5_vehicle_boat_destroy", timeoutTicks = 30)
    public static void destroyingFrozenBoatCountsBeforeRemoval(GameTestHelper h) { validVehicleDamage(h, false, true); }
    @GameTest(template = ARENA, batch = "stage5_vehicle_minecart_destroy", timeoutTicks = 30)
    public static void destroyingFrozenMinecartCountsBeforeRemoval(GameTestHelper h) { validVehicleDamage(h, true, true); }

    private static void rejectedVehicleDamage(GameTestHelper h, boolean minecart) {
        try (Fixture f = new Fixture(h, minecart)) {
            f.vehicle.hurt(f.owner.player.damageSources().playerAttack(f.owner.player), 0);
            h.assertTrue(f.vehicle.getDamage() == 0 && f.effect.remainingTicks() == 180,
                    "Zero damage incorrectly started a vehicle attack countdown");
            f.vehicle.setInvulnerable(true);
            h.assertTrue(!f.vehicle.hurt(f.owner.player.damageSources().playerAttack(f.owner.player), 1),
                    "Invulnerable vehicle did not reject fixture attack");
            h.assertTrue(f.vehicle.getDamage() == 0 && f.effect.remainingTicks() == 180,
                    "Rejected vehicle damage started a countdown");
            h.succeed();
        }
    }
    @GameTest(template = ARENA, batch = "stage5_vehicle_boat_rejected", timeoutTicks = 20)
    public static void rejectedOrZeroBoatDamageDoesNotStartEnding(GameTestHelper h) { rejectedVehicleDamage(h, false); }
    @GameTest(template = ARENA, batch = "stage5_vehicle_minecart_rejected", timeoutTicks = 20)
    public static void rejectedOrZeroMinecartDamageDoesNotStartEnding(GameTestHelper h) { rejectedVehicleDamage(h, true); }

    private static void creativeZeroDamageDestruction(GameTestHelper h, boolean minecart) {
        Fixture f = new Fixture(h, minecart, true);
        try {
            h.assertTrue(f.vehicle.getDamage() == 0 && f.effect.remainingTicks() == 180, "Creative fixture started with damage or a countdown");
            h.assertTrue(f.vehicle.hurt(f.owner.player.damageSources().playerAttack(f.owner.player), 0), "Creative vehicle hit was rejected");
            h.assertTrue(f.vehicle.isRemoved() && f.vehicle.getDamage() == 0, "Zero-argument creative hit did not really discard an undamaged vehicle");
            h.assertTrue(f.effect.remainingTicks() == 10, "Actual creative destruction was mistaken for an empty zero-damage call");
            h.runAfterDelay(9, () -> {
                try { h.assertTrue(f.effect.isActive(), "Creative destruction ended time stop before ten ticks"); }
                catch (RuntimeException | Error error) { f.close(); throw error; }
            });
            h.runAfterDelay(10, () -> {
                try {
                    h.assertTrue(!f.effect.isActive(), "Creative destruction did not end time stop at tick10");
                    h.succeed();
                } finally { f.close(); }
            });
        } catch (RuntimeException | Error error) { f.close(); throw error; }
    }
    @GameTest(template = ARENA, batch = "stage5_vehicle_creative_boat_zero_destroy", timeoutTicks = 30)
    public static void creativeZeroArgumentBoatDestructionStillCountsAsEffective(GameTestHelper h) { creativeZeroDamageDestruction(h, false); }
    @GameTest(template = ARENA, batch = "stage5_vehicle_creative_minecart_zero_destroy", timeoutTicks = 30)
    public static void creativeZeroArgumentMinecartDestructionStillCountsAsEffective(GameTestHelper h) { creativeZeroDamageDestruction(h, true); }

    @GameTest(template = ARENA, batch = "stage5_vehicle_direct_player_source", timeoutTicks = 20)
    public static void realDirectPlayerDamageWithoutSeparateCausingEntityStillCounts(GameTestHelper h) {
        try (Fixture f = new Fixture(h, false)) {
            DamageSource source = new DamageSource(f.owner.player.damageSources().playerAttack(f.owner.player).typeHolder(), f.owner.player, null);
            h.assertTrue(source.getEntity() == null && source.getDirectEntity() == f.owner.player, "Fixture did not omit its separate causing entity");
            h.assertTrue(f.vehicle.hurt(source, 1) && f.vehicle.getDamage() == 10, "Direct-only player source did not cause actual vehicle damage");
            h.assertTrue(f.effect.remainingTicks() == 10, "Direct player attribution was lost when getEntity was absent");
            h.succeed();
        }
    }
    private StageFiveVehicleAttackGameTests() {}
}
