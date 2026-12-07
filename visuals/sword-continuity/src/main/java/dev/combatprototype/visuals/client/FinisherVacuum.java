package dev.combatprototype.visuals.client;

import dev.combatprototype.finisher.FinisherTimeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** The mixer uses the user's live settings; no Options values are written. */
@EventBusSubscriber(modid="combatprototype_visuals",value=Dist.CLIENT)
public final class FinisherVacuum {
    private static volatile boolean quiet;
    public static float gain(SoundInstance sound){
        if(!quiet)return 1f;
        var id=sound.getLocation();
        return id.getNamespace().equals("combatprototype_visuals")&&id.getPath().equals("sfx_finisher_vacuum")?1f:.0005f;
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();boolean next=false;
        if(mc.level!=null&&VisualConfig.SOUNDS.get()){
            var eye=mc.gameRenderer.getMainCamera().getPosition();
            for(var entry:FinisherDance.scenes.entrySet()){
                var s=entry.getValue();if(s.level!=mc.level||s.flashAt>=0)continue;
                if(eye.distanceToSqr(entry.getKey().last)<24*24&&FinisherTimeline.quiet(s.stop,ClientEffects.tick-s.origin)){next=true;break;}
            }
        }
        update(mc,next);
    }
    private static void update(Minecraft mc,boolean next){
        if(quiet==next)return;
        quiet=next;
        for(SoundSource category:SoundSource.values())if(category!=SoundSource.MASTER)
            mc.getSoundManager().updateSourceVolume(category,mc.options.getSoundSourceVolume(category));
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){update(Minecraft.getInstance(),false);}
    private FinisherVacuum(){}
}
