package dev.combatprototype.client.aim;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class ClientAimConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue CROSSHAIR, LOCK, CAMERA, FIRST_PERSON;
    public static final ModConfigSpec.DoubleValue DEAD_X, DEAD_Y, RATE_X, RATE_Y, DAMPING, MOUSE_RELEASE, PLAYER_SCALE;
    static {
        var builder = new ModConfigSpec.Builder();
        CROSSHAIR = builder.comment("For CombatPrototype actions, use the world point under the rendered crosshair.").define("crosshairAim", true);
        LOCK = builder.define("targetLock", true);
        CAMERA = builder.define("softCamera", true);
        FIRST_PERSON = builder.define("firstPersonCamera", false);
        DEAD_X = builder.comment("Fraction of the screen's half-width around center.").defineInRange("horizontalDeadZone", .10, 0.0, .75);
        DEAD_Y = builder.comment("Fraction of the screen's half-height around center.").defineInRange("verticalDeadZone", .12, 0.0, .75);
        RATE_X = builder.defineInRange("maxYawDegreesPerSecond", 45.0, 1.0, 180.0);
        RATE_Y = builder.defineInRange("maxPitchDegreesPerSecond", 27.0, 1.0, 120.0);
        DAMPING = builder.defineInRange("dampingSeconds", .30, .04, 1.50);
        MOUSE_RELEASE = builder.defineInRange("manualPrioritySeconds", .24, .05, 1.00);
        PLAYER_SCALE = builder.defineInRange("pvpCameraScale", .5, 0.0, .8);
        SPEC = builder.build();
    }
    private ClientAimConfig() {}
}
