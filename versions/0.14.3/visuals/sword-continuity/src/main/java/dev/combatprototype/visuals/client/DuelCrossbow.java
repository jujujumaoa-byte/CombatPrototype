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
import net.minecraft.world.entity.Entity;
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
            tension=new Tension();
            Minecraft.getInstance().getSoundManager().play(tension);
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
        if (!owner(p.uuid()) || token!=p.token()) return;
        limit=p.c();
        switch(stage) {
            case SEARCH -> searching=true;
            case LOCK, RESTORE -> {
                if (p.targetId()<0 || marks.containsKey(p.b())) return;
                var mc=Minecraft.getInstance();
                marks.put(p.b(),new Marker(p,mc.level.getGameTime()));
                shot("lock",mc.player.getEyePosition(),.55f,.88f+.09f*(marks.size()-1));
            }
            case HIDE -> {
                if (marks.remove(p.b())!=null) shot("unlock",Minecraft.getInstance().player.getEyePosition(),.42f,.9f);
            }
            default -> { }
        }
    }
    static float focus(float partial) {return Mth.lerp(partial,previousFocus,focus);}
    /** Read by the sound mixer without editing the user's saved volume settings. */
    public static float ambientGain() {return 1-.27f*focus;}
    private static void refreshAmbient() {
        var mc=Minecraft.getInstance();
        mc.getSoundManager().updateSourceVolume(SoundSource.AMBIENT,mc.options.getSoundSourceVolume(SoundSource.AMBIENT));
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.isPaused()) return;
        var player=mc.player;
        if (token>=0 && (player==null || !player.isAlive() || !player.getMainHandItem().is(Items.CROSSBOW))) resetPress();
        previousFocus=focus;
        focus=Mth.clamp(focus+(searching ? .125f : -.2f),0,1);
        if (focus!=previousFocus) refreshAmbient();
    }
    private static void resetPress() {
        marks.clear();
        searching=false;
        token=-1;
        elapsed=chargeTime=limit=0;
        if (tension!=null) {
            Minecraft.getInstance().getSoundManager().stop(tension);
            tension=null;
        }
    }
    static void clear() {
        resetPress();
        boolean restore=focus>0;
        previousFocus=focus=0;
        if (restore) refreshAmbient();
        DuelFrame.clear();
    }
    private static void shot(String name,Vec3 at,float volume,float pitch) {
        var mc=Minecraft.getInstance();
        if (mc.level!=null) mc.getSoundManager().play(new SimpleSoundInstance(
            SoundEvent.createVariableRangeEvent(id(name)),SoundSource.PLAYERS,volume,pitch,SoundInstance.createUnseededRandom(),at.x,at.y,at.z));
    }
    private static final class Tension extends AbstractTickableSoundInstance {
        Tension() {
            super(SoundEvent.createVariableRangeEvent(id("tension")),SoundSource.PLAYERS,SoundInstance.createUnseededRandom());
            volume=.035f; pitch=.78f; looping=true; relative=true; attenuation=Attenuation.NONE;
        }
        @Override public void tick() {
            if (this!=tension || token<0) { stop(); return; }
            float progress=Mth.clamp((float)elapsed/Math.max(chargeTime,1),0,1);
            boolean full=limit>0 && marks.size()>=limit;
            volume=Mth.lerp(.2f,volume,full ? .035f : .065f+.15f*progress);
            pitch=.78f+.32f*progress;
        }
    }
    private DuelCrossbow() {}
}
