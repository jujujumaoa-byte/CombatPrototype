package dev.combatprototype.defense;

import dev.combatprototype.CombatMod;
import dev.combatprototype.charge.SlashCooldown;
import dev.combatprototype.ultimate.UltimateCooldown;
import java.util.Collection;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid = CombatMod.ID)
public final class CombatCooldownCommand {
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("combatprototype")
                .then(Commands.literal("reset_cooldowns").requires(source -> source.hasPermission(2))
                        .executes(context -> reset(context.getSource(), List.of(context.getSource().getPlayerOrException())))
                        .then(Commands.argument("players", EntityArgument.players())
                                .executes(context -> reset(context.getSource(), EntityArgument.getPlayers(context, "players"))))));
    }

    private static int reset(CommandSourceStack source, Collection<ServerPlayer> players) {
        for (var player : players) {
            DomainSkills.clearCooldowns(player);
            SlashCooldown.reset(player);
            UltimateCooldown.reset(player);
            AxeDefense.clearCooldown(player);
            MicroDodgeManager.clearCooldown(player);
            PerfectDodgeManager.clearCooldown(player);
            ParryManager.resetCooldowns(player);
        }
        source.sendSuccess(() -> Component.translatable("commands.combatprototype.reset_cooldowns", players.size()), false);
        return players.size();
    }

    private CombatCooldownCommand() {}
}
