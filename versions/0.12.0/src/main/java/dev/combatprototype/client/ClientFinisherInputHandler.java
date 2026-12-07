package dev.combatprototype.client;

import dev.combatprototype.CombatMod;
import dev.combatprototype.compatibility.WeaponClassifier;
import dev.combatprototype.config.CombatConfig;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.input.DoubleTapWindow;
import dev.combatprototype.network.FinisherInputPayload;
import dev.combatprototype.state.ChargeKind;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** The actual back binding supplies distinct press edges; no hardcoded S, autorepeat or client damage. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class ClientFinisherInputHandler {
    private static boolean wasDown,first,sentDown;
    private static long sequence,firstAt,awaiting;
    public static void acknowledge(long token){if(awaiting==token)awaiting=0;}
    public static void lifecycleReset(){first=false;sentDown=false;awaiting=0;wasDown=Minecraft.getInstance().options.keyDown.isDown();}
    private static void send(byte action){PacketDistributor.sendToServer(new FinisherInputPayload(sequence,action,ClientParryClock.epoch(),ClientParryClock.inputTick()));}
    private static void poll(){
        Minecraft mc=Minecraft.getInstance();boolean down=mc.options.keyDown.isDown();
        if(mc.player==null||mc.level==null||mc.getConnection()==null){wasDown=down;first=false;sentDown=false;awaiting=0;return;}
        boolean usable=mc.screen==null&&mc.isWindowActive()&&mc.player.isAlive()&&!mc.player.isSpectator()&&!StunManager.isStunned(mc.player)
                &&!ClientActionLocks.dashing(mc.player)&&WeaponClassifier.classify(mc.player.getMainHandItem())==ChargeKind.SWORD
                &&(ClientParryState.isTimeStopped()||ClientParryState.isPhased());
        if(usable&&down&&!wasDown&&!ClientFinisherState.isActive(mc.player)&&awaiting==0&&sequence<Long.MAX_VALUE){
            long now=ClientParryClock.epoch()==0?mc.level.getGameTime():ClientParryClock.inputTick();sequence++;
            if(first&&DoubleTapWindow.containsTicks(firstAt,now,CombatConfig.FINISHER_DOUBLE_TAP_TICKS.get())){awaiting=sequence;first=false;}
            else {firstAt=now;first=true;}
            // Keep the current look ordered before the server's target selection on the second edge.
            mc.player.connection.send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot(mc.player.getYRot(),mc.player.getXRot(),mc.player.onGround()));
            send(FinisherInputPayload.PRESS);
            sentDown=true;
        }
        if(!usable&&first){send(FinisherInputPayload.CANCEL);first=false;sentDown=false;}
        if(!down&&wasDown&&sentDown){send(FinisherInputPayload.RELEASE);sentDown=false;}
        wasDown=down;
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void key(InputEvent.Key e){poll();}
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void mouse(InputEvent.MouseButton.Post e){poll();}
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void tick(ClientTickEvent.Pre e){poll();}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void movement(MovementInputUpdateEvent e){
        if(e.getEntity()!=Minecraft.getInstance().player||!ClientFinisherState.isActive(e.getEntity())&&awaiting==0)return;
        var input=e.getInput();input.forwardImpulse=0;input.leftImpulse=0;input.up=false;input.down=false;input.left=false;input.right=false;input.jumping=false;e.getEntity().setSprinting(false);
    }
    @SubscribeEvent public static void screen(ScreenEvent.Opening e){
        if(e.getNewScreen()!=null&&Minecraft.getInstance().getConnection()!=null&&(first||awaiting!=0||Minecraft.getInstance().player!=null&&ClientFinisherState.isActive(Minecraft.getInstance().player))){send(FinisherInputPayload.CANCEL);first=false;sentDown=false;awaiting=0;}
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){wasDown=false;first=false;sentDown=false;awaiting=0;sequence=0;}
    private ClientFinisherInputHandler(){}
}
