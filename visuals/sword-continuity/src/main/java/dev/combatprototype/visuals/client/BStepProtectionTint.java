package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.combatprototype.visuals.presentation.CombatPresentationClient;
import dev.combatprototype.visuals.presentation.CombatPresentationClock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;

/** RGB-only rendering of the verified B-step defense window. */
public final class BStepProtectionTint {
    public static final float HELD_ITEM_WEIGHT = 0.75F;

    public static float worldStrength(Entity entity) {
        return RenderSystem.getVertexSorting() == VertexSorting.ORTHOGRAPHIC_Z ? 0 : strength(entity);
    }

    public static float strength(Entity entity) {
        if (!(entity instanceof AbstractClientPlayer player) || !enabled()) return 0;
        var observer = Minecraft.getInstance().player;
        if (observer == null || player.isSpectator() || player.isInvisibleTo(observer)) return 0;
        var frame = CombatPresentationClient.frame(player, CombatPresentationClient.Channel.DEFENSE, "b_step");
        if (frame.status() != CombatPresentationClient.Status.ACTIVE) return 0;
        var clock = CombatPresentationClient.clock();
        if (clock.status() != CombatPresentationClock.Status.VERIFIED
                || clock.verifiedTick().orElseThrow() != frame.verifiedTick()) return 0;
        return strength(frame.phase().startTick(), frame.phase().endTickExclusive(),
                frame.verifiedTick(), clock.decorativeSubtick());
    }

    static boolean enabled() {
        var option = VisualConfig.UX04_B_STEP_TINT;
        return VisualConfig.SPEC.isLoaded() ? option.get() : option.getDefault();
    }

    static float strength(long start, long end, long verified, double decoration) {
        if (start < 0 || verified < start || verified >= end) return 0;
        long remaining = end - verified;
        // Keep a trace within the final verified tick. The estimate cannot end the lease.
        double fraction = Math.clamp(decoration, 0, remaining == 1 ? 0.995 : 1);
        return (float) Math.pow((remaining - fraction) / (end - start), 0.6);
    }

    public static int color(int argb, float strength) {
        if (strength <= 0) return argb;
        return color(argb >>> 16 & 255, argb >>> 8 & 255, argb & 255, argb >>> 24, strength);
    }

    private static int color(int red, int green, int blue, int alpha, float strength) {
        return alpha << 24 | multiply(red, 12, strength) << 16
                | multiply(green, 12, strength) << 8 | multiply(blue, 16, strength);
    }

    private static int multiply(int channel, int target, float strength) {
        return Math.round(channel * (1 - strength * (1 - target / 255F)));
    }

    public static MultiBufferSource layers(MultiBufferSource source, float strength, Runnable onVertex) {
        if (strength <= 0) return source;
        return type -> {
            VertexConsumer vertices = source.getBuffer(type);
            return special(type) ? vertices : vertices(vertices, strength, onVertex);
        };
    }

    public static VertexConsumer vertices(VertexConsumer source, float strength, Runnable onVertex) {
        return strength > 0 ? new TintedVertices(source, strength, onVertex) : source;
    }

    private static boolean special(RenderType type) {
        return type.isOutline() || type == RenderType.armorEntityGlint() || type == RenderType.glint()
                || type == RenderType.glintTranslucent() || type == RenderType.entityGlint()
                || type == RenderType.entityGlintDirect();
    }

    private record TintedVertices(VertexConsumer target, float strength, Runnable onVertex) implements VertexConsumer {
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            target.addVertex(x, y, z);
            if (onVertex != null) onVertex.run();
            return this;
        }

        @Override
        public void addVertex(float x, float y, float z, int argb, float u, float v, int overlay,
                              int light, float nx, float ny, float nz) {
            target.addVertex(x, y, z, color(argb, strength), u, v, overlay, light, nx, ny, nz);
            if (onVertex != null) onVertex.run();
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            target.setColor(color(red, green, blue, alpha, strength));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            target.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            target.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            target.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            target.setNormal(x, y, z);
            return this;
        }
    }

    private BStepProtectionTint() {}
}
