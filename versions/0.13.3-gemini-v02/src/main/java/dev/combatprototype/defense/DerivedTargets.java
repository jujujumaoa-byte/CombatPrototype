package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import dev.combatprototype.attack.PunchHandler;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class DerivedTargets {
    static CombatTargets.Target aimedBody(ServerPlayer player, double reach) {
        var entity = PunchHandler.targetOnRay(player, reach, e -> e instanceof LivingEntity);
        if (!(entity instanceof LivingEntity living) || living instanceof EnderDragon || living.isPassenger() || living.isVehicle()
                || !CombatTargets.legal(player, entity, living)) return null;
        return new CombatTargets.Target(entity, living);
    }

    static List<CombatTargets.Target> sphere(ServerPlayer player, Vec3 center, double radius) {
        var cores = new LinkedHashMap<UUID, CombatTargets.Target>();
        var bounds = new AABB(center, center).inflate(radius);
        for (var entity : player.level().getEntities(player, bounds)) {
            var target = ForcedHealthDamage.resolve(entity);
            if (target == null || target.core() instanceof EnderDragon || !CombatTargets.legal(player, entity, target.core())) continue;
            AABB body = entity.getBoundingBox();
            Vec3 nearest = new Vec3(Math.clamp(center.x, body.minX, body.maxX), Math.clamp(center.y, body.minY, body.maxY),
                    Math.clamp(center.z, body.minZ, body.maxZ));
            if (nearest.distanceToSqr(center) <= radius * radius)
                cores.putIfAbsent(target.core().getUUID(), new CombatTargets.Target(entity, target.core()));
        }
        return List.copyOf(cores.values());
    }
    private DerivedTargets() {}
}
