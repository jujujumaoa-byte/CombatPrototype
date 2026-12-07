package dev.combatprototype.defense;

/** First contact along a continuous segment, including a flight that exits on the other side this tick. */
final class FlightBoundary {
    static double entry(double x, double y, double z, double dx, double dy, double dz, double radius) {
        double c = x * x + y * y + z * z - radius * radius;
        if (c <= 0) return 0;
        double a = dx * dx + dy * dy + dz * dz, b = x * dx + y * dy + z * dz;
        if (!(a > 0) || b >= 0) return Double.POSITIVE_INFINITY;
        double d = Math.fma(-a, c, b * b);
        if (!(d >= 0)) return Double.POSITIVE_INFINITY;
        double t = c / (-b + Math.sqrt(d));
        return t <= 1 ? t : Double.POSITIVE_INFINITY;
    }
    private FlightBoundary() {}
}
