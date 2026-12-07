package dev.combatprototype.dimensioncut;

import dev.combatprototype.attack.SlashVolume;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Release-time sphere geometry and core-UUID selection, independent of the game runtime. */
public final class DimensionCutTargets<T> {
    public static final double RADIUS = 6.0;
    private record Candidate<T>(T target, boolean hurtPart) {}
    private final Map<UUID, Candidate<T>> cores = new LinkedHashMap<>();

    public static boolean intersects(double x, double y, double z, SlashVolume.Bounds box) {
        double dx = x - Math.clamp(x, box.minX(), box.maxX());
        double dy = y - Math.clamp(y, box.minY(), box.maxY());
        double dz = z - Math.clamp(z, box.minZ(), box.maxZ());
        return dx * dx + dy * dy + dz * dz <= RADIUS * RADIUS;
    }

    /** Prefer an intersecting hurt part when its parent can reject the ordinary hurt entry. */
    public void add(UUID coreId, T target, boolean hurtPart) {
        Candidate<T> previous = cores.get(coreId);
        if (previous == null || !previous.hurtPart() && hurtPart)
            cores.put(coreId, new Candidate<>(target, hurtPart));
    }

    public List<T> snapshot() { return cores.values().stream().map(Candidate::target).toList(); }
}
