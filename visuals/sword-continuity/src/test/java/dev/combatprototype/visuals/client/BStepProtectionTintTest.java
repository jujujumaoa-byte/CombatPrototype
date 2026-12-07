package dev.combatprototype.visuals.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class BStepProtectionTintTest {
    @Test
    void usesVerifiedWindowAndDecorativeSubtickWithoutRestarting() {
        assertEquals(0F, BStepProtectionTint.strength(100, 110, 99, 1));
        assertEquals(1F, BStepProtectionTint.strength(100, 110, 100, 0));
        assertEquals(0.8415F, BStepProtectionTint.strength(100, 110, 102, .5), .001F);
        assertEquals(0.6598F, BStepProtectionTint.strength(100, 110, 105, 0), .001F);
        assertEquals(0.4353F, BStepProtectionTint.strength(100, 110, 107, .5), .001F);
        assertEquals(0F, BStepProtectionTint.strength(100, 110, 110, 0));
        assertEquals(0F, BStepProtectionTint.strength(100, 100, 100, 0));
    }

    @Test
    void remainsWithinLastVerifiedTickDuringClockStallThenClearsAtExpiry() {
        float tail = BStepProtectionTint.strength(100, 110, 109, 1);
        assertTrue(tail > 0 && tail < .02F);
        assertEquals(tail, BStepProtectionTint.strength(100, 110, 109, 20));
        assertEquals(0F, BStepProtectionTint.strength(100, 110, 110, 1));
    }

    @Test
    void rgbMultiplierPreservesAlphaAndWeakensHeldItems() {
        assertEquals(0x260C0C10, BStepProtectionTint.color(0x26FFFFFF, 1));
        assertEquals(0x2649494C, BStepProtectionTint.color(0x26FFFFFF, BStepProtectionTint.HELD_ITEM_WEIGHT));
        assertEquals(0x001A6875, BStepProtectionTint.color(0x001A6875, 0));
        assertEquals(0x00142E10, BStepProtectionTint.color(0x0026581E, .5F));
    }

    @Test
    void vertexPathsForwardColorAndCountDrawsWithoutRetainingTint() {
        var target = new ColorSink();
        var drawn = new AtomicInteger();
        VertexConsumer tinted = BStepProtectionTint.vertices(target, 1, drawn::incrementAndGet);
        tinted.addVertex(1, 2, 3, 0x26FFFFFF, 0, 0, 0, 0, 0, 1, 0);
        assertEquals(0x260C0C10, target.color);
        tinted.addVertex(1, 2, 3).setColor(255, 255, 255, 23).setUv(0, 0);
        assertEquals(0x170C0C10, target.color);
        assertEquals(2, drawn.get());
        assertSame(target, BStepProtectionTint.vertices(target, 0, drawn::incrementAndGet));
        target.setColor(255, 255, 255, 23);
        assertEquals(0x17FFFFFF, target.color);
    }

    private static final class ColorSink implements VertexConsumer {
        private int color;

        @Override
        public VertexConsumer addVertex(float x, float y, float z) { return this; }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            color = alpha << 24 | red << 16 | green << 8 | blue;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) { return this; }

        @Override
        public VertexConsumer setUv1(int u, int v) { return this; }

        @Override
        public VertexConsumer setUv2(int u, int v) { return this; }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
