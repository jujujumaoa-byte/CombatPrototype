package dev.combatprototype.rage;

import dev.combatprototype.threat.ThreatEvent;
import net.minecraft.world.phys.AABB;

/** A rounded horizontal expansion from the core's actual collision box. */
record RevoltGeometry(AABB core, double reach, double heightMargin) implements ThreatEvent.Geometry {
    @Override
    public boolean intersects(AABB player) {
        if (player.maxY <= core.minY - heightMargin || player.minY >= core.maxY + heightMargin) return false;
        double x = Math.max(0, Math.max(core.minX - player.maxX, player.minX - core.maxX));
        double z = Math.max(0, Math.max(core.minZ - player.maxZ, player.minZ - core.maxZ));
        return x * x + z * z <= reach * reach;
    }
}
