package dev.combatprototype.client.bodyslam;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.combatprototype.CombatMod;
import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Cracks and lifted replicas are drawn over real collision surfaces. All emitted particles are local. */
@EventBusSubscriber(modid = CombatMod.ID, value = Dist.CLIENT)
public final class BodyslamImpactRenderer {
    public static java.util.function.Predicate<BodyslamStatePayload> drawCast=state->true;
    public static BooleanSupplier showImpactGraphics = () -> true;
    public static java.util.function.Consumer<Vec3> playMiss=at->{};
    public static java.util.function.BiPredicate<Vec3,Boolean> playImpact=(at,enhanced)->false;
    private static final RenderType CRACKS = RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath(
            CombatMod.ID, "susanoo/susanoo_white.png"));
    private static final Set<UUID> BURSTS = new HashSet<>();
    public static int draws;

    @SubscribeEvent public static void particles(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        BodyslamAudio.tick();
        var shots = ClientBodyslamState.impacts();
        BURSTS.removeIf(id -> shots.stream().noneMatch(p -> p.cast().equals(id)));
        if (mc.level == null) return;
        for (var cast : shots) {
            double elapsed = ClientBodyslamState.motionTime(0) - cast.impactTick();
            if (elapsed < 0) continue;
            if (!BURSTS.add(cast.cast())) continue;
            if (elapsed > 7) continue;
            boolean powerful = cast.branch() == BodyslamTimeline.Branch.SUPER;
            Vec3 center = cast.impact();
            BodyslamAudio.contact.accept(cast,true);
            if (showImpactGraphics.getAsBoolean() && drawCast.test(cast)) spawnDust(mc, cast, center, powerful);
            if (BodyslamAudio.impact(center, powerful) || playImpact.test(center,powerful)) continue;
            mc.level.playLocalSound(center.x, center.y, center.z,
                    powerful ? SoundEvents.GENERIC_EXPLODE.value() : SoundEvents.ANVIL_LAND, SoundSource.PLAYERS,
                    powerful ? 0.9F : 0.65F, powerful ? 0.72F : 0.84F, false);
        }
    }

    private static void spawnDust(Minecraft mc, BodyslamStatePayload cast, Vec3 center, boolean powerful) {
        var state = mc.level.getBlockState(BlockPos.containing(center.add(0, -0.08, 0)));
        var particle = new BlockParticleOption(ParticleTypes.BLOCK, state.isAir() ? Blocks.STONE.defaultBlockState() : state);
        var random = new Random(cast.cast().getMostSignificantBits());
        var quality=mc.options.particles().get();
        int count = switch (quality) {
            case MINIMAL -> 5;
            case DECREASED -> powerful ? 22 : 12;
            default -> powerful ? 48 : 25;
        };
        for (int i = 0; i < count; i++) {
            double angle = random.nextDouble() * Math.PI * 2, speed = 0.08 + random.nextDouble() * (powerful ? 0.54 : 0.31);
            double rim = (powerful ? .52 : .30) + random.nextDouble()*.24;
            mc.level.addParticle(particle, center.x+rim*Math.cos(angle), center.y + .055, center.z+rim*Math.sin(angle), Math.cos(angle) * speed,
                    random.nextDouble() * (powerful ? .64 : .34), Math.sin(angle) * speed);
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || !showImpactGraphics.getAsBoolean()) return;
        var mc = Minecraft.getInstance();
        var shots = ClientBodyslamState.impacts();
        if (mc.level == null || shots.isEmpty()) return;
        var buffers = mc.renderBuffers().bufferSource();
        var stack = event.getPoseStack();
        Vec3 eye = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        for (var cast : shots) {
            if (!drawCast.test(cast)) continue;
            if (eye.distanceToSqr(cast.impact()) > 64 * 64) continue;
            double age = ClientBodyslamState.motionTime(partial) - cast.impactTick();
            if (age < 0 || age > 26) continue;
            boolean powerful = cast.branch() == BodyslamTimeline.Branch.SUPER;
            Vec3 center = cast.impact();
            double spread = BodyslamTimeline.smooth(age / 9);
            var random = new Random(cast.cast().getMostSignificantBits());
            stack.pushPose();
            stack.translate(center.x - eye.x, center.y - eye.y, center.z - eye.z);
            var pose = stack.last().pose();
            var out = buffers.getBuffer(CRACKS);
            int lines = powerful ? 15 : 10;
            for (int ray = 0; ray < lines; ray++) {
                double angle = Math.PI * 2 * (ray + random.nextDouble() * .6) / lines;
                double length = (powerful ? 7.6 : 5.7) * (.55 + random.nextDouble() * .45) * spread;
                Vec3 previous = new Vec3(0, .016, 0);
                for (int k = 1; k <= 6; k++) {
                    double step = length * k / 6.0;
                    angle += (random.nextDouble() - .5) * .32;
                    double x = step * Math.cos(angle), z = step * Math.sin(angle);
                    double y = surface(mc, center.add(x, 0, z)) - center.y;
                    Vec3 point = new Vec3(x, y + .019, z);
                    if (Math.abs(point.y - previous.y) < .72) {
                        float alpha = (float)(Math.clamp(1 - (age - 9) / 17, 0, 1) * (1 - k * .075));
                        stripe(out, pose, previous, point, (powerful ? .11 : .075) * (1 - k * .075), 0x392437, alpha);
                        stripe(out, pose, previous.add(0, .003, 0), point.add(0, .003, 0), .025, powerful ? 0xFF9A42 : 0xFFE0AE, alpha);
                    }
                    previous = point;
                }
            }
            stack.popPose();
            buffers.endBatch(CRACKS);
            int lift = powerful ? 20 : 11;
            for (int i = 0; i < lift && age < 17; i++) {
                double angle = Math.PI * 2 * (i + random.nextDouble() * .7) / lift;
                double radius = (powerful ? 7 : 5) * (.22 + .75 * random.nextDouble());
                Vec3 point = center.add(radius * Math.cos(angle), 0, radius * Math.sin(angle));
                double y = surface(mc, point);
                if (!Double.isFinite(y)) continue;
                double progress = (age - radius * .65) / 12;
                if (progress <= 0 || progress >= 1) continue;
                double jump = Math.sin(progress * Math.PI);
                var state = mc.level.getBlockState(BlockPos.containing(point.x, y - 0.03, point.z));
                if (state.getRenderShape() != RenderShape.MODEL || state.hasBlockEntity()) continue;
                stack.pushPose();
                stack.translate(point.x - eye.x, y - eye.y - 0.12 + jump * (powerful ? .34 : .15), point.z - eye.z);
                stack.mulPose(Axis.YP.rotation((float)angle));
                stack.mulPose(Axis.ZP.rotationDegrees((float)(jump * (powerful ? 37 : 24))));
                stack.scale(.67F, .19F, .63F);
                stack.translate(-0.5, -0.7, -0.5);
                mc.getBlockRenderer().renderSingleBlock(state, stack, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                stack.popPose();
            }
            draws++;
        }
    }
    private static double surface(Minecraft mc, Vec3 point) {
        var pos = BlockPos.containing(point.add(0, .26, 0));
        for (int i = 0; i < 3; i++, pos = pos.below()) {
            var shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
            if (!shape.isEmpty()) return pos.getY() + shape.max(net.minecraft.core.Direction.Axis.Y);
        }
        return Double.NaN;
    }
    private static void stripe(VertexConsumer out, Matrix4f pose, Vec3 a, Vec3 b, double width, int rgb, float alpha) {
        Vec3 side = new Vec3(b.z - a.z, 0, a.x - b.x).normalize().scale(width);
        if (side.lengthSqr() < .0000001) return;
        vertex(out, pose, a.add(side), rgb, alpha);
        vertex(out, pose, b.add(side), rgb, alpha);
        vertex(out, pose, b.subtract(side), rgb, alpha);
        vertex(out, pose, a.subtract(side), rgb, alpha);
    }
    private static void vertex(VertexConsumer out, Matrix4f pose, Vec3 p, int rgb, float alpha) {
        out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z)
                .setColor((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, (int)(alpha * 255))
                .setUv(.5F, .5F).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0, 1, 0);
    }
    private BodyslamImpactRenderer() {}
}
