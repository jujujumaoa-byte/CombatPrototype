package dev.combatprototype.visuals.client.b1;

import java.util.List;

/** Six rigid vanilla bones. No elbow bones, arm scaling, or independent shoulder relocation. */
public final class B1SheathPose {
    public static final double HAND_REACH = 9.0 / 16;
    public static final double LEFT_GRIP_BEHIND = .17;
    public static final double RIGHT_GRIP_AHEAD = .26;
    public static final double DRAW_DISTANCE = .10;
    private static final double CHARGE_DRAW_DISTANCE = .50;
    public static final double HILT_LENGTH = .39;
    public static final float KNEE_HEIGHT = 6f / 16;
    public static final B1Vector HAND_ANCHOR = new B1Vector(0, HAND_REACH, 0);
    static final B1Vector WEAPON_OFFSET = new B1Vector(0, -.010, -.038);
    private static final double EYE_HEIGHT = .19;
    public record Bone(B1Vector pivot, B1Vector rotation) {
        public B1Vector point(B1Vector local) { return local.rotate(rotation).add(pivot); }
    }
    public record Pose(Bone head, Bone body, Bone leftArm, Bone rightArm, Bone leftLeg, Bone rightLeg,
                       B1Vector leftContact, B1Vector rightContact, B1Vector mouth, B1Vector axis,
                       double draw, B1Vector handAnchor) {
        public Pose(Bone head, Bone body, Bone leftArm, Bone rightArm, Bone leftLeg, Bone rightLeg,
                    B1Vector leftContact, B1Vector rightContact, B1Vector mouth, B1Vector axis, double draw) {
            this(head, body, leftArm, rightArm, leftLeg, rightLeg,
                    leftContact, rightContact, mouth, axis, draw, HAND_ANCHOR);
        }
        public List<Bone> bones() { return List.of(head, body, leftArm, rightArm, leftLeg, rightLeg); }
        public double contactError() {
            return Math.max(leftArm.point(handAnchor).distance(leftContact),
                    rightArm.point(handAnchor).distance(rightContact));
        }
        /** Separating-axis proof for the two actual wide-skin palm boxes (last three arm pixels). */
        public double palmSeparation() {
            double leftMax = Double.NEGATIVE_INFINITY, rightMin = Double.POSITIVE_INFINITY;
            for (int side = 0; side < 2; side++) {
                Bone arm = side == 0 ? leftArm : rightArm;
                double[] xs = side == 0 ? new double[]{-1.0 / 16, 3.0 / 16} : new double[]{-3.0 / 16, 1.0 / 16};
                for (double x : xs) for (double y : new double[]{7.0 / 16, 10.0 / 16}) for (double z : new double[]{-2.0 / 16, 2.0 / 16}) {
                    double projection = arm.point(new B1Vector(x, y, z)).dot(axis);
                    if (side == 0) leftMax = Math.max(leftMax, projection); else rightMin = Math.min(rightMin, projection);
                }
            }
            return rightMin - leftMax;
        }
        /** Positive separation from the torso AABB, in its own rotated frame. */
        public double torsoClearance(B1Vector point) {
            B1Vector p = point.subtract(body.pivot).inverseRotate(body.rotation);
            double dx = Math.max(Math.abs(p.x()) - .25, 0);
            double dy = Math.max(Math.max(-p.y(), p.y() - .75), 0);
            double dz = Math.max(Math.abs(p.z()) - .125, 0);
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    public static Pose sample(double tick) {
        return sample(tick, 41, 6, 0);
    }

    /**
     * V0.12 Pacing & Iaido Rework:
     * Calm, grounded left-waist Iaido posture during the buildup and orbit, followed by a short,
     * crisp, decisive thumb-and-hilt sheathing snap ("收刀入鞘，万物已断").
     */
    public static Pose sample(double tick, double pushStart, double pushTicks, double palmDepth) {
        double push = smooth((tick - pushStart) / pushTicks);
        double settle = smooth((tick - pushStart - pushTicks) / 2.2);
        B1Vector handAnchor = new B1Vector(0, HAND_REACH, palmDepth);
        double turn = smooth((tick - 5) / 29);
        double load = 1 - smooth(tick/13.0);
        B1Vector torsoRotation = B1Vector.degrees(-2 - turn + settle + 8 * load, -23 - turn * 7 + push * 6 - 9 * load, -2 - turn + settle - 3 * load);
        B1Vector torsoPosition = new B1Vector(.012 + .008 * turn, .006 + .007 * turn - .004 * push - .055*load, .008 - .006 * turn);
        Bone body = new Bone(torsoPosition, torsoRotation);
        Bone head = new Bone(body.point(B1Vector.ZERO), B1Vector.degrees(2.5 + 1.5 * turn - 1.2 * settle, -5 - 6 * turn + 4.5 * push, -1 + settle));
        Bone leftLeg = new Bone(body.point(new B1Vector(1.9 / 16, .75, 0)), B1Vector.degrees(-4 - turn + 2 * push, -7 - 2 * turn, -2 - turn));
        Bone rightLeg = new Bone(body.point(new B1Vector(-1.9 / 16, .75, 0)), B1Vector.degrees(6 + 2 * turn - 2 * push, 6 + 2 * turn, 3 + 1.5 * turn));
        return grip(body, head, leftLeg, rightLeg, new B1Vector(-.90, -.36, -.16),
                new B1Vector(.40, .64, -.21), DRAW_DISTANCE * (1 - push), handAnchor);
    }

    public record Crouch(Pose pose, double leftKnee, double rightKnee) {}
    private record Leg(Bone thigh, double knee) {}

    public static Crouch crouch(double tick, double pushStart, double pushTicks) {
        return crouch(tick, pushStart, pushTicks, tick);
    }

    public static Crouch crouch(double tick, double pushStart, double pushTicks, double breathTick) {
        double push = smooth((tick - pushStart) / pushTicks);
        double breath = Math.sin(breathTick * Math.TAU / 65);
        return solveCrouch(DRAW_DISTANCE * (1 - push), 1, breath, push);
    }

    public static double chargeDraw(double progress) {
        double t = Math.clamp(progress, 0, 1);
        double seated = t * t * (2.65 - 1.65 * t);
        return DRAW_DISTANCE + (CHARGE_DRAW_DISTANCE - DRAW_DISTANCE) * (1 - seated);
    }

    public static Crouch charging(double progress) {
        return solveCrouch(chargeDraw(progress), smooth(progress / .09),
                Math.sin((progress - 1) * 120 * Math.TAU / 65), 0);
    }

    private static Crouch solveCrouch(double draw, double lowered, double breath, double push) {
        B1Vector hips = new B1Vector(-.015, .918 + .070 * lowered + .006 * breath, .175);
        B1Vector rotation = B1Vector.degrees(14 + 4 * lowered + .6 * breath - 2 * push,
                -21 + 8 * lowered + 2 * push, -4);
        Bone body = new Bone(hips.subtract(new B1Vector(0, .75, 0).rotate(rotation)), rotation);
        Leg left = plant(hips.add(new B1Vector(.144, 0, -.075)), .26, -17);
        Leg right = plant(hips.add(new B1Vector(-.144, 0, .060)), .073, 20);
        Pose pose = grip(body, null, left.thigh, right.thigh, new B1Vector(-.77, -.57, -.30),
                new B1Vector(.44, .56, -.40), draw, new B1Vector(0, HAND_REACH, -.09));
        return new Crouch(pose, left.knee, right.knee);
    }

    private static Leg plant(B1Vector hip, double forward, double yaw) {
        // Keep the downhill corner of the tilted boot at the floor as the hips breathe.
        double down = 1.5 - hip.y();
        double aim = 0, halfBend = 0;
        for (int i = 0; i < 4; i++) {
            aim = Math.atan2(-forward, down);
            halfBend = Math.acos(Math.min(1, Math.hypot(forward, down) / (2 * KNEE_HEIGHT)));
            down = 1.5 - hip.y() - .125 * Math.abs(Math.sin(aim + halfBend));
        }
        return new Leg(new Bone(hip, new B1Vector(aim - halfBend, Math.toRadians(yaw), 0)), 2 * halfBend);
    }

    private static Pose grip(Bone body, Bone head, Bone leftLeg, Bone rightLeg, B1Vector direction,
                             B1Vector sheathHand, double draw, B1Vector handAnchor) {
        double reach = handAnchor.length();
        B1Vector leftShoulder = body.point(new B1Vector(5.0 / 16, 2.0 / 16, 0));
        B1Vector rightShoulder = body.point(new B1Vector(-5.0 / 16, 2.0 / 16, 0));
        B1Vector axis = direction.unit().rotate(body.rotation());
        double separation = LEFT_GRIP_BEHIND + RIGHT_GRIP_AHEAD + draw;

        B1Vector secondCenter = rightShoulder.subtract(axis.scale(separation));
        B1Vector centers = secondCenter.subtract(leftShoulder);
        double distance = centers.length();
        if (distance >= 2 * reach) throw new IllegalStateException("Unreachable six-bone contact");
        B1Vector normal = centers.scale(1 / distance);
        B1Vector circleCenter = leftShoulder.add(secondCenter).scale(.5);
        double circleRadius = Math.sqrt(reach * reach - distance * distance / 4);
        B1Vector desired = body.point(sheathHand).subtract(circleCenter);
        B1Vector tangent = desired.subtract(normal.scale(desired.dot(normal))).unit();
        B1Vector left = circleCenter.add(tangent.scale(circleRadius));
        B1Vector right = left.add(axis.scale(separation));
        B1Vector mouth = left.add(axis.scale(LEFT_GRIP_BEHIND));
        if (head == null) {
            B1Vector blade = mouth.add(axis.scale(Math.min(.05, draw * .5))).add(WEAPON_OFFSET);
            head = lookAtBlade(body.point(new B1Vector(.025, .048, .037)), blade);
        }
        return new Pose(head, body, reach(leftShoulder, left, handAnchor), reach(rightShoulder, right, handAnchor), leftLeg, rightLeg,
                left, right, mouth, axis, draw, handAnchor);
    }

    private static Bone lookAtBlade(B1Vector neck, B1Vector blade) {
        B1Vector target = blade.subtract(neck);
        // Account for the eyes sitting above and forward of the head pivot.
        double pitch = Math.atan2(target.y(), Math.hypot(target.x(), target.z()))
                + Math.asin(EYE_HEIGHT / target.length());
        double yaw = Math.atan2(-target.x(), -target.z());
        return new Bone(neck, new B1Vector(pitch, yaw, 0));
    }

    private static Bone reach(B1Vector shoulder, B1Vector target, B1Vector anchor) {
        B1Vector d = target.subtract(shoulder).scale(1 / anchor.length());
        double x = Math.asin(Math.clamp(d.z(), -1, 1)) - Math.atan2(anchor.z(), anchor.y());
        double z = Math.atan2(-d.x(), d.y());
        return new Bone(shoulder, new B1Vector(x, 0, z));
    }
    public static double smooth(double x) {
        double t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }
    private B1SheathPose() {}
}
