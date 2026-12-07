package dev.combatprototype.attack;

import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** Once per real final grab hit; an interface only, not a visual shockwave entity. */
public final class BreakRanksEvent extends Event {
    private final ServerPlayer player;
    private final LivingEntity primary;
    private final Vec3 center;
    private final List<UUID> affected;
    public BreakRanksEvent(ServerPlayer player, LivingEntity primary, Vec3 center, List<UUID> affected) {
        this.player = player; this.primary = primary; this.center = center; this.affected = List.copyOf(affected);
    }
    public ServerPlayer player() { return player; }
    public LivingEntity primary() { return primary; }
    public Vec3 center() { return center; }
    public List<UUID> affected() { return affected; }
}
