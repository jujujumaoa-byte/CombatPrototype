package dev.combatprototype.visuals.client;

/** Samples the same transition for PAL and the first-person view model. Null is the incoming pose. */
final class SwordPoseSampler {
    @FunctionalInterface
    interface Track {
        float[] sample(SwordChargePose.Key key);
    }

    static float[] sample(SwordChargePose.Pose pose, float[] base, Track track) {
        if (pose == null) return base;
        if (pose instanceof SwordChargePose.Frame frame) {
            float[] value = track.sample(frame.key());
            return value == null ? base : value;
        }
        var blend = (SwordChargePose.Blend) pose;
        var from = sample(blend.from(), base, track);
        var to = sample(blend.to(), base, track);
        float[] value = new float[6];
        for (int axis = 0; axis < 3; axis++) {
            float difference = (float) Math.IEEEremainder(to[axis] - from[axis], Math.TAU);
            value[axis] = from[axis] + difference * blend.weight();
            value[axis + 3] = from[axis + 3] + (to[axis + 3] - from[axis + 3]) * blend.weight();
        }
        return value;
    }

    private SwordPoseSampler() {}
}
