package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Production provider; isolated GameTest players keep their explicit providers and failure-path tests. */
public final class BuiltinDefenseEffects {
    public static void register() {
        ParryEffects.register(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "builtin_effects"), new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) {
                return player.server.getPlayerList().getPlayer(player.getUUID()) == player;
            }
            @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
                return activate(player, outcome);
            }
        });
    }
    /** Actual effect entry used by the production provider and explicit integration tests. */
    public static ParryEffects.RunningEffect activate(ServerPlayer player, ParryOutcome outcome) {
        return outcome == ParryOutcome.TIME_STOP ? TimeStopManager.start(player) : EvasiveEffects.start(player, outcome);
    }
    private BuiltinDefenseEffects() {}
}
