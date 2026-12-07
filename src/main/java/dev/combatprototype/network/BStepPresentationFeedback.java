package dev.combatprototype.network;

import dev.combatprototype.CombatMod;
import dev.combatprototype.defense.BStepResolvedEvent;
import dev.combatprototype.threat.ThreatEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Publishes the already settled B-step avoidance to the owner and current trackers. */
@EventBusSubscriber(modid = CombatMod.ID)
public final class BStepPresentationFeedback {
    public static final String DODGE = "b_step_dodge";
    public static final String EXTREME = "b_step_dodge_extreme";

    @SubscribeEvent
    public static void resolved(BStepResolvedEvent event) {
        CombatPresentationSync.sendTracked(event.player(), subject -> receipt(subject, event.proof()));
    }

    static CombatPresentationPayload.Feedback receipt(CombatPresentationPayload.Subject subject,
                                                        ThreatEvent.Avoidance proof) {
        var key = proof.key();
        String result = proof.precision() == ThreatEvent.Precision.EXTREME ? EXTREME : DODGE;
        // ThreatLedger allocates these keys across all adapters in the server session.
        return new CombatPresentationPayload.Feedback(subject, key.attackId(), key.phaseId(), result, -1);
    }

    private BStepPresentationFeedback() {}
}
