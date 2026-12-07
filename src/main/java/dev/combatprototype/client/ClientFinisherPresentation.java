package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.FinisherStatePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Client presentation cues follow the server's locked branch and action milestones. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class ClientFinisherPresentation {
    @SubscribeEvent public static void milestone(ClientFinisherTimelineEvent event) {
        var p=event.data();
        if(p.reason().startsWith("tracking")||net.neoforged.fml.ModList.get().isLoaded("combatprototype_visuals"))return;
        if(p.stage()!=FinisherStatePayload.THRUST&&p.stage()!=FinisherStatePayload.SLASH)return;
        var mc=Minecraft.getInstance();
        if(mc.level==null||!p.dimension().equals(mc.level.dimension().location()))return;
        Entity target=mc.level.getEntity(p.targetId());
        if(target==null||!target.getUUID().equals(p.targetUuid()))return;
        var pos=target.position().add(0,target.getBbHeight()*.55,0);
        var begin=ClientFinisherState.beginSnapshot(p.actorUuid());
        var item=begin!=null&&begin.token()==p.token()?begin.sword():p.sword();
        if(p.stage()==FinisherStatePayload.SLASH){
            mc.level.playLocalSound(pos.x,pos.y,pos.z,SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.8f,p.timeStop()?1.12f:1.32f,false);
            if(!item.isEmpty())for(int i=0;i<10;i++)mc.level.addParticle(new ItemParticleOption(ParticleTypes.ITEM,item),
                    pos.x+(mc.level.random.nextDouble()-.5)*.9,pos.y+(mc.level.random.nextDouble()-.5)*.7,
                    pos.z+(mc.level.random.nextDouble()-.5)*.9,0,(mc.level.random.nextDouble()-.5)*.12,0);
        }else{
            mc.level.playLocalSound(pos.x,pos.y,pos.z,SoundEvents.PLAYER_ATTACK_STRONG,SoundSource.PLAYERS,.65f,.9f,false);
        }
    }
    private ClientFinisherPresentation(){}
}
