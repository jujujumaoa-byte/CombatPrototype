package dev.combatprototype.visuals.client;

import dev.combatprototype.finisher.FinisherTimeline;
import static dev.combatprototype.network.FinisherStatePayload.SLASH;
import net.minecraft.world.phys.Vec3;

/** All positions are in world space. Alternating slashes cross the silhouette in opposite directions. */
final class FinisherSwordPath {
    private final Vec3 origin, radial, tangent;
    private final double radius, reach, incline;
    FinisherSwordPath(int slot, double yaw, Vec3 chest, double width, double height) {
        double angle = yaw + Math.PI * (.25 + .5 * slot);
        radial = new Vec3(Math.cos(angle), 0, Math.sin(angle));
        double handed = (slot & 1) == 0 ? 1 : -1;
        tangent = new Vec3(-radial.z * handed, 0, radial.x * handed);
        double elevation = switch (slot) { case 0 -> .18; case 1 -> -.12; case 2 -> -.21; default -> .09; };
        origin = chest.add(0, Math.min(height, 3) * elevation, 0);
        radius = Math.max(.24, width * .5);
        reach = Math.clamp(radius + .91, 1.25, 2.15);
        incline = (slot == 0 || slot == 3 ? -.89 : .84) * reach;
    }
    Vec3 guard() { return origin.add(radial.scale(radius + .97)).add(0, .32, 0); }
    Vec3 contact() { return origin.add(radial.scale(radius * .87)); }
    Vec3 thrust(double t) { return guard().lerp(contact(), t); }
    Vec3 slice(double t) {
        double angle = Math.toRadians(-73+146*t);
        double along = Math.sin(angle);
        return contact().add(tangent.scale(reach*along)).add(0,incline*along,0)
                .add(radial.scale(reach*(1-Math.cos(angle))*.96));
    }
    Vec3 aim() { return contact().subtract(guard()).normalize(); }
    Vec3 tangent(double t) { return slice(t+.002).subtract(slice(t-.002)).normalize(); }
    Vec3 sliceDirection(double t) {
        double angle=Math.toRadians(-72+144*t);
        Vec3 diagonal=tangent.add(0,incline/reach,0).normalize();
        return radial.scale(-Math.cos(angle)).add(diagonal.scale(Math.sin(angle))).normalize();
    }
    static double progress(byte stage, int slot, int duration, double elapsed) {
        int action = slot * 2 + (stage == SLASH ? 1 : 0);
        int next = action == 7 ? duration : FinisherTimeline.at(action+1,duration);
        return Math.clamp(elapsed / (next-FinisherTimeline.at(action,duration)),0,1);
    }

}