package dev.combatprototype.visuals.client;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Registered on the existing visuals builder so reload and the normal client config stay authoritative. */
final class CombatScreenFxConfig {
    static ModConfigSpec.DoubleValue dim,flash,glass,radial;
    static ModConfigSpec.BooleanValue camera;
    static ModConfigSpec.Builder register(ModConfigSpec.Builder builder){
        builder.push("combatScreenFx");
        dim=builder.defineInRange("focusDimming",1.0,0.0,1.0);
        flash=builder.defineInRange("impactFrames",1.0,0.0,1.0);
        glass=builder.defineInRange("shatter",1.0,0.0,1.0);
        radial=builder.defineInRange("speedlinesAndChromaticAberration",1.0,0.0,1.0);
        camera=builder.define("participantCamera",true);
        builder.pop();return builder;
    }
    private CombatScreenFxConfig(){}
}
