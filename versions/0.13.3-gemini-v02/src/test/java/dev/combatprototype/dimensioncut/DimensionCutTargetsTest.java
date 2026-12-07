package dev.combatprototype.dimensioncut;

import dev.combatprototype.attack.SlashVolume;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class DimensionCutTargetsTest {
    @ParameterizedTest @CsvSource({"35.99,true", "36.00,true", "36.01,false"})
    void ut08ExactSixBlockSphereBoundary(double distanceSquared, boolean inside) {
        double distance = Math.sqrt(distanceSquared);
        assertEquals(inside, DimensionCutTargets.intersects(0, 0, 0, new SlashVolume.Bounds(distance, 0, 0, distance, 0, 0)));
        assertEquals(inside, DimensionCutTargets.intersects(0, 0, 0, new SlashVolume.Bounds(0, distance, 0, 0, distance, 0)));
        assertEquals(inside, DimensionCutTargets.intersects(0, 0, 0, new SlashVolume.Bounds(0, 0, -distance, 0, 0, -distance)));
    }

    @Test void ut08BoxNearestPointIncludesLargeBossPartsButExcludesCubeCorners() {
        assertTrue(DimensionCutTargets.intersects(10, 20, 30, new SlashVolume.Bounds(16, 20, 30, 30, 40, 50)));
        assertFalse(DimensionCutTargets.intersects(0, 0, 0, new SlashVolume.Bounds(5, 5, 5, 6, 6, 6)));
        assertTrue(DimensionCutTargets.intersects(0, 0, 0, new SlashVolume.Bounds(-10, -10, -10, 10, 10, 10)));
    }

    @Test void ut08MultipartCoreGetsOneHurtAttemptThroughAnIntersectingPart() {
        var selected = new DimensionCutTargets<String>();
        UUID core = UUID.randomUUID();
        selected.add(core, "parent", false);
        selected.add(core, "head", true);
        selected.add(core, "wing", true);
        selected.add(core, "parent_again", false);
        selected.add(UUID.randomUUID(), "other", false);
        assertEquals(List.of("head", "other"), selected.snapshot());
        var session = new DimensionCutSession<String>(0, 16, 50);
        session.release(120, true, selected.snapshot(), Set.of());
        List<String> hurt = new ArrayList<>();
        assertTrue(session.resolve(170, true, () -> true, target -> true, hurt::add));
        assertEquals(List.of("head", "other"), hurt);
        assertFalse(session.resolve(170, true, () -> true, target -> true, hurt::add));
    }

    @Test void damageDataUsesTheVanillaCooldownTagAndPreservesArmorAndInvulnerability() throws IOException {
        var damage = resource("data/combatprototype/damage_type/dimension_cut.json");
        assertTrue(damage.contains("\"scaling\":\"never\""));
        var cooldown = resource("data/minecraft/tags/damage_type/bypasses_cooldown.json");
        assertTrue(cooldown.contains("\"replace\":false"));
        assertTrue(cooldown.contains("\"combatprototype:dimension_cut\""));
        for (String old : List.of("punch_wall", "grab_punch", "grab_punch_held"))
            assertTrue(cooldown.contains("\"combatprototype:" + old + "\""));
        assertNull(getClass().getClassLoader().getResource("data/combatprototype/tags/damage_type/bypasses_cooldown.json"));
        for (String tag : List.of("bypasses_armor", "bypasses_invulnerability", "bypasses_effects", "bypasses_resistance")) {
            var path = "data/minecraft/tags/damage_type/" + tag + ".json";
            if (getClass().getClassLoader().getResource(path) != null)
                assertFalse(resource(path).contains("combatprototype:dimension_cut"));
        }
    }

    private String resource(String path) throws IOException {
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s", "");
        }
    }
}
