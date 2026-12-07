package dev.combatprototype.client;

import dev.combatprototype.network.DimensionCutStatePayload;
import dev.combatprototype.dimensioncut.DimensionCutSession;
import java.util.List;
import net.neoforged.bus.api.Event;

/** Validated Terra hooks. Listeners receive display state and own their resource instances. */
public final class ClientDimensionCutTimelineEvent extends Event {
    private final DimensionCutStatePayload data;
    public ClientDimensionCutTimelineEvent(DimensionCutStatePayload data) { this.data = data; }
    public DimensionCutStatePayload data() { return data; }
    public List<String> eventNames() {
        return switch (data.stage()) {
            case DimensionCutStatePayload.CHARGE_START -> List.of("DIMENSION_CHARGE_START");
            case DimensionCutStatePayload.CHARGE_PROGRESS -> List.of("DIMENSION_CHARGE_PROGRESS");
            case DimensionCutStatePayload.CHARGE_FULL -> List.of("DIMENSION_CHARGE_FULL");
            case DimensionCutStatePayload.CHARGE_CANCEL -> List.of("DIMENSION_CHARGE_CANCEL");
            case DimensionCutStatePayload.CUT_START -> {
                if (data.branch() == DimensionCutStatePayload.NORMAL) yield List.of("DIMENSION_CUT_START_NORMAL");
                if (data.cameraAudience()) yield List.of("DIMENSION_CUT_START_PERFECT", "DIMENSION_CAMERA_START");
                yield List.of("DIMENSION_CUT_START_PERFECT");
            }
            case DimensionCutStatePayload.CUT_RESOLVE -> data.branch() == DimensionCutStatePayload.PERFECT
                    && data.durationTicks() == DimensionCutSession.PERFECT_PERFORMANCE_TICKS && data.cameraAudience()
                    ? List.of("DIMENSION_CUT_RESOLVE", "DIMENSION_CAMERA_STOP") : List.of("DIMENSION_CUT_RESOLVE");
            case DimensionCutStatePayload.CUT_END -> List.of("DIMENSION_CUT_END");
            case DimensionCutStatePayload.CAMERA_STOP -> List.of("DIMENSION_CAMERA_STOP");
            default -> List.of();
        };
    }
}
