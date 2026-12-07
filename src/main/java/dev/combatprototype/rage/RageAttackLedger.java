package dev.combatprototype.rage;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class RageAttackLedger<Action> {
    private static final class Flight<Action> {
        final WeakReference<Action> action;
        final Set<UUID> cores = new HashSet<>();

        Flight(Action action) {
            this.action = new WeakReference<>(action);
        }
    }

    private final Map<Long, Flight<Action>> flights = new HashMap<>();

    void committed(long attackId, Action action) {
        flights.putIfAbsent(attackId, new Flight<>(action));
    }

    boolean reserve(long attackId, Action action, UUID core) {
        var flight = flights.get(attackId);
        return flight != null && flight.action.get() == action && flight.cores.add(core);
    }

    void finished(long attackId, Action action) {
        var flight = flights.get(attackId);
        if (flight != null && flight.action.get() == action) flights.remove(attackId);
    }

    void pruneAbandoned() {
        flights.values().removeIf(flight -> flight.action.get() == null);
    }
}
