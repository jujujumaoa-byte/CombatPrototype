package dev.combatprototype.ability;

import dev.combatprototype.defense.PerfectCounterattack;
import java.util.Objects;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/** Created after the server executor validates the owned input, posture and any required target. */
public record AbilityRequest(ServerPlayer player, ResourceKey<Level> dimension, long requestId, Ability ability,
                             AbilityTransaction.Execution parent, boolean cooldownReady) {
    public AbilityRequest {
        Objects.requireNonNull(player);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(ability);
    }

    public static AbilityRequest direct(ServerPlayer player, Ability ability, boolean cooldownReady) {
        return new AbilityRequest(player, player.level().dimension(), PerfectCounterattack.nextActionId(), ability,
                null, cooldownReady);
    }

    public static AbilityRequest derived(ServerPlayer player, Ability ability, AbilityTransaction.Execution parent,
                                         boolean cooldownReady) {
        return new AbilityRequest(player, player.level().dimension(), PerfectCounterattack.nextActionId(), ability,
                Objects.requireNonNull(parent), cooldownReady);
    }
}
