package dev.combatprototype.visuals.client;
import net.neoforged.neoforge.common.ModConfigSpec;
public final class VisualConfig {
    public enum Swing { BASE, LEGACY, V2 }
    public static final ModConfigSpec.EnumValue<Swing> SWORD_SWING, AXE_SWING;
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ANIMATIONS,FIRST_PERSON,SOUNDS,SCREEN,ZOOM,DOMAIN_VISUALS,REDUCED_FLASH,TRIAL_EFFECTS;
    public static final ModConfigSpec.IntValue PARTICLE_BUDGET;
    public static final ModConfigSpec.DoubleValue VOLUME, BEDS, STRIKES, RESOLUTION;
    public static final ModConfigSpec.BooleanValue PRESENTATION_BARE, PRESENTATION_AUDIO, PRESENTATION_STRONG_LIGHT;
    public static final ModConfigSpec.BooleanValue PRESENTATION_PARTICLES, AWAKENING_EDGE, AWAKENING_TEXT;
    public static final ModConfigSpec.BooleanValue AWAKENING_TEXT_SHAKE, AWAKENING_RESCUE_TEXT;
    public static final ModConfigSpec.BooleanValue UX03_PUNCH, UX03_STEP, UX03_PARRY, UX03_EXPANDED_ACTIONS;
    public static final ModConfigSpec.BooleanValue UX04_B_STEP_TINT, UX04_DARK_MARK, UX04_DODGE_SOUND;
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> UX03_DISABLED_ACTIONS;
    static{
        var b=CombatScreenFxConfig.register(new ModConfigSpec.Builder());
        SWORD_SWING=b.defineEnum("ordinarySwordVisual",Swing.V2);
        AXE_SWING=b.defineEnum("ordinaryAxeVisual",Swing.V2);
        ANIMATIONS=b.define("playerAnimations",true);FIRST_PERSON=b.define("firstPersonArms",true);
        b.comment("UX-03 representative poses; disable each group to restore its legacy presentation.").push("representativeMotion");
        UX03_PUNCH=b.define("punch",true);
        UX03_STEP=b.define("bStep",true);
        UX03_PARRY=b.define("basicParry",true);
        UX03_EXPANDED_ACTIONS=b.comment("Opt in to the UX-03b engineering poses. Keep off until the 1.0x review.")
                .define("expandedActions",false);
        UX03_DISABLED_ACTIONS=b.defineListAllowEmpty("disabledActionIds", java.util.List.<String>of(),
                () -> "ux03_punch_neutral", value -> value instanceof String action && action.startsWith("ux03_"));
        b.pop();
        b.translation("combatprototype_presentation.config.bStepProtection").push("bStepProtection");
        UX04_B_STEP_TINT=b.comment("Tint only the verified server-side B-step protection window.")
                .translation("combatprototype_presentation.config.bStepTint").define("tint",true);
        UX04_DARK_MARK=b.comment("Add a small depth-tested gray mark in low light.")
                .translation("combatprototype_presentation.config.bStepDarkMark").define("darkMark",true);
        UX04_DODGE_SOUND=b.comment("Play a short sound after the server confirms a B-step dodge.")
                .translation("combatprototype_presentation.config.bStepDodgeSound").define("dodgeSound",true);
        b.pop();
        SOUNDS=b.define("sounds",true);VOLUME=b.defineInRange("soundVolume",.7,0,2);
        BEDS=b.defineInRange("sustainVolume",1.0,0,2);
        STRIKES=b.defineInRange("strokeVolume",1.0,0,2);
        RESOLUTION=b.defineInRange("resolveVolume",1.0,0,2);
        TRIAL_EFFECTS=b.comment("Show contact marks, cinematic aiming and impact geometry for the presentation trials.").define("trialEffects",true);
        REDUCED_FLASH=b.comment("Use thin framing and local outlines for combat cues.").define("reducedFlash",false);
        DOMAIN_VISUALS=b.define("domainVisuals",true);
        SCREEN=b.comment("Supplied S03 v002 sphere/depth-masked LUT; disable to keep dust-only fallback.").define("timeStopScreenLayer",true);
        ZOOM=b.comment("Only the post-process UV pulse, never camera rotation or gameplay FOV.").define("timeStopZoomPulse",true);
        PARTICLE_BUDGET=b.defineInRange("maximumVisibleParticles",192,0,1024);
        b.comment("Local combat HUD and awakening cues. Awakening adds no camera motion or full-screen flash.")
                .translation("combatprototype_presentation.config").push("combatPresentation");
        PRESENTATION_BARE=presentationToggle(b, "barePlayback", "Use the 1.0x bare pose and factual HUD with optional cues disabled.", false);
        PRESENTATION_AUDIO=presentationToggle(b, "cueAudio", "Play local rating, awakening and combat warning sounds.", true);
        PRESENTATION_STRONG_LIGHT=presentationToggle(b, "strongLight", "Allow brighter local accents when reduced flash is off.", false);
        PRESENTATION_PARTICLES=presentationToggle(b, "particles", "Allow ticket-specific particles within the existing particle budget.", true);
        AWAKENING_EDGE=presentationToggle(b, "awakeningEdge", "Allow the localized awakening border when the screen layer is enabled.", true);
        AWAKENING_TEXT=presentationToggle(b, "awakeningText", "Show the contextual awakening line.", true);
        AWAKENING_TEXT_SHAKE=presentationToggle(b, "textShake", "Allow a gentle heartbeat-timed movement of the awakening line.", true);
        AWAKENING_RESCUE_TEXT=presentationToggle(b, "rescueText", "Show the separate line for confirmed death avoidance.", true);
        b.pop();
        SPEC=b.build();
    }
    private static ModConfigSpec.BooleanValue presentationToggle(ModConfigSpec.Builder builder, String key,
                                                                 String description, boolean defaultValue) {
        return builder.comment(description).translation("combatprototype_presentation.config." + key).define(key, defaultValue);
    }
    private VisualConfig(){}
}
