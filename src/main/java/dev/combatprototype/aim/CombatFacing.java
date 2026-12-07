package dev.combatprototype.aim;

import dev.combatprototype.network.CombatFacingPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Tracks render direction only. The server leaves input, movement and the camera entity's rotation alone. */
public final class CombatFacing {
    private static long revision;

    public static CombatFacingPayload begin(ServerPlayer player, CombatAim.Direction direction, int ticks) {
        if (direction == null) return null;
        long now = player.level().getGameTime();
        var frame = new CombatFacingPayload(player.getUUID(), player.level().dimension().location(), ++revision, now, now + ticks,
                direction.yaw(), direction.pitch());
        nearby(player, frame);
        return frame;
    }

    public static void end(ServerPlayer player, CombatFacingPayload frame) {
        if (frame == null) return;
        nearby(player, new CombatFacingPayload(frame.actor(), frame.dimension(), frame.revision(), frame.start(), frame.start(), frame.yaw(), frame.pitch()));
    }

    private static void nearby(ServerPlayer actor, CombatFacingPayload frame) {
        for (var viewer : actor.serverLevel().players()) {
            if (viewer.distanceToSqr(actor) <= 96 * 96) send(viewer, frame);
        }
        // A synthetic player can be absent from the level's player list.
        if (!actor.serverLevel().players().contains(actor)) send(actor, frame);
    }

    private static void send(ServerPlayer viewer, CombatFacingPayload frame) {
        if (viewer.connection != null && viewer.connection.getConnection().channel() != null
                && viewer.connection.hasChannel(CombatFacingPayload.TYPE)) PacketDistributor.sendToPlayer(viewer, frame);
    }
    private CombatFacing() {}
}
