package dev.combatprototype.visuals.client;

import dev.combatprototype.crossbow.CrossbowLockEvent.Stage;
import dev.combatprototype.visuals.FxPayload;
import dev.combatprototype.visuals.VisualsMod;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Lock slots are reservations; only confirmed, currently shootable slots appear on the owner’s HUD. */
@EventBusSubscriber(modid=VisualsMod.ID, value=Dist.CLIENT)
public final class DuelCrossbow {
    static final class Marker {
        final int entityId;
        final UUID uuid;
        final long acquired;
        Marker(FxPayload p, long now) { entityId=p.targetId(); uuid=p.targetUuid(); acquired=now; }
    }
    static final Map<Integer, Marker> marks = new HashMap<>();
    private static long token = -1;
    private static int limit, elapsed, chargeTime;
    private static boolean searching;
    private static float focus, previousFocus;
    private static volatile float ambientGain = 1;
    private static Tension tension;

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("combatprototype_duel", path);
    }
    private static boolean owner(UUID uuid) {
        var player=Minecraft.getInstance().player;
        return player!=null && player.getUUID().equals(uuid);
    }
    static void charge(FxPayload p, boolean fresh) {
        Vec3 pos = new Vec3(p.x(), p.y()+1.2, p.z());
        if (fresh && p.b()<5) shot("draw", pos, .75f, 1);
        if (!owner(p.uuid())) return;
        if (fresh || token != p.token()) {
            resetPress();
            token=p.token();
        }
        elapsed=p.b();
        chargeTime=p.c();
    }
    static void inactive(UUID actor, long press) {
        if (owner(actor) && press==token) resetPress();
    }
    static void event(FxPayload p) {
        if (p.a()<0 || p.a()>=Stage.values().length) return;
        Stage stage=Stage.values()[p.a()];
        Vec3 pos=new Vec3(p.x(),p.y()+1.2,p.z());
        // ChargeManager sends inactive before resolving physical arrow spawns.
        if (stage==Stage.RELEASE || stage==Stage.CANCEL) {
            shot(stage==Stage.RELEASE ? "shot" : "unwind",pos,stage==Stage.RELEASE ? .95f : .48f,1);
            inactive(p.uuid(),p.token());
            return;
        }
        if (stage==Stage.SEARCH) shot("search",pos,.44f,1f);
        if (!owner(p.uuid()) || token!=p.token()) return;
        limit=p.c();
        switch(stage) {
            case SEARCH -> searching=true;
            case LOCK, RESTORE -> {
                if (p.targetId()<0 || marks.containsKey(p.b())) return;
                var mc=Minecraft.getInstance();
                marks.put(p.b(),new Marker(p,mc.level.getGameTime()));
                if(stage==Stage.LOCK) shot("lock",mc.player.getEyePosition(),.55f,.88f+.09f*p.b());
            }
            case HIDE -> {
                if (marks.remove(p.b())!=null) shot("unlock",Minecraft.getInstance().player.getEyePosition(),.42f,.9f);
            }
            default -> { }
        }
    }
    static float focus(float partial) {return Mth.lerp(partial,previousFocus,focus);}
    /** Read by the sound mixer without editing the user's saved volume settings. */
    public static float ambientGain() {return ambientGain;}
    private static float soundScale() {
        return VisualConfig.SOUNDS.get() ? VisualConfig.VOLUME.get().floatValue() : 0;
    }
    private static void updateAmbient(float gain) {
        if (gain==ambientGain) return;
        ambientGain=gain;
        refreshAmbient();
    }
    private static void refreshAmbient() {
        var mc=Minecraft.getInstance();
        mc.getSoundManager().updateSourceVolume(SoundSource.AMBIENT,mc.options.getSoundSourceVolume(SoundSource.AMBIENT));
        mc.getSoundManager().updateSourceVolume(SoundSource.WEATHER,mc.options.getSoundSourceVolume(SoundSource.WEATHER));
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.isPaused()) return;
        var player=mc.player;
        if (token>=0 && (player==null || !player.isAlive() || !player.getMainHandItem().is(Items.CROSSBOW))) resetPress();
        previousFocus=focus;
        focus=Mth.clamp(focus+(searching ? .25f : -.2f),0,1);
        float scale=(token>=0 || focus>0) ? soundScale() : 0;
        if (token>=0 && scale>0) {
            if (tension==null) {
                tension=new Tension(scale);
                mc.getSoundManager().play(tension);
            }
        } else stopTension();
        updateAmbient(1-.27f*focus*Math.min(1f,scale));
    }
    private static void resetPress() {
        marks.clear();
        searching=false;
        token=-1;
        elapsed=chargeTime=limit=0;
        stopTension();
    }
    private static void stopTension() {
        if (tension!=null) {
            Minecraft.getInstance().getSoundManager().stop(tension);
            tension=null;
        }
    }
    static void clear() {
        resetPress();
        previousFocus=focus=0;
        updateAmbient(1);
        DuelFrame.clear();
    }
    private static void shot(String name,Vec3 at,float volume,float pitch) {
        float gain=volume*soundScale();
        if (gain<=0) return;
        var mc=Minecraft.getInstance();
        if (mc.level!=null) mc.getSoundManager().play(new SimpleSoundInstance(
            SoundEvent.createVariableRangeEvent(id(name)),SoundSource.PLAYERS,gain,pitch,SoundInstance.createUnseededRandom(),at.x,at.y,at.z));
    }
    private static final class Tension extends AbstractTickableSoundInstance {
        private float envelope=.035f;
        Tension(float scale) {
            super(SoundEvent.createVariableRangeEvent(id("tension")),SoundSource.PLAYERS,SoundInstance.createUnseededRandom());
            volume=envelope*scale; pitch=.78f; looping=true; relative=true; attenuation=Attenuation.NONE;
        }
        @Override public void tick() {
            if (this!=tension || token<0) { stop(); return; }
            float progress=Mth.clamp((float)elapsed/Math.max(chargeTime,1),0,1);
            boolean full=limit>0 && marks.size()>=limit;
            envelope=Mth.lerp(.2f,envelope,full ? .003f : .065f+.15f*progress);
            volume=envelope*soundScale();
            pitch=.78f+.32f*progress;
        }
    }
    private DuelCrossbow() {}
}
