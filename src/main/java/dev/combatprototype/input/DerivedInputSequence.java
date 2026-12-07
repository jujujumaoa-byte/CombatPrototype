package dev.combatprototype.input;

import java.util.function.Predicate;

public final class DerivedInputSequence<C> {
    private long token, pressedAt, releasedAt;
    private boolean released, pairPending;
    private C candidate;

    public C tap(long next, long nanos, long window, C context, Predicate<C> matches) {
        if (next <= token || token != 0 && !released) return null;
        long elapsed = nanos - pressedAt;
        if (!pairPending || elapsed > window) {
            begin(next, nanos, context);
            pairPending = context != null;
            return null;
        }
        C first = candidate;
        boolean ordered = elapsed >= 0 && nanos - releasedAt >= 0;
        begin(next, nanos, null);
        pairPending = false;
        return ordered && first != null && matches.test(first) ? first : null;
    }

    public boolean hold(long next, long nanos, C context) {
        if (next <= token || token != 0 && !released) return false;
        begin(next, nanos, context);
        return context != null;
    }

    public boolean release(long current, long nanos) {
        if (current != token || released || nanos - pressedAt < 0) return false;
        released = true;
        releasedAt = nanos;
        return true;
    }

    public void cancel(long current) {
        if (current != token) return;
        candidate = null;
        pairPending = false;
        released = true;
        releasedAt = pressedAt;
    }

    public boolean invalidate(Predicate<C> invalid) {
        if (candidate == null || !invalid.test(candidate)) return false;
        candidate = null;
        return true;
    }

    public void discard() {
        candidate = null;
        pairPending = false;
    }

    public C complete(long current, long nanos, long minimum, long maximum, Predicate<C> matches) {
        if (current != token || released || candidate == null) return null;
        long elapsed = nanos - pressedAt;
        C first = candidate;
        candidate = null;
        return elapsed >= minimum && elapsed <= maximum && matches.test(first) ? first : null;
    }

    private void begin(long next, long nanos, C context) {
        token = next;
        pressedAt = nanos;
        released = false;
        candidate = context;
    }
}
