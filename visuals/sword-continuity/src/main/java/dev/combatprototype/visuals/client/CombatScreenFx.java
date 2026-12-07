package dev.combatprototype.visuals.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

@EventBusSubscriber(modid="combatprototype_visuals",value=Dist.CLIENT)
public final class CombatScreenFx {
    static ShaderInstance program;
    private static int copy=-1,width,height;
    private static long eyeUntil=-1,hitUntil=-1,wallUntil=-1;
    private static net.minecraft.client.multiplayer.ClientLevel transientLevel;
    static void contact(Vec3 pos,String cue){
        var mc=Minecraft.getInstance();
        if(mc.level==null||mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(pos)>24*24)return;
        if(mc.level!=transientLevel){eyeUntil=hitUntil=wallUntil=-1;transientLevel=mc.level;}
        long tick=ClientEffects.tick;
        switch(cue){
            case "eye"->eyeUntil=tick+2;
            case "heavy","blackflash"->hitUntil=tick+1;
            case "wall"->wallUntil=tick+4;
            default->{}
        }
    }
    private static final class Grade{
        float dim,cold,flash,split,angle,fov;
        void flicker(float weight){flash=Math.max(flash,weight);}
    }
    private static Grade read(Vec3 eye,double now){
        Grade g=new Grade();
        if(Minecraft.getInstance().level==transientLevel){
            if(now<eyeUntil)g.dim=.35f;
            if(now<hitUntil)g.flicker(1);
            if(now<wallUntil){g.split=(float)((wallUntil-now)/4);}
        }
        for(var entry:FinisherDance.scenes.entrySet()){
            var f=entry.getKey();var s=entry.getValue();
            if(s.level!=Minecraft.getInstance().level||eye.distanceToSqr(f.last)>26*26)continue;
            double age=now-s.origin;
            if(age<0||age>f.begin.duration())continue;
            boolean stop=s.stop;int settle=stop?53:28;
            if(age<settle){g.dim=Math.max(g.dim,stop?.45f:.35f);if(stop)g.cold=.66f;}
            if(stop&&age>=53&&age<55)g.flicker(1);
            if(!stop&&age>=28&&age<29)g.flicker(1);
            if(stop&&s.flashAt>=0){
                double d=now-s.flashAt;
                if(d>=0&&d<6){float w=(float)(1-d/6);g.split=Math.max(g.split,w);
                    if(participant(f.begin.actorUuid(),f.begin.targetUuid())){float pulse=(float)(Math.exp(-d*.79)*Math.cos(d*1.26));
                        g.angle+=2.2f*pulse;g.fov+=4.2f*pulse;}}
            }
        }
        for(var s:BodyslamSpectacle.scenes()){
            if(s.level!=Minecraft.getInstance().level || eye.distanceToSqr(s.anchor)>32*32)continue;
            double t=s.age(now);
            boolean superThrow=s.superThrow;
            if(t>=0 && t<17)g.dim=Math.max(g.dim,(float)(.30*dev.combatprototype.ultimate.BodyslamTimeline.smooth(t/4)
                    *(1-dev.combatprototype.ultimate.BodyslamTimeline.smooth((t-12)/5))));
            if(superThrow && t>=87 && t<115)g.dim=Math.max(g.dim,.30f);
            if(superThrow&&s.landed>=0){
                double d=now-s.landed;
                // Count the two exposures on the render clock. A one-tick packet/interpolation lag must not consume the first cut.
                if(s.liveImpact && s.screenTick<0 && d>=0 && d<5)s.screenTick=ClientEffects.tick;
                double exposure=now-s.screenTick;
                if(s.screenTick>=0 && exposure>=0 && exposure<2)g.flicker(1);
                if(d>=0&&d<6){float w=(float)(1-d/6);g.split=Math.max(g.split,w);
                    if(participant(s.actor,s.target)){float pulse=(float)(Math.exp(-d*.75)*Math.cos(1.02*d));
                        g.angle+=2.8f*pulse;}}
            }
        }
        return g;
    }
    private static boolean participant(java.util.UUID actor,java.util.UUID victim){
        var mc=Minecraft.getInstance();return mc.player!=null&&mc.getCameraEntity()==mc.player
                &&(mc.player.getUUID().equals(actor)||mc.player.getUUID().equals(victim))&&CombatScreenFxConfig.camera.get();
    }

    @SubscribeEvent(priority=EventPriority.LOWEST) public static void stage(RenderLevelStageEvent event){
        // Opaque terrain and sky are complete. Actors, emissive blade edges and their rims draw after this pass.
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS)return;
        var mc=Minecraft.getInstance();if(program==null||mc.level==null)return;
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Grade g=read(event.getCamera().getPosition(),ClientEffects.tick+partial);
        float flash=g.flash*CombatScreenFxConfig.flash.get().floatValue()*(VisualConfig.REDUCED_FLASH.get()?.23f:1f);
        float dim=Math.max(g.dim*CombatScreenFxConfig.dim.get().floatValue(),.60f*flash);
        float cold=g.cold*CombatScreenFxConfig.dim.get().floatValue();
        float split=Math.max(g.split,flash)*CombatScreenFxConfig.radial.get().floatValue();
        if(dim+cold+split<=.001)return;
        var dst=mc.getMainRenderTarget();if(dst.viewWidth<1||dst.viewHeight<1)return;
        int oldActive=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int depthMask=GL11.glGetInteger(GL11.GL_DEPTH_WRITEMASK);
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST),blend=GL11.glIsEnabled(GL11.GL_BLEND),cull=GL11.glIsEnabled(GL11.GL_CULL_FACE);
        int old0=RenderSystem.getShaderTexture(0);
        ShaderInstance oldProgram=RenderSystem.getShader();
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        int oldBinding=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try{
            dst.bindWrite(false);
            if(copy<0)copy=GL11.glGenTextures();
            GlStateManager._bindTexture(copy);
            if(width!=dst.viewWidth||height!=dst.viewHeight){
                width=dst.viewWidth;height=dst.viewHeight;
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,width,height,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,0L);
            }
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,0,0,width,height);
            RenderSystem.disableDepthTest();RenderSystem.depthMask(false);RenderSystem.disableBlend();RenderSystem.disableCull();
            RenderSystem.setShader(()->program);RenderSystem.setShaderTexture(0,copy);
            program.safeGetUniform("SceneTone").set(dim,cold);
            program.safeGetUniform("Dispersion").set(split);
            program.safeGetUniform("TexelSize").set(1f/width,1f/height);
            var b=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
            b.addVertex(-1,-1,0).setUv(0,0);b.addVertex(1,-1,0).setUv(1,0);
            b.addVertex(1,1,0).setUv(1,1);b.addVertex(-1,1,0).setUv(0,1);
            BufferUploader.drawWithShader(b.buildOrThrow());
        }finally{
            RenderSystem.setShader(()->oldProgram);RenderSystem.setShaderTexture(0,old0);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);GlStateManager._bindTexture(oldBinding);RenderSystem.activeTexture(oldActive);
            RenderSystem.depthMask(depthMask!=0);if(depth)RenderSystem.enableDepthTest();else RenderSystem.disableDepthTest();
            if(blend)RenderSystem.enableBlend();else RenderSystem.disableBlend();if(cull)RenderSystem.enableCull();else RenderSystem.disableCull();
        }
    }
    @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles e){
        if(program==null||Minecraft.getInstance().level==null)return;
        Grade g=read(e.getCamera().getPosition(),ClientEffects.tick+e.getPartialTick());
        if(g.angle!=0)e.setPitch(e.getPitch()+g.angle);
    }
    @SubscribeEvent public static void zoom(ViewportEvent.ComputeFov e){
        if(program==null||Minecraft.getInstance().level==null)return;
        Grade g=read(e.getCamera().getPosition(),ClientEffects.tick+e.getPartialTick());
        if(g.fov!=0)e.setFOV(e.getFOV()+g.fov);
    }
    private CombatScreenFx(){}
}
