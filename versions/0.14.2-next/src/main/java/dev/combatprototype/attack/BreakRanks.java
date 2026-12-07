package dev.combatprototype.attack;

import dev.combatprototype.config.CombatConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;

public final class BreakRanks {
    /** Called once by the consumed final node; never routes through the manual group-punch attack. */
    public static void afterFinalHit(ServerPlayer player, LivingEntity primary, Vec3 center) {
        if (!CombatConfig.BREAK_RANKS_ENABLED.get() || !player.isAlive() || player.isRemoved() || player.level() != primary.level()) return;
        double radius = CombatConfig.BREAK_RANKS_RADIUS.get();
        var affected = new ArrayList<UUID>();
        var seen = new HashSet<UUID>();
        for (Entity struck : player.level().getEntities(player, new AABB(center, center).inflate(radius + 1.0E-6), e -> !e.isRemoved())) {
            var resolved = ForcedHealthDamage.resolve(struck);
            if (resolved == null || resolved.core() == primary || !CombatTargets.legal(player, struck, resolved.core()) || seen.contains(resolved.core().getUUID())) continue;
            LivingEntity target = resolved.core(); AABB box = struck.getBoundingBox();
            Vec3 nearest = new Vec3(Math.clamp(center.x, box.minX, box.maxX), Math.clamp(center.y, box.minY, box.maxY), Math.clamp(center.z, box.minZ, box.maxZ));
            if (nearest.distanceToSqr(center) > radius * radius) continue;
            seen.add(target.getUUID());
            if (!CommonHooks.onPlayerAttackTarget(player, struck)
                    || !player.isAlive() || !CombatTargets.legal(player, struck, target)) continue;
            Vec3 direction = target.position().subtract(center).multiply(1, 0, 1);
            if (direction.horizontalDistanceSqr() < 1.0E-8) direction = player.getLookAngle().multiply(1, 0, 1);
            if (direction.horizontalDistanceSqr() < 1.0E-8) direction = new Vec3(0, 0, 1);
            Vec3 before = target.getDeltaMovement();
            target.knockback(CombatConfig.PUNCH_KNOCKBACK.get(), -direction.x, -direction.z);
            if (target.getDeltaMovement().distanceToSqr(before) > 1.0E-10) target.hurtMarked = true;
            affected.add(target.getUUID());
            // No hurt, stun, launch record, invulnerability or additional wall bonus for bystanders.
        }
        NeoForge.EVENT_BUS.post(new BreakRanksEvent(player, primary, center, affected));
    }
    private BreakRanks() {}
}
