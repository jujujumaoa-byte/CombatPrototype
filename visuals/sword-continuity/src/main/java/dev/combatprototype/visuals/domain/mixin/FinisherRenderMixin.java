package dev.combatprototype.visuals.domain.mixin;

import dev.combatprototype.visuals.client.ExpansionEffects;
import dev.combatprototype.visuals.client.ExpansionRenderer;
import dev.combatprototype.visuals.client.FinisherDanceRenderer;
import java.util.Map;
import java.util.UUID;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ExpansionRenderer.class, remap = false)
abstract class FinisherRenderMixin {
    // Draw exactly once at the base renderer's sword pass. The other passes continue normally.
    @Redirect(method = "render", at = @At(value = "FIELD",
            target = "Ldev/combatprototype/visuals/client/ExpansionEffects;FINISHERS:Ljava/util/Map;"))
    private static Map<UUID, ExpansionEffects.Finisher> combatprototype$swords(RenderLevelStageEvent event) {
        FinisherDanceRenderer.draw(event);
        return Map.of();
    }
}