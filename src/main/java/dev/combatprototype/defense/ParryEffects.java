package dev.combatprototype.defense;

import dev.combatprototype.ability.AbilityTransaction;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Actual stage-five skills plug into this transaction. There are intentionally no pretend default effects. */
public final class ParryEffects {
    public interface RunningEffect {
        boolean isActive();
        int remainingTicks();
        default UUID sourceId() { return null; }
        default AbilityTransaction.Execution execution() { return null; }
        // At a natural end, call ParryManager.effectEnded(player, this) synchronously on the server thread.
        /** Synchronously release every owned state/freeze reason; lifecycle cleanup must be idempotent. */
        void stop();
    }
    public interface Provider {
        boolean supports(ServerPlayer player, ParryOutcome outcome);
        /** Return a genuinely active effect, or null without side effects. Never substitute generic immunity. */
        RunningEffect start(ServerPlayer player, ParryOutcome outcome);
    }
    private static final Map<ResourceLocation, Provider> PROVIDERS = new LinkedHashMap<>();
    public static void register(ResourceLocation id, Provider provider) {
        Objects.requireNonNull(id); Objects.requireNonNull(provider);
        if (PROVIDERS.putIfAbsent(id, provider) != null) throw new IllegalArgumentException("Duplicate parry provider: " + id);
    }
    public static void unregister(ResourceLocation id) { PROVIDERS.remove(id); }
    static RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
        for (Provider provider : PROVIDERS.values()) if (provider.supports(player, outcome)) return provider.start(player, outcome);
        return null;
    }
    private ParryEffects() {}
}
