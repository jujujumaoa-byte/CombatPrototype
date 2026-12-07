package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Production provider; isolated GameTest players keep their explicit providers and failure-path tests. */
public final class BuiltinDefenseEffects {
    public static void register() {
        ParryEffects.register(ResourceLocation.fromNamespaceAndPath(CombatMod.ID, "builtin_effects"), new ParryEffects.Provider() {
            @Override public boolean supports(ServerPlayer player, ParryOutcome outcome) {
                return isLivePlayer(player);
            }
            @Override public ParryEffects.RunningEffect start(ServerPlayer player, ParryOutcome outcome) {
                return activateRated(player, outcome);
            }
        });
    }
    public static ParryEffects.RunningEffect activateRated(ServerPlayer player, ParryOutcome outcome) {
        return switch (outcome) {
            case TIME_STOP -> TimeStopManager.startRated(player);
            // Perfect phase begins on its owned A use press. A hit cannot create one through the legacy window.
            case PHASE -> null;
            case DODGE -> EvasiveEffects.start(player, outcome);
        };
    }
    /** Isolated effect harnesses may supply their own provider and construct legacy states. */
    public static ParryEffects.RunningEffect activate(ServerPlayer player, ParryOutcome outcome) {
        return outcome == ParryOutcome.TIME_STOP ? TimeStopManager.start(player) : EvasiveEffects.start(player, outcome);
    }
    public static boolean isLivePlayer(ServerPlayer player) {
        return player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }
    private BuiltinDefenseEffects() {}
}
