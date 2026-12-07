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

    public static java.util.function.BiConsumer<BodyslamStatePayload,Boolean> contact=(frame,ground)->{};
    private static final java.util.Map<java.util.UUID,BodyslamStatePayload> heads=new java.util.HashMap<>();
    private static net.minecraft.client.multiplayer.ClientLevel headLevel;
    static void tick(){
        var level=Minecraft.getInstance().level;
        if(headLevel!=level){heads.clear();headLevel=level;}
        if(level==null)return;
        var iter=heads.values().iterator();
        while(iter.hasNext()){
            var frame=iter.next();
            double age=ClientBodyslamState.motionTime(0)-frame.phaseStarted();
            if(age<0)continue;
            iter.remove();
            if(age>4)continue;
            contact.accept(frame,false);
            if(ENABLED)play(HEAD,frame.actorPos().lerp(frame.targetPos(),.5).add(0,1.25,0),.69F);
        }
    }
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
        if(frame.phase()==Phase.END)heads.remove(frame.cast());
        if(frame.target().equals(BodyslamStatePayload.NONE))return;
        if(frame.phase()==Phase.TARGET_DOWN){
            var level=Minecraft.getInstance().level;
            if(level!=headLevel){heads.clear();headLevel=level;}
            heads.put(frame.cast(),frame);return;
        }
        if(!ENABLED)return;
        Vec3 pair = frame.actorPos().lerp(frame.targetPos(), .5);
        switch (frame.phase()) {
            case HEAD_STRIKE -> play(GRIP, frame.targetPos(), .30F);
            case NORMAL_GROUND_SLAM -> play(LIFT, pair, .13F);
            case SUPER_TOSS -> play(TOSS, frame.targetPos(), .19F);
            default -> { }
        }
    }

    static boolean impact(Vec3 pos, boolean powerful) {
        if (!ENABLED) return false;
        play(powerful ? SUPER_GROUND : GROUND, pos, powerful ? 1.23F : 1F);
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
