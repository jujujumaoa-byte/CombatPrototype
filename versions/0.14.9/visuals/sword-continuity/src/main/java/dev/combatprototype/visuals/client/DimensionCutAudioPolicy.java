package dev.combatprototype.visuals.client;

import dev.combatprototype.dimensioncut.DimensionCutSession;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Pure, immediate event policy: no predicted or queued audio survives cancellation. */
final class DimensionCutAudioPolicy {
    static final String GLASS = "sfx_dimension_cut_glass_resolve_v001";
    static final String WHOOSH = "sfx_dimension_cut_normal_whoosh_v001";
    static final String EASTER_EGG = "sfx_dimension_cut_easter_egg";
    static boolean bypassesMute(String sound) {
        return GLASS.equals(sound) || EASTER_EGG.equals(sound);
    }
    enum Branch { NONE, NORMAL, PERFECT }
    private static final UUID NO_INSTANCE = new UUID(0, 0);
    private static final class Cast {
        final UUID instance;
        final long token;
        final Set<String> played = new HashSet<>();
        Branch branch = Branch.NONE;
        int duration;
        boolean closed;
        Cast(UUID instance, long token) { this.instance = instance; this.token = token; }
    }

    // One tombstone per owner, retained until disconnect. Superseded tokens cannot replay old casts.
    // A played key consists of owner + instanceId + token + canonical event, independently of sequence.
    private final Map<UUID, Cast> casts = new HashMap<>();

    String accept(UUID owner, UUID instance, long token, String event, Branch branch, int tick, int duration) {
        if (owner == null || instance == null || instance.equals(NO_INSTANCE) || token <= 0 || event == null
                || branch == null || tick < 0 || duration <= 0) return null;
        boolean chargeStart = event.equals("DIMENSION_CHARGE_START") && branch == Branch.NONE
                && tick == 0 && duration == DimensionCutSession.CHARGE_TICKS;
        boolean normalStart = event.equals("DIMENSION_CUT_START_NORMAL") && branch == Branch.NORMAL;
        boolean perfectStart = event.equals("DIMENSION_CUT_START_PERFECT") && branch == Branch.PERFECT;
        boolean cutStart = (normalStart || perfectStart) && duration <= 100 && tick < duration;
        Cast cast = casts.get(owner);
        if (cast == null || !cast.instance.equals(instance)) {
            if (!(chargeStart || cutStart) || cast != null && token <= cast.token) return null;
            cast = new Cast(instance, token);
            casts.put(owner, cast);
        }
        if (cast.token != token || cast.closed) return null;
        if (event.equals("DIMENSION_CHARGE_CANCEL") || event.equals("DIMENSION_CUT_END") || event.equals("DIMENSION_CAMERA_STOP")) {
            cast.closed = true;
            return null;
        }
        if (cutStart) {
            if (cast.branch != Branch.NONE && (cast.branch != branch || cast.duration != duration)) return null;
            cast.branch = branch;
            cast.duration = duration;
            if (normalStart && tick == 0 && cast.played.add("DIMENSION_CUT_START_NORMAL")) return WHOOSH;
        }
        if (event.equals("DIMENSION_CUT_RESOLVE") && branch == Branch.NORMAL && cast.branch == Branch.NORMAL
                && cast.duration == duration && tick == duration && cast.played.add("DIMENSION_CUT_RESOLVE"))
            return "sfx_dimension_cut_normal_resolve";
        if (event.equals("DIMENSION_CUT_RESOLVE") && branch == Branch.PERFECT && cast.branch == Branch.PERFECT
                && duration == DimensionCutSession.PERFECT_PERFORMANCE_TICKS && cast.duration == duration
                && tick == duration && cast.played.add("DIMENSION_CUT_RESOLVE")) return GLASS;
        return null;
    }

    void disconnect() { casts.clear(); }
}
