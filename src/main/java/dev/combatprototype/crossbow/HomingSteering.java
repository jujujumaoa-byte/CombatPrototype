package dev.combatprototype.crossbow;

/** Bounded spherical steering; ordinary arrow movement, gravity/drag and swept collision remain vanilla. */
public final class HomingSteering {
    public record Motion(double x, double y, double z) {}

    public static Motion turn(double vx, double vy, double vz, double dx, double dy, double dz,
                              double speedLimit, double turnDegrees) {
        double speed = Math.sqrt(vx*vx + vy*vy + vz*vz), distance = Math.sqrt(dx*dx + dy*dy + dz*dz);
        if (!Double.isFinite(speed) || !Double.isFinite(distance) || !Double.isFinite(speedLimit)
                || !Double.isFinite(turnDegrees) || speed < 1.0E-8 || distance < 1.0E-8
                || speedLimit <= 0 || turnDegrees < 0 || turnDegrees > 180) return null;
        double ax=vx/speed, ay=vy/speed, az=vz/speed, bx=dx/distance, by=dy/distance, bz=dz/distance;
        double dot=Math.max(-1,Math.min(1,ax*bx+ay*by+az*bz));
        double angle=Math.acos(dot), step=Math.toRadians(turnDegrees);
        double x,y,z;
        if (angle <= step || angle < 1.0E-8) { x=bx; y=by; z=bz; }
        else {
            // A stable tangent also handles an exactly opposite target without an undefined rotation axis.
            double tx=bx-dot*ax, ty=by-dot*ay, tz=bz-dot*az;
            double length=Math.sqrt(tx*tx+ty*ty+tz*tz);
            if (length < 1.0E-8) {
                if (Math.abs(ay)<.9) { tx=-az; ty=0; tz=ax; }
                else { tx=0; ty=az; tz=-ay; }
                length=Math.sqrt(tx*tx+ty*ty+tz*tz);
            }
            double c=Math.cos(step),s=Math.sin(step)/length;
            x=c*ax+s*tx; y=c*ay+s*ty; z=c*az+s*tz;
        }
        double scale=Math.min(speed,speedLimit)/Math.sqrt(x*x+y*y+z*z);
        return new Motion(x*scale,y*scale,z*scale);
    }

    /** AbstractArrow uses a FLOAT speed and ceil(speed * baseDamage), before armor/events. */
    public static double damageCoefficient(double desiredDamage, float impactSpeed) {
        if (!Double.isFinite(desiredDamage) || desiredDamage <= 0 || !Float.isFinite(impactSpeed) || impactSpeed <= 0)
            return 0;
        // A weapon-bearing arrow passes baseDamage through EnchantmentHelper.modifyDamage(float)
        // even with no damage enchantment. Use a float-representable coefficient rounded down;
        // a merely nextDown(double) quotient can round UP there and vanilla ceil turns 21 into 22.
        float coefficient=(float)(desiredDamage/impactSpeed);
        if((double)impactSpeed*coefficient>desiredDamage)coefficient=Math.nextDown(coefficient);
        return coefficient;
    }
    private HomingSteering() {}
}
