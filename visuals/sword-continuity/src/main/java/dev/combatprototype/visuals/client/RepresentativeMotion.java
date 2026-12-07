package dev.combatprototype.visuals.client;

import dev.combatprototype.visuals.presentation.RepresentativeAction;

/** Original, additive pose offsets. Angles are radians and positions are model pixels. */
public final class RepresentativeMotion {
    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static float smooth(float value) {
        value = clamp(value, 0, 1);
        return value * value * (3 - 2 * value);
    }

    /** Shortest angular path, capped before applying the blend weight. */
    public static float blendAngle(float from, float to, float weight, float maxDelta) {
        float delta = (float) Math.atan2(Math.sin(to - from), Math.cos(to - from));
        return from + clamp(delta, -Math.abs(maxDelta), Math.abs(maxDelta)) * clamp(weight, 0, 1);
    }

    public static float transitionWeight(String actionId, String phase, long elapsed, long duration) {
        var action = RepresentativeAction.find(actionId);
        if (action != null && (phase.equals("recovery") || phase.equals("active"))) return 1;
        return smooth((float) ((double) elapsed / Math.max(1, duration)));
    }

    record Support(float forward, float lateral) {
        static final Support NONE = new Support(0, 0);
    }

    static Support support(String actionId, boolean grounded, boolean blocked, boolean interrupted, double yaw,
                           double deltaX, double deltaY, double deltaZ, double velocityX, double velocityZ) {
        var action = RepresentativeAction.find(actionId);
        if (action == null || !grounded || blocked || interrupted) return Support.NONE;
        boolean step = action.group() == RepresentativeAction.Group.STEP;
        double distance = Math.hypot(deltaX, deltaZ);
        if (!Double.isFinite(distance) || !Double.isFinite(deltaY) || !Double.isFinite(yaw)
                || !Double.isFinite(velocityX) || !Double.isFinite(velocityZ)
                || distance < .006 || distance > (step ? 1.25 : .9) || Math.abs(deltaY) > .60) return Support.NONE;
        if (!step && deltaX * velocityX + deltaZ * velocityZ < -.003) return Support.NONE;
        double angle = Math.toRadians(yaw);
        double forward = -Math.sin(angle) * deltaX + Math.cos(angle) * deltaZ;
        double lateral = -Math.cos(angle) * deltaX - Math.sin(angle) * deltaZ;
        double wantedForward = actionId.contains("forward") || action == RepresentativeAction.PUNCH_SPRINT ? 1
                : actionId.contains("back") ? -1 : 0;
        double wantedLateral = actionId.endsWith("right") ? 1 : actionId.endsWith("left") ? -1 : 0;
        if (wantedForward != 0 || wantedLateral != 0) {
            if ((wantedForward * forward + wantedLateral * lateral) / distance < .35) return Support.NONE;
        }
        float strength = smooth((float) ((distance - .006) / (step ? .26 : .12)))
                * (1 - .8f * smooth((float) (Math.abs(deltaY) / .60)));
        return new Support((float) (forward / distance) * strength, (float) (lateral / distance) * strength);
    }

    static float[] sample(String actionId, String phase, float progress, String bone,
                          boolean mainLeft, boolean firstPerson, Support support) {
        float[] offset = new float[6];
        var action = RepresentativeAction.find(actionId);
        if (action == null || action.phaseOrder(phase) < 0) return offset;
        float fraction = clamp(progress, 0, 1);
        int hand = mainLeft ? -1 : 1;
        boolean rightArm = bone.equals("right_arm"), leftArm = bone.equals("left_arm");
        boolean main = mainLeft ? leftArm : rightArm;
        int side = rightArm ? 1 : leftArm ? -1 : 0;
        if (action.group() == RepresentativeAction.Group.PUNCH) {
            float extend = phase.equals("windup") ? smooth((fraction - .22f) / .78f) : 1 - smooth(fraction);
            float coil = phase.equals("windup") ? (float) Math.sin(Math.PI * fraction) : 0;
            float physical = action == RepresentativeAction.PUNCH_LEFT ? -1 : action == RepresentativeAction.PUNCH_RIGHT ? 1 : 0;
            boolean forwardRoute = action == RepresentativeAction.PUNCH_FORWARD || action == RepresentativeAction.PUNCH_SPRINT;
            float forward = forwardRoute ? Math.max(0, support.forward()) : 0;
            boolean back = action == RepresentativeAction.PUNCH_BACK;
            float retreat = back ? Math.min(0, support.forward()) : 0;
            float power = switch (action) {
                case PUNCH_SPRINT -> 1.28f;
                case PUNCH_HALF -> 1.18f;
                case PUNCH_FULL -> 1.42f;
                case PUNCH_BACK -> .82f;
                default -> 1;
            };
            float load = power > 1 ? power * power : 1;
            if (firstPerson) {
                if (side == 0) return offset;
                if (main) {
                    offset[0] = -.48f * power * extend + .12f * load * coil;
                    offset[1] = -.14f * physical * extend - .08f * hand * power * extend;
                    offset[2] = -.12f * hand * extend;
                    offset[3] = -.65f * hand * extend;
                    offset[4] = .35f * extend;
                    offset[5] = (-1.1f * power - .35f * forward - .25f * retreat) * extend;
                } else {
                    offset[0] = -.12f * extend; offset[2] = side * .08f * extend;
                }
                return offset;
            }
            if (bone.equals("body")) {
                float torso = forwardRoute ? .22f * forward : back ? -.03f + .13f * retreat : .10f * power;
                offset[0] = torso * extend;
                offset[1] = (.18f * hand * power + .25f * physical) * extend - .08f * hand * load * coil;
                offset[2] = -.08f * physical * extend;
            } else if (side != 0) {
                offset[0] = main ? -1.18f * power * extend + .20f * load * coil : -.24f * extend;
                offset[1] = main ? -.16f * hand * extend + .11f * (load - 1) * hand * coil : .10f * side * extend;
                offset[2] = main ? -.12f * hand * extend : .13f * side * extend;
            } else if (bone.equals("right_leg") || bone.equals("left_leg")) {
                int leg = bone.equals("right_leg") ? 1 : -1;
                float outside = leg == Math.signum(support.lateral()) ? 1 : .3f;
                offset[0] = (-.15f * leg * support.forward() - .12f * outside * Math.abs(support.lateral())) * extend;
                offset[2] = -.16f * support.lateral() * outside * extend;
            }
        } else if (action == RepresentativeAction.PUNCH_CHARGE) {
            float gather = smooth(fraction);
            if (main) {
                offset[0] = (firstPerson ? .20f : .42f) * gather;
                offset[1] = .24f * hand * gather;
                offset[2] = .25f * hand * gather;
                if (firstPerson) {
                    offset[3] = .55f * hand * gather;
                    offset[4] = .30f * gather;
                    offset[5] = .65f * gather;
                }
            } else if (side != 0) {
                offset[0] = (firstPerson ? -.16f : -.38f) * gather;
                offset[2] = -.10f * side * gather;
            } else if (!firstPerson && bone.equals("body")) {
                offset[1] = -.23f * hand * gather;
                offset[0] = .07f * gather;
            }
        } else if (action == RepresentativeAction.SWORD_SWEEP) {
            boolean windup = phase.equals("windup");
            float set = windup ? smooth(fraction / .38f) * (1 - smooth((fraction - .38f) / .62f)) : 0;
            float strike = windup ? smooth((fraction - .38f) / .62f) : 1 - smooth((fraction - .18f) / .82f);
            float carry = windup ? 0 : smooth(fraction / .18f) * (1 - smooth((fraction - .18f) / .55f));
            if (main) {
                offset[0] = (firstPerson ? .46f : 1) * (-.72f * set - 1.08f * strike + .18f * carry);
                offset[1] = (firstPerson ? .34f : 1) * hand * (.79f * set - .58f * strike - .15f * carry);
                offset[2] = (firstPerson ? .38f : 1) * hand * (.42f * set - .56f * strike);
                if (firstPerson) {
                    offset[3] = hand * (.42f * set - 1.18f * strike);
                    offset[4] = .65f * set + .12f * strike;
                    offset[5] = .38f * set - 1.15f * strike;
                }
            } else if (!firstPerson && bone.equals("body")) {
                offset[0] = .09f * Math.max(0, support.forward()) * strike;
                offset[1] = hand * (-.28f * set + .36f * strike + .08f * carry);
                offset[2] = hand * (.08f * set - .12f * strike);
            } else if (!firstPerson && (bone.equals("right_leg") || bone.equals("left_leg"))) {
                int leg = bone.equals("right_leg") ? 1 : -1;
                offset[0] = -.11f * leg * support.forward() * strike;
                offset[2] = -.12f * support.lateral() * strike;
            }
        } else if (action.group() == RepresentativeAction.Group.STEP) {
            float envelope = 1 - smooth(fraction);
            float scale = phase.equals("short_step") ? .55f : 1;
            float lateral = support.lateral();
            float forward = support.forward();
            if (firstPerson) {
                float strength = Math.min(1, Math.abs(forward) + Math.abs(lateral));
                if (side != 0) { offset[0] = -.08f * envelope * scale * strength; offset[2] = side * .04f * envelope * scale * strength; }
            } else if (bone.equals("body")) {
                offset[0] = .12f * forward * envelope * scale;
                offset[2] = -.12f * lateral * envelope * scale;
            } else if (bone.equals("right_leg") || bone.equals("left_leg")) {
                int leg = bone.equals("right_leg") ? 1 : -1;
                offset[0] = -.27f * forward * leg * envelope * scale;
                offset[2] = -.16f * lateral * envelope * scale;
            } else if (side != 0) offset[0] = .12f * forward * side * envelope * scale;
        } else if (action == RepresentativeAction.BASIC_PARRY || action == RepresentativeAction.ORDINARY_PARRY) {
            float weight = phase.equals("guard") ? smooth(fraction) : 1 - smooth(fraction);
            float deflect = phase.equals("confirm") ? (float) Math.sin(Math.PI * fraction) : 0;
            if (side != 0) {
                float reach = action == RepresentativeAction.ORDINARY_PARRY && main ? 1.18f : 1;
                offset[0] = (firstPerson ? -.24f : -.65f) * weight * reach;
                offset[1] = side * (-.18f * weight + .18f * deflect);
                offset[2] = -.22f * side * weight;
                if (firstPerson) { offset[3] = -.25f * side * weight; offset[4] = .3f * weight; }
            } else if (!firstPerson && bone.equals("body")) offset[0] = -.04f * weight;
        } else if (action == RepresentativeAction.AXE_DEFENSE) {
            float held = phase.equals("held") ? 1 : smooth(fraction);
            float yield = phase.equals("held") ? (1 - smooth(fraction * 5)) * .10f : 0;
            if (main) {
                offset[0] = (firstPerson ? -.33f : -.79f) * held + yield;
                offset[1] = -.21f * hand * held;
                offset[2] = -.39f * hand * held;
                if (firstPerson) {
                    offset[3] = -1.04f * hand * held;
                    offset[4] = .50f * held;
                    offset[5] = -.54f * held;
                }
            } else if (side != 0) {
                offset[0] = (firstPerson ? -.13f : -.36f) * held;
                offset[1] = -.13f * side * held;
            } else if (!firstPerson && bone.equals("body")) {
                offset[0] = .08f * held;
                offset[1] = .12f * hand * held;
            }
        }
        return offset;
    }

    private RepresentativeMotion() {}
}
