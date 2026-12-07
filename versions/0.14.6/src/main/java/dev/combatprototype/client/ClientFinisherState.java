package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.network.FinisherStatePayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** Small read-only state for input gates and future presentation listeners, without rendering. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class ClientFinisherState {
    private static final Map<UUID,FinisherStatePayload> ACTIVE=new HashMap<>();
    private static final Map<UUID,FinisherStatePayload> BEGIN=new HashMap<>();
    private static final Map<UUID,Long> LAST=new HashMap<>();
    private static Object levelOwner,playerOwner;
    private static void validateOwner(){
        var mc=Minecraft.getInstance();
        if(levelOwner!=mc.level||playerOwner!=mc.player){
            ACTIVE.clear();BEGIN.clear();LAST.clear();levelOwner=mc.level;playerOwner=mc.player;
            ClientFinisherInputHandler.lifecycleReset();
        }
    }
    public static void receive(FinisherStatePayload p){
        validateOwner();
        Minecraft mc=Minecraft.getInstance();if(mc.level==null||mc.player==null||!p.dimension().equals(mc.level.dimension().location())||p.token()<=0)return;
        if(p.stage()==FinisherStatePayload.REJECT){if(p.actorUuid().equals(mc.player.getUUID()))ClientFinisherInputHandler.acknowledge(p.token());return;}
        if(p.stage()<0||p.stage()>FinisherStatePayload.CANCEL||p.duration()<36||p.duration()>200||p.sequence()<=0||!Float.isFinite(p.panelDamage())||!Float.isFinite(p.requestedDamage()))return;
        var current=ACTIVE.get(p.actorUuid());long last=LAST.getOrDefault(p.actorUuid(),0L);
        if(p.token()<last||p.token()==last&&(current==null||p.sequence()<=current.sequence()))return;
        if(p.stage()==FinisherStatePayload.BEGIN&&p.token()>last){
            Entity actor=mc.level.getEntity(p.actorId());if(actor==null||!actor.getUUID().equals(p.actorUuid())||p.path().isEmpty()||p.path().size()>6)return;
        }else if(current==null||current.token()!=p.token())return;
        LAST.put(p.actorUuid(),p.token());
        if(p.stage()==FinisherStatePayload.END||p.stage()==FinisherStatePayload.CANCEL){ACTIVE.remove(p.actorUuid());BEGIN.remove(p.actorUuid());}
        else {ACTIVE.put(p.actorUuid(),p);if(p.stage()==FinisherStatePayload.BEGIN)BEGIN.put(p.actorUuid(),p);}
        if(p.actorUuid().equals(mc.player.getUUID())){
            if(p.stage()==FinisherStatePayload.BEGIN)ClientFinisherInputHandler.committed(p.token());
            else ClientFinisherInputHandler.acknowledge(p.token());
        }
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new ClientFinisherTimelineEvent(p));
    }
    public static boolean isActive(Entity entity){
        validateOwner();
        var p=ACTIVE.get(entity.getUUID());var mc=Minecraft.getInstance();
        return p!=null&&p.actorId()==entity.getId()&&mc.level!=null&&entity.level()==mc.level&&p.dimension().equals(mc.level.dimension().location())&&entity.isAlive()&&!entity.isRemoved();
    }
    public static FinisherStatePayload snapshot(UUID actor){return ACTIVE.get(actor);}
    public static FinisherStatePayload beginSnapshot(UUID actor){return BEGIN.get(actor);}
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){ACTIVE.clear();BEGIN.clear();LAST.clear();levelOwner=null;playerOwner=null;}
    private ClientFinisherState(){}
}
