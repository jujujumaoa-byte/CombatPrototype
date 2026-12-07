package dev.combatprototype.threat;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class IgnisSweepTest {
    private static final AABB BOSS = new AABB(-1, 0, -1, 1, 4, 1);

    @Test
    void appliesNearbyQueryAndThePlanarSector() {
        var sweep = new IgnisSweep(Vec3.ZERO, BOSS, 0);
        assertTrue(sweep.intersects(player(0, 0, 5.25)));
        assertTrue(sweep.intersects(player(-4, 0, 0)));
        assertFalse(sweep.intersects(player(0, 0, -4)));
        assertFalse(sweep.intersects(player(0, 4, 4)));
        assertFalse(sweep.intersects(player(0, 6.01, 0)));
        assertFalse(sweep.intersects(player(0, 0, 5.26)));
        assertFalse(sweep.nativeSelects(player(0, 0, 5.26)));
    }

    @Test
    void modelsNativeWrapWithoutGivingItsExtraRadiusToCounterfactuals() {
        var sweep = new IgnisSweep(Vec3.ZERO, BOSS, 10);
        assertTrue(sweep.intersects(player(1, 0, 5)));
        assertTrue(sweep.nativeSelects(player(1, 0, 5.35)));
        assertFalse(sweep.intersects(player(1, 0, 5.35)));
        assertFalse(sweep.nativeSelects(player(1, 0, 5.6)));
    }

    private static AABB player(double x, double feet, double z) {
        return new AABB(x - .3, feet, z - .3, x + .3, feet + 1.8, z + .3);
    }
}
