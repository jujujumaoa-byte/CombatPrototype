package dev.combatprototype.network;

import com.mojang.logging.LogUtils;
import dev.combatprototype.ability.Ability;
import dev.combatprototype.defense.ParryManager;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class DerivedInputFeedback {
    private static final int INTERVAL_TICKS = 20;
    private static final Map<ServerPlayer, Long> NEXT_NOTICE = new WeakHashMap<>();

    public static void rejected(ServerPlayer player, boolean confirmation) {
        rejected(player, confirmation, null, 0);
    }

    public static void rejected(ServerPlayer player, boolean confirmation, Ability ability, long cooldownTicks) {
        try {
            long now = ParryManager.clock(player);
            if (now < NEXT_NOTICE.getOrDefault(player, 0L)) return;
            var message = Component.translatable(confirmation ? "combatprototype.ultimate.confirmation_rejected"
                    : "combatprototype.derived.unavailable");
            if (ability != null && cooldownTicks > 0) {
                message = switch (ability) {
                    case VOID_DOMAIN -> Component.translatable("combatprototype.derived.void_cooldown");
                    case GARDEN_DOMAIN -> Component.translatable("combatprototype.derived.garden_cooldown");
                    case BODYSLAM, DIMENSION_CUT ->
                            Component.translatable("combatprototype.ultimate.shared_cd", (cooldownTicks + 19) / 20);
                    default -> message;
                };
            }
            NEXT_NOTICE.put(player, now + INTERVAL_TICKS);
            CombatPresentation.notice(player, message);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().debug("Unable to sample combat input feedback for {}", player.getUUID(), failure);
        }
    }

    private DerivedInputFeedback() {}
}
