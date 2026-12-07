package dev.combatprototype.client.aim;

import dev.combatprototype.aim.AimGeometry;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

record AimViewport(LocalPlayer player, ClientLevel level, Vec3 camera, Vec3 look, AimGeometry.View view,
                   Matrix4f viewProjection, float partial, long time) {
    static AimViewport capture(LocalPlayer player, ClientLevel level, Camera camera, Matrix4f modelView, Matrix4f projection, float partial) {
        Matrix4f matrix = new Matrix4f(projection).mul(modelView);
        Matrix4f inverse = new Matrix4f(matrix).invert();
        Vector4f near = inverse.transform(new Vector4f(0, 0, -1, 1));
        Vector4f far = inverse.transform(new Vector4f(0, 0, .9f, 1));
        near.div(near.w); far.div(far.w);
        Vec3 look = new Vec3(far.x - near.x, far.y - near.y, far.z - near.z).normalize();
        if (!Double.isFinite(look.lengthSqr()) || look.lengthSqr() < .9) {
            var forward = camera.getLookVector();
            look = new Vec3(forward.x, forward.y, forward.z).normalize();
        }
        Vec3 origin = camera.getPosition();
        return new AimViewport(player, level, origin, look, AimGeometry.View.from(look, origin.subtract(player.getEyePosition(partial))),
                matrix, partial, System.nanoTime());
    }

    record Screen(float x, float y) {
        boolean inViewport() { return Math.abs(x) <= 1 && Math.abs(y) <= 1; }
        double distanceSquared(double aspect) { return x * x * aspect * aspect + y * y; }
    }

    Screen project(Vec3 point) {
        Vec3 relative = point.subtract(camera);
        if (relative.dot(look) <= .04) return null;
        Vector4f clip = viewProjection.transform(new Vector4f((float) relative.x, (float) relative.y, (float) relative.z, 1));
        if (clip.w <= 1.0E-5 || !Float.isFinite(clip.w)) return null;
        float x = clip.x / clip.w, y = clip.y / clip.w;
        return Float.isFinite(x) && Float.isFinite(y) ? new Screen(x, y) : null;
    }
}
