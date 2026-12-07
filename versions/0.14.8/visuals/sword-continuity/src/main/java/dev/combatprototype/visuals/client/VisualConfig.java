package dev.combatprototype.visuals.client;
import net.neoforged.neoforge.common.ModConfigSpec;
public final class VisualConfig {
    public enum Swing { BASE, LEGACY, V2 }
    public static final ModConfigSpec.EnumValue<Swing> SWORD_SWING, AXE_SWING;
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ANIMATIONS,FIRST_PERSON,SOUNDS,SCREEN,ZOOM,DOMAIN_VISUALS,REDUCED_FLASH,TRIAL_EFFECTS;
    public static final ModConfigSpec.IntValue PARTICLE_BUDGET;
    public static final ModConfigSpec.DoubleValue VOLUME, BEDS, STRIKES, RESOLUTION;
    static{
        var b=new ModConfigSpec.Builder();
        SWORD_SWING=b.defineEnum("ordinarySwordVisual",Swing.V2);
        AXE_SWING=b.defineEnum("ordinaryAxeVisual",Swing.V2);
        ANIMATIONS=b.define("playerAnimations",true);FIRST_PERSON=b.define("firstPersonArms",true);
        SOUNDS=b.define("sounds",true);VOLUME=b.defineInRange("soundVolume",.7,0,2);
        BEDS=b.defineInRange("sustainVolume",1.0,0,2);
        STRIKES=b.defineInRange("strokeVolume",1.0,0,2);
        RESOLUTION=b.defineInRange("resolveVolume",1.0,0,2);
        TRIAL_EFFECTS=b.comment("Show contact marks, cinematic aiming and impact geometry for the presentation trials.").define("trialEffects",true);
        REDUCED_FLASH=b.comment("Use thin framing and local outlines for combat cues.").define("reducedFlash",false);
        DOMAIN_VISUALS=b.define("domainVisuals",true);
        SCREEN=b.comment("Supplied S03 v002 sphere/depth-masked LUT; disable to keep dust-only fallback.").define("timeStopScreenLayer",true);
        ZOOM=b.comment("Only the post-process UV pulse, never camera rotation or gameplay FOV.").define("timeStopZoomPulse",true);
        PARTICLE_BUDGET=b.defineInRange("maximumVisibleParticles",192,0,1024);SPEC=b.build();
    }
    private VisualConfig(){}
}
