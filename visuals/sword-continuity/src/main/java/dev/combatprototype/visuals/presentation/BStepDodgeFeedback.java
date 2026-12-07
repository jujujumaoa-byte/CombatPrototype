package dev.combatprototype.visuals.presentation;

import dev.combatprototype.network.BStepPresentationFeedback;
import dev.combatprototype.visuals.client.Foley;
import dev.combatprototype.visuals.client.VisualConfig;
import net.minecraft.client.player.AbstractClientPlayer;

final class BStepDodgeFeedback {
    enum Cue {
        DODGE("b_step_dodge", .52F, 1F),
        EXTREME("b_step_dodge_extreme", .42F, 1.32F);

        private final String sound;
        private final float gain;
        private final float pitch;

        Cue(String sound, float gain, float pitch) {
            this.sound = sound;
            this.gain = gain;
            this.pitch = pitch;
        }
    }

    static boolean accepts(CombatPresentationClient.Feedback result) {
        return cueFor(result) != null;
    }

    static Cue cueFor(CombatPresentationClient.Feedback result) {
        if (result.instanceId() <= 0 || result.phaseId() < 0 || result.targetEntityId() != -1) return null;
        return switch (result.result()) {
            case BStepPresentationFeedback.DODGE -> Cue.DODGE;
            case BStepPresentationFeedback.EXTREME -> Cue.EXTREME;
            default -> null;
        };
    }

    static void play(AbstractClientPlayer player, CombatPresentationClient.Feedback result) {
        var cue = cueFor(result);
        boolean enabled = !VisualConfig.SPEC.isLoaded() || VisualConfig.UX04_DODGE_SOUND.get();
        if (cue != null && enabled && Ticket16Options.cuesAudio()) {
            Foley.play(cue.sound, player.position().add(0, player.getBbHeight() * .58, 0), cue.gain, cue.pitch);
        }
    }

    private BStepDodgeFeedback() {}
}
