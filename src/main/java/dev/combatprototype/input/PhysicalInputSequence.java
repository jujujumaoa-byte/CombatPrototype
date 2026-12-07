package dev.combatprototype.input;

import java.util.EnumMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** A connection-wide high-water mark and the latest press retained per route. */
final class PhysicalInputSequence<C> {
    enum Route { CHARGE, PARRY, PHASE_DASH, DERIVED_ATTACK, DERIVED_BACK, DERIVED_SNEAK, DIRECT_ATTACK, DIRECT_BACK,
        MODIFIER, ULTIMATE_SNEAK, AXE_DEFENSE, NATIVE_USE }

    record Press<C>(long token, C context, boolean released) {}

    private long newest;
    private final EnumMap<Route, Press<C>> presses = new EnumMap<>(Route.class);

    boolean reserve(long token) {
        if (token <= newest) return false;
        newest = token;
        return true;
    }

    boolean isNewest(long token) {
        return token == newest;
    }

    void start(Route route, long token, C context) {
        presses.put(route, new Press<>(token, context, false));
    }

    Press<C> matching(Route route, long token) {
        Press<C> press = presses.get(route);
        return press != null && press.token() == token ? press : null;
    }

    boolean unreleased(Route route) {
        Press<C> press = presses.get(route);
        return press != null && !press.released();
    }

    boolean release(Route route, long token) {
        Press<C> press = matching(route, token);
        if (press == null || press.released()) return false;
        presses.put(route, new Press<>(token, press.context(), true));
        return true;
    }

    Press<C> cancel(Route route, long token) {
        Press<C> press = matching(route, token);
        if (press != null) presses.remove(route);
        return press;
    }

    Press<C> cancel(Route route) {
        return presses.remove(route);
    }

    void invalidate(Predicate<C> invalid, BiConsumer<Route, Press<C>> consumer) {
        invalidatePresses(press -> invalid.test(press.context()), consumer);
    }

    void invalidateThrough(long token, BiConsumer<Route, Press<C>> consumer) {
        newest = Math.max(newest, token);
        invalidatePresses(press -> press.token() <= token, consumer);
    }

    private void invalidatePresses(Predicate<Press<C>> invalid, BiConsumer<Route, Press<C>> consumer) {
        for (Route route : Route.values()) {
            Press<C> press = presses.get(route);
            if (press != null && invalid.test(press)) {
                presses.remove(route);
                consumer.accept(route, press);
            }
        }
    }

    void clear() {
        presses.clear();
    }
}
