package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.math.Axis;
import dev.combatprototype.visuals.VisualsMod;
import dev.combatprototype.visuals.presentation.Ticket16Options;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid=VisualsMod.ID,value=Dist.CLIENT)
public final class OriginAfterimage {
    private record Track(UUID owner, boolean perfect) {}
    private record Still(Vec3 origin,float yaw,long born,int duration,PlayerModel<AbstractClientPlayer> body,ResourceLocation skin){}
    private static final Map<Track,Still> stills=new HashMap<>();
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath("combatprototype", "susanoo/susanoo_white.png");
    private static ClientLevel level;
    private static MultiBufferSource.BufferSource buffers;
    static void leave(UUID owner,Vec3 origin,float yaw,int ticks){
        var mc=Minecraft.getInstance();
        if(mc.level!=level){stills.clear();level=mc.level;}
        if(level==null || !(level.getPlayerByUUID(owner) instanceof AbstractClientPlayer actor) || actor.isInvisible())return;
        capture(actor, origin, yaw, ticks, false);
    }

    static void leavePerfect(AbstractClientPlayer actor, Vec3 origin) {
        var current = Minecraft.getInstance().level;
        if (current != level) { stills.clear(); level = current; }
        if (level == null || actor.level() != level || actor.isInvisible()) return;
        capture(actor, origin, actor.yBodyRot, 5, true);
    }

    private static void capture(AbstractClientPlayer actor, Vec3 origin, float yaw, int ticks, boolean perfect) {
        var mc = Minecraft.getInstance();
        boolean slim=actor.getSkin().model()==net.minecraft.client.resources.PlayerSkin.Model.SLIM;
        var model=new PlayerModel<AbstractClientPlayer>(mc.getEntityModels().bakeLayer(slim?ModelLayers.PLAYER_SLIM:ModelLayers.PLAYER),slim);
        // Sample this actor, without borrowing a renderer's last-drawn player's limb transforms.
        model.young=actor.isBaby();model.riding=actor.isPassenger();
        model.crouching = perfect && actor.isCrouching();
        float stride = perfect ? actor.walkAnimation.position() : 0;
        float speed = perfect ? actor.walkAnimation.speed() : 0;
        model.setupAnim(actor,stride,speed,actor.tickCount,actor.yHeadRot-yaw,actor.getXRot());
        model.hat.visible=false;model.jacket.visible=false;model.rightSleeve.visible=false;model.leftSleeve.visible=false;
        model.rightPants.visible=false;model.leftPants.visible=false;
        stills.put(new Track(actor.getUUID(), perfect),new Still(origin,yaw,level.getGameTime(),ticks,model,actor.getSkin().texture()));
    }
    @SubscribeEvent public static void world(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL || stills.isEmpty())return;
        if(Minecraft.getInstance().level!=level){stills.clear();return;}
        var stack=event.getPoseStack();
        if(buffers==null)buffers=MultiBufferSource.immediate(new ByteBufferBuilder(16384));
        var camera=event.getCamera();
        var eye=camera.getPosition();
        var iter=stills.entrySet().iterator();
        while(iter.hasNext()){
            var entry=iter.next();
            var track=entry.getKey();
            var ghost=entry.getValue();
            double age=level.getGameTime()-ghost.born+event.getPartialTick().getGameTimeDeltaPartialTick(false);
            if(age>=ghost.duration){iter.remove();continue;}
            if (track.perfect && (!Ticket16Options.particles() || !camera.isDetached()
                    && camera.getEntity() != null && track.owner.equals(camera.getEntity().getUUID())
                    && eye.distanceToSqr(ghost.origin.add(0, 1.25, 0)) < .81)) continue;
            var local=ghost.origin.subtract(eye);
            stack.pushPose();
            try{
                stack.mulPose(event.getModelViewMatrix());stack.translate(local.x,local.y,local.z);
                stack.mulPose(Axis.YP.rotationDegrees(180-ghost.yaw));stack.scale(-.9375f,-.9375f,.9375f);stack.translate(0,-1.501,0);
                if (track.perfect) {
                    int alpha = (int)(76 * Math.clamp(1 - age / ghost.duration, 0, 1));
                    int light = LevelRenderer.getLightColor(level, BlockPos.containing(ghost.origin));
                    if (alpha > 0) ghost.body.renderToBuffer(stack, buffers.getBuffer(RenderType.entityTranslucentCull(WHITE)),
                            light, OverlayTexture.NO_OVERLAY, (alpha << 24) | 0xA7B8C7);
                } else {
                    int alpha=(int)(170*Math.clamp((ghost.duration-age)/4.0,0,1));
                    var ink=RenderType.entityTranslucent(WHITE);
                    ghost.body.renderToBuffer(stack,buffers.getBuffer(ink),LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,(alpha<<24)|0x713596);
                    var detail=RenderType.entityTranslucentEmissive(ghost.skin,false);
                    ghost.body.renderToBuffer(stack,buffers.getBuffer(detail),LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY,
                            ((alpha/2)<<24)|0xAD6CDE);
                }
            }finally{stack.popPose();}
        }
        buffers.endBatch();
    }

    static void tickPerfect(ClientLevel current) {
        if (current != level || stills.isEmpty()) return;
        boolean enabled = Ticket16Options.particles();
        long now = current.getGameTime();
        stills.entrySet().removeIf(entry -> {
            if (!entry.getKey().perfect) return false;
            var ghost = entry.getValue();
            var actor = current.getPlayerByUUID(entry.getKey().owner);
            return !enabled || now >= ghost.born + ghost.duration || actor == null || !actor.isAlive() || actor.isInvisible();
        });
    }

    static void removePerfect(UUID owner) {
        stills.remove(new Track(owner, true));
    }

    static void clearPerfect() {
        stills.keySet().removeIf(Track::perfect);
        if (stills.isEmpty()) level = null;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){stills.clear();level=null;}
    private OriginAfterimage(){}
}
