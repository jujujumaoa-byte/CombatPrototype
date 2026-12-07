package dev.combatprototype.client;

import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.network.DimensionCutStatePayload;

public final class ClientDimensionCutInputHandler {
    static void cancelToken(long candidate) {}
    static void receive(DimensionCutStatePayload payload) {}
    static void receive(BodyslamStatePayload payload) {}

    private ClientDimensionCutInputHandler() {}
}
