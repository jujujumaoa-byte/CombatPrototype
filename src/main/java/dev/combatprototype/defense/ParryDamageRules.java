package dev.combatprototype.defense;

import com.mojang.logging.LogUtils;
import dev.combatprototype.compatibility.ParryDamageAdapter;
import dev.combatprototype.config.CombatConfig;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.Logger;

/** Classifies an actual damage attempt; merely calling this never starts or succeeds at parry. */
public final class ParryDamageRules {
    public enum Kind { DIRECT, FALL, EXCLUDED }
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ResourceLocation, ParryDamageAdapter> ADAPTERS = new LinkedHashMap<>();

    /** Register during server setup, or otherwise on the server thread. Order is deterministic. */
    public static void registerAdapter(ResourceLocation id, ParryDamageAdapter adapter) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(adapter, "adapter");
        if (ADAPTERS.putIfAbsent(id, adapter) != null) throw new IllegalArgumentException("Duplicate parry damage adapter: " + id);
    }
    public static void unregisterAdapter(ResourceLocation id) { ADAPTERS.remove(id); }

    public static Kind classify(LivingEntity target, DamageSource source) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(source, "source");
        // An include cannot override a server exclusion or turn landing damage into time stop/phase.
        if (matchesType(source, CombatConfig.PARRY_EXCLUDED_DAMAGE_TYPES.get())
                || matchesTag(source, CombatConfig.PARRY_EXCLUDED_DAMAGE_TAGS.get())) return Kind.EXCLUDED;
        if (source.is(DamageTypeTags.IS_FALL)) return Kind.FALL;
        if (matchesType(source, CombatConfig.PARRY_INCLUDED_DAMAGE_TYPES.get())
                || matchesTag(source, CombatConfig.PARRY_INCLUDED_DAMAGE_TAGS.get())) return Kind.DIRECT;
        for (var entry : ADAPTERS.entrySet()) {
            try {
                Kind decision = entry.getValue().classify(target, source);
                if (decision != null) return decision;
            } catch (RuntimeException error) {
                LOGGER.error("Parry damage adapter {} failed to classify {}", entry.getKey(), source.getMsgId(), error);
                return Kind.EXCLUDED;
            }
        }
        // The accepted baseline covers actual direct damage regardless of whether it has an entity owner.
        // In particular MAGIC is not poison on NeoForge 21.1.265: official poison uses neoforge:poison.
        return Kind.DIRECT;
    }

    private static boolean matchesType(DamageSource source, List<? extends String> values) {
        for (String value : values) {
            ResourceLocation id = ResourceLocation.tryParse(value);
            if (id != null && source.is(ResourceKey.create(Registries.DAMAGE_TYPE, id))) return true;
        }
        return false;
    }
    private static boolean matchesTag(DamageSource source, List<? extends String> values) {
        for (String value : values) {
            ResourceLocation id = ResourceLocation.tryParse(value);
            if (id != null && source.is(TagKey.create(Registries.DAMAGE_TYPE, id))) return true;
        }
        return false;
    }
    private ParryDamageRules() {}
}
