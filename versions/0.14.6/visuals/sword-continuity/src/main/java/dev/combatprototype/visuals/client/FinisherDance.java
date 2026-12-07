package dev.combatprototype.visuals.client;

import dev.combatprototype.network.FinisherStatePayload;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import static dev.combatprototype.network.FinisherStatePayload.*;

/** The core owns time, sessions and damage. This listener consumes its validated milestones. */
public final class FinisherDance {
    static final Map<ExpansionEffects.Finisher, Scene> scenes = new WeakHashMap<>();

    static final class Scene {
        final ClientLevel level;
        final double yaw;
        int cuts;
        final long[] slashAt = {-100, -100, -100, -100};
        long flashAt = -100;
        Cue sound;
        Scene(ClientLevel level, FinisherStatePayload p) {
            this.level = level;
            Vec3 direction = p.path().getLast().subtract(p.path().getFirst());
            yaw = Math.atan2(direction.z, direction.x);
        }

        void silence() {
            if (sound != null) sound.finish();
            sound = null;
        }

        void play(String name, Vec3 position, float gain, float pitch, int ticks) {
            silence();
            if (!VisualConfig.SOUNDS.get()) return;
            sound = new Cue(level, "sfx_finisher_" + name, position, gain, pitch, ticks);
            Minecraft.getInstance().getSoundManager().play(sound);
        }
    }

    // Short positional cues with a one-tick release. A cancel cuts only this actor's sound.
    private static final class Cue extends AbstractTickableSoundInstance {
        final ClientLevel level;
        final int duration;
        int elapsed;
        Cue(ClientLevel level, String name, Vec3 at, float gain, float pitch, int ticks) {
            super(SoundEvent.createVariableRangeEvent(VisualAssets.id(name)), SoundSource.PLAYERS, RandomSource.create());
            this.level = level;
            duration = ticks;
            x = at.x; y = at.y; z = at.z;
            volume = VisualConfig.VOLUME.get().floatValue() * gain * (name.endsWith("_resolve") ? VisualConfig.RESOLUTION : VisualConfig.STRIKES).get().floatValue();
            this.pitch = pitch;
        }
        void finish() { stop(); }
        @Override public void tick() {
            if (++elapsed >= duration || Minecraft.getInstance().level != level || !VisualConfig.SOUNDS.get()) stop();
            else if (elapsed == duration - 1) volume *= .4f;
        }
    }

    public static void receive(FinisherStatePayload p) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(p.dimension())) return;
        var sessions = ExpansionEffects.FINISHERS;
        var f = sessions.get(p.actorUuid());
        if (p.stage() == BEGIN) {
            if (p.path().isEmpty() || p.sword().isEmpty()) return;
            var previous = scenes.remove(f);
            if (previous != null) previous.silence();
            f = new ExpansionEffects.Finisher(p);
            var scene = new Scene(mc.level, p);
            sessions.put(p.actorUuid(), f);
            scenes.put(f, scene);
            ExpansionEffects.finishers++;
            if (!"tracking".equals(p.reason())) scene.play("pass", p.path().getFirst(), .42f, 1.19f, 5);
            return;
        }
        if (f == null || f.begin.token() != p.token() || p.sequence() <= f.sequence) return;
        var scene = scenes.get(f);
        if (scene == null || scene.level != mc.level) return;
        f.sequence = p.sequence(); f.stage = p.stage(); f.index = p.swordIndex(); f.milestoneAt = ClientEffects.tick;
        if (p.stage() == CANCEL) {
            scene.silence();
            scenes.remove(f);
            sessions.remove(p.actorUuid());
            return;
        }
        Entity target = ExpansionEffects.entity(p.targetId(), p.targetUuid());
        if (target != null) { f.last = target.position(); f.yaw = target.getYRot(); }
        Vec3 center = f.last.add(0, target == null ? 1 : target.getBbHeight() * .56, 0);
        switch (p.stage()) {
            case SWORDS_APPEAR -> scene.play("summon", center, .22f, 1.32f, 3);
            case THRUST, SLASH -> {
                int i = p.swordIndex();
                if (target == null || i < 0 || i >= 4) return;
                var frame = new FinisherSwordPath(i, scene.yaw, center, target.getBbWidth(), target.getBbHeight());
                CombatAccents.bladeNodes++;
                boolean thrust = p.stage() == THRUST;
                if (!thrust) { scene.cuts |= 1 << i; scene.slashAt[i] = ClientEffects.tick; }
                scene.play(thrust ? "thrust" : "slash", thrust ? frame.guard() : frame.slice(0),
                        thrust ? .42f : .48f + i * .035f, thrust ? 1.19f + i*.04f : .97f - i*.045f, 2);
            }
            case DAMAGE -> {
                scene.silence();
                if (p.healthLoss() > 0 || "absorption_hit".equals(p.reason())) {
                    scene.flashAt = ClientEffects.tick;
                    CombatAccents.settlements++;
                    scene.play("resolve", center, .96f, .92f, 7);
                }
            }
            case END -> {
                f.ended = ClientEffects.tick;
                if (scene.flashAt < 0) scene.silence();
            }
            default -> { }
        }
    }
    private FinisherDance() {}
}