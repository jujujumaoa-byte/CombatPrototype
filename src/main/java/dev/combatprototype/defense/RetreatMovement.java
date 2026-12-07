package dev.combatprototype.defense;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Only accepted position packets count. Rotation-only packets cannot overwrite movement. */
public interface RetreatMovement {
    Vec3 combatprototype$lastHorizontalMovement(long tick);

    static Vec3 direction(ServerPlayer player) {
        if (player.connection instanceof RetreatMovement movement) {
            Vec3 last = movement.combatprototype$lastHorizontalMovement(ParryManager.clock(player));
            if (last != null) return last;
        }
        return Vec3.ZERO;
    }
}
