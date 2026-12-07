package dev.combatprototype.client.susanoo;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class SusanooMeshTest {
    @Test
    void bundledAssetSeparatesTheChestAndTheSingleLeftArm() throws Exception {
        var mesh = SusanooMesh.read(SusanooMesh.class.getResourceAsStream(SusanooMesh.ASSET));
        assertEquals(20, mesh.pieces().stream().filter(p -> p.section() == SusanooMesh.Section.CHEST).count());
        assertEquals(1, mesh.pieces().stream().filter(p -> p.section() == SusanooMesh.Section.UPPER).count());
        assertEquals(2, mesh.pieces().stream().filter(p -> p.section() == SusanooMesh.Section.FOREARM).count());
        assertTrue(mesh.shoulder().y() > 0.65F, "The asset uses the left shoulder");
        var hand = mesh.pieces().stream().filter(p -> p.section() == SusanooMesh.Section.HAND).toList();
        assertEquals(31, hand.size());
        assertTrue(hand.stream().allMatch(p -> p.shapes().length == 3));
        assertTrue(hand.stream().anyMatch(p -> !Arrays.equals(p.shapes()[0], p.shapes()[2])),
                "Grip samples must move the fingers");
        assertTrue(mesh.pieces().stream().mapToInt(p -> p.triangles().length / 3).sum() <= 9000);
    }
}
