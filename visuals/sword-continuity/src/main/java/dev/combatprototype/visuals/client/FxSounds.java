package dev.combatprototype.visuals.client;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

public final class FxSounds {
    private record Key(UUID actor,String channel){}
    private static final Map<Key,Loop> LOOPS=new HashMap<>();
    public static long played;
    public static void play(String name,Vec3 position,float volume){
        play(name,position,volume,1);
    }
    public static void play(String name,Vec3 position,float volume,float pitch){
        var mc=Minecraft.getInstance();if(!VisualConfig.SOUNDS.get()||mc.level==null)return;
        mc.level.playLocalSound(position.x,position.y,position.z,SoundEvent.createVariableRangeEvent(VisualAssets.id(name)),SoundSource.PLAYERS,(float)(volume*VisualConfig.VOLUME.get()*(name.contains("resolve") || name.equals("sfx_black_flash_impact") ? VisualConfig.RESOLUTION.get() : VisualConfig.STRIKES.get())),pitch,false);played++;
    }
    static void playPersonal(String name) {
        var mc = Minecraft.getInstance();
        if (!VisualConfig.SOUNDS.get() || mc.level == null) return;
        mc.getSoundManager().play(new SimpleSoundInstance(VisualAssets.id(name), SoundSource.PLAYERS,
                VisualConfig.VOLUME.get().floatValue(), 1, RandomSource.create(), false, 0,
                SoundInstance.Attenuation.NONE, 0, 0, 0, true));
        played++;
    }
    public static boolean ignoresTimeStopMute(ResourceLocation sound) {
        String ns=sound.getNamespace(), path=sound.getPath();
        if(ns.equals("combatprototype_bodyslam") || ns.equals("combatprototype_amaterasu"))return true;
        if(ns.equals("combatprototype_visuals") && (path.startsWith("sfx_finisher_") || path.startsWith("sfx_combo_") || path.equals("sfx_punch_wall_collision_heavy")))return true;
        if(ns.equals("combatprototype_cspr") && java.util.Set.of("eye_glint","palm_close","bone_extend","block","parry").contains(path))return true;
        if (sound.getNamespace().equals("combatprototype_cspr") && java.util.Set.of("cut_draw","cut_distance","sheath").contains(sound.getPath())) return true;
        return "combatprototype_visuals".equals(sound.getNamespace())
                && DimensionCutAudioPolicy.bypassesMute(sound.getPath());
    }
    public static void loop(UUID actor,String name){
        loop(actor,"main",name,.22f);
    }
    public static void loop(UUID actor,String channel,String name,float volume){
        var mc = Minecraft.getInstance();
        var state = ClientEffects.STATES.get(actor);
        var entity = state == null || mc.level == null ? null : mc.level.getEntity(state.entityId);
        if (!VisualConfig.SOUNDS.get() || entity == null || !entity.isAlive() || !entity.getUUID().equals(actor)) return;
        var key = new Key(actor, channel);
        var current = LOOPS.get(key);
        if (current != null && current.getLocation().equals(VisualAssets.id(name))) return;
        if (current != null) current.fade = true;
        var loop = new Loop(actor, name, volume, entity.position());
        LOOPS.put(key, loop);
        mc.getSoundManager().play(loop);
        played++;
    }
    public static void stop(UUID actor,String channel){Loop loop=LOOPS.remove(new Key(actor,channel));if(loop!=null)loop.fade=true;}
    public static void stop(UUID actor){LOOPS.entrySet().removeIf(e->{if(e.getKey().actor.equals(actor)){e.getValue().fade=true;return true;}return false;});}
    public static void clear(){for(Loop loop:LOOPS.values())Minecraft.getInstance().getSoundManager().stop(loop);LOOPS.clear();}
    private static final class Loop extends AbstractTickableSoundInstance {
        final UUID actor;boolean fade;
        Loop(UUID actor,String name,float gain,Vec3 position){super(SoundEvent.createVariableRangeEvent(VisualAssets.id(name)),SoundSource.PLAYERS,RandomSource.create(0));this.actor=actor;x=position.x;y=position.y;z=position.z;looping=true;delay=0;volume=(float)(gain*VisualConfig.VOLUME.get()*VisualConfig.BEDS.get());}
        @Override public boolean canStartSilent(){return true;}
        @Override public void tick(){
            var mc=Minecraft.getInstance();var state=ClientEffects.STATES.get(actor);var entity=state==null||mc.level==null?null:mc.level.getEntity(state.entityId);
            if(entity==null||!entity.getUUID().equals(actor)||!entity.isAlive()||!VisualConfig.SOUNDS.get()||fade){stop();LOOPS.values().remove(this);return;}
            x=entity.getX();y=entity.getY();z=entity.getZ();
        }
    }
    private FxSounds(){}
}
