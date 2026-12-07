package dev.combatprototype.visuals.domain;

import dev.combatprototype.network.DomainVisualPayload.Phase;
import dev.combatprototype.visuals.client.VisualConfig;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

final class DomainAudio {
    private enum Cue { RISE, MANIFEST, CLANK, VOID_RELEASE }
    private static final Map<UUID, EnumSet<Cue>> PLAYED = new HashMap<>();
    private static final Map<UUID, Envelope> SWELLS = new HashMap<>();
    private static Envelope gardenBed, gardenPulse, voidCore, tinnitus;
    private static UUID bedScene, voidScene;

    static void enter(Minecraft mc, DomainPresentation.Scene scene, double now) {
        var state = scene.state();
        var center = state.center();
        UUID id = state.instance();
        if (scene.phase() == Phase.GARDEN_ABORT || scene.phase() == Phase.GARDEN_ACTIVE || scene.phase() == Phase.GARDEN_END) releaseSwell(id);
        if (scene.age(now) > 6) return; // Joining a sphere already in progress cannot replay its opening.
        switch (scene.phase()) {
            case VOID_WINDUP -> shot(mc, "void_cast_windup", center, .68F);
            case VOID_EXPAND -> shot(mc, "void_expand", center, .9F);
            case GARDEN_BUILD -> {
                var swell = new Envelope("chimera_domain_open_swell", .83F, center, false, false, false);
                SWELLS.put(id, swell);
                mc.getSoundManager().play(swell);
            }
            case GARDEN_ACTIVE -> shot(mc, "chimera_shell_close_thump", center, .91F);
            case GARDEN_ABORT -> shot(mc, "chimera_build_abort", center, .76F);
            case GARDEN_END -> shot(mc, "chimera_domain_dissolve", center, .85F);
            default -> { }
        }
    }

    static void tick(Minecraft mc, double now) {
        DomainPresentation.Scene inside = null, insideVoid = null;
        double nearest = Double.POSITIVE_INFINITY;
        Vec3 listener = mc.gameRenderer.getMainCamera().getPosition();
        for (var scene : DomainPresentation.scenes()) {
            var state = scene.state();
            double age = scene.age(now);
            if (scene.phase() == Phase.VOID_EXPAND) {
                cue(mc, scene, Cue.VOID_RELEASE, age, DomainPresentation.VOID_EXPANSION + DomainPresentation.VOID_PEAK,
                        "void_release", state.center(), .62F);
                if (scene.voidStrength(now) > .05 && listener.distanceToSqr(state.center()) < state.radius() * state.radius())
                    insideVoid = scene;
            } else if (scene.phase() == Phase.GARDEN_ACTIVE && now < state.ends()) {
                var spot = scene.actorPosition(mc.level, 1);
                cue(mc, scene, Cue.RISE, age, DomainPresentation.RISE_START, "chimera_shadow_rise", spot, .82F);
                if (scene.actor(mc.level) != null) {
                    cue(mc, scene, Cue.MANIFEST, age, DomainPresentation.WHEEL_MANIFEST, "chimera_wheel_manifest", spot, .7F);
                    cue(mc, scene, Cue.CLANK, age, DomainPresentation.WHEEL_CLANK, "chimera_wheel_clank", spot, .68F);
                }
                double distance = listener.distanceToSqr(state.center());
                if (distance < nearest && distance < state.radius() * state.radius()) {
                    inside = scene;
                    nearest = distance;
                }
            }
        }

        UUID next = inside == null ? null : inside.state().instance();
        if (!java.util.Objects.equals(next, bedScene)) {
            if (gardenBed != null) gardenBed.release();
            gardenBed = next == null ? null : startLoop(mc, "chimera_sustain_bed_loop", .29F);
            if (gardenPulse != null) gardenPulse.release();
            gardenPulse = next == null ? null : startLoop(mc, "chimera_ground_pulse_loop", .22F);
            bedScene = next;
        }
        UUID voidId = insideVoid == null ? null : insideVoid.state().instance();
        if (!java.util.Objects.equals(voidId, voidScene)) {
            if (voidCore != null) voidCore.release();
            voidCore = voidId == null ? null : startLoop(mc, "void_far_core_loop", .20F);
            voidScene = voidId;
        }

        boolean ringing = false;
        if (mc.player != null && mc.player.isAlive()) for (var mark : DomainPresentation.marks()) {
            if (mark.phase() == Phase.VOID_TARGET && mark.state().actor().equals(mc.player.getUUID())) {
                ringing = true;
                break;
            }
        }
        if (ringing && tinnitus == null) tinnitus = startLoop(mc, "void_stun_tinnitus_loop", .25F);
        else if (!ringing && tinnitus != null) {
            tinnitus.release();
            tinnitus = null;
        }
    }

    private static void cue(Minecraft mc, DomainPresentation.Scene scene, Cue cue, double age, int tick,
                            String sound, Vec3 at, float gain) {
        if (age < tick) return;
        var done = PLAYED.computeIfAbsent(scene.state().instance(), id -> EnumSet.noneOf(Cue.class));
        if (done.add(cue) && age <= tick + 6) shot(mc, sound, at, gain);
    }

    private static void shot(Minecraft mc, String name, Vec3 at, float gain) {
        mc.getSoundManager().play(new SimpleSoundInstance(DomainArt.id(name), SoundSource.PLAYERS, gain, 1,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.LINEAR, at.x, at.y, at.z, false));
    }

    private static Envelope startLoop(Minecraft mc, String name, float gain) {
        var sound = new Envelope(name, gain, Vec3.ZERO, true, true, true);
        mc.getSoundManager().play(sound);
        return sound;
    }

    private static void releaseSwell(UUID id) {
        var swell = SWELLS.remove(id);
        if (swell != null) swell.release();
    }

    static void forget(UUID id) {
        PLAYED.remove(id);
        releaseSwell(id);
    }

    static void clear() {
        PLAYED.clear();
        stopLoops();
    }

    static void resourceReloaded() { stopLoops(); }

    private static void stopLoops() {
        var manager = Minecraft.getInstance().getSoundManager();
        SWELLS.values().forEach(manager::stop);
        SWELLS.clear();
        if (gardenBed != null) manager.stop(gardenBed);
        if (gardenPulse != null) manager.stop(gardenPulse);
        if (voidCore != null) manager.stop(voidCore);
        if (tinnitus != null) manager.stop(tinnitus);
        gardenBed = gardenPulse = voidCore = tinnitus = null;
        bedScene = null;
        voidScene = null;
    }

    private static final class Envelope extends AbstractTickableSoundInstance {
        private final float gain;
        private final boolean bed;
        private boolean releasing;

        Envelope(String name, float gain, Vec3 at, boolean repeat, boolean relative, boolean bed) {
            super(SoundEvent.createVariableRangeEvent(DomainArt.id(name)), SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.gain = gain;
            this.bed = bed;
            this.volume = repeat ? .015F : gain;
            this.looping = repeat;
            this.relative = relative;
            this.attenuation = relative ? Attenuation.NONE : Attenuation.LINEAR;
            this.x = at.x;
            this.y = at.y;
            this.z = at.z;
        }

        void release() { releasing = true; }

        @Override public void tick() {
            if (releasing) {
                volume -= gain / 4;
                if (volume <= 0) stop();
            } else {
                float target = bed ? gain * VisualConfig.VOLUME.get().floatValue() * VisualConfig.BEDS.get().floatValue() : gain;
                volume = net.minecraft.util.Mth.approach(volume, target, Math.max(.001F, gain / 6));
            }
        }
    }

    private DomainAudio() {}
}
