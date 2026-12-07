package dev.combatprototype.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import dev.combatprototype.CombatMod;
import dev.combatprototype.control.StunManager;
import dev.combatprototype.gametest.RealtimeNetworkValidation;
import dev.combatprototype.network.NetworkValidationPlanPayload;
import dev.combatprototype.network.NetworkValidationReplyPayload;
import java.nio.file.Path;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** Two actual game processes, programmatic bindings, real remote TCP. Never a hardware-input claim. */
@EventBusSubscriber(modid=CombatMod.ID,value=Dist.CLIENT)
public final class NetworkValidationClient {
    private static NetworkValidationPlanPayload plan;
    private static int ticks,stage;
    private static boolean ownsAttack,ownsForward;
    private static long motionRun,startTagged,startApplied,startRejected;
    private static int recoveryAction,interventions;
    private static boolean observedOwnStun,observedTargetStun;
    private static boolean allowed(){
        if(!RealtimeNetworkValidation.enabled())return false;
        var mc=Minecraft.getInstance();var root=RealtimeNetworkValidation.root();
        if(root==null)return false;
        Path dir=mc.gameDirectory.toPath().toAbsolutePath().normalize();
        var server=mc.getCurrentServer();
        return (dir.equals(root.resolve("client-a"))||dir.equals(root.resolve("client-b")))
            &&mc.getSingleplayerServer()==null&&server!=null
            &&(server.ip.equals("127.0.0.1:25602")||server.ip.equals("127.0.0.1:25603"));
    }
    public static void receive(NetworkValidationPlanPayload data){
        if(!allowed())return;
        if(data.run()!=motionRun){
            motionRun=data.run();startTagged=ClientMotionState.tagged();startApplied=ClientMotionState.applied();startRejected=ClientMotionState.rejected();
            recoveryAction=interventions=0;observedOwnStun=observedTargetStun=false;ClientMotionState.resetEvidence();
        }
        release();plan=null;
        if(data.action()==NetworkValidationPlanPayload.QUIT){
            LogUtils.getLogger().info("[NetworkValidationClient] normal_stop_requested");
            Minecraft.getInstance().options.save();Minecraft.getInstance().stop();return;
        }
        if(data.run()<=0||data.step()<0||data.action()<1||data.action()>11||data.action()==7||data.holdTicks()<0||data.holdTicks()>600
            ||!Float.isFinite(data.yaw())||!Float.isFinite(data.pitch()))return;
        plan=data;ticks=0;stage=0;
    }
    private static void edge(KeyMapping binding,boolean down){
        var key=binding.getKey();KeyMapping.set(key,down);if(down)KeyMapping.click(key);
        if(key.getType()==InputConstants.Type.MOUSE)ClientHooks.onMouseButtonPost(key.getValue(),down?GLFW.GLFW_PRESS:GLFW.GLFW_RELEASE,0);
        else ClientHooks.onKeyInput(key.getValue(),0,down?GLFW.GLFW_PRESS:GLFW.GLFW_RELEASE,0);
    }
    @SubscribeEvent public static void focus(ClientTickEvent.Pre event){
        // Explicit test-only logical focus, so both independent windows can tick their real input handlers.
        // It is not OS keyboard automation. No production client behavior is changed.
        if(allowed())Minecraft.getInstance().setWindowActive(true);
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        if(allowed()&&Minecraft.getInstance().player!=null){
            var mc=Minecraft.getInstance();
            observedOwnStun|=StunManager.isStunned(mc.player);
            if(plan!=null){var target=mc.level.getEntity(plan.target());if(target!=null)observedTargetStun|=StunManager.isStunned(target);}
            if(recoveryAction>0&&interventions==0&&ClientMotionState.tagged()>startTagged&&ClientMotionState.physicsFrames()>=1){
                interventions++;
                switch(recoveryAction){
                    case NetworkValidationPlanPayload.LATE_MOVE->{edge(mc.options.keyUp,true);ownsForward=true;}
                    case NetworkValidationPlanPayload.LATE_ADD->mc.player.addDeltaMovement(new Vec3(.17,.05,.11));
                    // Real vanilla jump code including its hooks. This fixture does not claim a hardware jump.
                    case NetworkValidationPlanPayload.LATE_JUMP->mc.player.jumpFromGround();
                    case NetworkValidationPlanPayload.LATE_FOREIGN->mc.player.setDeltaMovement(mc.player.getDeltaMovement());
                    default->throw new IllegalStateException("Unknown recovery fixture");
                }
            }
        }
        if(plan==null)return;
        if(!allowed()){release();plan=null;return;}
        var mc=Minecraft.getInstance();if(mc.player==null||mc.level==null)return;
        ticks++;if(ticks>900){finish(false,"client_timeout");return;}
        if(mc.screen!=null)return;
        var target=mc.level.getEntity(plan.target());
        if(stage==0){
            if(ticks<8||target==null)return;
            mc.player.setYRot(plan.yaw());mc.player.setXRot(plan.pitch());
            mc.hitResult=new EntityHitResult(target);
            if(plan.action()==NetworkValidationPlanPayload.SNAPSHOT){stage=1;ticks=0;return;}
            if(plan.action()==NetworkValidationPlanPayload.USE||plan.action()>=8){
                recoveryAction=plan.action()>=8?plan.action():0;
                edge(mc.options.keyUse,true);edge(mc.options.keyUse,false);finish(true,"use_edge_sent");return;
            }
            if(plan.action()==NetworkValidationPlanPayload.MOVE){edge(mc.options.keyUp,true);ownsForward=true;stage=1;ticks=0;return;}
            edge(mc.options.keyAttack,true);ownsAttack=true;stage=1;return;
        }
        if(plan.action()==NetworkValidationPlanPayload.SNAPSHOT||plan.action()==NetworkValidationPlanPayload.MOVE){
            if(ticks>=plan.holdTicks())finish(true,"observed");return;
        }
        var state=CombatInputHandler.snapshot();
        if(!state.charging()){finish(false,"charge_cancelled:"+state);return;}
        if(state.requiredTicks()>0&&state.acknowledgedTicks()>=state.requiredTicks()){
            edge(mc.options.keyAttack,false);ownsAttack=false;finish(true,"release_sent");
        }
    }
    private static void finish(boolean passed,String reason){
        var mc=Minecraft.getInstance();var p=plan;
        int flags=0;var target=mc.level.getEntity(p.target());
        if(ClientFreezeState.isFrozen(mc.player))flags|=1;
        if(target!=null&&ClientFreezeState.isFrozen(target))flags|=2;
        if(StunManager.isStunned(mc.player))flags|=4;
        if(target!=null&&StunManager.isStunned(target))flags|=8;
        if(target!=null)flags|=32;
        if(ClientParryState.isPhased())flags|=64;
        if(ClientParryState.isTimeStopped())flags|=128;
        if(ClientMotionState.applied()>startApplied)flags|=256;
        if(ClientMotionState.tagged()>startTagged)flags|=512;
        if(observedOwnStun)flags|=1024;
        if(observedTargetStun)flags|=2048;
        reason+=" motion="+(ClientMotionState.tagged()-startTagged)+"/"+(ClientMotionState.applied()-startApplied)+" invalid="+ClientMotionState.invalidated();
        if(reason.length()>250)reason=reason.substring(0,250);
        var reply=new NetworkValidationReplyPayload(p.run(),p.step(),passed,flags,mc.player.getHealth(),mc.player.getX(),mc.player.getY(),mc.player.getZ(),reason,ClientMotionState.evidence(startTagged,startApplied,startRejected,interventions));
        release();plan=null;PacketDistributor.sendToServer(reply);
        LogUtils.getLogger().info("[NetworkValidationClient] reply {}",reply);
    }
    private static void release(){var mc=Minecraft.getInstance();if(ownsAttack)edge(mc.options.keyAttack,false);if(ownsForward)edge(mc.options.keyUp,false);ownsAttack=false;ownsForward=false;}
    private NetworkValidationClient(){}
}
