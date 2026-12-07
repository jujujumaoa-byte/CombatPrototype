package dev.combatprototype.defense;

import dev.combatprototype.attack.CombatTargets;
import dev.combatprototype.attack.ForcedHealthDamage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Adds live target contact and ground support to the existing continuous dodge sweep. */
final class PhaseDashPath {
    record Step(Vec3 destination, CombatTargets.Target target, boolean stopped) {
        boolean hit() { return target != null; }
    }

    static Step plan(ServerPlayer player, Vec3 delta) {
        Vec3 from = player.position();
        AABB box = player.getBoundingBox();
        var sweep = SafeDodge.sweep(player, from, delta);
        double length = delta.horizontalDistance();
        double travel = from.distanceTo(sweep.destination()) / length;
        double support = groundLimit(player, box, delta, travel);
        double reachable = support < travel ? support : sweep.limit();
        double contact = Double.POSITIVE_INFINITY;
        CombatTargets.Target body = null;
        if (reachable > 0) {
            var search = box.expandTowards(delta.scale(reachable)).inflate(SafeDodge.CONTACT_GAP);
            for (var struck : player.level().getEntities(player, search, e -> !e.isPassengerOfSameVehicle(player))) {
                double hit = SafeDodge.collisionFraction(box, delta, struck.getBoundingBox());
                if (hit > reachable || hit >= contact) continue;
                var target = ForcedHealthDamage.resolve(struck);
                if (target != null && CombatTargets.legal(player, struck, target.core())) {
                    contact = hit;
                    body = new CombatTargets.Target(struck, target.core());
                }
            }
        }
        boolean hit = Double.isFinite(contact);
        double end = hit ? Math.min(support, Math.max(0, contact - SafeDodge.CONTACT_GAP / length)) : support;
        return new Step(from.add(delta.scale(end)), body, end < 1.0 - 1.0E-8);
    }

    private static double groundLimit(ServerPlayer player, AABB box, Vec3 delta, double limit) {
        // A grounded dash must stop at a ledge. An already airborne player keeps ordinary gravity.
        if (!player.onGround() || !supported(player, box)) return limit;
        int samples = (int)Math.ceil(delta.horizontalDistance() * limit / .125);
        for (int i = 1; i <= samples; i++) {
            double at = limit * i / samples;
            if (supported(player, box.move(delta.scale(at)))) continue;
            double low = limit * (i - 1) / samples, high = at;
            for (int j = 0; j < 10; j++) {
                double mid = (low + high) * .5;
                if (supported(player, box.move(delta.scale(mid)))) low = mid; else high = mid;
            }
            return low;
        }
        return limit;
    }

    private static boolean supported(ServerPlayer player, AABB box) {
        return player.level().getBlockCollisions(player, box.move(0, -.0625, 0)).iterator().hasNext();
    }
    private PhaseDashPath() {}
}
