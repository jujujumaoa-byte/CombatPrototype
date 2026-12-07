package dev.combatprototype.client.bodyslam;

import dev.combatprototype.client.ClientBodyslamState;
import dev.combatprototype.network.BodyslamStatePayload;
import dev.combatprototype.ultimate.BodyslamTimeline.Branch;
import dev.combatprototype.ultimate.BodyslamTimeline.Phase;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Short positional cues follow accepted transitions from the server. */
public final class BodyslamAudio {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("combatprototype.bodyslam.newAudio", "true"));
    private static final SoundEvent GRIP = sound("grip"), HEAD = sound("head"), LIFT = sound("lift"),
            TOSS = sound("toss"), MISS = sound("miss"), GROUND = sound("ground"), SUPER_GROUND = sound("super_ground");

    public static void receive(BodyslamStatePayload previous, BodyslamStatePayload frame) {
        if (previous != null && previous.cast().equals(frame.cast()) && previous.phase() == frame.phase()
                && previous.branch() == frame.branch()) return;
        long age = ClientBodyslamState.now() - frame.phaseStarted();
        if (age < -2 || age > 5) return;
        if (frame.branch() == Branch.MISS && frame.phase() == Phase.RECOVERY) {
            if (ENABLED) play(MISS, frame.actorPos(), .45F);
            else BodyslamImpactRenderer.playMiss.accept(frame.actorPos());
            return;
        }
        if (!ENABLED || frame.target().equals(BodyslamStatePayload.NONE)) return;
        Vec3 pair = frame.actorPos().lerp(frame.targetPos(), .5);
        switch (frame.phase()) {
            case HEAD_STRIKE -> play(GRIP, frame.targetPos(), .57F);
            case TARGET_DOWN -> play(HEAD, pair.add(0, 1.25, 0), .69F);
            case NORMAL_GROUND_SLAM -> play(LIFT, pair, .32F);
            case SUPER_TOSS -> play(TOSS, frame.targetPos(), .58F);
            default -> { }
        }
    }

    static boolean impact(Vec3 pos, boolean powerful) {
        if (!ENABLED) return false;
        play(powerful ? SUPER_GROUND : GROUND, pos, powerful ? 1F : .82F);
        return true;
    }

    private static SoundEvent sound(String key) {
        return SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("combatprototype_bodyslam", key));
    }

    private static void play(SoundEvent sound, Vec3 at, float volume) {
        var level = Minecraft.getInstance().level;
        if (level != null) level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, 1, false);
    }

    private BodyslamAudio() {}
}
