package dev.combatprototype.network;

import dev.combatprototype.ability.Ability;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;

public final class OwnerPresentationReceipts {
    public static void accepted(ServerPlayer player, String actionId) {
        CombatPresentationSync.sendOwner(player, subject -> new CombatPresentationPayload.Availability(
                subject, actionId, "attempt_accepted", "unknown", -1));
    }

    public static void rejected(ServerPlayer player, String actionId, String reason) {
        rejected(player, actionId, reason, -1);
    }

    public static void rejected(ServerPlayer player, String actionId, String reason, long cooldownEndTick) {
        CombatPresentationSync.sendOwner(player, subject -> new CombatPresentationPayload.Availability(
                subject, actionId, "attempt_rejected", reason, cooldownEndTick));
    }

    public static String derivedAction(Ability ability) {
        return "derived_" + ability.name().toLowerCase(Locale.ROOT);
    }

    private OwnerPresentationReceipts() {}
}
